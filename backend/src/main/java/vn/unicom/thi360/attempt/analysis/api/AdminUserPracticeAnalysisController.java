package vn.unicom.thi360.attempt.analysis.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.Objects;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.unicom.thi360.attempt.analysis.application.PracticeAnalysisService;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.security.RequirePermission;

@RestController
@RequestMapping("/api/v1/admin/users")
@Tag(name = "Admin Practice Analysis", description = "Phân tích đánh giá năng lực học viên cho quản trị viên")
public class AdminUserPracticeAnalysisController {

    private final PracticeAnalysisService service;

    public AdminUserPracticeAnalysisController(PracticeAnalysisService service) {
        this.service = Objects.requireNonNull(service);
    }

    @GetMapping("/{userId}/practice-analysis")
    @RequirePermission(Permissions.USER_LEARNING_VIEW)
    @Operation(
            operationId = "getAdminUserPracticeAnalysis",
            summary = "Đọc kết quả phân tích năng lực luyện thi của một học viên")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "Số liệu đánh giá năng lực, điểm mạnh, mục cần cải thiện và tiến bộ"),
        @ApiResponse(responseCode = "400", description = "Tham số lọc không hợp lệ"),
        @ApiResponse(responseCode = "403", description = "Thiếu quyền USER.LEARNING_VIEW"),
        @ApiResponse(responseCode = "404", description = "Không tìm thấy tài khoản học viên hoặc kỳ thi/môn học")
    })
    public PracticeAnalysisResponse getUserPracticeAnalysis(
            @PathVariable UUID userId,
            @Parameter(description = "Mã kỳ thi (vd. HSA, QDA, THPTQG). Bỏ trống để chọn kỳ thi có lượt gần nhất")
            @RequestParam(required = false) String kind,
            @Parameter(description = "ID môn học trong danh mục (tùy chọn)")
            @RequestParam(required = false) UUID subjectItemId,
            @Parameter(description = "Khoảng thời gian (D30, D90, ALL; mặc định D90)")
            @RequestParam(required = false) String range) {
        return service.getForAdminUser(userId, kind, subjectItemId, range);
    }
}
