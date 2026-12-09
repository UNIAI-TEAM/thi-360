package vn.unicom.thi360.ai.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.Objects;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.unicom.thi360.ai.application.support.AiOutputViewService;
import vn.unicom.thi360.shared.api.ApiError;

@Tag(name = "My AI Outputs", description = "Ghi nhận học viên đã mở nội dung bản AI đã công bố")
@RestController
@RequestMapping("/api/v1/me/ai-outputs")
public class AiOutputViewController {

    private final AiOutputViewService outputViewService;

    public AiOutputViewController(AiOutputViewService outputViewService) {
        this.outputViewService = Objects.requireNonNull(outputViewService);
    }

    @PostMapping("/{outputId}/view")
    @Operation(summary = "Ghi nhận thời điểm xem gần nhất của bản AI đã công bố")
    @ApiResponses({
        @ApiResponse(responseCode = "204", description = "Đã ghi nhận lượt xem"),
        @ApiResponse(
                responseCode = "401",
                description = "Chưa đăng nhập",
                content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class))),
        @ApiResponse(
                responseCode = "404",
                description = "Bản AI không tồn tại, chưa công bố hoặc không thuộc học viên",
                content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    })
    public ResponseEntity<Void> recordAiOutputView(@PathVariable UUID outputId) {
        outputViewService.recordView(outputId);
        return ResponseEntity.noContent().build();
    }
}
