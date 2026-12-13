package vn.unicom.thi360.attempt.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.Objects;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.unicom.thi360.attempt.application.stats.GradingStatsQuery;
import vn.unicom.thi360.attempt.application.stats.StatsFilter;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.security.RequirePermission;

@Tag(name = "Admin Grading", description = "Thống kê vận hành chấm tự luận")
@RestController
@RequestMapping(value = "/api/v1/admin/grading/stats", produces = MediaType.APPLICATION_JSON_VALUE)
public class AdminGradingStatsController {

    private final GradingStatsQuery gradingStatsQuery;

    public AdminGradingStatsController(GradingStatsQuery gradingStatsQuery) {
        this.gradingStatsQuery = Objects.requireNonNull(gradingStatsQuery);
    }

    @Operation(operationId = "getGradingStats", summary = "Thống kê tồn đọng, thời gian chấm, AI và phúc khảo")
    @RequirePermission(Permissions.GRADING_MANAGE)
    @GetMapping
    public GradingStatsResponse getStats(
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required = false) String examKind,
            @RequestParam(required = false) UUID examId,
            @RequestParam(required = false) UUID graderId) {
        return gradingStatsQuery.compute(StatsFilter.parse(from, to, examKind, examId, graderId));
    }
}
