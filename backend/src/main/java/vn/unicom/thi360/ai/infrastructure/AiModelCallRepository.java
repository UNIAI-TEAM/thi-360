package vn.unicom.thi360.ai.infrastructure;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import vn.unicom.thi360.ai.domain.Usage;

@Repository
public class AiModelCallRepository {

    private final JdbcTemplate jdbcTemplate;

    public AiModelCallRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate);
    }

    public int recordResult(
            UUID callId,
            String outcome,
            String modelReturned,
            Usage usage,
            Integer httpStatus,
            String providerCode,
            Instant finishedAt) {
        Long inputTokens = usage == null ? null : usage.inputTokens();
        Long outputTokens = usage == null ? null : usage.outputTokens();
        int updated = jdbcTemplate.update(
                """
                UPDATE ai.model_call
                SET outcome = ?,
                    model_returned = COALESCE(?, model_sent),
                    input_tokens = ?,
                    output_tokens = ?,
                    http_status = ?,
                    provider_code = ?,
                    finished_at = ?
                WHERE id = ? AND finished_at IS NULL
                """,
                outcome,
                blankToNull(modelReturned),
                inputTokens,
                outputTokens,
                httpStatus,
                blankToNull(providerCode),
                Timestamp.from(finishedAt),
                callId);
        if (updated == 1 || usage == null) {
            return updated;
        }
        // Late response arriving after sweeper marked NO_RESPONSE: record usage exactly once.
        return jdbcTemplate.update(
                """
                UPDATE ai.model_call
                SET model_returned = COALESCE(?, model_returned, model_sent),
                    input_tokens = ?,
                    output_tokens = ?
                WHERE id = ?
                  AND outcome = 'NO_RESPONSE'
                  AND input_tokens IS NULL
                """,
                blankToNull(modelReturned),
                inputTokens,
                outputTokens,
                callId);
    }

    public int sweepStalePendingCalls(Instant sentBefore, Instant finishedAt) {
        return jdbcTemplate.update(
                """
                UPDATE ai.model_call
                SET outcome = 'NO_RESPONSE',
                    finished_at = ?
                WHERE finished_at IS NULL
                  AND sent_at < ?
                """,
                Timestamp.from(finishedAt),
                Timestamp.from(sentBefore));
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
