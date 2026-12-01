package vn.unicom.thi360.shared.appearance.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

@JsonInclude(JsonInclude.Include.NON_NULL)
@Schema(description = "Cấu hình bộ phối màu giao diện")
public record AppearancePaletteDto(
        @Schema(
                description = "Mã bộ phối màu cố định hoặc 'custom'",
                example = "ocean-balanced",
                allowableValues = {
                    "ocean-balanced",
                    "navy-balanced",
                    "mint-balanced",
                    "rose-balanced",
                    "lavender-balanced",
                    "amber-balanced",
                    "ocean-harmonious",
                    "navy-harmonious",
                    "mint-harmonious",
                    "rose-harmonious",
                    "lavender-harmonious",
                    "amber-harmonious",
                    "ocean-tonal",
                    "navy-tonal",
                    "mint-tonal",
                    "rose-tonal",
                    "lavender-tonal",
                    "amber-tonal",
                    "custom"
                },
                requiredMode = Schema.RequiredMode.REQUIRED)
        String presetId,
        @Schema(
                description = "Màu tùy chỉnh; bắt buộc khi presetId = 'custom' và được giữ lại khi chọn bộ cố định",
                requiredMode = Schema.RequiredMode.NOT_REQUIRED)
        AppearanceCustomColorsDto custom
) {
}
