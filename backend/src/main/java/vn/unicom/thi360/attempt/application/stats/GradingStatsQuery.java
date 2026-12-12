package vn.unicom.thi360.attempt.application.stats;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.attempt.api.GradingStatsResponse;
import vn.unicom.thi360.attempt.api.GradingStatsResponse.AiStats;
import vn.unicom.thi360.attempt.api.GradingStatsResponse.AppealStats;
import vn.unicom.thi360.attempt.api.GradingStatsResponse.BacklogStats;
import vn.unicom.thi360.attempt.api.GradingStatsResponse.PerGraderStats;
import vn.unicom.thi360.identity.spi.UserDirectory;
import vn.unicom.thi360.identity.spi.UserDirectory.UserDetailSummary;

@Service
public class GradingStatsQuery {

    private static final Duration IDLE_TIMEOUT = Duration.ofMinutes(30);

    private final NamedParameterJdbcTemplate jdbc;
    private final UserDirectory userDirectory;
    private final Clock clock;

    private record OverallFinalRow(
            long finalized,
            long regraded,
            Double durationMedianMinutes,
            Double durationP90Minutes,
            long withDueCount,
            long onTimeCount,
            long aiCount,
            long aiMatchedCount,
            BigDecimal aiMeanAbsDiff) {}

    private record GraderFinalRow(
            UUID graderId,
            long finalized,
            Double durationMedianMinutes,
            long lateCount) {}

    private record AppealDecisionCounts(long submitted, long approved, long rejected) {}

    private record AppealResolutionCounts(long changed, long increased, long decreased) {}

    public GradingStatsQuery(NamedParameterJdbcTemplate jdbc, UserDirectory userDirectory, Clock clock) {
        this.jdbc = Objects.requireNonNull(jdbc);
        this.userDirectory = Objects.requireNonNull(userDirectory);
        this.clock = Objects.requireNonNull(clock);
    }

    @Transactional(readOnly = true)
    public GradingStatsResponse compute(StatsFilter filter) {
        Objects.requireNonNull(filter, "filter must not be null");

        Instant now = clock.instant();
        Instant idleCutoff = now.minus(IDLE_TIMEOUT);

        BacklogStats backlog = queryBacklog(filter, now, idleCutoff);
        OverallFinalRow overall = queryOverallFinal(filter);
        Map<UUID, GraderFinalRow> perGraderFinal = queryPerGraderFinal(filter);
        Map<UUID, Long> perGraderActive = queryPerGraderActive(filter, idleCutoff);
        List<PerGraderStats> perGrader = assemblePerGrader(perGraderFinal, perGraderActive);
        AppealStats appeals = queryAppeals(filter);

        Double onTimeRate = overall.withDueCount() == 0L
                ? null
                : (double) overall.onTimeCount() / overall.withDueCount();
        Double matchRate = overall.aiCount() == 0L
                ? null
                : (double) overall.aiMatchedCount() / overall.aiCount();
        AiStats ai = new AiStats(overall.aiCount(), matchRate, overall.aiMeanAbsDiff());

        return new GradingStatsResponse(
                backlog,
                overall.finalized(),
                overall.regraded(),
                overall.durationMedianMinutes(),
                overall.durationP90Minutes(),
                onTimeRate,
                perGrader,
                ai,
                appeals);
    }

