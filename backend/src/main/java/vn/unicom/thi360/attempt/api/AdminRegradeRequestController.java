package vn.unicom.thi360.attempt.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.Objects;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.unicom.thi360.attempt.application.regrade.RegradeCaseService;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.api.ApiError;
import vn.unicom.thi360.shared.api.PageResponse;
import vn.unicom.thi360.shared.security.RequirePermission;

@Tag(name = "Admin Grading", description = "Yêu cầu mở chấm lại tự luận của nhân viên")
@RestController
@RequestMapping(value = "/api/v1/admin/grading/regrade-requests", produces = MediaType.APPLICATION_JSON_VALUE)
public class AdminRegradeRequestController {

    private final RegradeCaseService regradeCaseService;

    public AdminRegradeRequestController(RegradeCaseService regradeCaseService) {
        this.regradeCaseService = Objects.requireNonNull(regradeCaseService);
    }

    @Operation(operationId = "createRegradeRequest", summary = "Gửi yêu cầu mở chấm lại cho một lượt đã chốt điểm")
    @ApiResponse(responseCode = "200", description = "Yêu cầu mở chấm lại đã tạo",
            content = @Content(schema = @Schema(implementation = RegradeCaseView.class)))
    @ApiResponse(responseCode = "409", description = "REGRADE_NOT_ALLOWED hoặc REGRADE_ALREADY_OPEN",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "422", description = "Dữ liệu không hợp lệ",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @RequirePermission(Permissions.GRADING_MODIFY)
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public RegradeCaseView create(@RequestBody CreateRegradeRequest request) {
        return regradeCaseService.requestStaff(request);
    }

    @Operation(operationId = "listRegradeRequests", summary = "Danh sách yêu cầu mở chấm lại")
    @RequirePermission(Permissions.GRADING_MANAGE)
    @GetMapping
    public PageResponse<RegradeCaseView> list(
            @RequestParam(required = false) String state,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return regradeCaseService.listStaffRequests(state, page, size);
    }

    @Operation(operationId = "decideRegradeRequest", summary = "Duyệt hoặc từ chối yêu cầu mở chấm lại")
    @ApiResponse(responseCode = "200", description = "Đã ghi nhận quyết định",
            content = @Content(schema = @Schema(implementation = RegradeCaseView.class)))
    @ApiResponse(responseCode = "409",
            description = "REOPEN_SELF_APPROVAL, REGRADE_BASIS_CHANGED hoặc VERSION_CONFLICT",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "422", description = "GRADER_NOT_ELIGIBLE",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @RequirePermission(Permissions.GRADING_MANAGE)
    @PostMapping(value = "/{id}/decision", consumes = MediaType.APPLICATION_JSON_VALUE)
    public RegradeCaseView decide(
            @PathVariable UUID id,
            @RequestBody RegradeDecisionRequest request) {
        return regradeCaseService.decideStaff(id, request);
    }
}
