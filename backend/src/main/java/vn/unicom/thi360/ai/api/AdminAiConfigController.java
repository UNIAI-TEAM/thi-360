package vn.unicom.thi360.ai.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.unicom.thi360.ai.application.AiConfigService;
import vn.unicom.thi360.ai.domain.UsagePeriod;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.security.RequirePermission;

@Tag(name = "Admin AI Config", description = "Cấu hình AI, kiểm tra kết nối và thống kê token (chỉ platform admin)")
@RestController
@RequestMapping("/api/v1/admin/ai")
@RequirePermission(Permissions.AI_CONFIG_MANAGE)
public class AdminAiConfigController {

    private final AiConfigService aiConfigService;

    public AdminAiConfigController(AiConfigService aiConfigService) {
        this.aiConfigService = aiConfigService;
    }

    @GetMapping("/config")
    @Operation(summary = "Đọc cấu hình AI hiện tại")
    public AiConfigResponse getConfig() {
        return AiConfigResponse.from(aiConfigService.getConfig());
    }

    @PutMapping("/config")
    @Operation(summary = "Cập nhật cấu hình AI")
    public AiConfigResponse updateConfig(@Valid @RequestBody UpdateAiConfigRequest request) {
        return AiConfigResponse.from(aiConfigService.updateConfig(request.toCommand()));
    }

    @PostMapping("/config/models")
    @Operation(summary = "Tải danh sách model từ nhà cung cấp theo giá trị form")
    public AiModelsResponse listModels(@RequestBody(required = false) AiProbeRequest request) {
        return new AiModelsResponse(List.of(), false);
    }

    @PostMapping("/config/test")
    @Operation(summary = "Kiểm tra kết nối nhà cung cấp theo giá trị form")
    public AiConnectionTestResponse testConnection(@RequestBody(required = false) AiProbeRequest request) {
        return new AiConnectionTestResponse(false, null, 0L, null, null, null);
    }

    @GetMapping("/usage")
    @Operation(summary = "Thống kê số token và lời gọi model theo kỳ")
    public AiUsageResponse getUsage(@RequestParam(defaultValue = "TODAY") UsagePeriod period) {
        return new AiUsageResponse(period, List.of());
    }
}