    private BacklogStats queryBacklog(StatsFilter filter, Instant now, Instant idleCutoff) {
        MapSqlParameterSource params = new MapSqlParameterSource();
        params.addValue("now", Timestamp.from(now));
        params.addValue("idleCutoff", Timestamp.from(idleCutoff));

        StringBuilder sql = new StringBuilder("""
                SELECT
                    COALESCE(COUNT(*) FILTER (
                        WHERE g.id IS NULL OR (g.state = 'DRAFT' AND g.last_activity_at < :idleCutoff)
                    ), 0) AS waiting_count,
                    COALESCE(COUNT(*) FILTER (
                        WHERE g.id IS NOT NULL AND g.state = 'DRAFT' AND g.last_activity_at >= :idleCutoff
                    ), 0) AS in_progress_count,
                    COALESCE(COUNT(*) FILTER (
                        WHERE (g.id IS NULL OR g.state <> 'FINAL')
                          AND ea.due_at IS NOT NULL
                          AND ea.due_at < :now
                    ), 0) AS overdue_count
                FROM attempt.attempt a
                JOIN attempt.attempt_item i ON i.attempt_id = a.id
                LEFT JOIN attempt.essay_grade g
                  ON g.attempt_item_id = i.id AND g.superseded_by IS NULL
                LEFT JOIN attempt.essay_assignment ea ON ea.item_id = i.id
                WHERE a.state = 'PENDING_REVIEW'
                  AND i.question_type = 'ESSAY'
                  AND i.in_scope = true
                  AND i.outcome = 'PENDING_REVIEW'
                """);

        appendAttemptPredicates(sql, params, filter);
        if (filter.graderId() != null) {
            params.addValue("graderId", filter.graderId());
            sql.append("""
                      AND (
                          ea.assignee_id = :graderId
                          OR (g.id IS NOT NULL AND g.state = 'DRAFT'
                              AND g.last_activity_at >= :idleCutoff AND g.grader_id = :graderId)
                      )
                    """);
        }

        BacklogStats result = jdbc.queryForObject(
                sql.toString(),
                params,
                (rs, rowNum) -> new BacklogStats(
                        rs.getLong("waiting_count"),
                        rs.getLong("in_progress_count"),
                        rs.getLong("overdue_count")));
        return result != null ? result : new BacklogStats(0L, 0L, 0L);
    }

    private OverallFinalRow queryOverallFinal(StatsFilter filter) {
        MapSqlParameterSource params = new MapSqlParameterSource();
        StringBuilder sql = new StringBuilder("""
                SELECT
                    COALESCE(COUNT(*) FILTER (WHERE g.round = 'FIRST'), 0) AS finalized_count,
                    COALESCE(COUNT(*) FILTER (WHERE g.round IN ('STAFF_REGRADE', 'APPEAL')), 0) AS regraded_count,
                    percentile_cont(0.5) WITHIN GROUP (
                        ORDER BY GREATEST(0.0, EXTRACT(EPOCH FROM (g.finalized_at - g.sla_start_at)) / 60.0)
                    ) FILTER (WHERE g.sla_start_at IS NOT NULL) AS duration_median_minutes,
                    percentile_cont(0.9) WITHIN GROUP (
                        ORDER BY GREATEST(0.0, EXTRACT(EPOCH FROM (g.finalized_at - g.sla_start_at)) / 60.0)
                    ) FILTER (WHERE g.sla_start_at IS NOT NULL) AS duration_p90_minutes,
                    COALESCE(COUNT(*) FILTER (WHERE g.due_at IS NOT NULL), 0) AS with_due_count,
                    COALESCE(COUNT(*) FILTER (WHERE g.due_at IS NOT NULL AND g.finalized_at <= g.due_at), 0) AS on_time_count,
                    COALESCE(COUNT(*) FILTER (WHERE g.ai_points IS NOT NULL), 0) AS ai_count,
                    COALESCE(COUNT(*) FILTER (
                        WHERE g.ai_points IS NOT NULL
                          AND COALESCE(g.matches_ai, g.points = g.ai_points)
                    ), 0) AS ai_matched_count,
                    AVG(ABS(g.points - g.ai_points)) FILTER (WHERE g.ai_points IS NOT NULL) AS ai_mean_abs_diff
                FROM attempt.essay_grade g
                """);

        appendFinalJoinsAndWhere(sql, params, filter);

        OverallFinalRow result = jdbc.queryForObject(sql.toString(), params, (rs, rowNum) -> {
            BigDecimal rawDiff = rs.getBigDecimal("ai_mean_abs_diff");
            BigDecimal meanAbsDiff = rawDiff == null
                    ? null
                    : normalizeDecimal(rawDiff.setScale(4, RoundingMode.HALF_UP));
            return new OverallFinalRow(
                    rs.getLong("finalized_count"),
                    rs.getLong("regraded_count"),
                    nullableDouble(rs, "duration_median_minutes"),
                    nullableDouble(rs, "duration_p90_minutes"),
                    rs.getLong("with_due_count"),
                    rs.getLong("on_time_count"),
                    rs.getLong("ai_count"),
                    rs.getLong("ai_matched_count"),
                    meanAbsDiff);
        });
        return result != null ? result : new OverallFinalRow(0L, 0L, null, null, 0L, 0L, 0L, 0L, null);
    }

