package vn.unicom.thi360.ai.application.task;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.sql.Array;
import java.sql.Connection;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.ai.domain.AudioSeconds;
import vn.unicom.thi360.ai.domain.Failure;
import vn.unicom.thi360.ai.domain.LeaseToken;
import vn.unicom.thi360.ai.domain.MediaKind;
import vn.unicom.thi360.ai.domain.TaskFeature;
import vn.unicom.thi360.ai.domain.TaskRow;
import vn.unicom.thi360.ai.domain.UsageFeature;
import vn.unicom.thi360.audit.spi.AiTask;
import vn.unicom.thi360.audit.spi.AiTaskRecorder;

/**
 * Single owner of post-claim writes to {@code ai.task}, {@code ai.output.published_at}, and {@code ai.task_wait}.
 * Every mutation method requires a {@link LeaseToken} (P-15).
 */
@Component
public class LeasedTaskWriter {

    public static final int MAX_CALLS_PER_TASK = 3;

    public sealed interface ReserveOutcome
            permits ReserveOutcome.Reserved, ReserveOutcome.LostLease, ReserveOutcome.BudgetExhausted {
        record Reserved(UUID callId, int callNo) implements ReserveOutcome {}

        record LostLease() implements ReserveOutcome {}

        record BudgetExhausted() implements ReserveOutcome {}
    }

    public record StepEnsureSpec(
            UUID assetId,
            String contentDigest,
            MediaKind kind,
            String resultKey,
            Map<String, Object> subject) {}

    public record OutputDraft(
            TaskRow task,
            String scopeKey,
            Map<String, Object> content,
            int schemaVersion,
            int promptVersion,
            List<UUID> citedItems,
            AiTask.Feature auditFeature) {}

    public record CompleteResult(boolean applied, boolean published, UUID outputId) {
        public static final CompleteResult LOST_LEASE = new CompleteResult(false, false, null);
    }

    public record FailedTask(
            TaskFeature feature, String resultKey, Map<String, Object> subject, Failure failure) {}

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final AiTaskRecorder aiTaskRecorder;
    private final TransactionTemplate requiresNewTx;
    private final AiSignals aiSignals;

