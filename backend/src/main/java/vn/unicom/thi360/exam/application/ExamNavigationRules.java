package vn.unicom.thi360.exam.application;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import vn.unicom.thi360.exam.api.ExamErrorCodes;
import vn.unicom.thi360.exam.domain.ExamPart;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;
import vn.unicom.thi360.exam.domain.ParticipationMode;
import vn.unicom.thi360.shared.api.BusinessRuleException;
import vn.unicom.thi360.shared.web.AppMessages;

/**
 * Quy tắc xác định và kiểm tra chế độ tính giờ ({@code PER_PART} | {@code SHARED}) và chế độ điều hướng
 * ({@code SEQUENTIAL} | {@code FREE}) cấp bài thi (UNI-3146).
 */
public final class ExamNavigationRules {

    public static final String SEQUENTIAL = "SEQUENTIAL";
    public static final String FREE = "FREE";
    public static final String PER_PART = "PER_PART";
    public static final String SHARED = "SHARED";

    private static final Set<String> TIMINGS = Set.of(PER_PART, SHARED);
    private static final Set<String> MODES = Set.of(SEQUENTIAL, FREE);
    private static final Set<String> AFTER_START_KINDS = Set.of("HSA", "QDA", "BCA");

    private ExamNavigationRules() {
    }

    /** Mặc định giữ nguyên hành vi hiện tại: THPTQG (SHARED hoặc tối đa 1 phần) dùng FREE, các kỳ khác SEQUENTIAL. */
    public static String defaultNavigationMode(String kindCode, String timing, int partCount) {
        if (kindCode != null
                && "THPTQG".equalsIgnoreCase(kindCode.trim())
                && (SHARED.equals(timing) || partCount <= 1)) {
            return FREE;
        }
        return SEQUENTIAL;
    }

    /** HSA, QDA, BCA (Toàn bài): học viên chọn nhánh khi tới phần tự chọn trong lúc làm bài, không chọn trước khi bắt đầu. */
    private static boolean isAfterStartKind(String kindCode) {
        return kindCode != null && AFTER_START_KINDS.contains(kindCode.trim().toUpperCase(Locale.ROOT));
    }

    /**
     * Trả về {@code true} khi bài thi có phần tự chọn mở sau khi hoàn thành phần trước (HSA/QDA/BCA Toàn bài):
     * khớp điều kiện {@code AttemptPathResolver.classifyPart}, không thể gộp thành một bài ({@code FREE}).
     */
    public static boolean hasAfterStartChoice(String kindCode, String scope, ExamStructureDocument doc) {
        if (kindCode == null || scope == null || doc == null) {
            return false;
        }
        if (!"FULL".equalsIgnoreCase(scope.trim())
                || !isAfterStartKind(kindCode)) {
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

    public record Resolved(String timing, String navigationMode) {
    }

    /**
     * Chuẩn hóa và kiểm tra cặp {@code (timing, navigationMode)} từ yêu cầu tạo/sửa bài thi.
     *
     * <p>Nếu client chỉ gửi {@code navigationMode = FREE} mà bỏ trống {@code timing} trên bài từ 2 phần trở lên,
     * máy chủ tự chuyển {@code timing = SHARED} (gộp một bài). Nếu client gửi rõ {@code FREE} kèm {@code PER_PART}
     * trên bài nhiều phần, hoặc gộp bài có lựa chọn sau khi bắt đầu (HSA/QDA/BCA Toàn bài), máy chủ từ chối 422.
     */
    public static Resolved resolve(
            String kindCode,
            String scope,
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

        String effectiveMode = normReqMode != null
                ? normReqMode
                : (baseNavigationMode != null
                        ? baseNavigationMode
                        : defaultNavigationMode(kindCode, normReqTiming != null ? normReqTiming : baseTiming, partCount));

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
        if (FREE.equals(effectiveMode) && hasAfterStartChoice(kindCode, scope, doc)) {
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

    private static String normalize(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return raw.trim().toUpperCase(Locale.ROOT);
    }
}
