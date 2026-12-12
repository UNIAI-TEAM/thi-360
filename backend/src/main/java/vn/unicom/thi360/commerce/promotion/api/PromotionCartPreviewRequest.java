package vn.unicom.thi360.commerce.promotion.api;

import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import vn.unicom.thi360.commerce.order.domain.ProductType;

@Schema(description = "Yêu cầu thử giá khuyến mãi trên giỏ 1–5 sản phẩm")
public record PromotionCartPreviewRequest(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull
        UUID promotionId,

        @ArraySchema(
                minItems = 1,
                maxItems = 5,
                arraySchema = @Schema(requiredMode = Schema.RequiredMode.REQUIRED))
        @NotEmpty
        @Size(min = 1, max = 5)
        List<@Valid CartPreviewLine> lines
) {
    @Schema(name = "PromotionCartPreviewLine", description = "Một dòng sản phẩm trong yêu cầu thử với giỏ")
    public record CartPreviewLine(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            @NotNull
            ProductType productType,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            @NotNull
            UUID productId,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "1", maximum = "10")
            @NotNull
            @Min(1)
            @Max(10)
            Integer quantity
    ) {
    }
}
