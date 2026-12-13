package vn.unicom.thi360.attempt.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;

@Schema(name = "EssayCriterionScore")
public record EssayCriterionScoreView(
        String id,
        BigDecimal points,
        String comment,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        @Schema(nullable = true)
        BigDecimal max) {

    public EssayCriterionScoreView(String id, BigDecimal points, String comment) {
        this(id, points, comment, null);
    }
}
