package vn.unicom.thi360.reporting.export;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.*;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.identity.spi.OperationsAccess.ReportDetail;
import vn.unicom.thi360.reporting.query.ReportSnapshotReader;
import vn.unicom.thi360.reporting.query.ExportCut;
import vn.unicom.thi360.reporting.query.HeldReportAuthorization;
import vn.unicom.thi360.reporting.query.HeldReportAuthorization.Gate;
import vn.unicom.thi360.reporting.query.ReportSnapshotExpiredException;
import vn.unicom.thi360.reporting.query.ReportSnapshotReader.Binding;
import vn.unicom.thi360.shared.api.*;
import vn.unicom.thi360.shared.storage.ObjectStorage;
import java.util.stream.IntStream;
import vn.unicom.thi360.reporting.query.SavedCashSourceFields;
import vn.unicom.thi360.reporting.query.SavedTicketReports;

@Service
class ReportExports {
    enum Part { STATUS, CSV, DESCRIPTION }
    @Schema(name = "ReportExportJobStatus")
    record Status(UUID jobId,String state,Instant createdAt,Instant readyAt,Instant expiresAt,String failure) {}
    static final String SNAPSHOT_EXPIRED=ReportSnapshotExpiredException.CODE;
    record Reading(int http,Status status,byte[] bytes,long length,boolean reapply) {
        static Reading denied(int http) {return new Reading(http,null,null,0,false);}
        static Reading obsoleteSnapshot() {return new Reading(410,null,null,0,true);}
    }
    // Same-key retries in this process wait without reserving a database connection.
    // The database unique constraint decides the winner across processes.
    private final Object[] requestLocks=IntStream.range(0,64).mapToObj(i->new Object()).toArray();
    private final TransactionTemplate tx;
    private final ExportJobStore jobs;
    private final ReportSnapshotReader reader;
    @Autowired private SavedTicketReports tickets;
    @Autowired private SavedCashSourceFields cash;
    private final OperationsAccess access;
    private final Clock clock;
    private final ObjectProvider<ObjectStorage> objects;
    private final Environment environment;
    private final Optional<HeldReportAuthorization> held;
    ReportExports(TransactionTemplate tx,ExportJobStore jobs,ReportSnapshotReader reader,OperationsAccess access,Clock clock,
                  @Qualifier("reportExportStorage") ObjectProvider<ObjectStorage> objects,
                  Environment environment, Optional<HeldReportAuthorization> held) {
        this.tx=tx; this.jobs=jobs; this.reader=reader; this.access=access; this.clock=clock;
        this.objects=objects; this.environment=environment; this.held=held;
    }
    Instant now() { return clock.instant(); }
    private ObjectStorage storage() {
        var store=objects.getIfAvailable();
        if (store==null) throw new BusinessRuleException("REPORT_EXPORT_STORAGE_UNAVAILABLE");
        return store;
    }
    Status create(UUID key,UUID snapshot,ReportDetail detail,String metric) {
        if (key==null || snapshot==null || detail==null) throw new ValidationException("Invalid export request");
        var caller=access.currentSession();
        synchronized (requestLocks[Math.floorMod(Objects.hash(caller.realm(),caller.principalId(),key),requestLocks.length)]) {
            return createFor(caller,key,snapshot,detail,metric);
        }
    }
    private Status createFor(OperationsAccess.Session caller,UUID key,UUID snapshot,ReportDetail detail,String metric) {
        // prepareExport verifies an already applied snapshot. It never selects a new cut or pins a receipt.
        var existing=jobs.request(caller,key);
        if (detail==ReportDetail.TICKET_DETAILS && metric!=null) throw new ForbiddenException();
        boolean cashRequest=detail==ReportDetail.ORDER_DETAILS && CashExport.REQUEST.equals(metric);
        if (existing.isEmpty() && !cashRequest && detail!=ReportDetail.TOTALS && detail!=ReportDetail.TICKET_DETAILS) throw new ForbiddenException();
        Binding binding=existing.map(ExportJobStore.Job::binding)
                .orElseGet(()->cashRequest?CashExport.store(cash.prepare(snapshot)):detail==ReportDetail.TICKET_DETAILS?TicketExport.store(tickets.prepare(snapshot)):reader.prepareExport(snapshot,detail,metric));
        if (!caller.equals(binding.grant().owner())) throw new ForbiddenException();
        List<String> columns;
        if (existing.isEmpty()) {
            if (!environment.getProperty("thi360.reporting.export.creation-enabled",Boolean.class,true))
                throw new BusinessRuleException("REPORT_EXPORT_CREATION_DISABLED");
            storage();
            columns=CashExport.qualified(binding)?CashExport.COLUMNS:TicketExport.isTicket(binding)?TicketExport.COLUMNS:ExportDocument.columns(binding,ExportDocument.snapshot(reader,binding));
        } else columns=existing.get().columns();
        if (existing.isPresent()) {
            var refused=checkDownload(existing.get());
            if (refused!=null) {
                if (refused.reapply()) throw new ReportSnapshotExpiredException();
                throw new ForbiddenException();
            }
        } else requireDownload(binding);
        if (!snapshot.equals(binding.snapshotId()) || detail!=binding.grant().detail() || (!TicketExport.isTicket(binding) && !Objects.equals(metric,CashExport.qualified(binding)?CashExport.REQUEST:binding.metric())))
            throw new ConflictException("REPORT_EXPORT_KEY_CONFLICT");
        Reading result=tx.execute(t -> {
            // The unique owner/key elects one durable job; a competing proof can never replace the winner.
            var election=existing.isPresent()?new ExportJobStore.Election(jobs.locked(existing.get().id()),false):jobs.create(binding,columns,key,now());
            var j=election.job();
            if (!binding.equals(j.binding()) || !columns.equals(j.columns())) throw new ConflictException("REPORT_EXPORT_KEY_CONFLICT");
            if (j.stage().equals("REVOKED")) throw new ForbiddenException();
            if (j.stage().equals("EXPIRED") && SNAPSHOT_EXPIRED.equals(j.failure())) throw new ReportSnapshotExpiredException();
            var refusal=lockedDownload(j,true);
            if (refusal!=null) {
                if (election.inserted()) t.setRollbackOnly();
                return refusal;
            }
            var state=stateRejection(j);
            return state==null?new Reading(200,status(j),null,0,false):state;
        });
        if (result.reapply()) throw new ReportSnapshotExpiredException();
        if (result.http()==410) throw new Gone();
        if (result.http()!=200) throw new ForbiddenException();
        return result.status();
    }
    static final class Gone extends RuntimeException {}
    private boolean expired(ExportJobStore.Job j) {
        return j.expiresAt()!=null && !now().isBefore(j.expiresAt());
    }
    private static Status status(ExportJobStore.Job j) {
        return new Status(j.id(),j.stage(),j.createdAt(),j.readyAt(),j.expiresAt(),j.failure());
    }
    boolean runOne() {
        var claim=tx.execute(t -> jobs.claim(now()));
        if (claim.isEmpty()) return false;
        var attempt=claim.get();
        try {
            var doc=CashExport.qualified(attempt.binding())?CashExport.render(cash,attempt.binding(),attempt.columns()):TicketExport.isTicket(attempt.binding())?TicketExport.render(tickets,attempt.binding(),attempt.columns()):
                    ExportDocument.read(reader,attempt.binding(),attempt.columns());
            var cut=readyCut(attempt,doc);
            boolean staged=tx.execute(t -> {
                var j=jobs.locked(attempt.id());
                if (!ours(j,attempt)) return false;
                // The same durable private key is reused after a crash; the row lock fences every write.
                if (CashExport.qualified(j.binding())) cash.requireReady(CashExport.original(j.binding()));
                else if (TicketExport.isTicket(j.binding())) tickets.requireReady(TicketExport.original(j.binding()));
                else ExportDocument.requireTotals(j.binding());
                storage().put(j.objectKey(),doc.csv(),"text/csv; charset=UTF-8");
                return true;
            });
            if (!staged) return true;
            tx.executeWithoutResult(t -> {
                var j=jobs.locked(attempt.id());
                if (!ours(j,attempt)) return;
                Instant ready=now().truncatedTo(ChronoUnit.MICROS),expires=ready.plus(Duration.ofHours(24));
                var manifest=new LinkedHashMap<String,Object>();
                manifest.put("snapshotId",j.binding().snapshotId()); manifest.put("createdAt",j.createdAt());
                manifest.put("readyAt",ready); manifest.put("expiresAt",expires);
                manifest.put("filter",cut.filter()); manifest.put("zone",cut.filter().zone());
                manifest.put("asOf",cut.asOf()); manifest.put("watermarks",cut.watermarks());
                manifest.put("filterVersion",cut.filterVersion()); manifest.put("definitionVersion",cut.definitionVersion());
                manifest.put("scopeVersion",j.binding().grant().scopeVersion());
                manifest.put("groups",j.binding().grant().groups()); manifest.put("detail",j.binding().grant().detail());
                if (CashExport.qualified(j.binding())) {
                    manifest.put("group","COMMERCE");manifest.put("level","ORDER_DETAILS");
                    manifest.put("columns",CashExport.COLUMNS);manifest.put("currency","VND");
                    manifest.put("rowCount",doc.rows());manifest.put("rowLimit",ExportDocument.LIMIT);
                } else if (TicketExport.isTicket(j.binding())) {
                    manifest.put("group","SUPPORT");manifest.put("level","TICKET_DETAILS");manifest.put("metric",j.binding().metric());
                    manifest.put("unit","ticket");manifest.put("columns",TicketExport.COLUMNS);
                    manifest.put("rowCount",doc.rows());manifest.put("rowLimit",500);
                } else {
                manifest.put("metric",j.binding().metric()); manifest.put("currency","VND"); manifest.put("columns",j.columns());
                manifest.put("rowLimit",ExportDocument.LIMIT); manifest.put("rowCount",doc.rows());
                manifest.put("group",doc.summary().filter().group()); manifest.put("level","AGGREGATE");
                var measures=new LinkedHashMap<String,Object>();
                for (var d:doc.summary().dictionary()) if (j.columns().contains(d.key())) {
                    var m=doc.summary().totals().get(d.key());
                    measures.put(d.key(),Map.of("availability",m.availability(),"unit",d.unit(),"reason",m.reason()==null?"":m.reason()));
                }
                manifest.put("measures",measures);
                }
                finalProof(j.binding(),Gate.READY);
                jobs.ready(j,ready,expires,doc.csv().length,manifest);
            });
        } catch (RuntimeException failure) {
            tx.executeWithoutResult(t -> {
                var j=jobs.locked(attempt.id());
                if (!ours(j,attempt)) return;
                if (failure instanceof ForbiddenException) jobs.end(j,"REVOKED",null,true);
                else if (failure instanceof ReportSnapshotExpiredException) jobs.end(j,"EXPIRED",SNAPSHOT_EXPIRED,true);
                else jobs.end(j,"FAILED",failure instanceof CsvCells.Limit?"REPORT_EXPORT_LIMIT":"REPORT_EXPORT_UNAVAILABLE",true);
            });
        }
        return true;
    }
    private static boolean ours(ExportJobStore.Job job,ExportJobStore.Job attempt) {
        return job.stage().equals("RUNNING") && job.version()==attempt.version();
    }
    private ExportCut readyCut(ExportJobStore.Job j, ExportDocument doc) {
        access.recheckExport(j.binding().grant());
        if (CashExport.qualified(j.binding())) return cash.requireReady(CashExport.original(j.binding()));
        if (TicketExport.isTicket(j.binding())) return tickets.requireReady(TicketExport.original(j.binding()));
        reader.requireReady(j.binding());
        return ExportCut.totals(doc.summary());
    }
    private void requireDownload(Binding binding) {
        if (CashExport.qualified(binding)) {cash.requireDownload(CashExport.original(binding));return;}
        if (TicketExport.isTicket(binding)) {tickets.requireDownload(TicketExport.original(binding));return;}
        ExportDocument.requireTotals(binding);
        access.requireDownload(binding.grant());
        reader.requireDownload(binding);
    }
    /** Caller holds the elected job row; failures never authorize metadata, state publication or bytes. */
    private void finalProof(Binding original,Gate gate) {
        if (CashExport.qualified(original)) {
            if (gate==Gate.READY) cash.requireReady(CashExport.original(original)); else cash.requireDownload(CashExport.original(original));
            return;
        }
        if (TicketExport.isTicket(original)) {
            var saved=TicketExport.original(original);
            if (gate==Gate.READY) tickets.requireReady(saved); else tickets.requireDownload(saved);
            return;
        }
        ExportDocument.requireTotals(original);
        if (gate==Gate.DOWNLOAD && !original.grant().owner().equals(access.currentSession())) throw new ForbiddenException();
        if (gate==Gate.READY) access.recheckExport(original.grant()); else access.requireDownload(original.grant());
        if (held.isPresent()) held.get().require(original,gate);
        else throw new ForbiddenException();
    }
    private Reading lockedDownload(ExportJobStore.Job j) {return lockedDownload(j,false);}
    private Reading lockedDownload(ExportJobStore.Job j,boolean status) {
        try {
            if (CashExport.qualified(j.binding()) && !CashExport.COLUMNS.equals(j.columns())) throw new ForbiddenException();
            if (status && CashExport.qualified(j.binding())) cash.requireStatus(CashExport.original(j.binding()));
            else finalProof(j.binding(),Gate.DOWNLOAD);
            return null;
        } catch (ForbiddenException failure) {
            if (!j.stage().equals("REVOKED")) jobs.end(j,"REVOKED",null,false);
            return Reading.denied(403);
        } catch (ReportSnapshotExpiredException expired) {
            if (!j.stage().equals("EXPIRED")) jobs.end(j,"EXPIRED",SNAPSHOT_EXPIRED,false);
            return Reading.obsoleteSnapshot();
        }
    }
    private Reading checkDownload(ExportJobStore.Job j) {
        try {
            requireDownload(j.binding());
            return null;
        } catch (ForbiddenException | ReportSnapshotExpiredException failure) {
            return tx.execute(t -> {
                var current=jobs.locked(j.id());
                if (!j.binding().equals(current.binding())) return Reading.denied(403);
                if (current.stage().equals("REVOKED")) return Reading.denied(403);
                if (failure instanceof ForbiddenException) {
                    jobs.end(current,"REVOKED",null,false);
                    return Reading.denied(403);
                }
                if (!current.stage().equals("EXPIRED")) jobs.end(current,"EXPIRED",SNAPSHOT_EXPIRED,false);
                return Reading.obsoleteSnapshot();
            });
        }
    }
    private Reading stateRejection(ExportJobStore.Job j) {
        if (j.stage().equals("REVOKED")) return Reading.denied(403);
        if (expired(j) || j.stage().equals("EXPIRED")) {
            if (j.stage().equals("READY")) jobs.end(j,"EXPIRED",null,false);
            return SNAPSHOT_EXPIRED.equals(j.failure())?Reading.obsoleteSnapshot():Reading.denied(410);
        }
        return null;
    }
    Reading read(UUID id,Part part,boolean head) {
        var caller=access.currentSession();
        var found=jobs.forOwner(id,caller);
        if (found.isEmpty()) return Reading.denied(404);
        var saved=found.get();
        if (!caller.equals(saved.binding().grant().owner())) return Reading.denied(404);
        if (saved.stage().equals("REVOKED")) return Reading.denied(403);
        var denied=checkDownload(saved);
        if (denied!=null) return denied;
        var buffered=tx.execute(t -> {
            var j=jobs.locked(id);
            if (!j.binding().equals(saved.binding())) return Reading.denied(403);
            var rejection=stateRejection(j);
            if (rejection!=null) return rejection;
            if (part==Part.STATUS) {
                var finalDenial=lockedDownload(j,true);
                if (finalDenial!=null) return finalDenial;
                finalDenial=stateRejection(j);
                return finalDenial==null?new Reading(200,status(j),null,0,false):finalDenial;
            }
            if (!j.stage().equals("READY") || saved.version()!=j.version()) return Reading.denied(409);
            if (CashExport.qualified(j.binding()) || TicketExport.isTicket(j.binding())) {
                var refusal=lockedDownload(j);
                if (refusal!=null) return refusal;
            }
            boolean csv=part==Part.CSV;
            byte[] bytes=head?null:csv?storage().get(j.objectKey()).orElseThrow(()->new NotFoundException("Export unavailable")):jobs.description(id);
            if (bytes!=null && csv && bytes.length!=j.length()) throw new IllegalStateException("Incomplete export object");
            return new Reading(200,null,bytes,csv?j.length():jobs.descriptionLength(id),false);
        });
        if (part==Part.STATUS || buffered.http()!=200) return buffered;
        return tx.execute(t -> {
            var j=jobs.locked(id);
            var rejection=stateRejection(j);
            if (rejection!=null) return rejection;
            if (j.version()!=saved.version() || !j.stage().equals("READY") || !j.binding().equals(saved.binding()))
                return Reading.denied(409);
            var finalDenial=lockedDownload(j);
            if (finalDenial!=null) return finalDenial;
            finalDenial=stateRejection(j); // proof acquisition can cross the deadline
            if (finalDenial!=null) return finalDenial;
            jobs.event(j,head?"HEAD":"DOWNLOAD",false);
            return buffered;
        });
    }
    boolean cleanOne() {
        return tx.execute(t -> {
            var id=jobs.nextCleanup(now());
            if (id.isEmpty()) return false;
            var j=jobs.locked(id.get());
            if (j.stage().equals("READY")) jobs.end(j,"EXPIRED",null,true);
            storage().delete(j.objectKey());
            jobs.cleaned(j.id());
            return true;
        });
    }
}