    private Map<UUID, GraderFinalRow> queryPerGraderFinal(StatsFilter filter) {
        MapSqlParameterSource params = new MapSqlParameterSource();
        StringBuilder sql = new StringBuilder("""
                SELECT
                    g.grader_id,
                    COUNT(*) AS finalized_count,
                    percentile_cont(0.5) WITHIN GROUP (
                        ORDER BY GREATEST(0.0, EXTRACT(EPOCH FROM (g.finalized_at - g.sla_start_at)) / 60.0)
                    ) FILTER (WHERE g.sla_start_at IS NOT NULL) AS duration_median_minutes,
                    COALESCE(COUNT(*) FILTER (WHERE g.due_at IS NOT NULL AND g.finalized_at > g.due_at), 0) AS late_count
                FROM attempt.essay_grade g
                """);

        appendFinalJoinsAndWhere(sql, params, filter);
        sql.append(" GROUP BY g.grader_id");

        List<GraderFinalRow> rows = jdbc.query(
                sql.toString(),
                params,
                (rs, rowNum) -> new GraderFinalRow(
                        rs.getObject("grader_id", UUID.class),
                        rs.getLong("finalized_count"),
                        nullableDouble(rs, "duration_median_minutes"),
                        rs.getLong("late_count")));

        Map<UUID, GraderFinalRow> byGrader = new LinkedHashMap<>();
        for (GraderFinalRow row : rows) {
            byGrader.put(row.graderId(), row);
        }
        return byGrader;
    }

    private Map<UUID, Long> queryPerGraderActive(StatsFilter filter, Instant idleCutoff) {
        MapSqlParameterSource params = new MapSqlParameterSource();
        params.addValue("idleCutoff", Timestamp.from(idleCutoff));

        StringBuilder sql = new StringBuilder("""
                SELECT g.grader_id, COUNT(*) AS active_count
                FROM attempt.attempt a
                JOIN attempt.attempt_item i ON i.attempt_id = a.id
                JOIN attempt.essay_grade g
                  ON g.attempt_item_id = i.id
                 AND g.superseded_by IS NULL
                 AND g.state = 'DRAFT'
                 AND g.last_activity_at >= :idleCutoff
                WHERE a.state = 'PENDING_REVIEW'
                  AND i.question_type = 'ESSAY'
                  AND i.in_scope = true
                  AND i.outcome = 'PENDING_REVIEW'
                """);

        appendAttemptPredicates(sql, params, filter);
        if (filter.graderId() != null) {
            params.addValue("graderId", filter.graderId());
            sql.append(" AND g.grader_id = :graderId");
        }
        sql.append(" GROUP BY g.grader_id");

        Map<UUID, Long> byGrader = new LinkedHashMap<>();
        jdbc.query(sql.toString(), params, rs -> {
            byGrader.put(rs.getObject("grader_id", UUID.class), rs.getLong("active_count"));
        });
        return byGrader;
    }

    private List<PerGraderStats> assemblePerGrader(
            Map<UUID, GraderFinalRow> finalsByGrader,
            Map<UUID, Long> activeByGrader) {
        Set<UUID> graderIds = new LinkedHashSet<>();
        graderIds.addAll(finalsByGrader.keySet());
        graderIds.addAll(activeByGrader.keySet());
        if (graderIds.isEmpty()) {
            return List.of();
        }

        Map<UUID, UserDetailSummary> details = userDirectory.findDetailsByIds(graderIds);
        record SortableRow(UUID graderId, PerGraderStats view) {}

        List<SortableRow> rows = new ArrayList<>(graderIds.size());
        for (UUID graderId : graderIds) {
            GraderFinalRow fin = finalsByGrader.get(graderId);
            long activeCount = activeByGrader.getOrDefault(graderId, 0L);
            UserDetailSummary detail = details.get(graderId);
            String fullName = resolveDisplayName(detail);
            String email = detail != null ? detail.email() : null;
            PerGraderStats view = new PerGraderStats(
                    fullName,
                    email,
                    fin != null ? fin.finalized() : 0L,
                    fin != null ? fin.durationMedianMinutes() : null,
                    fin != null ? fin.lateCount() : 0L,
                    activeCount);
            rows.add(new SortableRow(graderId, view));
        }

        rows.sort(Comparator.comparingLong((SortableRow r) -> r.view().finalized())
                .reversed()
                .thenComparing(Comparator.comparingLong((SortableRow r) -> r.view().activeCount()).reversed())
                .thenComparing(r -> r.view().fullName(), Comparator.nullsLast(String::compareToIgnoreCase))
                .thenComparing(r -> r.view().email(), Comparator.nullsLast(String::compareToIgnoreCase))
                .thenComparing(SortableRow::graderId));

        List<PerGraderStats> result = new ArrayList<>(rows.size());
        for (SortableRow row : rows) {
            result.add(row.view());
        }
        return result;
    }

