package vn.unicom.thi360.shared.appversion;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.unicom.thi360.shared.api.ApiError;

@RestController
@RequestMapping(value = "/api/v1/public/app-versions", produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "App Version", description = "Chính sách phiên bản ứng dụng di động")
public class AppVersionController {

    private final AppVersionProperties properties;

    public AppVersionController(AppVersionProperties properties) {
        this.properties = properties;
    }

    @GetMapping("/{platform}")
    @Operation(
            operationId = "getAppVersionPolicy",
            summary = "Lấy chính sách phiên bản tối thiểu và khuyên dùng cho một nền tảng (công khai)",
            description = "Công khai, có giới hạn tần suất theo IP. Trả hai giá trị null khi chưa cấu hình.",
            responses = {
                @ApiResponse(
                        responseCode = "200",
                        description = "OK",
                        content = @Content(
                                mediaType = MediaType.APPLICATION_JSON_VALUE,
                                schema = @Schema(implementation = AppVersionPolicy.class))),
                @ApiResponse(
                        responseCode = "400",
                        description = "Nền tảng không hợp lệ",
                        content = @Content(
                                mediaType = MediaType.APPLICATION_JSON_VALUE,
                                schema = @Schema(implementation = ApiError.class))),
                @ApiResponse(
                        responseCode = "429",
                        description = "Vượt giới hạn tần suất theo IP",
                        content = @Content(
                                mediaType = MediaType.APPLICATION_JSON_VALUE,
                                schema = @Schema(implementation = ApiError.class)))
            })
    public ResponseEntity<AppVersionPolicy> getAppVersionPolicy(
            @Parameter(description = "Nền tảng ứng dụng (ANDROID hoặc IOS)")
            @PathVariable AppPlatform platform) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(properties.policyFor(platform));
    }
}
