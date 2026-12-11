package vn.unicom.thi360.exam.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import vn.unicom.thi360.exam.api.ExamErrorCodes;
import vn.unicom.thi360.exam.domain.ExamPart;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;
import vn.unicom.thi360.exam.domain.ParticipationMode;
import vn.unicom.thi360.shared.api.BusinessRuleException;
import vn.unicom.thi360.shared.web.AppMessages;

/**
 * Quy tắc xác định và kiểm tra chế độ tính giờ ({@code PER_PART} | {@code SHARED}) và chế độ điều hướng
 * ({@code SEQUENTIAL} | {@code FREE}) cấp bài thi (UNI-3146, UNI-3246).
 */
public final class ExamNavigationRules {

    public static final String SEQUENTIAL = "SEQUENTIAL";
    public static final String FREE = "FREE";
    public static final String PER_PART = "PER_PART";
    public static final String SHARED = "SHARED";

    private static final String THPTQG = "THPTQG";
    private static final String ENGLISH_SUBJECT_CODE = "ANH";
    private static final Set<String> DEFAULT_FREE_NON_ENGLISH_KINDS = Set.of("SPT", "SP2E", "HSCA");
    private static final Set<String> TIMINGS = Set.of(PER_PART, SHARED);
    private static final Set<String> MODES = Set.of(SEQUENTIAL, FREE);

    private ExamNavigationRules() {
    }

    /**
     * Mặc định theo hành vi cũ trước UNI-3246 (chỉ {@code THPTQG} dùng {@code FREE} khi {@code SHARED} hoặc tối đa
     * 1 phần; các kỳ khác {@code SEQUENTIAL}). Chỉ dùng để chuẩn hóa snapshot phiên bản cũ chưa có trường
     * {@code navigationMode}.
     */
    public static String legacyDefaultNavigationMode(String kindCode, String timing, int partCount) {
        if (THPTQG.equals(normalize(kindCode)) && (SHARED.equals(timing) || partCount <= 1)) {
            return FREE;
        }
        return SEQUENTIAL;
    }

    /**
     * Mặc định chế độ điều hướng khi tạo bài thi mới (UNI-3146, UNI-3246):
     * <ul>
     *   <li>{@code SPT}, {@code SP2E}, {@code HSCA}: tắt chia phần ({@code FREE}), trừ môn Tiếng Anh ({@code ANH})
     *       hoặc bài nhiều phần có phần tự chọn mở sau khi bắt đầu ({@link #blocksMerge}) thì bật
     *       ({@code SEQUENTIAL}).</li>
     *   <li>{@code THPTQG}: giữ như cũ ({@code FREE} khi {@code SHARED} hoặc tối đa 1 phần; ngược lại
     *       {@code SEQUENTIAL}).</li>
     *   <li>Mọi kỳ thi khác: bật ({@code SEQUENTIAL}).</li>
     * </ul>
     */
    public static String defaultNewExamNavigationMode(
            String kindCode, String subjectCode, String timing, ExamStructureDocument doc) {
        int partCount = doc == null ? 0 : doc.parts().size();
        String normalizedKind = normalize(kindCode);
        if (THPTQG.equals(normalizedKind)) {
            return SHARED.equals(timing) || partCount <= 1 ? FREE : SEQUENTIAL;
        }
        if (normalizedKind != null && DEFAULT_FREE_NON_ENGLISH_KINDS.contains(normalizedKind)) {
            if (blocksMerge(kindCode, doc)) {
                return SEQUENTIAL;
            }
            if (isEnglishSubject(subjectCode, doc)) {
                return SEQUENTIAL;
            }
            return FREE;
        }
        return SEQUENTIAL;
    }

    /**
     * Chuẩn hóa {@code config} snapshot phiên bản cũ (trước UNI-3146, chưa có khóa {@code navigationMode}) bằng chế độ
     * mặc định tương đương hành vi khi đó, để bài chưa đổi không bị báo sai là có thay đổi nhưng vẫn bắt được thay đổi thật.
     */
    public static JsonNode withEffectiveNavigationMode(JsonNode config, JsonNode parts, String fallbackKindCode) {
        if (config == null || !config.isObject() || config.hasNonNull("navigationMode")) {
            return config;
        }
        String kindCode = config.hasNonNull("kindCode") ? config.path("kindCode").asText() : fallbackKindCode;
        String timing = config.hasNonNull("timing") ? config.path("timing").asText() : null;
        int partCount = parts != null && parts.path("parts").isArray() ? parts.path("parts").size() : 0;
        ObjectNode normalized = ((ObjectNode) config).deepCopy();
        normalized.put("navigationMode", legacyDefaultNavigationMode(kindCode, timing, partCount));
        return normalized;
    }

