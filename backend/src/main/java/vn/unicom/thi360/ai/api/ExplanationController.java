package vn.unicom.thi360.ai.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.DiscriminatorMapping;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.unicom.thi360.ai.application.explanation.ExplanationService;
import vn.unicom.thi360.ai.application.explanation.ExplanationService.AttemptExplanations;
import vn.unicom.thi360.ai.domain.AiBlockState;
import vn.unicom.thi360.ai.domain.AiBlockState.RefreshMode;
import vn.unicom.thi360.ai.domain.Failure;
import vn.unicom.thi360.shared.api.ApiError;

@Tag(name = "Attempt AI Explanations", description = "Đọc trạng thái và yêu cầu giải thích câu hỏi bằng AI cho học viên")
@RestController
@RequestMapping("/api/v1/me/attempts/{attemptId}/ai-explanations")
public class ExplanationController {

    private final ExplanationService explanationService;

    public ExplanationController(ExplanationService explanationService) {
        this.explanationService = Objects.requireNonNull(explanationService);
    }

    @GetMapping
    @Operation(
            operationId = "listAttemptAiExplanations",
            summary = "Đọc trạng thái khối giải thích AI cho mọi câu trong màn xem lại")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "Trạng thái giải thích theo từng câu"),
        @ApiResponse(
                responseCode = "401",
                description = "Chưa đăng nhập",
                content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class))),
        @ApiResponse(
                responseCode = "403",
                description = "Không phải tài khoản học viên",
                content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class))),
        @ApiResponse(
                responseCode = "404",
                description = "Không tìm thấy lượt thi của học viên",
                content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class))),
        @ApiResponse(
                responseCode = "409",
                description = "Lượt thi chưa ở trạng thái xem lại được",
                content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    })
    public AttemptExplanationsResponse listExplanations(@PathVariable UUID attemptId) {
        AttemptExplanations result = explanationService.listForAttempt(attemptId);
        List<ItemExplanationResponse> items = result.items().stream()
                .map(item -> new ItemExplanationResponse(item.itemId(), AiBlockStateDto.from(item.state())))
                .toList();
        return new AttemptExplanationsResponse(result.attemptId(), result.locale(), items);
    }

    @PostMapping("/{itemId}")
    @Operation(
            operationId = "requestAttemptItemAiExplanation",
            summary = "Tạo mới hoặc thử lại giải thích AI cho một câu hỏi trong lượt thi")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "Trạng thái khối AI hiện tại của câu"),
        @ApiResponse(
                responseCode = "401",
                description = "Chưa đăng nhập",
                content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class))),
        @ApiResponse(
                responseCode = "403",
                description = "Không có quyền lợi giải thích AI hoặc không phải tài khoản học viên",
                content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class))),
        @ApiResponse(
                responseCode = "404",
                description = "Lượt của người khác hoặc câu ngoài phạm vi xem lại",
                content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class))),
        @ApiResponse(
                responseCode = "409",
                description = "Lượt chưa xem lại được hoặc câu có tệp chưa hỗ trợ AI",
                content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    })
    public AiBlockStateDto requestExplanation(@PathVariable UUID attemptId, @PathVariable UUID itemId) {
        return AiBlockStateDto.from(explanationService.requestExplanation(attemptId, itemId));
    }

    @Schema(name = "AttemptExplanationsResponse")
    public record AttemptExplanationsResponse(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID attemptId,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String locale,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<ItemExplanationResponse> items) {}

    @Schema(name = "ItemExplanationResponse")
    public record ItemExplanationResponse(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID itemId,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) AiBlockStateDto state) {}

    @Schema(name = "AiOutputDto")
    public record AiOutputDto(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant createdAt,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Map<String, Object> content,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean underReview) {
        static AiOutputDto from(AiBlockState.Output output) {
            if (output == null) {
                return null;
            }
            return new AiOutputDto(output.id(), output.createdAt(), output.content(), output.underReview());
        }
    }

    @Schema(
            name = "AiBlockStateDto",
            discriminatorProperty = "kind",
            discriminatorMapping = {
                @DiscriminatorMapping(value = "Hidden", schema = AiBlockStateDto.Hidden.class),
                @DiscriminatorMapping(value = "Creatable", schema = AiBlockStateDto.Creatable.class),
                @DiscriminatorMapping(value = "Generating", schema = AiBlockStateDto.Generating.class),
                @DiscriminatorMapping(value = "Failed", schema = AiBlockStateDto.Failed.class),
                @DiscriminatorMapping(value = "Ready", schema = AiBlockStateDto.Ready.class),
                @DiscriminatorMapping(value = "Outdated", schema = AiBlockStateDto.Outdated.class),
                @DiscriminatorMapping(value = "Paused", schema = AiBlockStateDto.Paused.class),
                @DiscriminatorMapping(value = "NoBenefit", schema = AiBlockStateDto.NoBenefit.class),
                @DiscriminatorMapping(value = "MediaUnsupported", schema = AiBlockStateDto.MediaUnsupported.class),
                @DiscriminatorMapping(value = "NotEnoughData", schema = AiBlockStateDto.NotEnoughData.class)
            })
    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.PROPERTY, property = "kind")
    @JsonSubTypes({
        @JsonSubTypes.Type(value = AiBlockStateDto.Hidden.class, name = "Hidden"),
        @JsonSubTypes.Type(value = AiBlockStateDto.Creatable.class, name = "Creatable"),
        @JsonSubTypes.Type(value = AiBlockStateDto.Generating.class, name = "Generating"),
        @JsonSubTypes.Type(value = AiBlockStateDto.Failed.class, name = "Failed"),
        @JsonSubTypes.Type(value = AiBlockStateDto.Ready.class, name = "Ready"),
        @JsonSubTypes.Type(value = AiBlockStateDto.Outdated.class, name = "Outdated"),
        @JsonSubTypes.Type(value = AiBlockStateDto.Paused.class, name = "Paused"),
        @JsonSubTypes.Type(value = AiBlockStateDto.NoBenefit.class, name = "NoBenefit"),
        @JsonSubTypes.Type(value = AiBlockStateDto.MediaUnsupported.class, name = "MediaUnsupported"),
        @JsonSubTypes.Type(value = AiBlockStateDto.NotEnoughData.class, name = "NotEnoughData")
    })
    public sealed interface AiBlockStateDto
            permits AiBlockStateDto.Hidden,
                    AiBlockStateDto.Creatable,
                    AiBlockStateDto.Generating,
                    AiBlockStateDto.Failed,
                    AiBlockStateDto.Ready,
                    AiBlockStateDto.Outdated,
                    AiBlockStateDto.Paused,
                    AiBlockStateDto.NoBenefit,
                    AiBlockStateDto.MediaUnsupported,
                    AiBlockStateDto.NotEnoughData {

        @Schema(name = "AiBlockStateHidden")
        record Hidden() implements AiBlockStateDto {}

        @Schema(name = "AiBlockStateCreatable")
        record Creatable() implements AiBlockStateDto {}

        @Schema(name = "AiBlockStateGenerating")
        @JsonInclude(JsonInclude.Include.NON_NULL)
        record Generating(AiOutputDto previous) implements AiBlockStateDto {}

        @Schema(name = "AiBlockStateFailed")
        @JsonInclude(JsonInclude.Include.NON_NULL)
        record Failed(
                @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Failure failure,
                AiOutputDto previous) implements AiBlockStateDto {}

        @Schema(name = "AiBlockStateReady")
        record Ready(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) AiOutputDto output)
                implements AiBlockStateDto {}

        @Schema(name = "AiBlockStateOutdated")
        record Outdated(
                @Schema(requiredMode = Schema.RequiredMode.REQUIRED) AiOutputDto previous,
                @Schema(requiredMode = Schema.RequiredMode.REQUIRED) RefreshMode refresh)
                implements AiBlockStateDto {}

        @Schema(name = "AiBlockStatePaused")
        record Paused() implements AiBlockStateDto {}

        @Schema(name = "AiBlockStateNoBenefit")
        record NoBenefit() implements AiBlockStateDto {}

        @Schema(name = "AiBlockStateMediaUnsupported")
        record MediaUnsupported() implements AiBlockStateDto {}

        @Schema(name = "AiBlockStateNotEnoughData")
        record NotEnoughData(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<String> reasons)
                implements AiBlockStateDto {}

        static AiBlockStateDto from(AiBlockState state) {
            return switch (state) {
                case AiBlockState.Hidden ignored -> new Hidden();
                case AiBlockState.Creatable ignored -> new Creatable();
                case AiBlockState.Generating g -> new Generating(AiOutputDto.from(g.previous()));
                case AiBlockState.Failed f -> new Failed(f.failure(), AiOutputDto.from(f.previous()));
                case AiBlockState.Ready r -> new Ready(AiOutputDto.from(r.output()));
                case AiBlockState.Outdated o -> new Outdated(AiOutputDto.from(o.previous()), o.refresh());
                case AiBlockState.Paused ignored -> new Paused();
                case AiBlockState.NoBenefit ignored -> new NoBenefit();
                case AiBlockState.MediaUnsupported ignored -> new MediaUnsupported();
                case AiBlockState.NotEnoughData n -> new NotEnoughData(n.reasons());
            };
        }
    }
}
