package vn.unicom.thi360.identity.push.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import vn.unicom.thi360.identity.push.application.PushDeviceService;
import vn.unicom.thi360.identity.spi.Delivery;
import vn.unicom.thi360.shared.api.ApiError;
import vn.unicom.thi360.shared.api.FieldError;
import vn.unicom.thi360.shared.api.ForbiddenException;
import vn.unicom.thi360.shared.api.UnauthenticatedException;
import vn.unicom.thi360.shared.api.ValidationException;
import vn.unicom.thi360.shared.security.Access;
import vn.unicom.thi360.shared.security.CurrentUser;
import vn.unicom.thi360.shared.security.CurrentUserProvider;
import vn.unicom.thi360.shared.security.LoginChannel;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.shared.web.AppMessages;

@Tag(name = "My Push Devices", description = "Đăng ký và hủy thiết bị nhận thông báo đẩy của học viên trên ứng dụng di động")
@RestController
@RequestMapping(value = "/api/v1/me/push-devices", produces = MediaType.APPLICATION_JSON_VALUE)
public class MePushDeviceController {

    private static final int MAX_TOKEN_CODE_POINTS = 4096;
    private static final int MAX_APP_VERSION_CODE_POINTS = 32;
    private static final Set<String> ALLOWED_APNS_ENVIRONMENTS = Set.of("development", "production");
    private static final Set<String> ALLOWED_LOCALES = Set.of("vi", "en");

    private final CurrentUserProvider currentUserProvider;
    private final PushDeviceService pushDeviceService;
    private final Clock clock;
    private final AppMessages messages;

    public MePushDeviceController(
            CurrentUserProvider currentUserProvider,
            PushDeviceService pushDeviceService,
            Clock clock,
            AppMessages messages) {
        this.currentUserProvider = Objects.requireNonNull(currentUserProvider);
        this.pushDeviceService = Objects.requireNonNull(pushDeviceService);
        this.clock = Objects.requireNonNull(clock);
        this.messages = Objects.requireNonNull(messages);
    }

