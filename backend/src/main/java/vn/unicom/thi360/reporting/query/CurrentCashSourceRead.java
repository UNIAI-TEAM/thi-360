package vn.unicom.thi360.reporting.query;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import vn.unicom.thi360.identity.spi.*;
import vn.unicom.thi360.identity.spi.OperationsAccess.*;
import vn.unicom.thi360.shared.api.ForbiddenException;
import vn.unicom.thi360.reporting.query.ReportSnapshotReader.Summary;
import vn.unicom.thi360.reporting.query.ReportSnapshotReader.Availability;
import vn.unicom.thi360.reporting.query.ReportSnapshotReader.Dataset;

@Service
@Transactional(readOnly=true,propagation=Propagation.REQUIRES_NEW,isolation=Isolation.REPEATABLE_READ)
class CurrentCashSourceRead implements SavedCashSourceFields {
    private record Stored(int format,UUID proofId,LedgerCashSelection.Proof proof,List<UUID> cursors) {
        private Stored {cursors=List.copyOf(cursors);}
    }
    private record Verified(UUID id,Stored stored,List<LedgerCashSelection.SourceFields> rows,Summary summary){}
    private final AppliedReports reports;
    private final OperationsAccess access;
    private final LedgerCashSelection source;
    private final JdbcTemplate db;
    private final ObjectMapper json;
    CurrentCashSourceRead(AppliedReports reports,OperationsAccess access,LedgerCashSelection source,JdbcTemplate db,ObjectMapper json){
        this.reports=reports;this.access=access;this.source=source;this.db=db;this.json=json;
    }
    private void rights(Session owner){
        access.requirePermission(owner,Permission.REPORT_VIEW);access.requirePermission(owner,Permission.ORDER_VIEW);
        if(!access.reportGroups(owner).contains(MetricGroup.COMMERCE))throw new ForbiddenException();
    }
    private RetainedCashDrill.Selection selection(UUID id,Session owner,Summary summary){
        if(!id.equals(summary.snapshotId()) || summary.filter().group()!=MetricGroup.COMMERCE)throw new ForbiddenException();
        var net=summary.totals().get("net");var cut=summary.watermarks().get("commerce");
        if(cut==null || cut.watermark()==null || (cut.asOf()==null && cut.watermark()>0) || net==null)
            throw new ReportSnapshotExpiredException();
        boolean numeric=(net.availability()==Availability.DATA || net.availability()==Availability.CONFIRMED_ZERO) && net.value()!=null;
        boolean emptyPeriod=net.availability()==Availability.NO_MATCH && net.value()==null;
        if(!numeric && !emptyPeriod)throw new ReportSnapshotExpiredException();
        return new RetainedCashDrill.Selection(id,owner,summary.scopeVersion(),Dataset.OFFICIAL,summary.filter(),cut,"net",net.value());
    }
    @Override @Transactional(propagation=Propagation.REQUIRES_NEW,isolation=Isolation.REPEATABLE_READ)
    public Page apply(ReportFilter f,int size){
        validateSize(size);var owner=access.currentSession();rights(owner);
        if(f==null || f.group()!=MetricGroup.COMMERCE)throw ReportFilter.invalid();
        var summary=reports.apply(f);var id=summary.snapshotId();var proof=source.capture(selection(id,owner,summary));
        var tokens=proof.ledger().entries().stream().map(e->UUID.randomUUID()).toList();
        var stored=new Stored(1,UUID.randomUUID(),proof,tokens);
        if(db.update("update reporting.applied_snapshot set summary=jsonb_set(summary,'{cashSourceV1}',?::jsonb) where id=? and not jsonb_exists(summary,'cashSourceV1')",encode(stored),id)!=1)
            throw new ReportSnapshotExpiredException();
        return slice(verified(id,owner,null),null,size);
    }
    @Override public Page read(UUID id,UUID cursor,int size){return slice(verified(id,access.currentSession(),null),cursor,size);}
    @Override public Binding prepare(UUID id){
        var owner=access.currentSession();var grant=access.authorizeExport(owner,Set.of(MetricGroup.COMMERCE),ReportDetail.ORDER_DETAILS);
        var v=verified(id,owner,null);var b=new Binding(id,v.stored.proofId,grant);check(b,false);
        if(!grant.owner().equals(owner)||v.stored.proof.selection().scopeRevision()!=grant.scopeVersion())throw new ForbiddenException();
        return b;
    }
    @Override public Page materialize(Binding b,UUID cursor,int size){return slice(forExport(b,false),cursor,size);}
    @Override public ExportCut requireReady(Binding b){
        var verified=forExport(b,false);
        return ExportCut.from(verified.summary,Map.of("commerce",verified.stored.proof.selection().cut()));
    }
    @Override public void requireStatus(Binding b){forExport(b,true);}
    @Override public void requireDownload(Binding b){forExport(b,true);}
    private Verified forExport(Binding b,boolean download){
        check(b,download);var v=verified(b.snapshotId(),b.grant().owner(),b);check(b,download);return v;
    }
    private void check(Binding b,boolean download){
        if(b==null || b.grant()==null || b.proofId()==null || b.grant().detail()!=ReportDetail.ORDER_DETAILS ||
                !b.grant().groups().equals(Set.of(MetricGroup.COMMERCE)))throw new ForbiddenException();
        if(download){if(!b.grant().owner().equals(access.currentSession()))throw new ForbiddenException();access.requireDownload(b.grant());}
        else access.recheckExport(b.grant());
    }
    private Verified verified(UUID id,Session owner,Binding b){
        rights(owner);
        record Raw(String summary,String stored,boolean expired){}
        var raw=db.query("""
            select summary->>'result',summary->>'cashSourceV1',invalidated_at is not null
            from reporting.applied_snapshot where id=? and realm=? and principal_id=? and metric_group='COMMERCE' and summary->>'ownerSession'=?
            """,(rs,i)->new Raw(rs.getString(1),rs.getString(2),rs.getBoolean(3)),id,owner.realm().name(),owner.principalId(),owner.sessionId())
                .stream().findFirst().orElseThrow(ForbiddenException::new);
        if(raw.stored==null)throw new ForbiddenException(); // includes every pre-V1 snapshot, regardless of today's rights
        if(raw.expired)throw new ReportSnapshotExpiredException();
        var stored=decode(raw.stored,Stored.class);var summary=decode(raw.summary,Summary.class);
        if(!ReportDictionary.versionFor(MetricGroup.COMMERCE).equals(summary.definitionVersion()))
            throw new ReportSnapshotExpiredException();
        var s=selection(id,owner,summary);
        if(stored==null || stored.format!=1 || stored.proofId==null || stored.proof==null || !s.equals(stored.proof.selection())
                || b!=null && (!b.proofId().equals(stored.proofId) || b.grant().scopeVersion()!=s.scopeRevision()))throw new ForbiddenException();
        var rows=source.originalSourceFields(s,stored.proof);
        if(rows.size()!=stored.cursors.size() || new HashSet<>(stored.cursors).size()!=rows.size())throw new ReportSnapshotExpiredException();
        return new Verified(id,stored,rows,summary);
    }
    private static void validateSize(int size){if(size<1 || size>200)throw ReportFilter.invalid();}
    private Page slice(Verified v,UUID cursor,int size){
        validateSize(size);int start=0;if(cursor!=null){start=v.stored.cursors.indexOf(cursor)+1;if(start==0)throw new ForbiddenException();}
        int end=start+Math.min(size,v.rows.size()-start);
        return new Page(v.id,v.rows.subList(start,end).stream().map(r->new Row(r.paymentAmountVnd(),r.refundAmountVnd(),r.reversalAmountVnd())).toList(),
                v.rows.size(),end<v.rows.size()?v.stored.cursors.get(end-1):null);
    }
    private <T>T decode(String s,Class<T> type){try{return json.readValue(s,type);}catch(JsonProcessingException|IllegalArgumentException ex){throw new ReportSnapshotExpiredException();}}
    private String encode(Stored s){try{return json.writeValueAsString(s);}catch(JsonProcessingException ex){throw new IllegalStateException("Cannot save source proof",ex);}}
}
