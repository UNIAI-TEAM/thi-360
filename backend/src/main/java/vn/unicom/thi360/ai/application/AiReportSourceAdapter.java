package vn.unicom.thi360.ai.application;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.ai.spi.AiReportSource;
import vn.unicom.thi360.audit.spi.AiTask.Feature;

@Service
@Transactional(readOnly = true)
class AiReportSourceAdapter implements AiReportSource {
    private final NamedParameterJdbcTemplate jdbc;

    AiReportSourceAdapter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc);
    }

    @Override
    public Summary summarize(Instant from, Instant until, Instant asOf, Optional<Feature> feature) {
        Objects.requireNonNull(from, "from must not be null");
        Objects.requireNonNull(until, "until must not be null");
        Objects.requireNonNull(asOf, "asOf must not be null");
        Objects.requireNonNull(feature, "feature must not be null");
        if (!from.isBefore(until)) {
            throw new IllegalArgumentException("Invalid AI report period");
        }
        if (asOf.isBefore(from)) {
            return new Summary(0, 0, 0, 0, 0, 0);
        }
        var params = new MapSqlParameterSource()
                .addValue("from", Timestamp.from(from))
                .addValue("until", Timestamp.from(until))
                .addValue("asOf", Timestamp.from(asOf))
                .addValue("feature", feature.map(Enum::name).orElse(null), Types.VARCHAR);
        return jdbc.queryForObject(
                """
                WITH selected_tasks AS (
                    SELECT id, owner_id, state
                    FROM ai.task
                    WHERE created_at >= :from
                      AND created_at < :until
                      AND created_at <= :asOf
                      AND (
                          (:feature IS NULL AND feature IN ('EXPLANATION', 'STRENGTH_WEAKNESS', 'ESSAY_DRAFT'))
                          OR feature = :feature
                      )
                ),
                task_counts AS (
                    SELECT
                        COUNT(*) AS total,
                        COUNT(*) FILTER (WHERE state IN ('REQUESTED', 'RUNNING')) AS processing,
                        COUNT(*) FILTER (WHERE state = 'COMPLETED') AS succeeded,
                        COUNT(*) FILTER (WHERE state = 'FAILED') AS failed,
                        COUNT(DISTINCT owner_id) AS distinct_users
                    FROM selected_tasks
                ),
                token_usage AS (
                    SELECT COALESCE(SUM(COALESCE(mc.input_tokens, 0) + COALESCE(mc.output_tokens, 0)), 0) AS total_units
                    FROM selected_tasks st
                    JOIN ai.model_call mc ON mc.task_id = st.id
                    WHERE mc.sent_at <= :asOf
                )
                SELECT tc.total, tc.processing, tc.succeeded, tc.failed, tc.distinct_users, tu.total_units
                FROM task_counts tc
                CROSS JOIN token_usage tu
                """,
                params,
                (rs, rowNum) -> {
                    BigDecimal units = rs.getBigDecimal("total_units");
                    return new Summary(
                            rs.getLong("total"),
                            rs.getLong("processing"),
                            rs.getLong("succeeded"),
                            rs.getLong("failed"),
                            rs.getLong("distinct_users"),
                            units == null ? 0L : units.longValueExact());
                });
    }
}
