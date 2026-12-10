package vn.unicom.thi360.ai.application.commentary;

import java.util.List;
import java.util.Locale;

final class CommentaryDisplayNames {

    record PhraseMapping(String code, String phrase) {}

    static final List<PhraseMapping> DIFFICULTY_PHRASES = List.of(
            new PhraseMapping("VDC", "vận dụng cao"),
            new PhraseMapping("VDC", "high-level applying"),
            new PhraseMapping("VDC", "high application"),
            new PhraseMapping("VDC", "vdc"),
            new PhraseMapping("UNASSIGNED", "chưa gán mức độ"),
            new PhraseMapping("UNASSIGNED", "unassigned"),
            new PhraseMapping("VD", "vận dụng"),
            new PhraseMapping("VD", "applying"),
            new PhraseMapping("VD", "application"),
            new PhraseMapping("VD", "vd"),
            new PhraseMapping("TH", "thông hiểu"),
            new PhraseMapping("TH", "understanding"),
            new PhraseMapping("TH", "comprehension"),
            new PhraseMapping("TH", "th"),
            new PhraseMapping("NB", "nhận biết"),
            new PhraseMapping("NB", "remembering"),
            new PhraseMapping("NB", "recognition"),
            new PhraseMapping("NB", "nb"));

    static final List<PhraseMapping> QUESTION_TYPE_PHRASES = List.of(
            new PhraseMapping("SINGLE_CHOICE", "trắc nghiệm một đáp án"),
            new PhraseMapping("SINGLE_CHOICE", "chọn một đáp án"),
            new PhraseMapping("SINGLE_CHOICE", "một đáp án"),
            new PhraseMapping("SINGLE_CHOICE", "single_choice"),
            new PhraseMapping("SINGLE_CHOICE", "single-choice"),
            new PhraseMapping("SINGLE_CHOICE", "single choice"),
            new PhraseMapping("MULTIPLE_CHOICE", "trắc nghiệm nhiều đáp án"),
            new PhraseMapping("MULTIPLE_CHOICE", "chọn nhiều đáp án"),
            new PhraseMapping("MULTIPLE_CHOICE", "nhiều đáp án"),
            new PhraseMapping("MULTIPLE_CHOICE", "multiple_choice"),
            new PhraseMapping("MULTIPLE_CHOICE", "multiple-choice"),
            new PhraseMapping("MULTIPLE_CHOICE", "multiple choice"),
            new PhraseMapping("TRUE_FALSE", "true_false"),
            new PhraseMapping("TRUE_FALSE", "true or false"),
            new PhraseMapping("TRUE_FALSE", "true/false"),
            new PhraseMapping("TRUE_FALSE", "true-false"),
            new PhraseMapping("TRUE_FALSE", "đúng/sai"),
            new PhraseMapping("TRUE_FALSE", "đúng - sai"),
            new PhraseMapping("TRUE_FALSE", "đúng sai"),
            new PhraseMapping("SHORT_ANSWER", "short_answer"),
            new PhraseMapping("SHORT_ANSWER", "short-answer"),
            new PhraseMapping("SHORT_ANSWER", "short answer"),
            new PhraseMapping("SHORT_ANSWER", "trả lời ngắn"),
            new PhraseMapping("CLOZE", "fill-in-the-blank"),
            new PhraseMapping("CLOZE", "fill in the blank"),
            new PhraseMapping("CLOZE", "điền vào chỗ trống"),
            new PhraseMapping("CLOZE", "điền khuyết"),
            new PhraseMapping("CLOZE", "cloze"),
            new PhraseMapping("MATCHING", "ghép nối"),
            new PhraseMapping("MATCHING", "ghép đôi"),
            new PhraseMapping("MATCHING", "matching"),
            new PhraseMapping("ESSAY", "tự luận"),
            new PhraseMapping("ESSAY", "essay"),
            new PhraseMapping("QUESTION_SET", "question_set"),
            new PhraseMapping("QUESTION_SET", "question set"),
            new PhraseMapping("QUESTION_SET", "bộ câu hỏi"),
            new PhraseMapping("QUESTION_SET", "câu chùm"));

