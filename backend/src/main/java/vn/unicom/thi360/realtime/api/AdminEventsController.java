package vn.unicom.thi360.realtime.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import vn.unicom.thi360.realtime.channel.ChannelKind;
import vn.unicom.thi360.realtime.channel.ChannelRegistry;
import vn.unicom.thi360.realtime.spi.RecipientAccess;
import vn.unicom.thi360.realtime.spi.StaffPermissionCodes;
import vn.unicom.thi360.shared.api.ApiError;
import vn.unicom.thi360.shared.api.ForbiddenException;
import vn.unicom.thi360.shared.api.UnauthenticatedException;
import vn.unicom.thi360.shared.security.CurrentUser;
import vn.unicom.thi360.shared.security.CurrentUserProvider;
import vn.unicom.thi360.shared.security.PrincipalTag;
import vn.unicom.thi360.shared.security.RequirePermission;
import vn.unicom.thi360.shared.security.SessionFilter;

@Tag(name = "Realtime Events", description = "Luồng sự kiện thời gian thực (SSE)")
@RestController
public class AdminEventsController {

    private final CurrentUserProvider currentUserProvider;
    private final RecipientAccess recipientAccess;
    private final ChannelRegistry channelRegistry;
    private final Clock clock;

    public AdminEventsController(
            CurrentUserProvider currentUserProvider,
            RecipientAccess recipientAccess,
            ChannelRegistry channelRegistry,
            Clock clock) {
        this.currentUserProvider = Objects.requireNonNull(currentUserProvider, "currentUserProvider must not be null");
        this.recipientAccess = Objects.requireNonNull(recipientAccess, "recipientAccess must not be null");
        this.channelRegistry = Objects.requireNonNull(channelRegistry, "channelRegistry must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Operation(
            operationId = "streamAdminEvents",
            summary = "Mở luồng sự kiện thời gian thực (SSE) cho quản trị viên")
    @ApiResponses({
        @ApiResponse(
                responseCode = "200",
                description = "Luồng sự kiện SSE đã mở (event: ready|ping|evicted|resync|<chủ đề>, data: {\"key\":\"...\"} hoặc {})",
                headers = {
                    @Header(
                            name = HttpHeaders.CACHE_CONTROL,
                            description = "private, no-store",
                            schema = @Schema(implementation = String.class)),
                    @Header(
                            name = "X-Accel-Buffering",
                            description = "no",
                            schema = @Schema(implementation = String.class)),
                    @Header(
                            name = PrincipalTag.HEADER_NAME,
                            description = "Định danh mờ của tài khoản hiện hành",
                            schema = @Schema(implementation = String.class))
                },
                content =
                        @Content(
                                mediaType = MediaType.TEXT_EVENT_STREAM_VALUE,
                                schema = @Schema(type = "string"))),
        @ApiResponse(
                responseCode = "401",
                description = "Chưa xác thực hoặc access token đã hết hạn (UNAUTHENTICATED, ACCESS_EXPIRED)",
                content =
                        @Content(
                                mediaType = MediaType.APPLICATION_JSON_VALUE,
                                schema = @Schema(implementation = ApiError.class))),
        @ApiResponse(
                responseCode = "403",
                description = "Không phải phiên quản trị hoặc thiếu quyền đọc sự kiện (FORBIDDEN)",
                content =
                        @Content(
                                mediaType = MediaType.APPLICATION_JSON_VALUE,
                                schema = @Schema(implementation = ApiError.class)))
    })
    @GetMapping("/api/v1/admin/events")
    @RequirePermission(
            anyOf = {
                StaffPermissionCodes.SUPPORT_VIEW,
                StaffPermissionCodes.ORDER_VIEW,
                StaffPermissionCodes.GRADING_VIEW,
                StaffPermissionCodes.GRADING_MODIFY,
                StaffPermissionCodes.GRADING_MANAGE,
                StaffPermissionCodes.USER_MODIFY,
                StaffPermissionCodes.EXAM_VIEW,
                StaffPermissionCodes.AUDIT_VIEW
            })
    public ResponseEntity<SseEmitter> streamAdminEvents(HttpServletRequest request, HttpServletResponse response)
            throws IOException {
        CurrentUser user = currentUserProvider.requireCurrentUser();
        String sid = currentUserProvider.getCurrentSessionId().orElseThrow(UnauthenticatedException::new);

        if (!recipientAccess.staffChannelEligible(user.id())) {
            throw new ForbiddenException("FORBIDDEN", null);
        }

        Instant accessExpiresAt = extractAccessExpiresAt(request);
        if (accessExpiresAt == null || !accessExpiresAt.isAfter(clock.instant())) {
            throw new UnauthenticatedException("ACCESS_EXPIRED", null);
        }

        // Acquire slot before committing HTTP 200; flush headers immediately after so Cache-Control
        // is preserved and clients receive 200 without waiting on bus resubscription.
        SseEmitter emitter = channelRegistry.open(
                ChannelKind.STAFF,
                user.realm(),
                user.id(),
                sid,
                accessExpiresAt,
                () -> {
                    response.setStatus(HttpServletResponse.SC_OK);
                    response.setContentType(MediaType.TEXT_EVENT_STREAM_VALUE);
                    response.setCharacterEncoding("UTF-8");
                    response.setHeader(HttpHeaders.CACHE_CONTROL, "private, no-store");
                    response.setHeader("X-Accel-Buffering", "no");
                    response.flushBuffer();
                });
        return ResponseEntity.ok()
                .contentType(MediaType.TEXT_EVENT_STREAM)
                .header(HttpHeaders.CACHE_CONTROL, "private, no-store")
                .header("X-Accel-Buffering", "no")
                .body(emitter);
    }

    private static Instant extractAccessExpiresAt(HttpServletRequest request) {
        Object attr = request.getAttribute(SessionFilter.ACCESS_EXPIRES_AT_ATTRIBUTE);
        return attr instanceof Instant instant ? instant : null;
    }
}
