package vn.unicom.thi360.shared.storage;

import com.fasterxml.jackson.annotation.JsonIgnore;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Focal position inside a cover or avatar frame ({@code 0..1}, equivalent to CSS {@code object-position}; B1.5).
 */
@Schema(name = "FocusPoint", description = "Vị trí hiển thị ảnh trong khung (0–1, tương ứng object-position)")
public record FocusPoint(
        @Schema(description = "Vị trí ngang (0 = trái, 0.5 = giữa, 1 = phải)", minimum = "0", maximum = "1",
                requiredMode = Schema.RequiredMode.REQUIRED)
        BigDecimal x,
        @Schema(description = "Vị trí dọc (0 = trên, 0.5 = giữa, 1 = dưới)", minimum = "0", maximum = "1",
                requiredMode = Schema.RequiredMode.REQUIRED)
        BigDecimal y) {

    public static final int SCALE = 3;
    private static final BigDecimal HALF = new BigDecimal("0.500");

    public static FocusPoint of(double x, double y) {
        return new FocusPoint(BigDecimal.valueOf(x), BigDecimal.valueOf(y)).normalized();
    }

    public static FocusPoint ofNullable(BigDecimal x, BigDecimal y) {
        if (x == null || y == null) {
            return null;
        }
        return new FocusPoint(x.setScale(SCALE, RoundingMode.HALF_UP), y.setScale(SCALE, RoundingMode.HALF_UP));
    }

    @JsonIgnore
    @Schema(hidden = true)
    public boolean isValid() {
        return x != null && y != null
                && x.compareTo(BigDecimal.ZERO) >= 0 && x.compareTo(BigDecimal.ONE) <= 0
                && y.compareTo(BigDecimal.ZERO) >= 0 && y.compareTo(BigDecimal.ONE) <= 0;
    }

    public FocusPoint normalized() {
        if (!isValid()) {
            throw new IllegalArgumentException("Focus point out of range: " + this);
        }
        return new FocusPoint(x.setScale(SCALE, RoundingMode.HALF_UP), y.setScale(SCALE, RoundingMode.HALF_UP));
    }

    @JsonIgnore
    @Schema(hidden = true)
    public boolean isCenter() {
        return x != null && y != null && x.compareTo(HALF) == 0 && y.compareTo(HALF) == 0;
    }

    /** Display value for storefront/student responses: {@code null} when there is no cover or focus is centered. */
    public static FocusPoint forDisplay(FocusPoint focus, boolean hasCover) {
        if (!hasCover || focus == null || focus.isCenter()) {
            return null;
        }
        return focus.normalized();
    }
}
