package vn.unicom.thi360.commerce.refund.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.Objects;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import vn.unicom.thi360.commerce.refund.application.LineReturnService;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.api.ApiError;
import vn.unicom.thi360.shared.security.RequirePermission;

@Tag(name = "Admin Line Returns", description = "Quản trị trả lại đơn vị theo dòng đơn")
@RestController
@RequestMapping(value = "/api/v1/admin", produces = MediaType.APPLICATION_JSON_VALUE)
public class LineReturnAdminController {

    private final LineReturnService lineReturnService;

    public LineReturnAdminController(LineReturnService lineReturnService) {
        this.lineReturnService = Objects.requireNonNull(lineReturnService, "lineReturnService must not be null");
    }

    @Operation(operationId = "quoteOrderLineReturn", summary = "Xem trước số tiền và đơn vị có thể trả lại của một dòng đơn")
    @ApiResponse(responseCode = "200", description = "Báo giá trả lại đơn vị",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = LineReturnQuote.class)))
    @ApiResponse(responseCode = "400", description = "VALIDATION_FAILED",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "403", description = "FORBIDDEN",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "404", description = "ORDER_NOT_FOUND hoặc ORDER_LINE_NOT_FOUND",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @RequirePermission(Permissions.ORDER_VIEW)
    @GetMapping("/orders/{code}/lines/{lineId}/return-quote")
    public LineReturnQuote returnQuote(
            @PathVariable String code,
            @PathVariable UUID lineId,
            @RequestParam(required = false) Integer units) {
        return lineReturnService.returnQuote(code, lineId, units);
    }

    @Operation(operationId = "createOrderLineReturn", summary = "Tạo yêu cầu trả lại đơn vị theo dòng đơn (idempotent)")
    @ApiResponse(responseCode = "201", description = "Đã tạo hoặc phát lại yêu cầu trả lại đơn vị",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = LineReturnView.class)))
    @ApiResponse(responseCode = "400", description = "IDEMPOTENCY_KEY_REQUIRED hoặc VALIDATION_FAILED",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "403", description = "FORBIDDEN",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "404", description = "ORDER_NOT_FOUND hoặc ORDER_LINE_NOT_FOUND",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "409", description = "REFUND_UNITS_EXCEED_UNUSED, REFUND_PREVIOUS_DECISION_UNSETTLED, REFUND_RECONCILIATION_REQUIRED, REFUND_ACTIVE_EXISTS, ORDER_NOT_FULFILLED, REFUND_PAYMENT_NOT_SUCCEEDED, REFUND_AMOUNT_EXCEEDED hoặc IDEMPOTENCY_KEY_REUSED",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @RequirePermission(Permissions.ORDER_REFUND)
    @PostMapping(value = "/orders/{code}/lines/{lineId}/returns", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public LineReturnView createReturn(
            @PathVariable String code,
            @PathVariable UUID lineId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody CreateLineReturnRequest request) {
        return lineReturnService.createReturn(code, lineId, idempotencyKey, request);
    }

    @Operation(operationId = "cancelLineReturn", summary = "Hủy yêu cầu trả lại đơn vị đang chờ hoàn tay")
    @ApiResponse(responseCode = "200", description = "Đã hủy yêu cầu trả lại",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = LineReturnView.class)))
    @ApiResponse(responseCode = "400", description = "VALIDATION_FAILED",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "403", description = "FORBIDDEN",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "404", description = "LINE_RETURN_NOT_FOUND",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "409", description = "LINE_RETURN_NOT_CANCELLABLE",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @RequirePermission(Permissions.ORDER_REFUND)
    @PostMapping(value = "/line-returns/{id}/cancel", consumes = MediaType.APPLICATION_JSON_VALUE)
    public LineReturnView cancel(
            @PathVariable UUID id,
            @Valid @RequestBody LineReturnActionRequest request) {
        return lineReturnService.cancel(id, request);
    }

    @Operation(operationId = "restoreLineReturnAttempts", summary = "Khôi phục lượt thi cho yêu cầu trả lại đã bị đảo giao dịch")
    @ApiResponse(responseCode = "200", description = "Đã khôi phục lượt thi",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = LineReturnView.class)))
    @ApiResponse(responseCode = "400", description = "VALIDATION_FAILED",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "403", description = "FORBIDDEN",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "404", description = "LINE_RETURN_NOT_FOUND",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "409", description = "LINE_RETURN_NOT_RESTORABLE",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @RequirePermission(Permissions.ORDER_REFUND)
    @PostMapping(value = "/line-returns/{id}/restore-attempts", consumes = MediaType.APPLICATION_JSON_VALUE)
    public LineReturnView restoreAttempts(
            @PathVariable UUID id,
            @Valid @RequestBody LineReturnActionRequest request) {
        return lineReturnService.restoreAttempts(id, request);
    }
}