    @Operation(operationId = "registerMyPushDevice", summary = "Đăng ký hoặc cập nhật thiết bị nhận thông báo đẩy")
    @ApiResponse(responseCode = "200", description = "Đăng ký thành công")
    @ApiResponse(responseCode = "400", description = "Dữ liệu không hợp lệ",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "401", description = "Chưa đăng nhập hoặc phiên đã hết hiệu lực",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "403", description = "Không phải học viên hoặc không phải phiên ứng dụng di động",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "409", description = "Yêu cầu cũ, trùng số thứ tự khác nội dung, token đã chuyển bản cài khác hoặc quá hạn xử lý",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @PutMapping(value = "/{installationId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public RegisterPushDeviceResponse register(
            @PathVariable("installationId")
            @Parameter(schema = @Schema(type = "string", format = "uuid"))
            String installationIdRaw,
            @RequestBody RegisterPushDeviceRequest request,
            HttpServletRequest httpRequest) {
        MobileStudentCaller caller = requireMobileStudent(currentUserProvider, messages);
        ValidatedRegisterInput input = validateRegister(installationIdRaw, request);
        Instant receivedAt = resolveReceivedAt(httpRequest);
        int version = pushDeviceService.register(new PushDeviceService.RegisterCommand(
                caller.userId(),
                caller.sessionId(),
                input.installationId(),
                input.sequence(),
                input.platform(),
                input.token(),
                input.apnsEnvironment(),
                input.appVersion(),
                input.appLocale(),
                receivedAt));
        return new RegisterPushDeviceResponse(version);
    }

    @Operation(operationId = "unregisterMyPushDevice", summary = "Hủy đăng ký thiết bị nhận thông báo đẩy")
    @ApiResponse(responseCode = "204", description = "Đã xử lý yêu cầu hủy đăng ký")
    @ApiResponse(responseCode = "400", description = "Tham số không hợp lệ",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "401", description = "Chưa đăng nhập",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "403", description = "Không phải học viên hoặc không phải phiên ứng dụng di động",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @DeleteMapping("/{installationId}")
    public void unregister(
            @PathVariable("installationId")
            @Parameter(schema = @Schema(type = "string", format = "uuid"))
            String installationIdRaw,
            @RequestParam(value = "registrationVersion", required = false)
            @Parameter(required = true, schema = @Schema(type = "integer", format = "int32", minimum = "1"))
            String registrationVersionRaw,
            @RequestParam(value = "sequence", required = false)
            @Parameter(required = true, schema = @Schema(type = "integer", format = "int64", minimum = "1"))
            String sequenceRaw) {
        MobileStudentCaller caller = requireMobileStudent(currentUserProvider, messages);
        ValidatedUnregisterInput input = validateUnregister(installationIdRaw, registrationVersionRaw, sequenceRaw);
        pushDeviceService.unregister(
                caller.userId(),
                input.installationId(),
                input.registrationVersion(),
                input.sequence());
    }

    static MobileStudentCaller requireMobileStudent(CurrentUserProvider currentUserProvider, AppMessages messages) {
        CurrentUser user = currentUserProvider.requireCurrentUser();
        if (user.realm() != Realm.APP || user.access() != Access.EXAM) {
            throw new ForbiddenException("APP_STUDENT_ONLY", null);
        }
        LoginChannel channel = currentUserProvider.requireLoginChannel();
        if (channel != LoginChannel.MOBILE) {
            throw new ForbiddenException("PUSH_MOBILE_ONLY", messages.get("push.device.mobileOnly"));
        }
        String sid = currentUserProvider.getCurrentSessionId()
                .filter(s -> !s.isBlank())
                .orElseThrow(() -> new UnauthenticatedException("SESSION_REVOKED", null));
        return new MobileStudentCaller(user.id(), sid);
    }

    private ValidatedRegisterInput validateRegister(String installationIdRaw, RegisterPushDeviceRequest request) {
        List<FieldError> errors = new ArrayList<>();
        UUID installationId = parseUuid(installationIdRaw);
        if (installationId == null) {
            errors.add(new FieldError(
                    "installationId",
                    "INVALID",
                    messages.get("push.device.installationId.invalid")));
        }

        Long sequence = request == null ? null : request.sequence();
        if (sequence == null || sequence < 1L) {
            errors.add(new FieldError(
                    "sequence",
                    "INVALID",
                    messages.get("push.device.sequence.invalid")));
        }

        Delivery.Platform platform = parsePlatform(request == null ? null : request.platform());
        if (platform == null) {
            errors.add(new FieldError(
                    "platform",
                    "INVALID",
                    messages.get("push.device.platform.invalid")));
        }

        String token = request == null ? null : request.token();
        if (token == null || token.isBlank()) {
            errors.add(new FieldError(
                    "token",
                    "REQUIRED",
                    messages.get("push.device.token.required")));
        } else if (token.codePointCount(0, token.length()) > MAX_TOKEN_CODE_POINTS) {
            errors.add(new FieldError(
                    "token",
                    "SIZE",
                    messages.get("push.device.token.size")));
        }

        String apnsEnvironment = request == null ? null : request.apnsEnvironment();
        if (platform == Delivery.Platform.IOS) {
            if (apnsEnvironment == null || apnsEnvironment.isBlank()) {
                errors.add(new FieldError(
                        "apnsEnvironment",
                        "REQUIRED",
                        messages.get("push.device.apnsEnvironment.required")));
            } else if (!ALLOWED_APNS_ENVIRONMENTS.contains(apnsEnvironment)) {
                errors.add(new FieldError(
                        "apnsEnvironment",
                        "INVALID",
                        messages.get("push.device.apnsEnvironment.invalid")));
            }
        } else if (platform == Delivery.Platform.ANDROID) {
            if (apnsEnvironment != null) {
                errors.add(new FieldError(
                        "apnsEnvironment",
                        "FORBIDDEN",
                        messages.get("push.device.apnsEnvironment.forbidden")));
            }
        } else if (apnsEnvironment != null && !ALLOWED_APNS_ENVIRONMENTS.contains(apnsEnvironment)) {
            errors.add(new FieldError(
                    "apnsEnvironment",
                    "INVALID",
                    messages.get("push.device.apnsEnvironment.invalid")));
        }

        String appVersion = request == null ? null : request.appVersion();
        if (appVersion != null) {
            if (appVersion.codePointCount(0, appVersion.length()) > MAX_APP_VERSION_CODE_POINTS) {
                errors.add(new FieldError(
                        "appVersion",
                        "SIZE",
                        messages.get("push.device.appVersion.size")));
            } else if (appVersion.isBlank()) {
                appVersion = null;
            }
        }

        String appLocale = request == null ? null : request.appLocale();
        if (appLocale != null && !ALLOWED_LOCALES.contains(appLocale)) {
            errors.add(new FieldError(
                    "appLocale",
                    "INVALID",
                    messages.get("push.device.appLocale.invalid")));
        }

        if (!errors.isEmpty()) {
            throw new ValidationException(errors);
        }
        return new ValidatedRegisterInput(
                installationId,
                sequence,
                platform,
                token,
                apnsEnvironment,
                appVersion,
                appLocale);
    }

    private ValidatedUnregisterInput validateUnregister(
            String installationIdRaw, String registrationVersionRaw, String sequenceRaw) {
        List<FieldError> errors = new ArrayList<>();
        UUID installationId = parseUuid(installationIdRaw);
        if (installationId == null) {
            errors.add(new FieldError(
                    "installationId",
                    "INVALID",
                    messages.get("push.device.installationId.invalid")));
        }

        Integer registrationVersion = parsePositiveInt(registrationVersionRaw);
        if (registrationVersion == null) {
            errors.add(new FieldError(
                    "registrationVersion",
                    "INVALID",
                    messages.get("push.device.registrationVersion.invalid")));
        }

        Long sequence = parsePositiveLong(sequenceRaw);
        if (sequence == null) {
            errors.add(new FieldError(
                    "sequence",
                    "INVALID",
                    messages.get("push.device.sequence.invalid")));
        }

        if (!errors.isEmpty()) {
            throw new ValidationException(errors);
        }
        return new ValidatedUnregisterInput(installationId, registrationVersion, sequence);
    }

    private Instant resolveReceivedAt(HttpServletRequest httpRequest) {
        if (httpRequest != null
                && httpRequest.getAttribute(PushRequestReceivedFilter.RECEIVED_AT_ATTRIBUTE) instanceof Instant instant) {
            return instant;
        }
        return Instant.now(clock);
    }

    private static UUID parseUuid(String value) {
        if (value == null || value.length() != 36) {
            return null;
        }
        try {
            UUID parsed = UUID.fromString(value);
            return parsed.toString().equalsIgnoreCase(value) ? parsed : null;
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private static Delivery.Platform parsePlatform(String value) {
        if (value == null) {
            return null;
        }
        return switch (value) {
            case "IOS" -> Delivery.Platform.IOS;
            case "ANDROID" -> Delivery.Platform.ANDROID;
            default -> null;
        };
    }

    private static Integer parsePositiveInt(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            int parsed = Integer.parseInt(raw.trim());
            return parsed >= 1 ? parsed : null;
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static Long parsePositiveLong(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            long parsed = Long.parseLong(raw.trim());
            return parsed >= 1L ? parsed : null;
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    record MobileStudentCaller(UUID userId, String sessionId) {}

    private record ValidatedRegisterInput(
            UUID installationId,
            long sequence,
            Delivery.Platform platform,
            String token,
            String apnsEnvironment,
            String appVersion,
            String appLocale) {}

    private record ValidatedUnregisterInput(
            UUID installationId,
            int registrationVersion,
            long sequence) {}
}
