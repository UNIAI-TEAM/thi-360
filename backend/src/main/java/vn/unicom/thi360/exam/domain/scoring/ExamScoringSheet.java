package vn.unicom.thi360.exam.domain.scoring;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import vn.unicom.thi360.exam.spi.ScoringRule;
import vn.unicom.thi360.exam.spi.ScoringSettings;
import vn.unicom.thi360.questionbank.spi.QuestionType;

/**
 * Biểu điểm của một bài thi (UNI-1744 v2): chỉ lưu các ghi đè ở cấp môn hoặc cấp phần theo dạng câu hỏi, trạng thái
 * rà soát khi bước 2 đổi cấu trúc ({@code tracks}), quy tắc chung dự phòng cho bài ôn tập/tự tạo ({@code examRule})
 * và khoảng xếp loại ({@code settings}). Bộ quy tắc mặc định theo (loại đề × dạng câu) nằm ở {@link ScoringCatalog}.
 *
 * <p>Thứ tự ưu tiên giải quy tắc: ghi đè cấp phần của môn &gt; ghi đè cấp phần &gt; ghi đè cấp môn &gt; mặc định loại
 * đề &gt; quy tắc chung của bài (nếu có). Không ghi đè xuống cấp dòng/câu.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties(ignoreUnknown = true)
public record ExamScoringSheet(
        Source source,
        ScoringRule examRule,
        List<Override> overrides,
        List<ReviewTrack> tracks,
        ScoringSettings settings) {

    public ExamScoringSheet {
        overrides = overrides == null ? List.of() : Collections.unmodifiableList(new ArrayList<>(overrides));
        tracks = tracks == null ? List.of() : Collections.unmodifiableList(new ArrayList<>(tracks));
        settings = settings == null ? ScoringSettings.defaults() : settings;
    }

    public static ExamScoringSheet empty() {
        return new ExamScoringSheet(null, null, List.of(), List.of(), ScoringSettings.defaults());
    }

    /** Phạm vi ghi đè trên bài thi: cấp môn hoặc cấp phần (của môn hoặc toàn phần). */
    public enum OverrideScope { PART, SUBJECT }

    /** Cách nhập điểm cho một ghi đè cấp phần: nhập điểm mỗi câu hoặc nhập tổng điểm phần (hệ thống chia đều). */
    public enum InputMode { PER_QUESTION, PART_TOTAL }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Source(String templateCode, String kindCode, String scope, String partCode, String subjectCode,
            Integer structureYear, Boolean migrated) {
    }

    /**
     * Một ghi đè trên bài thi. Khóa duy nhất = {@code (scope, partId, subjectCode, questionType)}.
     *
     * @param scope            {@code PART} hoặc {@code SUBJECT}
     * @param partId           mã phần (bắt buộc khi {@code PART}, null khi {@code SUBJECT})
     * @param subjectCode      mã môn (bắt buộc khi {@code SUBJECT}; có thể null khi {@code PART} áp cả phần gộp)
     * @param questionType     dạng câu hỏi (không bao giờ là {@code QUESTION_SET})
     * @param rule             quy tắc riêng; có thể null nếu tham chiếu {@code ruleTemplateCode}
     * @param ruleTemplateCode mã mẫu quy tắc dùng lại (nếu ghi đè chọn từ mẫu dùng chung)
     * @param inputMode        {@code PER_QUESTION} (mặc định) hoặc {@code PART_TOTAL}
     * @param partTotal        tổng điểm phần khi {@code inputMode == PART_TOTAL}
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Override(
            OverrideScope scope,
            String partId,
            String subjectCode,
            QuestionType questionType,
            ScoringRule rule,
            String ruleTemplateCode,
            InputMode inputMode,
            BigDecimal partTotal) {

        public String key() {
            return keyOf(scope, partId, subjectCode, questionType);
        }

        public static String keyOf(OverrideScope scope, String partId, String subjectCode, QuestionType questionType) {
            return (scope == null ? "" : scope.name()) + "|"
                    + (partId == null ? "" : partId) + "|"
                    + (subjectCode == null ? "" : subjectCode) + "|"
                    + (questionType == null ? "" : questionType.name());
        }

        public InputMode effectiveInputMode() {
            return inputMode == null ? InputMode.PER_QUESTION : inputMode;
        }
    }

    /** Theo dõi thay đổi cấu trúc từ bước 2 theo từng ô {@code (partId, subjectCode, questionType)}. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ReviewTrack(
            String partId,
            String subjectCode,
            QuestionType questionType,
            Boolean needsReview,
            Fingerprint fingerprint,
            Fingerprint previous) {

        public boolean isNeedsReview() {
            return Boolean.TRUE.equals(needsReview);
        }

        public String cellKey() {
            return cellKeyOf(partId, subjectCode, questionType);
        }

        public static String cellKeyOf(String partId, String subjectCode, QuestionType questionType) {
            return (partId == null ? "" : partId) + "|"
                    + (subjectCode == null ? "" : subjectCode) + "|"
                    + (questionType == null ? "" : questionType.name());
        }

        public ReviewTrack withReview(Fingerprint current, Fingerprint before) {
            return new ReviewTrack(partId, subjectCode, questionType, Boolean.TRUE, current, before);
        }

        public ReviewTrack clearReview(Fingerprint current) {
            return new ReviewTrack(partId, subjectCode, questionType, null, current, null);
        }
    }

    /** Dấu vân tay cấu trúc của một ô {@code (phần, môn, dạng câu)}: số câu, số ý mỗi câu, bỏ khỏi bài. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Fingerprint(Integer questionCount, Integer unitsPerQuestion, Boolean omitted) {
    }

    public Optional<Override> findOverride(OverrideScope scope, String partId, String subjectCode,
            QuestionType questionType) {
        return overrides.stream()
                .filter(o -> o.scope() == scope
                        && Objects.equals(o.partId(), partId)
                        && Objects.equals(o.subjectCode(), subjectCode)
                        && o.questionType() == questionType)
                .findFirst();
    }

    public Optional<ReviewTrack> findTrack(String partId, String subjectCode, QuestionType questionType) {
        return tracks.stream()
                .filter(t -> Objects.equals(t.partId(), partId)
                        && Objects.equals(t.subjectCode(), subjectCode)
                        && t.questionType() == questionType)
                .findFirst();
    }

    public ExamScoringSheet withOverrides(List<Override> next) {
        return new ExamScoringSheet(source, examRule, next, tracks, settings);
    }

    public ExamScoringSheet withTracks(List<ReviewTrack> next) {
        return new ExamScoringSheet(source, examRule, overrides, next, settings);
    }
}
