package vn.unicom.thi360.ai.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.unicom.thi360.ai.application.commentary.CommentaryOutput;
import vn.unicom.thi360.ai.application.commentary.CommentaryService;
import vn.unicom.thi360.ai.application.commentary.CommentaryService.CommentaryView;
import vn.unicom.thi360.ai.domain.AiBlockState;
import vn.unicom.thi360.shared.api.ApiError;

@Tag(name = "Practice Analysis Commentary", description = "Nhận xét AI cho phân tích luyện thi của học viên (R-10)")
@RestController
@RequestMapping("/api/v1/me/practice-analysis/commentary")
public class CommentaryController {

    private final CommentaryService commentaryService;
    private final ObjectMapper objectMapper;

    public CommentaryController(CommentaryService commentaryService, ObjectMapper objectMapper) {
        this.commentaryService = Objects.requireNonNull(commentaryService);
        this.objectMapper = Objects.requireNonNull(objectMapper);
    }

    @GetMapping
    @Operation(summary = "Đọc trạng thái và bản nhận xét AI hiện tại cho phạm vi phân tích (không tạo tác vụ)")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "Trạng thái khối nhận xét AI và dấu vân dữ liệu hiện tại"),
        @ApiResponse(
                responseCode = "400",
                description = "Tham số phạm vi không hợp lệ",
                content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class))),
        @ApiResponse(
                responseCode = "401",
                description = "Chưa đăng nhập",
                content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    })
    public CommentaryResponse getCommentary(
            @RequestParam String kind,
            @RequestParam(required = false) UUID subjectItemId,
            @RequestParam(required = false) String range) {
        return toResponse(commentaryService.readForCurrentLearner(kind, subjectItemId, range));
    }

    @PostMapping
    @Operation(summary = "Yêu cầu tạo hoặc cập nhật nhận xét AI cho phạm vi phân tích")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "Trạng thái khối nhận xét AI sau khi yêu cầu"),
        @ApiResponse(
                responseCode = "400",
                description = "Tham số phạm vi không hợp lệ",
                content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class))),
        @ApiResponse(
                responseCode = "401",
                description = "Chưa đăng nhập",
                content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class))),
        @ApiResponse(
                responseCode = "403",
                description = "Không có quyền lợi đánh giá điểm mạnh, điểm yếu trong phạm vi",
                content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    })
    public CommentaryResponse requestCommentary(
            @RequestParam String kind,
            @RequestParam(required = false) UUID subjectItemId,
            @RequestParam(required = false) String range) {
        return toResponse(commentaryService.requestForCurrentLearner(kind, subjectItemId, range));
    }

    private CommentaryResponse toResponse(CommentaryView view) {
        return new CommentaryResponse(view.fingerprint(), view.locale(), toBlockState(view.state()));
    }

    private CommentaryBlockState toBlockState(AiBlockState state) {
        return switch (state) {
            case AiBlockState.Hidden ignored ->
                    new CommentaryBlockState("Hidden", null, null, null, null, null);
            case AiBlockState.Creatable ignored ->
                    new CommentaryBlockState("Creatable", null, null, null, null, null);
            case AiBlockState.Generating g ->
                    new CommentaryBlockState("Generating", null, toOutput(g.previous()), null, null, null);
            case AiBlockState.Failed f ->
                    new CommentaryBlockState("Failed", null, toOutput(f.previous()), f.failure().name(), null, null);
            case AiBlockState.Ready r ->
                    new CommentaryBlockState("Ready", toOutput(r.output()), null, null, null, null);
            case AiBlockState.Outdated o ->
                    new CommentaryBlockState("Outdated", null, toOutput(o.previous()), null, o.refresh().name(), null);
            case AiBlockState.Paused ignored ->
                    new CommentaryBlockState("Paused", null, null, null, null, null);
            case AiBlockState.NoBenefit ignored ->
                    new CommentaryBlockState("NoBenefit", null, null, null, null, null);
            case AiBlockState.MediaUnsupported ignored ->
                    new CommentaryBlockState("MediaUnsupported", null, null, null, null, null);
            case AiBlockState.NotEnoughData ned ->
                    new CommentaryBlockState("NotEnoughData", null, null, null, null, ned.reasons());
        };
    }

    private CommentaryOutputDto toOutput(AiBlockState.Output output) {
        if (output == null) {
            return null;
        }
        CommentaryOutput content = objectMapper.convertValue(output.content(), CommentaryOutput.class);
        return new CommentaryOutputDto(output.id(), output.createdAt(), content, output.underReview());
    }

    public record CommentaryResponse(
            String fingerprint,
            String locale,
            CommentaryBlockState state) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record CommentaryBlockState(
            @Schema(allowableValues = {
                "Hidden", "Creatable", "Generating", "Failed", "Ready",
                "Outdated", "Paused", "NoBenefit", "MediaUnsupported", "NotEnoughData"
            })
            String kind,
            CommentaryOutputDto output,
            CommentaryOutputDto previous,
            @Schema(allowableValues = {"TIMEOUT", "PROVIDER_UNAVAILABLE", "INVALID_RESULT", "SOURCE_UNAVAILABLE"})
            String failure,
            @Schema(allowableValues = {"CREATE", "NONE"})
            String refresh,
            List<String> reasons) {}

    public record CommentaryOutputDto(
            UUID id,
            Instant createdAt,
            CommentaryOutput content,
            boolean underReview) {}
}
