package vn.unicom.thi360.attempt.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import vn.unicom.thi360.attempt.application.AttemptAccessGate;
import vn.unicom.thi360.attempt.notification.NotificationView;
import vn.unicom.thi360.attempt.notification.StudentNotificationQuery;
import vn.unicom.thi360.attempt.notification.StudentNotificationQuery.ReadAllResult;
import vn.unicom.thi360.attempt.notification.StudentNotificationWriter;
import vn.unicom.thi360.shared.api.ApiError;
import vn.unicom.thi360.shared.api.ConflictException;
import vn.unicom.thi360.shared.api.PageResponse;
import vn.unicom.thi360.shared.security.PrincipalTag;

@Tag(name = "My Notifications", description = "Thông báo trong ứng dụng cho học viên")
@RestController
@RequestMapping(value = "/api/v1/me/notifications", produces = MediaType.APPLICATION_JSON_VALUE)
public class MeNotificationController {

    private static final String SUPPORT_ANNOUNCEMENT = "ANNOUNCEMENT";

    private final AttemptAccessGate attemptAccessGate;
    private final StudentNotificationQuery notificationQuery;

    public MeNotificationController(
            AttemptAccessGate attemptAccessGate,
            StudentNotificationQuery notificationQuery) {
        this.attemptAccessGate = Objects.requireNonNull(attemptAccessGate);
        this.notificationQuery = Objects.requireNonNull(notificationQuery);
    }

    @Operation(operationId = "listMyNotifications", summary = "Danh sách thông báo của học viên")
    @GetMapping
    public PageResponse<StudentNotificationView> list(
            @RequestParam(required = false, defaultValue = "0") Integer page,
            @RequestParam(required = false, defaultValue = "20") Integer size,
            @RequestParam(name = "supports", required = false) List<String> supports) {
        UUID userId = attemptAccessGate.requireLearner();
        int requestedPage = page == null ? 0 : page;
        int requestedSize = size == null ? StudentNotificationQuery.DEFAULT_PAGE_SIZE : size;
        Page<NotificationView> result = notificationQuery.list(
                userId, requestedPage, requestedSize, supportsAnnouncement(supports));
        return PageResponse.from(result, MeNotificationController::toView);
    }

    @Operation(operationId = "getMyNotification", summary = "Chi tiết một thông báo của học viên")
    @ApiResponse(responseCode = "200", description = "Thông tin thông báo")
    @ApiResponse(
            responseCode = "404",
            description = "Không tìm thấy thông báo thuộc học viên",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @GetMapping("/{id}")
    public StudentNotificationView get(@PathVariable UUID id) {
        UUID userId = attemptAccessGate.requireLearner();
        return toView(notificationQuery.get(userId, id));
    }

    @Operation(operationId = "getMyUnreadNotificationCount", summary = "Số thông báo chưa đọc của học viên")
    @GetMapping("/unread-count")
    public UnreadNotificationCountResponse unreadCount(
            @RequestParam(name = "supports", required = false) List<String> supports) {
        UUID userId = attemptAccessGate.requireLearner();
        return new UnreadNotificationCountResponse(
                notificationQuery.unread(userId, supportsAnnouncement(supports)));
    }

    @Operation(operationId = "markMyNotificationRead", summary = "Đánh dấu một thông báo là đã đọc")
    @ApiResponse(responseCode = "204", description = "Đã đánh dấu đã đọc")
    @ApiResponse(
            responseCode = "404",
            description = "Không tìm thấy thông báo thuộc học viên",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PostMapping("/{id}/read")
    public void markRead(@PathVariable UUID id) {
        UUID userId = attemptAccessGate.requireLearner();
        notificationQuery.markRead(userId, id);
    }

    @Operation(operationId = "markAllMyNotificationsRead", summary = "Đánh dấu tất cả thông báo là đã đọc")
    @ApiResponse(
            responseCode = "204",
            description = "Đã đánh dấu tất cả đã đọc",
            headers = @Header(
                    name = PrincipalTag.HEADER_NAME,
                    description = "Định danh mờ của tài khoản hiện hành",
                    schema = @Schema(implementation = String.class)))
    @ApiResponse(
            responseCode = "409",
            description = "Chủ tài khoản dự kiến không khớp với phiên hiện tại",
            headers = @Header(
                    name = PrincipalTag.HEADER_NAME,
                    description = "Định danh mờ của tài khoản hiện hành",
                    schema = @Schema(implementation = String.class)),
            content = @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = ApiError.class)))
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PostMapping("/read-all")
    public void markAllRead(
            @RequestParam(name = "supports", required = false) List<String> supports,
            @RequestParam(name = "expectedPrincipal", required = false) String expectedPrincipal) {
        UUID userId = attemptAccessGate.requireLearner();
        Set<StudentNotificationWriter.Kind> supportedKinds = supportsAnnouncement(supports)
                ? Set.of(StudentNotificationWriter.Kind.ANNOUNCEMENT)
                : Set.of();
        ReadAllResult result = notificationQuery.readAll(userId, supportedKinds, Optional.ofNullable(expectedPrincipal));
        switch (result) {
            case ReadAllResult.Ok ignored -> {}
            case ReadAllResult.Mismatch ignored -> throw new ConflictException("PRINCIPAL_MISMATCH");
        }
    }

    private static boolean supportsAnnouncement(List<String> supports) {
        return supports != null && supports.contains(SUPPORT_ANNOUNCEMENT);
    }

    private static StudentNotificationView toView(NotificationView view) {
        return switch (view) {
            case NotificationView.SystemNotification s -> new SystemNotificationView(
                    s.id(),
                    s.kind().name(),
                    s.attemptId(),
                    s.payload(),
                    s.createdAt(),
                    s.readAt());
            case NotificationView.AnnouncementNotification a -> new AnnouncementNotificationView(
                    a.id(),
                    a.kind().name(),
                    a.title(),
                    a.body(),
                    a.link() == null
                            ? null
                            : new AnnouncementNotificationView.NotificationLinkView(
                                    a.link().type(), a.link().code()),
                    a.createdAt(),
                    a.readAt());
        };
    }
}
