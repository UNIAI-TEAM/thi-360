package vn.unicom.thi360.questionbank.spi;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

/**
 * Tám dạng câu hỏi cố định theo quyết định B6 (spec mục 1). Mã là bất biến; tên mặc định chỉ
 * dùng khi nhóm danh mục {@code QUESTION_FORMAT} chưa có giá trị cho mã đó (spec D1).
 */
public enum QuestionType {
    SINGLE_CHOICE("Trắc nghiệm một đáp án", "Single choice"),
    MULTIPLE_CHOICE("Trắc nghiệm nhiều đáp án", "Multiple choice"),
    SHORT_ANSWER("Trả lời ngắn", "Short answer"),
    CLOZE("Điền khuyết", "Cloze"),
    QUESTION_SET("Bộ câu hỏi", "Question set"),
    TRUE_FALSE("Đúng/Sai", "True/False"),
    MATCHING("Ghép đôi", "Matching"),
    ESSAY("Tự luận", "Essay");

    /** Ba dạng câu được phép làm câu con của bộ câu hỏi (UNI-3111 / BA 1797). */
    public static final Set<QuestionType> SET_CHILD_TYPES = Collections.unmodifiableSet(
        EnumSet.of(SINGLE_CHOICE, SHORT_ANSWER, TRUE_FALSE));

    private final String defaultNameVi;
    private final String defaultNameEn;

    QuestionType(String defaultNameVi, String defaultNameEn) {
        this.defaultNameVi = defaultNameVi;
        this.defaultNameEn = defaultNameEn;
    }

    public String code() {
        return name();
    }

    public boolean isAllowedAsSetChild() {
        return SET_CHILD_TYPES.contains(this);
    }

    public String defaultNameVi() {
        return defaultNameVi;
    }

    public String defaultNameEn() {
        return defaultNameEn;
    }
}
