package vn.unicom.thi360.exam.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.shared.ids.Ids;

/**
 * Atomically saves a whole-exam check only while its input exam revision still matches. Only a result whose checker
 * evaluated the rules is stamped ({@link ExamCheckRulesStamp}); incomplete runs never receive a stamp. One-subject and
 * one-part checks never reach this store.
 */
@Service
public class ExamCheckResultStore {
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    public ExamCheckResultStore(JdbcTemplate jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    public record Input(UUID examId, long examRevision, String structureHash, JsonNode configSnapshot,
                        Long profileRevision, long catalogRevision, String fingerprint,
                        JsonNode sourceRevisions) {
    }

    /** Saves a result that was evaluated under the current rules (stamped). */
    @Transactional
    public boolean save(Input input, String status, int issueCount, Instant checkedAt,
                        long durationMs, JsonNode result, JsonNode witness) {
        return save(input, status, issueCount, checkedAt, durationMs, result, witness, true);
    }

    @Transactional
    public boolean save(Input input, String status, int issueCount, Instant checkedAt,
                        long durationMs, JsonNode result, JsonNode witness, boolean rulesEvaluated) {
        int updated = jdbc.update("UPDATE exam.exam e SET check_status = ?, check_issue_count = ?, checked_at = ? "
                        + "WHERE e.id = ? AND e.deleted_at IS NULL AND e.revision = ?",
                status, issueCount, Timestamp.from(checkedAt), input.examId(), input.examRevision());
        if (updated == 0) {
            return false;
        }
        List<Object> insert = new ArrayList<>(java.util.Arrays.asList(Ids.newId(), input.examId(), input.examRevision(),
                input.structureHash(), json(input.configSnapshot()),
                input.profileRevision(), input.catalogRevision(), input.fingerprint(),
                json(input.sourceRevisions()), json(rulesEvaluated ? ExamCheckRulesStamp.stamped(result) : result),
                json(witness), Timestamp.from(checkedAt), durationMs));
        jdbc.update("INSERT INTO exam.exam_check_run (id, exam_id, exam_revision, structure_hash, config_snapshot, "
                        + "profile_revision, catalog_revision, input_fingerprint, source_revisions, result, witness, "
                        + "checked_at, duration_ms) VALUES (?, ?, ?, ?, ?::jsonb"
                        + ", ?, ?, ?, ?::jsonb, ?::jsonb, ?::jsonb, ?, ?) ON CONFLICT (exam_id) DO UPDATE SET id = EXCLUDED.id, "
                        + "exam_revision = EXCLUDED.exam_revision, structure_hash = EXCLUDED.structure_hash, "
                        + "config_snapshot = EXCLUDED.config_snapshot, profile_revision = EXCLUDED.profile_revision, "
                        + "catalog_revision = EXCLUDED.catalog_revision, input_fingerprint = EXCLUDED.input_fingerprint, "
                        + "source_revisions = EXCLUDED.source_revisions, result = EXCLUDED.result, "
                        + "witness = EXCLUDED.witness, checked_at = EXCLUDED.checked_at, duration_ms = EXCLUDED.duration_ms",
                insert.toArray());
        return true;
    }

    private String json(JsonNode value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Could not serialize check data", e);
        }
    }
}
