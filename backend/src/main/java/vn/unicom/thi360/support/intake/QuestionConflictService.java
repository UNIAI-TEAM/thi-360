package vn.unicom.thi360.support.intake;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.audit.spi.AuditActorType;
import vn.unicom.thi360.audit.spi.AuditEvent;
import vn.unicom.thi360.audit.spi.AuditRecorder;
import vn.unicom.thi360.identity.spi.SupportGroupDirectory;
import vn.unicom.thi360.shared.ids.Ids;
import vn.unicom.thi360.support.intake.spi.QuestionConflictIntake;
import vn.unicom.thi360.support.realtime.SupportSignals;

@Service
class QuestionConflictService implements QuestionConflictIntake {
    private static final String UNIQUE_VIOLATION = "23505";

    private final JdbcClient db;
    private final SupportCodeGenerator codes;
    private final AuditRecorder audit;
    private final Clock clock;
    private final ObjectMapper json;
    private final SupportGroupDirectory supportGroups;
    private final SupportSignals signals;

    QuestionConflictService(
            JdbcClient db,
            SupportCodeGenerator codes,
            AuditRecorder audit,
            Clock clock,
            ObjectMapper json,
            SupportGroupDirectory supportGroups,
            SupportSignals signals) {
        this.db = db;
        this.codes = codes;
        this.audit = audit;
        this.clock = clock;
        this.json = json;
        this.supportGroups = supportGroups;
        this.signals = signals;
    }

    @Override
    @Transactional
    public UUID report(QuestionConflict conflict) {
        Objects.requireNonNull(conflict, "conflict");
        Optional<UUID> existingReport = findReportedTicket(conflict.outputId());
        if (existingReport.isPresent()) {
            return existingReport.get();
        }
        for (int attempt = 0; attempt < 2; attempt++) {
            Optional<UUID> openTicket = lockOpenTicket(conflict.questionId(), conflict.versionNo());
            if (openTicket.isPresent()) {
                UUID ticketId = openTicket.get();
                if (recordReport(conflict.outputId(), ticketId, clock.instant())) {
                    incrementReportCount(ticketId);
                    signals.deskTickets();
                    return ticketId;
                }
                return findReportedTicket(conflict.outputId()).orElse(ticketId);
            }
            UUID created = tryCreateOpenTicket(conflict);
            if (created != null) {
                return created;
            }
            existingReport = findReportedTicket(conflict.outputId());
            if (existingReport.isPresent()) {
                return existingReport.get();
            }
        }
        throw new IllegalStateException("Could not record question conflict after retry");
    }

    private Optional<UUID> findReportedTicket(UUID outputId) {
        return db.sql("SELECT ticket_id FROM support.question_conflict_report WHERE output_id = ?")
                .param(outputId)
                .query(UUID.class)
                .optional();
    }

    private Optional<UUID> lockOpenTicket(UUID questionId, int versionNo) {
        return db.sql("""
                SELECT ticket_id FROM support.question_conflict
                WHERE question_id = ? AND question_version_no = ? AND open
                FOR UPDATE
                """)
                .params(questionId, versionNo)
                .query(UUID.class)
                .optional();
    }

    private boolean recordReport(UUID outputId, UUID ticketId, Instant at) {
        return db.sql("""
                INSERT INTO support.question_conflict_report(output_id, ticket_id, reported_at)
                VALUES (?, ?, ?)
                ON CONFLICT (output_id) DO NOTHING
                """)
                .params(outputId, ticketId, Timestamp.from(at))
                .update() == 1;
    }

    private void incrementReportCount(UUID ticketId) {
        db.sql("UPDATE support.question_conflict SET report_count = report_count + 1 WHERE ticket_id = ?")
                .param(ticketId)
                .update();
    }

    private UUID tryCreateOpenTicket(QuestionConflict conflict) {
        UUID queue = supportGroups.lockIntakeGroupForWrite();
        UUID ticketId = Ids.newId();
        String code = codes.nextTicketCode();
        Instant at = clock.instant();
        String description = conflict.description().strip();
        byte[] fingerprint = hash("QUESTION", conflict.questionId(), conflict.versionNo(), conflict.outputId());
        db.sql("SAVEPOINT qc_open_ticket").update();
        try {
            db.sql("""
                    INSERT INTO support.ticket(id, code, owner_id, request_key, fingerprint, queue_id,
                        category, channel, source_id, received_at)
                    VALUES (?, ?, NULL, ?, ?, ?, 'QUESTION', 'SYSTEM', ?, ?)
                    """)
                    .params(ticketId, code, "qc:" + ticketId, fingerprint, queue, conflict.outputId(), Timestamp.from(at))
                    .update();
            db.sql("""
                    INSERT INTO support.question_conflict(ticket_id, question_id, question_version_no,
                        description, report_count, open)
                    VALUES (?, ?, ?, ?, 1, true)
                    """)
                    .params(ticketId, conflict.questionId(), conflict.versionNo(), description)
                    .update();
            if (!recordReport(conflict.outputId(), ticketId, at)) {
                db.sql("ROLLBACK TO SAVEPOINT qc_open_ticket").update();
                db.sql("RELEASE SAVEPOINT qc_open_ticket").update();
                return null;
            }
            db.sql("RELEASE SAVEPOINT qc_open_ticket").update();
        } catch (DataIntegrityViolationException ex) {
            if (!isUniqueViolation(ex)) {
                throw ex;
            }
            db.sql("ROLLBACK TO SAVEPOINT qc_open_ticket").update();
            db.sql("RELEASE SAVEPOINT qc_open_ticket").update();
            return null;
        }
        audit.record(
                AuditEvent.Operation.TICKET_RECEIVED
                        .on(ticketId, ticketId)
                        .actor(null, null, List.of(), AuditActorType.SYSTEM)
                        .after(Map.of("ticketId", ticketId.toString(), "teamId", queue.toString()))
                        .build());
        signals.deskTickets();
        return ticketId;
    }

    private byte[] hash(Object... parts) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(parts));
        } catch (JsonProcessingException | NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static boolean isUniqueViolation(Throwable ex) {
        for (Throwable cur = ex; cur != null; cur = cur.getCause()) {
            if (cur instanceof SQLException sqlEx && UNIQUE_VIOLATION.equals(sqlEx.getSQLState())) {
                return true;
            }
        }
        return false;
    }
}