    private AppealStats queryAppeals(StatsFilter filter) {
        AppealDecisionCounts decisions = queryAppealDecisions(filter);
        AppealResolutionCounts resolutions = queryAppealResolutions(filter);
        return new AppealStats(
                decisions.submitted(),
                decisions.approved(),
                decisions.rejected(),
                resolutions.changed(),
                resolutions.increased(),
                resolutions.decreased());
    }

    private AppealDecisionCounts queryAppealDecisions(StatsFilter filter) {
        MapSqlParameterSource params = new MapSqlParameterSource();
        addDateBoundParams(params, filter);

        String submittedRange = dateRangePredicate("rc.submitted_at", filter);
        String decidedRange = dateRangePredicate("rc.decided_at", filter);

        StringBuilder sql = new StringBuilder();
        sql.append("SELECT ")
                .append("COALESCE(COUNT(*) FILTER (WHERE ")
                .append(submittedRange)
                .append("), 0) AS submitted_count, ")
                .append("COALESCE(COUNT(*) FILTER (WHERE rc.state IN ('APPROVED', 'RESOLVED') ")
                .append("AND rc.decided_at IS NOT NULL AND ")
                .append(decidedRange)
                .append("), 0) AS approved_count, ")
                .append("COALESCE(COUNT(*) FILTER (WHERE rc.state = 'REJECTED' ")
                .append("AND rc.decided_at IS NOT NULL AND ")
                .append(decidedRange)
                .append("), 0) AS rejected_count ")
                .append("FROM attempt.regrade_case rc ");

        if (filter.hasAttemptFilter()) {
            sql.append("JOIN attempt.attempt a ON a.id = rc.attempt_id ");
        }
        sql.append("WHERE rc.source = 'APPEAL' ");
        appendAttemptPredicates(sql, params, filter);

        if (filter.graderId() != null) {
            params.addValue("graderId", filter.graderId());
            sql.append("""
                      AND (
                          rc.regrader_id = :graderId
                          OR EXISTS (
                              SELECT 1
                              FROM attempt.regrade_case_item rci
                              JOIN attempt.essay_grade g
                                ON g.attempt_item_id = rci.item_id
                               AND g.regrade_case_id = rc.id
                               AND g.state = 'FINAL'
                              WHERE rci.case_id = rc.id
                                AND g.grader_id = :graderId
                          )
                      )
                    """);
        }

        AppealDecisionCounts result = jdbc.queryForObject(
                sql.toString(),
                params,
                (rs, rowNum) -> new AppealDecisionCounts(
                        rs.getLong("submitted_count"),
                        rs.getLong("approved_count"),
                        rs.getLong("rejected_count")));
        return result != null ? result : new AppealDecisionCounts(0L, 0L, 0L);
    }

