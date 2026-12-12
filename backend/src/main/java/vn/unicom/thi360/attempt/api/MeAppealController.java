package vn.unicom.thi360.attempt.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.Objects;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.unicom.thi360.attempt.application.AttemptAccessGate;
import vn.unicom.thi360.attempt.application.regrade.RegradeCaseService;
import vn.unicom.thi360.shared.api.ApiError;

@Tag(name = "My Attempts Results")
@RestController
@RequestMapping(value = "/api/v1/me/attempts", produces = MediaType.APPLICATION_JSON_VALUE)
public class MeAppealController {

    private final AttemptAccessGate attemptAccessGate;
    private final RegradeCaseService regradeCaseService;

    public MeAppealController(
            AttemptAccessGate attemptAccessGate, RegradeCaseService regradeCaseService) {
        this.attemptAccessGate = Objects.requireNonNull(attemptAccessGate);
        this.regradeCaseService = Objects.requireNonNull(regradeCaseService);
    }

    @Operation(operationId = "submitAttemptAppeal", summary = "Gửi yêu cầu phúc khảo cho một lượt thi đã chốt điểm")
    @ApiResponse(responseCode = "200", description = "Đã tiếp nhận yêu cầu phúc khảo",
            content = @Content(schema = @Schema(implementation = AppealView.class)))
    @ApiResponse(responseCode = "404", description = "Không tìm thấy lượt thi của học viên",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "409",
            description = "REGRADE_ALREADY_OPEN, APPEAL_LIMIT_REACHED hoặc REGRADE_NOT_ALLOWED",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "422",
            description = "APPEAL_WINDOW_CLOSED hoặc APPEAL_ITEM_INVALID",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @PostMapping(value = "/{attemptId}/appeals", consumes = MediaType.APPLICATION_JSON_VALUE)
    public AppealView submitAppeal(
            @PathVariable UUID attemptId,
            @Parameter(
                    in = ParameterIn.HEADER,
                    name = "Idempotency-Key",
                    required = true,
                    description = "Khóa chống gửi lặp bắt buộc khi gửi phúc khảo")
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody SubmitAppealRequest request) {
        UUID ownerId = attemptAccessGate.requireLearner();
        return regradeCaseService.submitAppeal(ownerId, attemptId, request, idempotencyKey);
    }
}
