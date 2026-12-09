package vn.unicom.thi360.commerce.storefront.api;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Quyền lợi sau khi mua (TM 11.3)")
@JsonIgnoreProperties(ignoreUnknown = true)
public record DetailBenefits(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean aiExplanation,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean strengthWeakness,
        @Schema(description = "Ghi chú về quyền lợi", nullable = true) String note) {
}
