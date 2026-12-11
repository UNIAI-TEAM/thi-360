package vn.unicom.thi360.attempt.api;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.util.List;

@Schema(name = "GradingStatsResponse")
public record GradingStatsResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) BacklogStats backlog,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long finalized,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long regraded,
        @Schema(nullable = true) Double durationMedianMinutes,
        @Schema(nullable = true) Double durationP90Minutes,
        @Schema(nullable = true) Double onTimeRate,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<PerGraderStats> perGrader,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) AiStats ai,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) AppealStats appeals) {

    @Schema(name = "GradingBacklogStats")
    public record BacklogStats(long waiting, long inProgress, long overdue) {}

    @Schema(name = "GradingPerGraderStats")
    public record PerGraderStats(
            String fullName,
            String email,
            long finalized,
            @Schema(nullable = true) Double durationMedianMinutes,
            long lateCount,
            long activeCount) {}

    @Schema(name = "GradingAiStats")
    public record AiStats(
            long count,
            @Schema(nullable = true) Double matchRate,
            @Schema(nullable = true) BigDecimal meanAbsDiff) {}

    @Schema(name = "GradingAppealStats")
    public record AppealStats(
            long submitted,
            long approved,
            long rejected,
            long changed,
            long increased,
            long decreased) {}
}
