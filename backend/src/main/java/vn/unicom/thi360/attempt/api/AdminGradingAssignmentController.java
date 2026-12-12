package vn.unicom.thi360.attempt.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.unicom.thi360.attempt.application.grading.EssayAssignmentService;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.api.ApiError;
import vn.unicom.thi360.shared.security.RequirePermission;

@Tag(name = "Admin Grading", description = "Phân công, hạn chấm và danh sách người chấm")
@RestController
@RequestMapping(value = "/api/v1/admin/grading", produces = MediaType.APPLICATION_JSON_VALUE)
public class AdminGradingAssignmentController {

    private final EssayAssignmentService assignmentService;

    public AdminGradingAssignmentController(EssayAssignmentService assignmentService) {
        this.assignmentService = Objects.requireNonNull(assignmentService);
    }

    @Operation(operationId = "assignGradingItems", summary = "Giao hoặc bỏ giao một hoặc nhiều câu tự luận")
    @ApiResponse(responseCode = "200", description = "Kết quả giao theo từng câu",
            content = @Content(schema = @Schema(implementation = AssignGradingItemsResponse.class)))
    @ApiResponse(responseCode = "422", description = "GRADER_NOT_ELIGIBLE",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @RequirePermission(Permissions.GRADING_MANAGE)
    @PutMapping(value = "/assignments", consumes = MediaType.APPLICATION_JSON_VALUE)
    public AssignGradingItemsResponse assign(@Valid @RequestBody AssignGradingItemsRequest request) {
        return assignmentService.assign(request.itemIds(), request.assigneeId(), request.dueAt());
    }

    @Operation(operationId = "updateGradingItemDue", summary = "Đổi hạn chấm của một câu tự luận")
    @ApiResponse(responseCode = "200", description = "Đã cập nhật hạn chấm",
            content = @Content(schema = @Schema(implementation = UpdateGradingDueResponse.class)))
    @ApiResponse(responseCode = "409", description = "VERSION_CONFLICT",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @RequirePermission(Permissions.GRADING_MANAGE)
    @PutMapping(value = "/items/{itemId}/due", consumes = MediaType.APPLICATION_JSON_VALUE)
    public UpdateGradingDueResponse updateDue(
            @PathVariable UUID itemId,
            @Valid @RequestBody UpdateGradingDueRequest request) {
        return assignmentService.changeDue(itemId, request.dueAt(), request.version());
    }

    @Operation(operationId = "listEligibleGraders", summary = "Tìm kiếm người chấm đủ điều kiện (tối đa 20)")
    @RequirePermission(Permissions.GRADING_MANAGE)
    @GetMapping("/graders")
    public List<GraderOptionView> listGraders(@RequestParam(required = false) String q) {
        return assignmentService.listGraders(q);
    }
}
