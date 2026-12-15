package vn.unicom.thi360.commerce.storefront.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.util.List;
import vn.unicom.thi360.commerce.pricing.PriceCalculator.PriceResult;
import vn.unicom.thi360.shared.storage.FocusPoint;

@Schema(description = "Thẻ sản phẩm ở danh mục (TM 10.2). Giá khuyến mãi tính lúc đọc, phần còn lại dựng sẵn.")
public record ProductCard(
        @Schema(description = "Mã sản phẩm, cũng là mã bài thi hoặc mã bộ đề", requiredMode = Schema.RequiredMode.REQUIRED)
        String code,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String name,
        @Schema(description = "Tóm tắt; trống nếu quản trị viên chưa nhập", nullable = true) String summary,
        @Schema(description = "Đường dẫn ảnh bìa; trống thì dùng ảnh mặc định", nullable = true) String coverUrl,
        @Schema(description = "Vị trí hiển thị ảnh bìa trong khung (0–1); null khi không có ảnh hoặc ảnh căn giữa",
                nullable = true, requiredMode = Schema.RequiredMode.NOT_REQUIRED)
        FocusPoint coverFocus,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ExamKindRef examKind,
        @Schema(description = "Hình thức (E4): FULL, PART, SUBJECT hay BUNDLE", requiredMode = Schema.RequiredMode.REQUIRED)
        String format,
        @Schema(description = "Tên phần (PART) hoặc môn (SUBJECT) ghi trên thẻ; null với FULL và BUNDLE", nullable = true)
        LocalizedName scopeLabel,
        @Schema(description = "STANDARD hoặc REVIEW; bài ôn (REVIEW) có nhãn riêng (BS 2)",
                requiredMode = Schema.RequiredMode.REQUIRED)
        String buildMode,
        @Schema(description = "Số câu phải làm; khoảng khi các đường khác nhau", nullable = true) IntRange questionCount,
        @Schema(description = "Thời lượng, phút; khoảng khi các đường khác nhau", nullable = true) IntRange durationMinutes,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int attemptsGranted,
        @Schema(description = "Giá gốc, đồng", requiredMode = Schema.RequiredMode.REQUIRED) long listPrice,
        @Schema(description = "Giá phải trả sau khuyến mãi tự động, đồng", requiredMode = Schema.RequiredMode.REQUIRED)
        long price,
        @Schema(description = "Khuyến mãi tự động đang áp; null nếu không có", nullable = true) PromotionBadge promotion,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int versionNo,
        @Schema(description = "EXAM hoặc BUNDLE", requiredMode = Schema.RequiredMode.NOT_REQUIRED)
        String productType,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        @Schema(description = "Điểm tối đa của bài (P-15); chỉ có khi kỳ có luật cấu trúc", requiredMode = Schema.RequiredMode.NOT_REQUIRED)
        BigDecimal maxPoints,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        @Schema(description = "Các phần của bài theo thứ tự (P-15); chỉ có khi kỳ có luật cấu trúc", requiredMode = Schema.RequiredMode.NOT_REQUIRED)
        List<Part> parts) {

    public ProductCard(
            String code,
            String name,
            String summary,
            String coverUrl,
            ExamKindRef examKind,
            String format,
            LocalizedName scopeLabel,
            String buildMode,
            IntRange questionCount,
            IntRange durationMinutes,
            int attemptsGranted,
            long listPrice,
            long price,
            PromotionBadge promotion,
            int versionNo,
            String productType,
            BigDecimal maxPoints,
            List<Part> parts) {
        this(code, name, summary, coverUrl, null, examKind, format, scopeLabel, buildMode, questionCount,
                durationMinutes, attemptsGranted, listPrice, price, promotion, versionNo, productType, maxPoints, parts);
    }

    public ProductCard(
            String code,
            String name,
            String summary,
            String coverUrl,
            ExamKindRef examKind,
            String format,
            LocalizedName scopeLabel,
            String buildMode,
            IntRange questionCount,
            IntRange durationMinutes,
            int attemptsGranted,
            long listPrice,
            long price,
            PromotionBadge promotion,
            int versionNo,
            String productType) {
        this(code, name, summary, coverUrl, null, examKind, format, scopeLabel, buildMode, questionCount,
                durationMinutes, attemptsGranted, listPrice, price, promotion, versionNo, productType, null, null);
    }

    public ProductCard(
            String code,
            String name,
            String summary,
            String coverUrl,
            ExamKindRef examKind,
            String format,
            LocalizedName scopeLabel,
            String buildMode,
            IntRange questionCount,
            IntRange durationMinutes,
            int attemptsGranted,
            long listPrice,
            long price,
            PromotionBadge promotion,
            int versionNo) {
        this(code, name, summary, coverUrl, null, examKind, format, scopeLabel, buildMode, questionCount,
                durationMinutes, attemptsGranted, listPrice, price, promotion, versionNo, "EXAM", null, null);
    }

    public ProductCard {
        productType = (productType == null || productType.isBlank()) ? "EXAM" : productType;
        parts = parts == null || parts.isEmpty() ? null : List.copyOf(parts);
    }

    /** The same card with the price computed for now. */
    public ProductCard withPrice(PriceResult result) {
        PromotionBadge badge = result.promotion() == null
                ? null : new PromotionBadge(result.promotion().name(), result.promotion().endsAt());
        return new ProductCard(code, name, summary, coverUrl, coverFocus, examKind, format, scopeLabel, buildMode,
                questionCount, durationMinutes, attemptsGranted, result.listPrice(), result.price(), badge, versionNo,
                productType, maxPoints, parts);
    }

    @Schema(name = "ProductCardPart", description = "Một phần của bài trên thẻ (P-15)")
    public record Part(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String name,
            @Schema(nullable = true) Integer questionCount,
            @Schema(nullable = true) Integer durationMinutes) { }
}
