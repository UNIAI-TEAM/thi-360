package vn.unicom.thi360.notification.announcement.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.notification.announcement.application.AnnouncementAdminService;
import vn.unicom.thi360.notification.announcement.application.AnnouncementQueryService;
import vn.unicom.thi360.notification.announcement.domain.AnnouncementStatus;
import vn.unicom.thi360.shared.api.ApiError;
import vn.unicom.thi360.shared.api.PageQuery;
import vn.unicom.thi360.shared.api.PageResponse;
import vn.unicom.thi360.shared.security.RequirePermission;

@Tag(name = "Admin Announcements", description = "Quản lý và gửi thông báo tới học viên")
@RestController
@RequestMapping(value = "/api/v1/admin/announcements", produces = MediaType.APPLICATION_JSON_VALUE)
public class AdminAnnouncementController {

    private static final int DEFAULT_OPTION_LIMIT = 20;
    private static final int MAX_OPTION_LIMIT = 100;
    private static final Sort DEFAULT_LIST_SORT =
            Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"));

    private final AnnouncementQueryService queryService;
    private final AnnouncementAdminService adminService;

    public AdminAnnouncementController(
            AnnouncementQueryService queryService,
            AnnouncementAdminService adminService) {
        this.queryService = Objects.requireNonNull(queryService);
        this.adminService = Objects.requireNonNull(adminService);
    }

    @Operation(operationId = "listAdminAnnouncements", summary = "Danh sách các lần gửi thông báo")
    @GetMapping
    @RequirePermission(Permissions.ANNOUNCEMENT_VIEW)
    public PageResponse<AnnouncementSummary> list(
            @Parameter(description = "Lọc theo trạng thái lần gửi")
            @RequestParam(required = false) AnnouncementStatus status,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        PageQuery pageQuery = PageQuery.of(page, size, null, List.of(), DEFAULT_LIST_SORT);
        return queryService.list(status, pageQuery);
    }

    @Operation(operationId = "getAdminAnnouncement", summary = "Chi tiết một lần gửi thông báo")
    @ApiResponse(responseCode = "200", description = "Chi tiết lần gửi")
    @ApiResponse(
            responseCode = "404",
            description = "Không tìm thấy lần gửi",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @GetMapping("/{id}")
    @RequirePermission(Permissions.ANNOUNCEMENT_VIEW)
    public AnnouncementDetail get(@PathVariable UUID id) {
        return queryService.getDetail(id);
    }

    @Operation(operationId = "createAdminAnnouncement", summary = "Tạo lần gửi thông báo mới")
    @ApiResponse(responseCode = "201", description = "Đã tạo lần gửi mới")
    @ApiResponse(responseCode = "200", description = "Phản hồi cho lần gửi lại cùng Idempotency-Key")
    @ApiResponse(
            responseCode = "400",
            description = "Dữ liệu không hợp lệ hoặc thiếu Idempotency-Key",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(
            responseCode = "409",
            description = "IDEMPOTENCY_KEY_REUSED",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @PostMapping
    @RequirePermission(Permissions.ANNOUNCEMENT_MODIFY)
    public ResponseEntity<AnnouncementDetail> create(
            @Parameter(
                    in = ParameterIn.HEADER,
                    name = "Idempotency-Key",
                    required = true,
                    description = "Khóa chống gửi lặp bắt buộc cho thao tác tạo lần gửi thông báo")
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody AnnouncementRequest request) {
        AnnouncementAdminService.CreateResult result = adminService.create(idempotencyKey, request);
        HttpStatus status = result.created() ? HttpStatus.CREATED : HttpStatus.OK;
        return ResponseEntity.status(status).body(result.detail());
    }

    @Operation(operationId = "updateAdminAnnouncement", summary = "Sửa lần gửi thông báo đang hẹn")
    @ApiResponse(responseCode = "200", description = "Đã cập nhật lần gửi")
    @ApiResponse(
            responseCode = "400",
            description = "Dữ liệu không hợp lệ",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(
            responseCode = "404",
            description = "Không tìm thấy lần gửi",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(
            responseCode = "409",
            description = "ANNOUNCEMENT_ALREADY_STARTED hoặc ANNOUNCEMENT_STALE",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @PutMapping("/{id}")
    @RequirePermission(Permissions.ANNOUNCEMENT_MODIFY)
    public AnnouncementDetail update(
            @PathVariable UUID id,
            @RequestBody UpdateAnnouncementRequest request) {
        return adminService.update(id, request);
    }

    @Operation(operationId = "cancelAdminAnnouncement", summary = "Hủy lần gửi thông báo đang hẹn")
    @ApiResponse(responseCode = "200", description = "Đã hủy lần gửi")
    @ApiResponse(
            responseCode = "404",
            description = "Không tìm thấy lần gửi",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(
            responseCode = "409",
            description = "ANNOUNCEMENT_ALREADY_STARTED hoặc ANNOUNCEMENT_STALE",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @PostMapping("/{id}/cancel")
    @RequirePermission(Permissions.ANNOUNCEMENT_MODIFY)
    public AnnouncementDetail cancel(
            @PathVariable UUID id,
            @RequestBody CancelAnnouncementRequest request) {
        return adminService.cancel(id, request);
    }

    @Operation(operationId = "estimateAnnouncementAudience", summary = "Ước tính số người nhận dự kiến")
    @PostMapping("/estimate")
    @RequirePermission(Permissions.ANNOUNCEMENT_MODIFY)
    public EstimateAudienceResponse estimate(@RequestBody EstimateAudienceRequest request) {
        return adminService.estimate(request);
    }

    @Operation(operationId = "searchAnnouncementStudentOptions", summary = "Tìm học viên đang hoạt động cho ô chọn")
    @GetMapping("/student-options")
    @RequirePermission(Permissions.ANNOUNCEMENT_MODIFY)
    public List<StudentOptionView> studentOptions(
            @RequestParam(required = false) String q,
            @RequestParam(required = false, defaultValue = "20") Integer limit) {
        int safeLimit = limit == null ? DEFAULT_OPTION_LIMIT : Math.clamp(limit, 1, MAX_OPTION_LIMIT);
        return adminService.searchStudentOptions(q, safeLimit);
    }

    @Operation(operationId = "searchAnnouncementProductOptions", summary = "Tìm sản phẩm đang bán cho ô chọn")
    @GetMapping("/product-options")
    @RequirePermission(Permissions.ANNOUNCEMENT_MODIFY)
    public List<AnnouncementProductView> productOptions(
            @RequestParam(required = false) String q,
            @RequestParam(required = false, defaultValue = "20") Integer limit) {
        int safeLimit = limit == null ? DEFAULT_OPTION_LIMIT : Math.clamp(limit, 1, MAX_OPTION_LIMIT);
        return adminService.searchProductOptions(q, safeLimit);
    }
}
