package vn.unicom.thi360.commerce.bundle.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import vn.unicom.thi360.commerce.bundle.application.BundleCoverService;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.security.RequirePermission;

@Tag(name = "Bundles", description = "Quản trị bộ đề thi")
@RestController
@RequestMapping("/api/v1/admin/bundles/covers")
public class BundleCoverController {
    private final BundleCoverService covers;

    public BundleCoverController(BundleCoverService covers) {
        this.covers = covers;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @RequirePermission(Permissions.EXAM_MODIFY)
    @Operation(operationId = "uploadBundleCover",
            summary = "Tải ảnh bìa bộ đề (jpg, png, webp tĩnh; tối đa 20 MB, 50 triệu điểm ảnh)",
            description = "Chỉ tạo ảnh đã chuẩn hóa. POST hoặc PUT bộ đề với coverAssetId mới gắn ảnh vào bộ đề.")
    public BundleCoverResponse upload(
            @Parameter(description = "Tệp ảnh; loại nhận theo chữ ký byte, không theo đuôi", required = true)
            @RequestParam("file") MultipartFile file) {
        return covers.upload(file);
    }

    @GetMapping("/{assetId}")
    @RequirePermission(Permissions.EXAM_VIEW)
    @Operation(operationId = "getBundleCover", summary = "Xem ảnh bìa bộ đề bản nháp")
    @ApiResponse(responseCode = "200", description = "Image bytes",
            content = @Content(mediaType = "image/*", schema = @Schema(type = "string", format = "binary")))
    public ResponseEntity<byte[]> download(@PathVariable UUID assetId) {
        BundleCoverService.Cover cover = covers.requireOpen(assetId);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(cover.contentType()))
                .header("X-Content-Type-Options", "nosniff")
                .cacheControl(CacheControl.noStore())
                .body(cover.content());
    }
}
