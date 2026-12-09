package vn.unicom.thi360.ai.application;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.ai.domain.UsageFeature;
import vn.unicom.thi360.ai.domain.UsagePeriod;

@Service
public class UsageQueryService {

    public static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    private final JdbcTemplate jdbcTemplate;
    private final Clock clock;

    public UsageQueryService(JdbcTemplate jdbcTemplate, Clock clock) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate);
        this.clock = Objects.requireNonNull(clock);
    }

    public record UsageRow(
            UsageFeature usageFeature,
            String model,
            long calls,
            Long inputTokens,
            Long outputTokens,
            long unknownTokenCalls,
            long audioCalls,
            BigDecimal audioSeconds,
            long audioUnreadableCalls) {
    }

    @Transactional(readOnly = true)
    public List<UsageRow> query(UsagePeriod period) {
        return query(period == null ? UsagePeriod.TODAY : period, Instant.now(clock));
    }

    @Transactional(readOnly = true)
    public List<UsageRow> query(UsagePeriod period, Instant referenceNow) {
        UsagePeriod effectivePeriod = period == null ? UsagePeriod.TODAY : period;
        Instant since = periodStart(effectivePeriod, referenceNow);

        String baseSql =
                """
                SELECT
                    usage_feature,
                    COALESCE(NULLIF(model_returned, ''), model_sent) AS model,
                    COUNT(*) AS calls,
                    SUM(input_tokens) AS input_tokens,
                    SUM(output_tokens) AS output_tokens,
                    COUNT(*) FILTER (WHERE input_tokens IS NULL) AS unknown_token_calls,
                    COUNT(*) FILTER (WHERE audio_seconds IS NOT NULL) AS audio_calls,
                    COALESCE(SUM(audio_seconds), 0) AS audio_seconds,
                    COUNT(*) FILTER (WHERE audio_duration_unreadable) AS audio_unreadable_calls
                FROM ai.model_call
                """;
        String groupAndOrder =
                """
                GROUP BY
                    usage_feature,
                    COALESCE(NULLIF(model_returned, ''), model_sent),
                    (input_tokens IS NULL)
                ORDER BY
                    usage_feature ASC,
                    model ASC,
                    (input_tokens IS NULL) ASC
                """;

        if (since == null) {
            return jdbcTemplate.query(baseSql + groupAndOrder, (rs, rowNum) -> mapRow(rs));
        }
        return jdbcTemplate.query(
                baseSql + "WHERE sent_at >= ?\n" + groupAndOrder,
                (rs, rowNum) -> mapRow(rs),
                Timestamp.from(since));
    }

    private static Instant periodStart(UsagePeriod period, Instant referenceNow) {
        LocalDate todayVn = referenceNow.atZone(VN_ZONE).toLocalDate();
        return switch (period) {
            case TODAY -> todayVn.atStartOfDay(VN_ZONE).toInstant();
            case D30 -> todayVn.minusDays(29).atStartOfDay(VN_ZONE).toInstant();
            case ALL -> null;
        };
    }

    private static UsageRow mapRow(java.sql.ResultSet rs) throws java.sql.SQLException {
        BigDecimal inputSum = rs.getBigDecimal("input_tokens");
        BigDecimal outputSum = rs.getBigDecimal("output_tokens");
        BigDecimal audioSeconds = rs.getBigDecimal("audio_seconds");
        return new UsageRow(
                UsageFeature.valueOf(rs.getString("usage_feature")),
                rs.getString("model"),
                rs.getLong("calls"),
                inputSum == null ? null : inputSum.longValueExact(),
                outputSum == null ? null : outputSum.longValueExact(),
                rs.getLong("unknown_token_calls"),
                rs.getLong("audio_calls"),
                audioSeconds == null ? BigDecimal.ZERO : audioSeconds,
                rs.getLong("audio_unreadable_calls"));
    }
}
