package vn.unicom.thi360.ai.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.unicom.thi360.ai.application.AiConfigService;
import vn.unicom.thi360.ai.application.ConnectionProbeService;
import vn.unicom.thi360.ai.application.ModelListingService;
import vn.unicom.thi360.ai.application.UsageQueryService;
import vn.unicom.thi360.ai.domain.ConnectionInput;
import vn.unicom.thi360.ai.domain.ConnectionRole;
import vn.unicom.thi360.ai.domain.ModelListing;
import vn.unicom.thi360.ai.domain.UsagePeriod;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.security.RequirePermission;

@Tag(name = "Admin AI Config", description = "Cấu hình AI, kiểm tra kết nối và thống kê token (chỉ platform admin)")
@RestController
@RequestMapping("/api/v1/admin/ai")
@RequirePermission(Permissions.AI_CONFIG_MANAGE)
public class AdminAiConfigController {

    private final AiConfigService aiConfigService;
    private final ModelListingService modelListingService;
    private final ConnectionProbeService connectionProbeService;
    private final UsageQueryService usageQueryService;

    public AdminAiConfigController(
            AiConfigService aiConfigService,
            ModelListingService modelListingService,
            ConnectionProbeService connectionProbeService,
            UsageQueryService usageQueryService) {
        this.aiConfigService = aiConfigService;
        this.modelListingService = modelListingService;
        this.connectionProbeService = connectionProbeService;
        this.usageQueryService = usageQueryService;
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
        ConnectionRole role = request == null ? ConnectionRole.MAIN : request.role();
        Map<ConnectionRole, ConnectionInput> inputs = toDomainInputs(request);
        ModelListing listing = modelListingService.listModels(role, inputs);
        return new AiModelsResponse(listing.models(), listing.fallback());
    }

    @PostMapping("/config/test")
    @Operation(summary = "Kiểm tra kết nối nhà cung cấp theo giá trị form")
    public AiConnectionTestResponse testConnection(@RequestBody(required = false) AiProbeRequest request) {
        ConnectionRole role = request == null ? ConnectionRole.MAIN : request.role();
        Map<ConnectionRole, ConnectionInput> inputs = toDomainInputs(request);
        ConnectionProbeService.ProbeResult result = connectionProbeService.probe(role, inputs);
        return new AiConnectionTestResponse(
                result.ok(),
                result.modelReturned(),
                result.latencyMs(),
                result.httpStatus(),
                result.providerCode(),
                result.message());
    }

    @GetMapping("/usage")
    @Operation(summary = "Thống kê số token và lời gọi model theo kỳ")
    public AiUsageResponse getUsage(@RequestParam(defaultValue = "TODAY") UsagePeriod period) {
        List<UsageRowResponse> rows = usageQueryService.query(period).stream()
                .map(row -> new UsageRowResponse(
                        row.usageFeature(),
                        row.model(),
                        row.calls(),
                        row.inputTokens(),
                        row.outputTokens(),
                        row.unknownTokenCalls(),
                        row.audioCalls(),
                        row.audioSeconds(),
                        row.audioUnreadableCalls()))
                .toList();
        return new AiUsageResponse(period, rows);
    }

    private static Map<ConnectionRole, ConnectionInput> toDomainInputs(AiProbeRequest request) {
        if (request == null || request.connections() == null || request.connections().isEmpty()) {
            return Map.of();
        }
        Map<ConnectionRole, ConnectionInput> map = new EnumMap<>(ConnectionRole.class);
        request.connections().forEach((role, dto) -> {
            if (role != null && dto != null) {
                map.put(role, dto.toDomain());
            }
        });
        return map;
    }
}
