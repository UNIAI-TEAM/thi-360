package vn.unicom.thi360.attempt.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.Objects;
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
import vn.unicom.thi360.shared.api.ApiError;
import vn.unicom.thi360.shared.api.PageResponse;

@Tag(name = "My Notifications", description = "Thông báo trong ứng dụng cho học viên")
@RestController
@RequestMapping(value = "/api/v1/me/notifications", produces = MediaType.APPLICATION_JSON_VALUE)
public class MeNotificationController {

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
            @RequestParam(required = false, defaultValue = "20") Integer size) {
        UUID userId = attemptAccessGate.requireLearner();
        int requestedPage = page == null ? 0 : page;
        int requestedSize = size == null ? StudentNotificationQuery.DEFAULT_PAGE_SIZE : size;
        Page<NotificationView> result = notificationQuery.list(userId, requestedPage, requestedSize);
        return PageResponse.from(result, MeNotificationController::toView);
    }

    @Operation(operationId = "getMyUnreadNotificationCount", summary = "Số thông báo chưa đọc của học viên")
    @GetMapping("/unread-count")
    public UnreadNotificationCountResponse unreadCount() {
        UUID userId = attemptAccessGate.requireLearner();
        return new UnreadNotificationCountResponse(notificationQuery.unread(userId));
    }

    @Operation(operationId = "markMyNotificationRead", summary = "Đánh dấu một thông báo là đã đọc")
    @ApiResponse(responseCode = "204", description = "Đã đánh dấu đã đọc")
    @ApiResponse(responseCode = "404", description = "Không tìm thấy thông báo thuộc học viên",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PostMapping("/{id}/read")
    public void markRead(@PathVariable UUID id) {
        UUID userId = attemptAccessGate.requireLearner();
        notificationQuery.markRead(userId, id);
    }

    @Operation(operationId = "markAllMyNotificationsRead", summary = "Đánh dấu tất cả thông báo là đã đọc")
    @ApiResponse(responseCode = "204", description = "Đã đánh dấu tất cả đã đọc")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PostMapping("/read-all")
    public void markAllRead() {
        UUID userId = attemptAccessGate.requireLearner();
        notificationQuery.markAllRead(userId);
    }

    private static StudentNotificationView toView(NotificationView view) {
        return new StudentNotificationView(
                view.id(),
                view.kind().name(),
                view.attemptId(),
                view.payload(),
                view.createdAt(),
                view.readAt());
    }
}
