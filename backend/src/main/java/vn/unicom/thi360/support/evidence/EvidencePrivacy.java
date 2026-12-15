package vn.unicom.thi360.support.evidence;

import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import vn.unicom.thi360.audit.spi.AuditEvent.Operation;
import vn.unicom.thi360.identity.spi.*;
import vn.unicom.thi360.identity.spi.OperationsAccess.QueueAction;
import vn.unicom.thi360.identity.spi.OperationsAccess.Session;
import vn.unicom.thi360.shared.api.*;
import vn.unicom.thi360.support.intake.spi.SupportCaseChanges;
import vn.unicom.thi360.support.realtime.SupportSignals;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

@Service
@Transactional
class EvidencePrivacy {
    private final JdbcTemplate db;
    private final EvidenceService files;
    private final SupportCaseChanges cases;
    private final OperationsAccess access;
    private final AccountDeletionState owners;
    private final Clock clock;
    private final SupportSignals signals;

    EvidencePrivacy(
            JdbcTemplate db,
            EvidenceService files,
            SupportCaseChanges cases,
            OperationsAccess access,
            AccountDeletionState owners,
            Clock clock,
            SupportSignals signals) {
        this.db = db;
        this.files = files;
        this.cases = cases;
        this.access = access;
        this.owners = owners;
        this.clock = clock;
        this.signals = signals;
    }

    record Report(UUID ticketId, UUID messageId) {}

    @EventListener
    public void quarantine(Report report) {
        cases.lock(report.ticketId());
        String body =
                db.queryForObject(
                        "SELECT body FROM support.message WHERE ticket_id=? AND id=? FOR UPDATE",
                        String.class,
                        report.ticketId(),
                        report.messageId());
        if (body != null) {
            record HiddenMessage(UUID ticketId, UUID ownerId, String kind, boolean hasFiles) {}
            var hidden =
                    db.query(
                            """
UPDATE support.message m SET body=NULL,hidden=true FROM support.ticket t
WHERE t.id=m.ticket_id AND t.owner_id=(SELECT owner_id FROM support.ticket WHERE id=?) AND m.body=?
RETURNING m.ticket_id, t.owner_id, m.kind, EXISTS (SELECT 1 FROM support.message_file mf WHERE mf.message_id=m.id) AS has_files
""",
                            (r, i) ->
                                    new HiddenMessage(
                                            r.getObject("ticket_id", UUID.class),
                                            r.getObject("owner_id", UUID.class),
                                            r.getString("kind"),
                                            r.getBoolean("has_files")),
                            report.ticketId(),
                            body);
            for (var row : hidden) {
                signals.hiddenMessage(row.ticketId(), row.ownerId(), row.kind(), row.hasFiles());
            }
        }
        cases.eraseMessage(report.ticketId(), report.messageId());
        var ids =
                db.queryForList(
                        """
                        SELECT DISTINCT e.id FROM support.evidence e JOIN support.evidence reported
                        ON e.owner_id=reported.owner_id AND e.digest=reported.digest
                        WHERE reported.message_id=? ORDER BY e.id
                        """,
                        UUID.class,
                        report.messageId());
        for (UUID id : ids) {
            var item = files.lock(id);
            if (item.state() == EvidenceService.State.REVOKED
                    || item.state() == EvidenceService.State.QUARANTINED) continue;
            files.change(id, EvidenceService.State.QUARANTINED);
            if (!item.held()) files.enqueue(id);
            files.event(Operation.FILE_QUARANTINED, id);
        }
    }

