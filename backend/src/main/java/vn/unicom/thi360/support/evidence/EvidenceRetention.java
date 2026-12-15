package vn.unicom.thi360.support.evidence;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.support.realtime.SupportSignals;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.UUID;

@Component
@Profile("worker")
@ConditionalOnProperty(name = "thi360.support.evidence.retention-enabled", havingValue = "true", matchIfMissing = true)
public class EvidenceRetention {
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final EvidenceService files;
    private final Clock clock;
    private final SupportSignals signals;

    EvidenceRetention(
            JdbcTemplate db,
            TransactionTemplate tx,
            EvidenceService files,
            Clock clock,
            SupportSignals signals) {
        this.db = db;
        this.tx = tx;
        this.files = files;
        this.clock = clock;
        this.signals = signals;
    }

    @Scheduled(fixedDelayString = "${thi360.support.evidence.cleanup-delay:PT10M}")
    public void sweep() {
        var now = Timestamp.from(clock.instant());
        tx.executeWithoutResult(
                s -> {
                    record HiddenMessage(UUID ticketId, UUID ownerId, String kind, boolean hasFiles) {}
                    var hidden =
                            db.query(
                                    """
UPDATE support.message m SET body=NULL,hidden=true FROM support.ticket t WHERE t.id=m.ticket_id
  AND m.body IS NOT NULL AND support.evidence_due(m.received_at,t.closed_at,true)<=?
RETURNING m.ticket_id, t.owner_id, m.kind, EXISTS (SELECT 1 FROM support.message_file mf WHERE mf.message_id=m.id) AS has_files
""",
                                    (r, i) ->
                                            new HiddenMessage(
                                                    r.getObject("ticket_id", UUID.class),
                                                    r.getObject("owner_id", UUID.class),
                                                    r.getString("kind"),
                                                    r.getBoolean("has_files")),
                                    now);
                    for (var row : hidden) {
                        if ("NOTE".equals(row.kind())) {
                            signals.deskTickets();
                        } else if (row.hasFiles()) {
                            signals.ticketThreadAndUpload(row.ticketId(), row.ownerId());
                        } else {
                            signals.ticketThread(row.ticketId(), row.ownerId());
                        }
                    }
                });
        var due =
                db.queryForList(
                        """
SELECT e.id FROM support.evidence e LEFT JOIN support.message m ON m.id=e.message_id
LEFT JOIN support.ticket t ON t.id=m.ticket_id LEFT JOIN support.evidence_hold h ON h.file_id=e.id
WHERE h.file_id IS NULL AND e.state<>'REVOKED' AND support.evidence_due(e.received_at,t.closed_at,e.message_id IS NOT NULL)<=?
ORDER BY e.received_at,e.id LIMIT 256
""",
                        UUID.class,
                        now);
        for (UUID id : due)
            tx.executeWithoutResult(
                    s -> {
                        var item = files.lock(id);
                        if (!item.held()
                                && !files.alive(item)
                                && item.state() != EvidenceService.State.REVOKED) files.revoke(id);
                    });
        for (UUID id :
                db.queryForList(
                        "SELECT file_id FROM support.evidence_erasure ORDER BY file_id LIMIT 256",
                        UUID.class)) {
            tx.executeWithoutResult(
                    s -> {
                        var item = files.lock(id);
                        if (item.held()) return;
                        files.storage().delete(EvidenceObjects.key(id));
                        if (db.update("DELETE FROM support.evidence_erasure WHERE file_id=?", id) > 0) {
                            signals.deskTickets();
                        }
                    });
        }
    }
}
