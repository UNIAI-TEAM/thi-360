package vn.unicom.thi360.commerce.pricing.cart.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.unicom.thi360.commerce.entitlement.access.application.ExamLearnerGate;
import vn.unicom.thi360.commerce.pricing.CartQuoteService;
import vn.unicom.thi360.shared.api.ApiError;

@Tag(name = "Cart quote", description = "Báo giá giỏ hàng cho học viên")
@RestController
@RequestMapping(value = "/api/v1/me", produces = MediaType.APPLICATION_JSON_VALUE)
public class CartQuoteController {

    private final ExamLearnerGate learnerGate;
    private final CartQuoteService cartQuoteService;

    public CartQuoteController(ExamLearnerGate learnerGate, CartQuoteService cartQuoteService) {
        this.learnerGate = learnerGate;
        this.cartQuoteService = cartQuoteService;
    }

    @Operation(operationId = "quoteMyCart", summary = "Báo giá giỏ hàng kèm mã giảm giá tùy chọn")
    @ApiResponse(responseCode = "200", description = "Báo giá giỏ hàng",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = CartQuote.class)))
    @ApiResponse(responseCode = "400", description = "CART_INVALID",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "403", description = "FORBIDDEN",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "429", description = "RATE_LIMITED: vượt giới hạn kiểm tra mã giảm giá",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @PostMapping(value = "/cart-quote", consumes = MediaType.APPLICATION_JSON_VALUE)
    public CartQuote quote(@RequestBody CartQuoteRequest request) {
        UUID userId = learnerGate.requireLearner();
        return cartQuoteService.quote(userId, request);
    }
}