    @EventListener
    public void deleteOwner(UserDeleted event) {
        UUID owner = event.userId();
        for (UUID ticket :
                db.queryForList(
                        "SELECT id FROM support.ticket WHERE owner_id=? ORDER BY id FOR UPDATE",
                        UUID.class,
                        owner)) {
            record HiddenMessage(String kind, boolean hasFiles) {}
            var hidden =
                    db.query(
                            """
UPDATE support.message SET hidden=true, body=NULL WHERE ticket_id=?
RETURNING kind, EXISTS (SELECT 1 FROM support.message_file mf WHERE mf.message_id=support.message.id) AS has_files
""",
                            (r, i) -> new HiddenMessage(r.getString("kind"), r.getBoolean("has_files")),
                            ticket);
            for (var row : hidden) {
                signals.hiddenMessage(ticket, owner, row.kind(), row.hasFiles());
            }
            if (db.update(
                            """
UPDATE support.ticket SET state='RESOLVED',closed_at=coalesce(closed_at,?),app_version=NULL,source_id=NULL,version=version+1
WHERE id=? AND (state<>'RESOLVED' OR app_version IS NOT NULL OR source_id IS NOT NULL)
""",
                            Timestamp.from(event.deletedAt()),
                            ticket)
                    > 0) {
                signals.ticketThread(ticket, owner);
            }
        }
        for (UUID id :
                db.queryForList(
                        """
SELECT e.id FROM support.evidence e LEFT JOIN support.message m ON m.id=e.message_id
LEFT JOIN support.ticket t ON t.id=m.ticket_id WHERE e.owner_id=? OR t.owner_id=? ORDER BY e.id
""",
                        UUID.class,
                        owner,
                        owner)) {
            var item = files.lock(id);
            if (!item.held() && item.state() != EvidenceService.State.REVOKED) files.revoke(id);
        }
    }

    record Hold(
            @jakarta.validation.constraints.NotNull UUID caseId,
            @jakarta.validation.constraints.Pattern(regexp = "[A-Z][A-Z0-9_]{1,39}")
                    @jakarta.validation.constraints.NotNull
                    String basis,
            @jakarta.validation.constraints.NotNull Instant reviewAt) {}

    void hold(UUID file, Hold cmd) {
        access.queues(access.currentSession(), QueueAction.MODIFY);
        var item = files.lock(file);
        if (item.ticket() == null) throw EvidenceService.missing();
        var actor = authorize(item, QueueAction.MODIFY);
        if (item.held()
                || item.state() != EvidenceService.State.READY
                || !files.alive(item)
                || (item.owner() != null && owners.lockAndIsDeleted(item.owner()))
                || !clock.instant().isBefore(cmd.reviewAt())) throw EvidenceService.missing();
        reauthorize(actor, item, QueueAction.MODIFY);
        if (db.update(
                        "INSERT INTO support.evidence_hold(file_id,case_id,basis,responsible_id,review_at)"
                                + " VALUES(?,?,?,?,?)",
                        file,
                        cmd.caseId(),
                        cmd.basis(),
                        actor.principalId(),
                        Timestamp.from(cmd.reviewAt()))
                > 0) {
            if (item.internal()) signals.deskTickets();
            else signals.ticketThreadAndUpload(item.ticket(), item.owner());
        }
        files.event(Operation.FILE_REVOKED, file);
    }

    void release(UUID file, UUID caseId) {
        var held = held(file, caseId, QueueAction.MODIFY);
        var item = held.item();
        boolean erase =
                !files.alive(item)
                        || (item.owner() != null && owners.lockAndIsDeleted(item.owner()))
                        || item.state() == EvidenceService.State.QUARANTINED;
        reauthorize(held.actor(), item, QueueAction.MODIFY);
        if (db.update("DELETE FROM support.evidence_hold WHERE file_id=?", file) > 0) {
            if (item.internal()) signals.deskTickets();
            else signals.ticketThreadAndUpload(item.ticket(), item.owner());
        }
        if (erase) files.revoke(file);
        else files.event(Operation.FILE_PROCESSED, file);
    }

    EvidenceService.Content readHeld(UUID file, UUID caseId, boolean head) {
        var item = held(file, caseId, QueueAction.VIEW).item();
        files.event(Operation.FILE_PROCESSED, file);
        return new EvidenceService.Content(
                item.type(), item.size(), head ? null : files.bytes(file));
    }

    private record Held(EvidenceService.Item item, Session actor) {}

    private Held held(UUID file, UUID caseId, QueueAction action) {
        access.queues(access.currentSession(), action);
        var item = files.lock(file);
        if (item.ticket() == null) throw EvidenceService.missing();
        var actor = authorize(item, action);
        if (!item.held()
                || !db.queryForList(
                                "SELECT case_id FROM support.evidence_hold WHERE file_id=?",
                                UUID.class,
                                file)
                        .contains(caseId)) throw EvidenceService.missing();
        return new Held(item, actor);
    }

    private Session authorize(EvidenceService.Item item, QueueAction action) {
        Session session = access.currentSession();
        reauthorize(session, item, action);
        return session;
    }

    private void reauthorize(Session session, EvidenceService.Item item, QueueAction action) {
        if (item.queue() == null || !access.queues(session, action).contains(item.queue())) {
            throw new ForbiddenException();
        }
    }
}