    private AppealResolutionCounts queryAppealResolutions(StatsFilter filter) {
        MapSqlParameterSource params = new MapSqlParameterSource();
        addDateBoundParams(params, filter);

        StringBuilder sql = new StringBuilder("""
                SELECT
                    COALESCE(COUNT(*) FILTER (WHERE after_points <> before_points), 0) AS changed_count,
                    COALESCE(COUNT(*) FILTER (WHERE after_points > before_points), 0) AS increased_count,
                    COALESCE(COUNT(*) FILTER (WHERE after_points < before_points), 0) AS decreased_count
                FROM (
                    SELECT
                        rc.id,
                        SUM(after_g.points) AS after_points,
                        SUM(base_g.points) AS before_points
                    FROM attempt.regrade_case rc
                """);

        if (filter.hasAttemptFilter()) {
            sql.append(" JOIN attempt.attempt a ON a.id = rc.attempt_id ");
        }
        sql.append("""
                    JOIN attempt.regrade_case_item rci ON rci.case_id = rc.id
                    JOIN attempt.essay_grade after_g
                      ON after_g.attempt_item_id = rci.item_id
                     AND after_g.regrade_case_id = rc.id
                     AND after_g.state = 'FINAL'
                    JOIN attempt.essay_grade base_g
                      ON base_g.id = rci.base_final_id
                    WHERE rc.source = 'APPEAL'
                      AND rc.state = 'RESOLVED'
                      AND rc.resolved_at IS NOT NULL
                """);

        appendDateRange(sql, "rc.resolved_at", filter);
        appendAttemptPredicates(sql, params, filter);
        if (filter.graderId() != null) {
            params.addValue("graderId", filter.graderId());
            sql.append(" AND after_g.grader_id = :graderId");
        }
        sql.append(" GROUP BY rc.id) resolved_cases");

        AppealResolutionCounts result = jdbc.queryForObject(
                sql.toString(),
                params,
                (rs, rowNum) -> new AppealResolutionCounts(
                        rs.getLong("changed_count"),
                        rs.getLong("increased_count"),
                        rs.getLong("decreased_count")));
        return result != null ? result : new AppealResolutionCounts(0L, 0L, 0L);
    }

    private static void appendFinalJoinsAndWhere(
            StringBuilder sql, MapSqlParameterSource params, StatsFilter filter) {
        if (filter.hasAttemptFilter()) {
            sql.append("""
                    JOIN attempt.attempt_item i ON i.id = g.attempt_item_id
                    JOIN attempt.attempt a ON a.id = i.attempt_id
                    """);
        }
        sql.append("WHERE g.state = 'FINAL'");
        addDateBoundParams(params, filter);
        appendDateRange(sql, "g.finalized_at", filter);
        appendAttemptPredicates(sql, params, filter);
        if (filter.graderId() != null) {
            params.addValue("graderId", filter.graderId());
            sql.append(" AND g.grader_id = :graderId");
        }
    }

    private static void appendAttemptPredicates(
            StringBuilder sql, MapSqlParameterSource params, StatsFilter filter) {
        if (filter.examKind() != null) {
            params.addValue("examKind", filter.examKind());
            sql.append(" AND a.exam_kind_code = :examKind");
        }
        if (filter.examId() != null) {
            params.addValue("examId", filter.examId());
            sql.append(" AND a.exam_id = :examId");
        }
    }

    private static void addDateBoundParams(MapSqlParameterSource params, StatsFilter filter) {
        if (filter.from() != null) {
            params.addValue("fromAt", Timestamp.from(filter.from().instant()));
        }
        if (filter.to() != null) {
            params.addValue("toAt", Timestamp.from(filter.to().instant()));
        }
    }

    private static void appendDateRange(StringBuilder sql, String column, StatsFilter filter) {
        if (filter.from() != null) {
            sql.append(" AND ").append(column).append(" >= :fromAt");
        }
        if (filter.to() != null) {
            sql.append(" AND ").append(column).append(filter.to().exclusive() ? " < :toAt" : " <= :toAt");
        }
    }

    private static String dateRangePredicate(String column, StatsFilter filter) {
        List<String> parts = new ArrayList<>(2);
        if (filter.from() != null) {
            parts.add(column + " >= :fromAt");
        }
        if (filter.to() != null) {
            parts.add(column + (filter.to().exclusive() ? " < :toAt" : " <= :toAt"));
        }
        return parts.isEmpty() ? "TRUE" : String.join(" AND ", parts);
    }

    private static String resolveDisplayName(UserDetailSummary detail) {
        if (detail == null) {
            return null;
        }
        if (detail.fullName() != null && !detail.fullName().isBlank()) {
            return detail.fullName();
        }
        return detail.username();
    }

    private static Double nullableDouble(ResultSet rs, String column) throws SQLException {
        Number value = (Number) rs.getObject(column);
        return value == null ? null : value.doubleValue();
    }

    private static BigDecimal normalizeDecimal(BigDecimal value) {
        if (value.signum() == 0) {
            return BigDecimal.ZERO;
        }
        BigDecimal stripped = value.stripTrailingZeros();
        return stripped.scale() < 0 ? stripped.setScale(0) : stripped;
    }
}
