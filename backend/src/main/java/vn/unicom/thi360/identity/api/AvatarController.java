package vn.unicom.thi360.identity.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import vn.unicom.thi360.identity.application.AvatarImageProcessor;
import vn.unicom.thi360.identity.application.AvatarRejectedException;
import vn.unicom.thi360.identity.application.AvatarRejectedException.Reason;
import vn.unicom.thi360.identity.application.AvatarService;
import vn.unicom.thi360.identity.application.ProfileService;
import vn.unicom.thi360.shared.api.ApiError;
import vn.unicom.thi360.shared.security.CurrentUserProvider;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Avatar", description = "Ảnh đại diện của tài khoản")
public class AvatarController {

    @Schema(name = "UpdateAvatarFocusRequest", description = "Yêu cầu cập nhật vị trí hiển thị ảnh đại diện")
    public record UpdateAvatarFocusRequest(
            @NotNull
            @Schema(description = "Mã ảnh đại diện hiện tại mà người dùng đang chỉnh",
                    requiredMode = Schema.RequiredMode.REQUIRED)
            UUID assetId,

            @NotNull
            @Schema(description = "Vị trí ngang (0–1)", minimum = "0", maximum = "1",
                    requiredMode = Schema.RequiredMode.REQUIRED)
            BigDecimal x,

            @NotNull
            @Schema(description = "Vị trí dọc (0–1)", minimum = "0", maximum = "1",
                    requiredMode = Schema.RequiredMode.REQUIRED)
            BigDecimal y) {
    }

    private final AvatarService avatarService;
    private final ProfileService profileService;
    private final CurrentUserProvider currentUserProvider;

    public AvatarController(
            AvatarService avatarService, ProfileService profileService, CurrentUserProvider currentUserProvider) {
        this.avatarService = avatarService;
        this.profileService = profileService;
        this.currentUserProvider = currentUserProvider;
    }

    @PutMapping(
            value = "/me/avatar",
            consumes = MediaType.MULTIPART_FORM_DATA_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(
            operationId = "replaceMyAvatar",
            summary = "Đặt ảnh đại diện (jpg, png, webp, ≤20 MB, ≤50 triệu điểm ảnh; lưu ảnh gốc và PNG 256px)")
    public ProfileResponse replace(@RequestParam(name = "file", required = false) MultipartFile file) {
        var currentUser = currentUserProvider.requireCurrentUser();
        if (file == null || file.isEmpty()) {
            throw new AvatarRejectedException(Reason.INVALID_IMAGE, "file part is missing or empty");
        }
        if (file.getSize() > AvatarImageProcessor.MAX_BYTES) {
            throw new AvatarRejectedException(Reason.TOO_LARGE, "file exceeds the avatar size limit");
        }
        try {
            avatarService.replace(currentUser, file.getBytes());
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
        return profileService.get(currentUser);
    }

    @PutMapping(
            value = "/me/avatar/focus",
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(
            operationId = "updateMyAvatarFocus",
            summary = "Cập nhật vị trí hiển thị ảnh đại diện từ ảnh gốc đã lưu")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "Đã cập nhật vị trí hiển thị"),
        @ApiResponse(
                responseCode = "400",
                description = "Thiếu trường bắt buộc hoặc định dạng JSON không hợp lệ",
                content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiError.class))),
        @ApiResponse(
                responseCode = "401",
                description = "Chưa đăng nhập",
                content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiError.class))),
        @ApiResponse(
                responseCode = "409",
                description = "Ảnh đại diện đã thay đổi (AVATAR_CHANGED) hoặc không có ảnh gốc (AVATAR_SOURCE_MISSING)",
                content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiError.class))),
        @ApiResponse(
                responseCode = "422",
                description = "Vị trí ngoài khoảng 0–1 (OUT_OF_RANGE)",
                content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiError.class)))
    })
    public ProfileResponse updateFocus(@Valid @RequestBody UpdateAvatarFocusRequest request) {
        var currentUser = currentUserProvider.requireCurrentUser();
        avatarService.updateFocus(currentUser, request.assetId(), request.x(), request.y());
        return profileService.get(currentUser);
    }

    @GetMapping(value = "/me/avatar/source/{sourceId}", produces = MediaType.IMAGE_PNG_VALUE)
    @Operation(
            operationId = "getMyAvatarSource",
            summary = "Đọc ảnh gốc ảnh đại diện hiện tại của chính tài khoản")
    @ApiResponses({
        @ApiResponse(
                responseCode = "200",
                content = @Content(mediaType = MediaType.IMAGE_PNG_VALUE, schema = @Schema(type = "string", format = "binary"))),
        @ApiResponse(
                responseCode = "401",
                description = "Chưa đăng nhập",
                content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiError.class))),
        @ApiResponse(
                responseCode = "404",
                description = "Không tìm thấy ảnh gốc hiện tại của tài khoản",
                content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiError.class)))
    })
    public ResponseEntity<byte[]> serveSource(@PathVariable("sourceId") UUID sourceId) {
        byte[] png = avatarService.readSource(currentUserProvider.requireCurrentUser(), sourceId);
        return ResponseEntity.ok()
                .contentType(MediaType.IMAGE_PNG)
                .cacheControl(CacheControl.noStore().cachePrivate())
                .header("X-Content-Type-Options", "nosniff")
                .body(png);
    }

    @DeleteMapping("/me/avatar")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(operationId = "removeMyAvatar", summary = "Xóa ảnh đại diện (không có ảnh thì không làm gì)")
    public void remove() {
        avatarService.remove(currentUserProvider.requireCurrentUser());
    }

    @GetMapping(value = "/avatars/{assetId}", produces = MediaType.IMAGE_PNG_VALUE)
    @Operation(operationId = "getAvatar", summary = "Phục vụ ảnh đại diện (PNG 256px) cho tài khoản đã đăng nhập")
    @ApiResponse(
            responseCode = "200",
            content = @Content(mediaType = MediaType.IMAGE_PNG_VALUE, schema = @Schema(type = "string", format = "binary")))
    public ResponseEntity<byte[]> serve(@PathVariable("assetId") UUID assetId) {
        byte[] png = avatarService.read(assetId);
        return ResponseEntity.ok()
                .contentType(MediaType.IMAGE_PNG)
                .cacheControl(CacheControl.maxAge(Duration.ofMinutes(5)).cachePrivate())
                .header("X-Content-Type-Options", "nosniff")
                .body(png);
    }
}
