package vn.unicom.thi360.attempt.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Objects;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.unicom.thi360.attempt.application.AttemptSolutionAssetService;
import vn.unicom.thi360.questionbank.spi.QuestionAssetContentPort;
import vn.unicom.thi360.questionbank.spi.QuestionAssetContentPort.AssetKind;
import vn.unicom.thi360.questionbank.spi.QuestionAssetContentPort.AssetMeta;

@RestController
@RequestMapping("/api/v1/me/attempts")
@Tag(name = "My Attempts Solution Assets", description = "Tải ảnh/tệp trong lời giải câu hỏi khi xem lại FULL_SOLUTION (BS §15)")
public class AttemptSolutionAssetController {

    private final AttemptSolutionAssetService attemptSolutionAssetService;
    private final QuestionAssetContentPort questionAssetContentPort;

    public AttemptSolutionAssetController(
            AttemptSolutionAssetService attemptSolutionAssetService,
            QuestionAssetContentPort questionAssetContentPort) {
        this.attemptSolutionAssetService = Objects.requireNonNull(attemptSolutionAssetService);
        this.questionAssetContentPort = Objects.requireNonNull(questionAssetContentPort);
    }

    @GetMapping("/{attemptId}/solution-assets/{assetId}")
    @Operation(summary = "Tải ảnh hoặc tệp thuộc lời giải câu hỏi trong lượt đã chấm (FULL_SOLUTION)")
    @ApiResponse(
            responseCode = "200",
            description = "Nội dung tệp lời giải",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_OCTET_STREAM_VALUE,
                            schema = @Schema(type = "string", format = "binary")))
    public void downloadSolutionAsset(
            @PathVariable UUID attemptId,
            @PathVariable UUID assetId,
            HttpServletRequest request,
            HttpServletResponse response)
            throws IOException {
        AssetMeta asset = attemptSolutionAssetService.authorizeSolutionAsset(attemptId, assetId);
        AttemptAssetController.streamAsset(
                questionAssetContentPort,
                asset,
                asset.kind() == AssetKind.IMAGE ? "inline" : "attachment",
                request,
                response);
    }
}
