package vn.unicom.thi360.attempt.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.Objects;
import java.util.UUID;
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
import vn.unicom.thi360.shared.api.ApiError;
import vn.unicom.thi360.shared.api.NotImplementedStubException;
import vn.unicom.thi360.shared.api.PageResponse;

@Tag(name = "My Notifications", description = "Thông báo trong ứng dụng cho học viên")
@RestController
@RequestMapping(value = "/api/v1/me/notifications", produces = MediaType.APPLICATION_JSON_VALUE)
public class MeNotificationController {

    private final AttemptAccessGate attemptAccessGate;

    public MeNotificationController(AttemptAccessGate attemptAccessGate) {
        this.attemptAccessGate = Objects.requireNonNull(attemptAccessGate);
    }

    @Operation(operationId = "listMyNotifications", summary = "Danh sách thông báo của học viên")
    @GetMapping
    public PageResponse<StudentNotificationView> list(
            @RequestParam(required = false, defaultValue = "0") Integer page,
            @RequestParam(required = false, defaultValue = "20") Integer size) {
        attemptAccessGate.requireLearner();
        throw new NotImplementedStubException();
    }

    @Operation(operationId = "getMyUnreadNotificationCount", summary = "Số thông báo chưa đọc của học viên")
    @GetMapping("/unread-count")
    public UnreadNotificationCountResponse unreadCount() {
        attemptAccessGate.requireLearner();
        throw new NotImplementedStubException();
    }

    @Operation(operationId = "markMyNotificationRead", summary = "Đánh dấu một thông báo là đã đọc")
    @ApiResponse(responseCode = "204", description = "Đã đánh dấu đã đọc")
    @ApiResponse(responseCode = "404", description = "Không tìm thấy thông báo thuộc học viên",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PostMapping("/{id}/read")
    public void markRead(@PathVariable UUID id) {
        attemptAccessGate.requireLearner();
        throw new NotImplementedStubException();
    }

    @Operation(operationId = "markAllMyNotificationsRead", summary = "Đánh dấu tất cả thông báo là đã đọc")
    @ApiResponse(responseCode = "204", description = "Đã đánh dấu tất cả đã đọc")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PostMapping("/read-all")
    public void markAllRead() {
        attemptAccessGate.requireLearner();
        throw new NotImplementedStubException();
    }
}
