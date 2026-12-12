package vn.unicom.thi360.attempt.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.Objects;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.unicom.thi360.attempt.application.grading.GradingSettingsService;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.api.ApiError;
import vn.unicom.thi360.shared.security.RequirePermission;

@Tag(name = "Admin Grading", description = "Cài đặt vận hành chấm tự luận")
@RestController
@RequestMapping(value = "/api/v1/admin/grading/settings", produces = MediaType.APPLICATION_JSON_VALUE)
public class AdminGradingSettingsController {

    private final GradingSettingsService settingsService;

    public AdminGradingSettingsController(GradingSettingsService settingsService) {
        this.settingsService = Objects.requireNonNull(settingsService);
    }

    @Operation(operationId = "getGradingSettings", summary = "Đọc cài đặt hạn chấm tự luận mặc định")
    @RequirePermission(Permissions.GRADING_MANAGE)
    @GetMapping
    public GradingSettingsResponse getSettings() {
        return settingsService.getSettings();
    }

    @Operation(operationId = "updateGradingSettings", summary = "Cập nhật số ngày làm việc mặc định cho hạn chấm")
    @ApiResponse(responseCode = "200", description = "Đã cập nhật cài đặt chấm",
            content = @Content(schema = @Schema(implementation = GradingSettingsResponse.class)))
    @ApiResponse(responseCode = "422", description = "Giá trị ngoài khoảng 1..30",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @RequirePermission(Permissions.GRADING_MANAGE)
    @PutMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public GradingSettingsResponse updateSettings(@RequestBody UpdateGradingSettingsRequest request) {
        return settingsService.updateSettings(request);
    }
}
