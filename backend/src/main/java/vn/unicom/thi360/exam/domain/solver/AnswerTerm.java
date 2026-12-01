package vn.unicom.thi360.exam.domain.solver;

import java.util.Set;
import java.util.TreeSet;

/**
 * Toán tử và tập định dạng nhập của một mục chỉ tiêu dạng trả lời (B1 kế hoạch TSA), song song theo chỉ số
 * với {@link SubjectQuota.AnswerQuotas#items()}.
 *
 * @param formats tập định dạng nhập ({@code INTEGER}, {@code DECIMAL}, …); rỗng = mọi định dạng
 * @param atLeast true = "Ít nhất N" (cận dưới, ngoài phân hoạch); false = "Đúng N"
 */
public record AnswerTerm(Set<String> formats, boolean atLeast) {

    /** "Đúng N", mọi định dạng: nghĩa của mọi mục trước TSA. */
    public static final AnswerTerm EXACT_ANY = new AnswerTerm(Set.of(), false);

    public AnswerTerm {
        formats = formats == null ? Set.of() : Set.copyOf(formats);
    }

    /**
     * Vị từ khớp duy nhất của chỉ tiêu dạng (B1): đơn vị đánh số có {@code unitQuotaType} bằng {@code code} và
     * (tập rỗng hoặc định dạng riêng của đơn vị nằm trong tập). Đơn vị không có định dạng không khớp mục có tập.
     */
    public static boolean matches(String code, Set<String> formats, String unitQuotaType, String unitFormat) {
        return code.equals(unitQuotaType)
                && (formats.isEmpty() || (unitFormat != null && formats.contains(unitFormat)));
    }

    /**
     * Khóa của mục (B1): tên dạng khi tập rỗng, ngược lại tên dạng + {@code {định dạng sắp theo tên, nối ","}}.
     * Bằng tên dạng ở mọi kỳ trước TSA.
     */
    public static String key(String code, Set<String> formats) {
        return formats.isEmpty() ? code : code + "{" + String.join(",", new TreeSet<>(formats)) + "}";
    }

    /** Hai tập định dạng của cùng một dạng giao nhau; tập rỗng giao mọi tập. */
    boolean overlaps(AnswerTerm other) {
        if (formats.isEmpty() || other.formats.isEmpty()) {
            return true;
        }
        for (String format : formats) {
            if (other.formats.contains(format)) {
                return true;
            }
        }
        return false;
    }
}