    public LeasedTaskWriter(
            JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper,
            AiTaskRecorder aiTaskRecorder,
            PlatformTransactionManager transactionManager,
            AiSignals aiSignals) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate);
        this.objectMapper = Objects.requireNonNull(objectMapper);
        this.aiTaskRecorder = Objects.requireNonNull(aiTaskRecorder);
        this.requiresNewTx = new TransactionTemplate(Objects.requireNonNull(transactionManager));
        this.requiresNewTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.aiSignals = Objects.requireNonNull(aiSignals);
    }

    public int renewLease(LeaseToken token, Instant newLeaseUntil) {
        Objects.requireNonNull(token, "token must not be null");
        Objects.requireNonNull(newLeaseUntil, "newLeaseUntil must not be null");
        Integer updated = requiresNewTx.execute(status -> jdbcTemplate.update(
                """
                UPDATE ai.task
                SET lease_until = GREATEST(lease_until, ?)
                WHERE id = ? AND state = 'RUNNING' AND lease_epoch = ?
                """,
                Timestamp.from(newLeaseUntil),
                token.taskId(),
                token.epoch()));
        return updated == null ? 0 : updated;
    }

    public ReserveOutcome reserveModelCall(
            LeaseToken token,
            UsageFeature usageFeature,
            long configVersion,
            String modelSent,
            AudioSeconds audioSeconds,
            Instant now,
            Instant newLeaseUntil) {
        Objects.requireNonNull(token, "token must not be null");
        Objects.requireNonNull(usageFeature, "usageFeature must not be null");
        Objects.requireNonNull(modelSent, "modelSent must not be null");
        Objects.requireNonNull(now, "now must not be null");
        Objects.requireNonNull(newLeaseUntil, "newLeaseUntil must not be null");

        return requiresNewTx.execute(status -> {
            List<Integer> callNos = jdbcTemplate.query(
                    """
                    UPDATE ai.task
                    SET calls_sent = calls_sent + 1,
                        config_version = ?,
                        lease_until = GREATEST(lease_until, ?)
                    WHERE id = ?
                      AND state = 'RUNNING'
                      AND lease_epoch = ?
                      AND calls_sent < ?
                    RETURNING calls_sent
                    """,
                    (rs, rowNum) -> rs.getInt("calls_sent"),
                    configVersion,
                    Timestamp.from(newLeaseUntil),
                    token.taskId(),
                    token.epoch(),
                    MAX_CALLS_PER_TASK);
            if (callNos.isEmpty()) {
                List<TaskLeaseSnapshot> snapshots = jdbcTemplate.query(
                        "SELECT state, lease_epoch, calls_sent FROM ai.task WHERE id = ?",
                        (rs, rowNum) -> new TaskLeaseSnapshot(
                                rs.getString("state"),
                                rs.getLong("lease_epoch"),
                                rs.getInt("calls_sent")),
                        token.taskId());
                if (snapshots.isEmpty()) {
                    return new ReserveOutcome.LostLease();
                }
                TaskLeaseSnapshot snap = snapshots.getFirst();
                if (!"RUNNING".equals(snap.state()) || snap.leaseEpoch() != token.epoch()) {
                    return new ReserveOutcome.LostLease();
                }
                return new ReserveOutcome.BudgetExhausted();
            }

            int callNo = callNos.getFirst();
            UUID callId = UUID.randomUUID();
            BigDecimal seconds = audioSeconds == null ? null : audioSeconds.seconds();
            boolean unreadable = audioSeconds != null && audioSeconds.unreadable();
            jdbcTemplate.update(
                    """
                    INSERT INTO ai.model_call (
                        id, task_id, usage_feature, call_no, lease_epoch, model_sent,
                        audio_seconds, audio_duration_unreadable, sent_at
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                    callId,
                    token.taskId(),
                    usageFeature.name(),
                    callNo,
                    token.epoch(),
                    modelSent,
                    seconds,
                    unreadable,
                    Timestamp.from(now));
            return new ReserveOutcome.Reserved(callId, callNo);
        });
    }

    /**
     * Parks a running main task in {@code REQUESTED} while waiting on media steps.
     *
     * @return {@code > 0} count of waits attached; {@code 0} when lease was lost;
     *         {@code -1} when all media texts materialized concurrently and task stays running for retry.
     */
    public int parkWaitingForSteps(LeaseToken token, List<StepEnsureSpec> steps, Instant now) {
        Objects.requireNonNull(token, "token must not be null");
        Objects.requireNonNull(steps, "steps must not be null");
        Objects.requireNonNull(now, "now must not be null");

        Integer result = requiresNewTx.execute(status -> {
            List<UUID> lockedTask = jdbcTemplate.query(
                    """
                    SELECT id
                    FROM ai.task
                    WHERE id = ? AND state = 'RUNNING' AND lease_epoch = ?
                    FOR UPDATE
                    """,
                    (rs, rowNum) -> rs.getObject("id", UUID.class),
                    token.taskId(),
                    token.epoch());
            if (lockedTask.isEmpty()) {
                return 0;
            }

            List<UUID> stepIdsToWait = new ArrayList<>();
            for (StepEnsureSpec step : steps) {
                Integer alreadyReady = jdbcTemplate.queryForObject(
                        """
                        SELECT COUNT(*)
                        FROM ai.media_text
                        WHERE asset_id = ? AND content_digest = ? AND kind = ?
                        """,
                        Integer.class,
                        step.assetId(),
                        step.contentDigest(),
                        step.kind().name());
                if (alreadyReady != null && alreadyReady > 0) {
                    continue;
                }

                UUID newStepId = UUID.randomUUID();
                jdbcTemplate.update(
                        """
                        INSERT INTO ai.task (
                            id, feature, result_key, owner_id, subject, locale, fingerprint,
                            state, created_at, calls_sent, lease_epoch
                        ) VALUES (?, ?, ?, NULL, ?::jsonb, NULL, ?, 'REQUESTED', ?, 0, 0)
                        ON CONFLICT (feature, result_key) WHERE state IN ('REQUESTED', 'RUNNING') DO NOTHING
                        """,
                        newStepId,
                        step.kind().taskFeature().name(),
                        step.resultKey(),
                        writeJson(step.subject()),
                        step.contentDigest(),
                        Timestamp.from(now));

                List<UUID> activeSteps = jdbcTemplate.query(
                        """
                        SELECT id
                        FROM ai.task
                        WHERE feature = ? AND result_key = ? AND state IN ('REQUESTED', 'RUNNING')
                        FOR SHARE
                        """,
                        (rs, rowNum) -> rs.getObject("id", UUID.class),
                        step.kind().taskFeature().name(),
                        step.resultKey());
                if (!activeSteps.isEmpty()) {
                    stepIdsToWait.add(activeSteps.getFirst());
                }
            }

            if (stepIdsToWait.isEmpty()) {
                return -1;
            }

            int updated = jdbcTemplate.update(
                    """
                    UPDATE ai.task
                    SET state = 'REQUESTED',
                        lease_until = NULL
                    WHERE id = ? AND state = 'RUNNING' AND lease_epoch = ?
                    """,
                    token.taskId(),
                    token.epoch());
            if (updated == 0) {
                return 0;
            }

            for (UUID stepId : stepIdsToWait) {
                jdbcTemplate.update(
                        """
                        INSERT INTO ai.task_wait (task_id, step_id)
                        VALUES (?, ?)
                        ON CONFLICT (task_id, step_id) DO NOTHING
                        """,
                        token.taskId(),
                        stepId);
            }
            return stepIdsToWait.size();
        });
        return result == null ? 0 : result;
    }

    public CompleteResult completeMainTask(
            LeaseToken token,
            OutputDraft draft,
            BooleanSupplier stillCurrent,
            Consumer<UUID> onPublished,
            Instant now) {
        Objects.requireNonNull(token, "token must not be null");
        Objects.requireNonNull(draft, "draft must not be null");
        Objects.requireNonNull(stillCurrent, "stillCurrent must not be null");
        Objects.requireNonNull(now, "now must not be null");

        return requiresNewTx.execute(status -> {
            int updated = jdbcTemplate.update(
                    """
                    UPDATE ai.task
                    SET state = 'COMPLETED',
                        lease_until = NULL,
                        finished_at = ?
                    WHERE id = ? AND state = 'RUNNING' AND lease_epoch = ?
                    """,
                    Timestamp.from(now),
                    token.taskId(),
                    token.epoch());
            if (updated == 0) {
                return CompleteResult.LOST_LEASE;
            }

            UUID outputId = UUID.randomUUID();
            boolean shouldPublish = stillCurrent.getAsBoolean();
            boolean published = false;
            if (shouldPublish) {
                int insertedPublished = insertOutput(outputId, draft, now, now, true);
                if (insertedPublished == 1) {
                    published = true;
                } else {
                    insertOutput(outputId, draft, null, now, false);
                }
            } else {
                insertOutput(outputId, draft, null, now, false);
            }

            if (published) {
                if (onPublished != null) {
                    onPublished.accept(outputId);
                }
                aiSignals.taskChanged(draft.task().feature(), draft.task().ownerId(), draft.task().subject());
            }

            if (draft.auditFeature() != null) {
                aiTaskRecorder.record(
                        token.taskId(),
                        UUID.randomUUID(),
                        draft.auditFeature(),
                        AiTask.State.COMPLETED,
                        terminalAuditVersion(token.epoch()),
                        null);
            }
            return new CompleteResult(true, published, outputId);
        });
    }

    public int completeMediaStep(
            LeaseToken token,
            UUID assetId,
            String contentDigest,
            MediaKind kind,
            String text,
            String model,
            Instant now) {
        Objects.requireNonNull(token, "token must not be null");
        Objects.requireNonNull(assetId, "assetId must not be null");
        Objects.requireNonNull(contentDigest, "contentDigest must not be null");
        Objects.requireNonNull(kind, "kind must not be null");
        Objects.requireNonNull(text, "text must not be null");
        Objects.requireNonNull(model, "model must not be null");
        Objects.requireNonNull(now, "now must not be null");

        Integer updated = requiresNewTx.execute(status -> {
            int transitioned = jdbcTemplate.update(
                    """
                    UPDATE ai.task
                    SET state = 'COMPLETED',
                        lease_until = NULL,
                        finished_at = ?
                    WHERE id = ? AND state = 'RUNNING' AND lease_epoch = ?
                    """,
                    Timestamp.from(now),
                    token.taskId(),
                    token.epoch());
            if (transitioned == 0) {
                return 0;
            }

            jdbcTemplate.update(
                    """
                    INSERT INTO ai.media_text (id, asset_id, content_digest, kind, text, model, created_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT (asset_id, content_digest, kind) DO NOTHING
                    """,
                    UUID.randomUUID(),
                    assetId,
                    contentDigest,
                    kind.name(),
                    text,
                    model,
                    Timestamp.from(now));

            jdbcTemplate.update("DELETE FROM ai.task_wait WHERE step_id = ?", token.taskId());
            return 1;
        });
        return updated == null ? 0 : updated;
    }

    public int failTask(LeaseToken token, TaskFeature feature, Failure failure, Instant now) {
        return failTask(token, feature, null, null, null, failure, now, null);
    }

    public int failTask(
            LeaseToken token,
            TaskRow task,
            Failure failure,
            Instant now,
            Consumer<FailedTask> onFailed) {
        Objects.requireNonNull(task, "task must not be null");
        return failTask(
                token, task.feature(), task.ownerId(), task.resultKey(), task.subject(), failure, now, onFailed);
    }

    private int failTask(
            LeaseToken token,
            TaskFeature feature,
            UUID ownerId,
            String resultKey,
            Map<String, Object> subject,
            Failure failure,
            Instant now,
            Consumer<FailedTask> onFailed) {
        Objects.requireNonNull(token, "token must not be null");
        Objects.requireNonNull(feature, "feature must not be null");
        Objects.requireNonNull(failure, "failure must not be null");
        Objects.requireNonNull(now, "now must not be null");

        Integer updated = requiresNewTx.execute(status -> {
            int transitioned = jdbcTemplate.update(
                    """
                    UPDATE ai.task
                    SET state = 'FAILED',
                        failure = ?,
                        lease_until = NULL,
                        finished_at = ?
                    WHERE id = ? AND state = 'RUNNING' AND lease_epoch = ?
                    """,
                    failure.name(),
                    Timestamp.from(now),
                    token.taskId(),
                    token.epoch());
            if (transitioned == 0) {
                return 0;
            }

            AiTask.Feature auditFeature = toAuditFeature(feature);
            if (auditFeature != null) {
                aiTaskRecorder.record(
                        token.taskId(),
                        UUID.randomUUID(),
                        auditFeature,
                        AiTask.State.FAILED,
                        terminalAuditVersion(token.epoch()),
                        toAuditFailure(failure));
            }

            if (onFailed != null
                    && feature != TaskFeature.IMAGE_DESCRIPTION
                    && feature != TaskFeature.AUDIO_TRANSCRIPT
                    && resultKey != null) {
                onFailed.accept(new FailedTask(feature, resultKey, subject == null ? Map.of() : subject, failure));
            }
            aiSignals.taskChanged(feature, ownerId, subject);

            if (feature == TaskFeature.IMAGE_DESCRIPTION || feature == TaskFeature.AUDIO_TRANSCRIPT) {
                List<WaitingTask> waiters = jdbcTemplate.query(
                        """
                        SELECT w.task_id, t.feature, t.owner_id, t.lease_epoch, t.result_key, t.subject::text AS subject_json
                        FROM ai.task_wait w
                        JOIN ai.task t ON t.id = w.task_id
                        WHERE w.step_id = ?
                        ORDER BY w.task_id ASC
                        FOR UPDATE OF t
                        """,
                        (rs, rowNum) -> new WaitingTask(
                                rs.getObject("task_id", UUID.class),
                                TaskFeature.valueOf(rs.getString("feature")),
                                rs.getObject("owner_id", UUID.class),
                                rs.getLong("lease_epoch"),
                                rs.getString("result_key"),
                                readJsonMap(rs.getString("subject_json"))),
                        token.taskId());

                jdbcTemplate.update("DELETE FROM ai.task_wait WHERE step_id = ?", token.taskId());

                for (WaitingTask waiter : waiters) {
                    int waiterFailed = jdbcTemplate.update(
                            """
                            UPDATE ai.task
                            SET state = 'FAILED',
                                failure = ?,
                                finished_at = ?
                            WHERE id = ? AND state = 'REQUESTED'
                            """,
                            failure.name(),
                            Timestamp.from(now),
                            waiter.taskId());
                    if (waiterFailed == 1) {
                        jdbcTemplate.update("DELETE FROM ai.task_wait WHERE task_id = ?", waiter.taskId());
                        AiTask.Feature waiterAudit = toAuditFeature(waiter.feature());
                        if (waiterAudit != null) {
                            aiTaskRecorder.record(
                                    waiter.taskId(),
                                    UUID.randomUUID(),
                                    waiterAudit,
                                    AiTask.State.FAILED,
                                    queuedFailureAuditVersion(waiter.leaseEpoch()),
                                    toAuditFailure(failure));
                        }
                        if (onFailed != null && waiter.resultKey() != null) {
                            onFailed.accept(new FailedTask(
                                    waiter.feature(), waiter.resultKey(), waiter.subject(), failure));
                        }
                        aiSignals.taskChanged(waiter.feature(), waiter.ownerId(), waiter.subject());
                    }
                }
            }
            return 1;
        });
        return updated == null ? 0 : updated;
    }

    private int insertOutput(
            UUID outputId,
            OutputDraft draft,
            Instant publishedAt,
            Instant createdAt,
            boolean conflictGuardPublished) {
        String sql = conflictGuardPublished
                ? """
                  INSERT INTO ai.output (
                      id, task_id, feature, result_key, scope_key, fingerprint, owner_id, locale,
                      subject, content, schema_version, prompt_version, cited_items, published_at, created_at
                  ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?::jsonb, ?, ?, ?, ?, ?)
                  ON CONFLICT (feature, result_key) WHERE published_at IS NOT NULL DO NOTHING
                  """
                : """
                  INSERT INTO ai.output (
                      id, task_id, feature, result_key, scope_key, fingerprint, owner_id, locale,
                      subject, content, schema_version, prompt_version, cited_items, published_at, created_at
                  ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?::jsonb, ?, ?, ?, ?, ?)
                  """;

        return jdbcTemplate.update(conn -> {
            var ps = conn.prepareStatement(sql);
            ps.setObject(1, outputId);
            ps.setObject(2, draft.task().id());
            ps.setString(3, draft.task().feature().name());
            ps.setString(4, draft.task().resultKey());
            ps.setString(5, draft.scopeKey());
            ps.setString(6, draft.task().fingerprint());
            ps.setObject(7, draft.task().ownerId());
            ps.setString(8, draft.task().locale());
            ps.setString(9, writeJson(draft.task().subject()));
            ps.setString(10, writeJson(draft.content()));
            ps.setInt(11, draft.schemaVersion());
            ps.setInt(12, draft.promptVersion());
            ps.setArray(13, createUuidArray(conn, draft.citedItems()));
            ps.setTimestamp(14, publishedAt == null ? null : Timestamp.from(publishedAt));
            ps.setTimestamp(15, Timestamp.from(createdAt));
            return ps;
        });
    }

    private static Array createUuidArray(Connection conn, List<UUID> citedItems) throws java.sql.SQLException {
        UUID[] values = citedItems == null ? new UUID[0] : citedItems.toArray(UUID[]::new);
        return conn.createArrayOf("uuid", values);
    }

    static AiTask.Feature toAuditFeature(TaskFeature feature) {
        return switch (feature) {
            case EXPLANATION -> AiTask.Feature.EXPLANATION;
            case STRENGTH_WEAKNESS -> AiTask.Feature.STRENGTH_WEAKNESS;
            case ESSAY_DRAFT -> AiTask.Feature.ESSAY_DRAFT;
            case IMAGE_DESCRIPTION, AUDIO_TRANSCRIPT -> null;
        };
    }

    static AiTask.Failure toAuditFailure(Failure failure) {
        return switch (failure) {
            case TIMEOUT -> AiTask.Failure.TIMEOUT;
            case PROVIDER_UNAVAILABLE -> AiTask.Failure.PROVIDER_UNAVAILABLE;
            case INVALID_RESULT -> AiTask.Failure.INVALID_RESULT;
            case SOURCE_UNAVAILABLE -> AiTask.Failure.SOURCE_UNAVAILABLE;
        };
    }

    static int runningAuditVersion(long leaseEpoch) {
        return Math.toIntExact(Math.max(2L, 2L * leaseEpoch));
    }

    static int terminalAuditVersion(long leaseEpoch) {
        return Math.toIntExact(Math.max(3L, 2L * leaseEpoch + 1L));
    }

    static int queuedFailureAuditVersion(long leaseEpoch) {
        return Math.toIntExact(Math.max(2L, 2L * leaseEpoch + 1L));
    }

    private String writeJson(Map<String, Object> map) {
        try {
            return objectMapper.writeValueAsString(map == null ? Map.of() : map);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize AI json", ex);
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> readJsonMap(String raw) {
        if (raw == null || raw.isBlank()) {
            return Map.of();
        }
        try {
            Map<String, Object> parsed = objectMapper.readValue(raw, Map.class);
            return parsed == null ? Map.of() : parsed;
        } catch (JsonProcessingException ex) {
            return Map.of();
        }
    }

    private record TaskLeaseSnapshot(String state, long leaseEpoch, int callsSent) {}

    private record WaitingTask(
            UUID taskId,
            TaskFeature feature,
            UUID ownerId,
            long leaseEpoch,
            String resultKey,
            Map<String, Object> subject) {}
}
