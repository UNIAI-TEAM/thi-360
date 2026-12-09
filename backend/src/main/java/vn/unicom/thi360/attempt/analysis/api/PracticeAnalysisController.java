package vn.unicom.thi360.attempt.analysis.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.Objects;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.unicom.thi360.attempt.analysis.application.PracticeAnalysisService;

@RestController
@RequestMapping("/api/v1/me/practice-analysis")
@Tag(name = "Practice Analysis", description = "Số liệu, nhãn phân tích luyện thi và tiến bộ của học viên (R-8, R-9)")
public class PracticeAnalysisController {

    private final PracticeAnalysisService service;

    public PracticeAnalysisController(PracticeAnalysisService service) {
        this.service = Objects.requireNonNull(service);
    }

    @GetMapping
    @Operation(summary = "Phân tích luyện thi của học viên hiện tại")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "Số liệu, nhãn, mục cần ôn, thế mạnh, tiến bộ và chi tiết thống kê"),
        @ApiResponse(responseCode = "400", description = "Tham số lọc không hợp lệ")
    })
    public PracticeAnalysisResponse getPracticeAnalysis(
            @RequestParam(required = false) String kind,
            @RequestParam(required = false) UUID subjectItemId,
            @RequestParam(required = false) String range) {
        return service.getForCurrentLearner(kind, subjectItemId, range);
    }
}