    private CommentaryDisplayNames() {}

    static String competencyLevelName(String locale, String code) {
        if (code == null || code.isBlank()) {
            return "";
        }
        boolean en = "en".equals(locale);
        return switch (code.trim().toUpperCase(Locale.ROOT)) {
            case "EXCELLENT" -> en ? "Excellent" : "Rất tốt";
            case "GOOD" -> en ? "Good" : "Tốt";
            case "FAIR" -> en ? "Fair" : "Khá";
            case "AVERAGE" -> en ? "Average" : "Trung bình";
            case "WEAK" -> en ? "Weak" : "Yếu";
            case "VERY_WEAK" -> en ? "Very weak" : "Rất yếu";
            case "NOT_ENOUGH" -> en ? "Not enough data" : "Chưa đủ dữ liệu đánh giá";
            default -> code;
        };
    }

    static String questionTypeName(String locale, String type) {
        if (type == null || type.isBlank()) {
            return "";
        }
        boolean en = "en".equals(locale);
        return switch (type.trim().toUpperCase(Locale.ROOT)) {
            case "SINGLE_CHOICE" -> en ? "Single choice" : "Một đáp án";
            case "MULTIPLE_CHOICE" -> en ? "Multiple choice" : "Nhiều đáp án";
            case "TRUE_FALSE" -> en ? "True/False" : "Đúng/Sai";
            case "SHORT_ANSWER" -> en ? "Short answer" : "Trả lời ngắn";
            case "CLOZE" -> en ? "Fill in the blank" : "Điền khuyết";
            case "MATCHING" -> en ? "Matching" : "Ghép nối";
            case "ESSAY" -> en ? "Essay" : "Tự luận";
            case "QUESTION_SET" -> en ? "Question set" : "Bộ câu hỏi";
            default -> type;
        };
    }

    static String difficultyName(String locale, String levelCode) {
        if (levelCode == null || levelCode.isBlank()) {
            return "";
        }
        boolean en = "en".equals(locale);
        return switch (levelCode.trim().toUpperCase(Locale.ROOT)) {
            case "NB" -> en ? "Recognition" : "Nhận biết";
            case "TH" -> en ? "Comprehension" : "Thông hiểu";
            case "VD" -> en ? "Application" : "Vận dụng";
            case "VDC" -> en ? "High Application" : "Vận dụng cao";
            case "UNASSIGNED" -> en ? "Unassigned" : "Chưa gán mức độ";
            default -> levelCode;
        };
    }

    static String stabilityName(String locale, String code) {
        if (code == null || code.isBlank()) {
            return "";
        }
        boolean en = "en".equals(locale);
        return switch (code.trim().toUpperCase(Locale.ROOT)) {
            case "STEADY" -> en ? "Steady" : "Ổn định";
            case "VARIABLE" -> en ? "Variable" : "Dao động";
            case "ERRATIC" -> en ? "Erratic" : "Thất thường";
            case "NOT_ENOUGH" -> en ? "Not enough attempts" : "Chưa đủ lượt";
            default -> code;
        };
    }

    static String trendName(String locale, String code) {
        if (code == null || code.isBlank()) {
            return "";
        }
        boolean en = "en".equals(locale);
        return switch (code.trim().toUpperCase(Locale.ROOT)) {
            case "IMPROVING" -> en ? "Improving" : "Tiến bộ";
            case "DECLINING" -> en ? "Declining" : "Đi xuống";
            case "FLAT" -> en ? "Flat" : "Giữ mức";
            case "NOT_ENOUGH" -> en ? "Not enough attempts" : "Chưa đủ lượt";
            default -> code;
        };
    }
}
