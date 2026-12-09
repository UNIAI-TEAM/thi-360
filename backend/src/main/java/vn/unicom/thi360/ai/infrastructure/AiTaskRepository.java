package vn.unicom.thi360.ai.infrastructure;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import vn.unicom.thi360.ai.domain.Failure;
import vn.unicom.thi360.ai.domain.TaskFeature;
import vn.unicom.thi360.ai.domain.TaskRow;
import vn.unicom.thi360.ai.domain.TaskState;

@Repository
public class AiTaskRepository {

    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

    private static final String SELECT_COLUMNS =
            """
            id, feature, result_key, owner_id, subject, locale, fingerprint,
            state, failure, config_version, calls_sent, lease_epoch, lease_until,
            created_at, started_at, finished_at
            """;

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    public AiTaskRepository(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate);
        this.objectMapper = Objects.requireNonNull(objectMapper);
    }

    public Optional<TaskRow> findById(UUID id) {
        List<TaskRow> rows = jdbcTemplate.query(
                "SELECT " + SELECT_COLUMNS + " FROM ai.task WHERE id = ?",
                this::mapRow,
                id);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    public Optional<TaskRow> findActiveByKey(TaskFeature feature, String resultKey) {
        List<TaskRow> rows = jdbcTemplate.query(
                "SELECT " + SELECT_COLUMNS
                        + " FROM ai.task WHERE feature = ? AND result_key = ? AND state IN ('REQUESTED', 'RUNNING')",
                this::mapRow,
                feature.name(),
                resultKey);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    public Optional<TaskRow> findLatestByKey(TaskFeature feature, String resultKey) {
        List<TaskRow> rows = jdbcTemplate.query(
                "SELECT " + SELECT_COLUMNS
                        + " FROM ai.task WHERE feature = ? AND result_key = ?"
                        + " ORDER BY created_at DESC, id DESC LIMIT 1",
                this::mapRow,
                feature.name(),
                resultKey);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    public boolean insertRequestedIfAbsent(
            UUID id,
            TaskFeature feature,
            String resultKey,
            UUID ownerId,
            Map<String, Object> subject,
            String locale,
            String fingerprint,
            Instant createdAt) {
        int inserted = jdbcTemplate.update(
                """
                INSERT INTO ai.task (
                    id, feature, result_key, owner_id, subject, locale, fingerprint,
                    state, created_at, calls_sent, lease_epoch
                ) VALUES (?, ?, ?, ?, ?::jsonb, ?, ?, 'REQUESTED', ?, 0, 0)
                ON CONFLICT (feature, result_key) WHERE state IN ('REQUESTED', 'RUNNING') DO NOTHING
                """,
                id,
                feature.name(),
                resultKey,
                ownerId,
                writeJson(subject),
                locale,
                fingerprint,
                Timestamp.from(createdAt));
        return inserted == 1;
    }

    public Optional<TaskRow> claimNext(Instant now, Instant leaseUntil) {
        List<TaskRow> rows = jdbcTemplate.query(
                """
                WITH candidate AS (
                    SELECT t.id
                    FROM ai.task t
                    WHERE (
                        (t.state = 'REQUESTED' AND NOT EXISTS (SELECT 1 FROM ai.task_wait w WHERE w.task_id = t.id))
                        OR (t.state = 'RUNNING' AND t.lease_until < ?)
                    )
                    ORDER BY t.created_at ASC, t.id ASC
                    LIMIT 1
                    FOR UPDATE SKIP LOCKED
                )
                UPDATE ai.task t
                SET state = 'RUNNING',
                    lease_epoch = t.lease_epoch + 1,
                    lease_until = ?,
                    started_at = COALESCE(t.started_at, ?)
                FROM candidate c
                WHERE t.id = c.id
                RETURNING t.id, t.feature, t.result_key, t.owner_id, t.subject, t.locale, t.fingerprint,
                          t.state, t.failure, t.config_version, t.calls_sent, t.lease_epoch, t.lease_until,
                          t.created_at, t.started_at, t.finished_at
                """,
                this::mapRow,
                Timestamp.from(now),
                Timestamp.from(leaseUntil),
                Timestamp.from(now));
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    public Optional<TaskRow> claimById(UUID taskId, Instant now, Instant leaseUntil) {
        List<TaskRow> rows = jdbcTemplate.query(
                """
                WITH candidate AS (
                    SELECT t.id
                    FROM ai.task t
                    WHERE t.id = ?
                      AND (
                          (t.state = 'REQUESTED' AND NOT EXISTS (SELECT 1 FROM ai.task_wait w WHERE w.task_id = t.id))
                          OR (t.state = 'RUNNING' AND t.lease_until < ?)
                      )
                    FOR UPDATE SKIP LOCKED
                )
                UPDATE ai.task t
                SET state = 'RUNNING',
                    lease_epoch = t.lease_epoch + 1,
                    lease_until = ?,
                    started_at = COALESCE(t.started_at, ?)
                FROM candidate c
                WHERE t.id = c.id
                RETURNING t.id, t.feature, t.result_key, t.owner_id, t.subject, t.locale, t.fingerprint,
                          t.state, t.failure, t.config_version, t.calls_sent, t.lease_epoch, t.lease_until,
                          t.created_at, t.started_at, t.finished_at
                """,
                this::mapRow,
                taskId,
                Timestamp.from(now),
                Timestamp.from(leaseUntil),
                Timestamp.from(now));
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    private TaskRow mapRow(ResultSet rs, int rowNum) throws SQLException {
        String rawFailure = rs.getString("failure");
        Long configVersion = rs.getObject("config_version", Long.class);
        Timestamp leaseUntilTs = rs.getTimestamp("lease_until");
        Timestamp startedAtTs = rs.getTimestamp("started_at");
        Timestamp finishedAtTs = rs.getTimestamp("finished_at");
        return new TaskRow(
                rs.getObject("id", UUID.class),
                TaskFeature.valueOf(rs.getString("feature")),
                rs.getString("result_key"),
                rs.getObject("owner_id", UUID.class),
                readJson(rs.getString("subject")),
                rs.getString("locale"),
                rs.getString("fingerprint"),
                TaskState.valueOf(rs.getString("state")),
                rawFailure == null ? null : Failure.valueOf(rawFailure),
                configVersion,
                rs.getInt("calls_sent"),
                rs.getLong("lease_epoch"),
                leaseUntilTs == null ? null : leaseUntilTs.toInstant(),
                rs.getTimestamp("created_at").toInstant(),
                startedAtTs == null ? null : startedAtTs.toInstant(),
                finishedAtTs == null ? null : finishedAtTs.toInstant());
    }

    private Map<String, Object> readJson(String raw) {
        if (raw == null || raw.isBlank()) {
            return Map.of();
        }
        try {
            Map<String, Object> parsed = objectMapper.readValue(raw, MAP_TYPE);
            return parsed == null ? Map.of() : parsed;
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to deserialize ai.task subject", ex);
        }
    }

    private String writeJson(Map<String, Object> map) {
        try {
            return objectMapper.writeValueAsString(map == null ? Map.of() : map);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize ai.task subject", ex);
        }
    }
}