    /** Biểu thức SQL tương đương {@link #withEffectiveNavigationMode}; cần 1 tham số {@code kindCode} dự phòng. */
    public static String withEffectiveNavigationModeSql(String configExpr, String partsExpr) {
        return "(CASE WHEN jsonb_typeof((" + configExpr + ")->'navigationMode') = 'string' THEN (" + configExpr + ") "
                + "ELSE jsonb_set((" + configExpr + "), '{navigationMode}', "
                + "CASE WHEN UPPER(COALESCE((" + configExpr + ")->>'kindCode', CAST(? AS text), '')) = 'THPTQG' "
                + "AND (((" + configExpr + ")->>'timing') = 'SHARED' "
                + "OR COALESCE(jsonb_array_length((" + partsExpr + ")->'parts'), 0) <= 1) "
                + "THEN '\"FREE\"'::jsonb ELSE '\"SEQUENTIAL\"'::jsonb END) END)";
    }

    /**
     * Trả về {@code true} khi bài thi có phần tự chọn (mọi kỳ thi và phạm vi đều chọn sau khi vào làm bài, UNI-3180).
     */
    public static boolean hasAfterStartChoice(ExamStructureDocument doc) {
        if (doc == null) {
            return false;
        }
        for (ExamPart part : doc.parts()) {
            if (part.codeSource() != null) {
                return true;
            }
            if (part.participation() != null && part.participation().mode() == ParticipationMode.CHOICE) {
                return true;
            }
            if (part.options() != null && !part.options().isEmpty()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Khóa gộp sang {@code FREE} với bài nhiều phần có phần tự chọn sau khi bắt đầu (UNI-3146, UNI-3180), trừ
     * {@code THPTQG} (như THPTQG Tin học: hỏi nhánh một lần ngay khi vào bài rồi mở hết phần). Bài 1 phần không có gì
     * để gộp.
     */
    public static boolean blocksMerge(String kindCode, ExamStructureDocument doc) {
        if (doc == null || doc.parts().size() <= 1) {
            return false;
        }
        if (THPTQG.equals(normalize(kindCode))) {
            return false;
        }
        return hasAfterStartChoice(doc);
    }

    public record Resolved(String timing, String navigationMode) {
    }

    /**
     * Chuẩn hóa và kiểm tra cặp {@code (timing, navigationMode)} từ yêu cầu tạo/sửa bài thi.
     *
     * <p>Chỉ áp dụng {@link #defaultNewExamNavigationMode} khi tạo bài mới ({@code baseNavigationMode == null}) và
     * client không gửi rõ {@code navigationMode}; nếu client gửi rõ {@code timing = PER_PART} trên bài nhiều phần thì
     * giữ {@code SEQUENTIAL} để cặp giá trị hợp lệ. Với bài đã tồn tại ({@code baseNavigationMode != null}), yêu cầu
     * cập nhật không gửi {@code navigationMode} sẽ giữ nguyên chế độ đã lưu (kể cả khi đổi phạm vi/môn/phần/năm/kiểu
     * dựng) và vẫn kiểm tra tính hợp lệ của cặp {@code (timing, navigationMode)} cùng {@link #blocksMerge}. Khi chế độ
     * hiệu lực là {@code FREE} trên bài từ 2 phần trở lên mà client bỏ trống {@code timing}, máy chủ tự chuyển
     * {@code timing = SHARED} (gộp một bài). Nếu client gửi rõ {@code FREE} kèm {@code PER_PART} trên bài nhiều phần,
     * hoặc gộp bài có phần tự chọn sau khi bắt đầu bị {@link #blocksMerge} khóa, máy chủ từ chối 422.
     */
    public static Resolved resolve(
            String kindCode,
            String subjectCode,
            ExamStructureDocument doc,
            String baseTiming,
            String baseNavigationMode,
            String requestedTiming,
            String requestedNavigationMode,
            AppMessages messages) {
        int partCount = doc == null ? 0 : doc.parts().size();
        String normReqTiming = normalize(requestedTiming);
        String normReqMode = normalize(requestedNavigationMode);
        if (normReqTiming != null && !TIMINGS.contains(normReqTiming)) {
            throw new BusinessRuleException(
                    ExamErrorCodes.NAVIGATION_INVALID, messages.get(ExamErrorCodes.NAVIGATION_INVALID));
        }
        if (normReqMode != null && !MODES.contains(normReqMode)) {
            throw new BusinessRuleException(
                    ExamErrorCodes.NAVIGATION_INVALID, messages.get(ExamErrorCodes.NAVIGATION_INVALID));
        }

        String effectiveMode;
        if (normReqMode != null) {
            effectiveMode = normReqMode;
        } else if (baseNavigationMode != null) {
            effectiveMode = baseNavigationMode;
        } else if (PER_PART.equals(normReqTiming) && partCount > 1) {
            effectiveMode = SEQUENTIAL;
        } else {
            effectiveMode = defaultNewExamNavigationMode(
                    kindCode, subjectCode, normReqTiming != null ? normReqTiming : baseTiming, doc);
        }

        String effectiveTiming;
        if (normReqTiming != null) {
            effectiveTiming = normReqTiming;
        } else if (FREE.equals(effectiveMode) && partCount > 1) {
            effectiveTiming = SHARED;
        } else {
            effectiveTiming = baseTiming != null ? baseTiming : PER_PART;
        }

        if (FREE.equals(effectiveMode) && PER_PART.equals(effectiveTiming) && partCount > 1) {
            throw new BusinessRuleException(
                    ExamErrorCodes.NAVIGATION_INVALID, messages.get(ExamErrorCodes.NAVIGATION_INVALID));
        }
        if (FREE.equals(effectiveMode) && blocksMerge(kindCode, doc)) {
            throw new BusinessRuleException(
                    ExamErrorCodes.MERGE_NOT_ALLOWED, messages.get(ExamErrorCodes.MERGE_NOT_ALLOWED));
        }
        return new Resolved(effectiveTiming, effectiveMode);
    }

    /** Xóa thời lượng từng phần khi chuyển bài sang chế độ đồng hồ chung ({@code SHARED}), tránh lỗi SHARED_PART_DURATION. */
    public static ExamStructureDocument clearPartDurations(ExamStructureDocument doc) {
        if (doc == null || doc.parts().isEmpty()) {
            return doc;
        }
        boolean anyDuration = doc.parts().stream().anyMatch(p -> p.durationMinutes() != null);
        if (!anyDuration) {
            return doc;
        }
        List<ExamPart> cleared = doc.parts().stream()
                .map(p -> new ExamPart(
                        p.id(),
                        p.order(),
                        p.name(),
                        null,
                        p.questionCount(),
                        p.questionCountOnPaper(),
                        p.questionCountRequired(),
                        p.participation(),
                        p.maxPoints(),
                        p.sections(),
                        p.options(),
                        p.subjectPool(),
                        p.codeSource(),
                        p.displaySegments()))
                .toList();
        return new ExamStructureDocument(cleared, doc.examQuotas());
    }

    /** Tổng thời lượng các phần (chỉ tính số dương); trả {@code null} nếu không có phần nào đặt thời lượng. */
    public static Integer sumPartDurations(ExamStructureDocument doc) {
        if (doc == null || doc.parts().isEmpty()) {
            return null;
        }
        int total = 0;
        boolean seen = false;
        for (ExamPart part : doc.parts()) {
            if (part.durationMinutes() != null && part.durationMinutes() > 0) {
                total += part.durationMinutes();
                seen = true;
            }
        }
        return seen ? total : null;
    }

    private static boolean isEnglishSubject(String subjectCode, ExamStructureDocument doc) {
        String normalizedSubject = normalize(subjectCode);
        if (normalizedSubject != null) {
            return ENGLISH_SUBJECT_CODE.equals(normalizedSubject);
        }
        if (doc == null || doc.parts().isEmpty()) {
            return false;
        }
        boolean sawSubject = false;
        for (ExamPart part : doc.parts()) {
            for (ExamSection section : part.sections()) {
                String sectionSubject = normalize(section.subjectCode());
                if (sectionSubject != null) {
                    sawSubject = true;
                    if (!ENGLISH_SUBJECT_CODE.equals(sectionSubject)) {
                        return false;
                    }
                }
            }
        }
        return sawSubject;
    }

    private static String normalize(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return raw.trim().toUpperCase(Locale.ROOT);
    }
}
