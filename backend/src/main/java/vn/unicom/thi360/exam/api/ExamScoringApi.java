package vn.unicom.thi360.exam.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import vn.unicom.thi360.exam.spi.ScoringRule;
import vn.unicom.thi360.exam.spi.ScoringSettings;

/** Hợp đồng HTTP của bước 3 "Thiết lập điểm" (UNI-1744 v2). */
public final class ExamScoringApi {

    private ExamScoringApi() {
    }

    @Schema(name = "ExamScoringSource", description = "Nguồn bài thi: mẫu, loại đề, phạm vi, môn")
    public record Source(
            String templateCode,
            String templateLabel,
            String kindCode,
            String kindName,
            String scope,
            String partCode,
            String subjectCode,
            Integer structureYear,
            boolean migrated) {
    }

    @Schema(name = "ExamScoringRuleTemplate", description = "Mẫu quy tắc chấm tái sử dụng (sửa một chỗ đổi mọi nơi dùng)")
    public record RuleTemplate(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String code,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String name,
            String nameEn,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String questionType,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ScoringRule rule,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "OFFICIAL, CONVENTION hoặc UNDEFINED")
            String status,
            String source,
            List<String> usedByKinds,
            long revision) {
    }

    @Schema(name = "ExamScoringKindDefault", description = "Một dòng trong bộ quy tắc mặc định của loại đề theo dạng câu")
    public record KindDefault(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String questionType,
            ScoringRule rule,
            String ruleTemplateCode,
            String ruleTemplateName,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "OFFICIAL, CONVENTION hoặc UNDEFINED")
            String status,
            String source,
            int usedByUnitCount,
            int overriddenUnitCount,
            long revision) {
    }

    @Schema(name = "ExamScoringOverride", description = "Một ghi đè ở cấp phần hoặc cấp môn theo dạng câu")
    public record Override(
            @NotNull @Schema(description = "PART hoặc SUBJECT") String scope,
            String partId,
            String subjectCode,
            @NotNull String questionType,
            @Valid ScoringRule rule,
            String ruleTemplateCode,
            @Schema(description = "PER_QUESTION hoặc PART_TOTAL") String inputMode,
            BigDecimal partTotal,
            @Schema(description = "OFFICIAL, CONVENTION hoặc UNDEFINED") String status,
            String source) {
    }

    @Schema(name = "ExamScoringIssue", description = "Vấn đề của biểu điểm; blocking chặn công bố điểm")
    public record Issue(String code, String cellKey, String field, boolean blocking, List<String> args) {
    }

    @Schema(name = "ExamScoringFingerprint", description = "Dấu vân tay cấu trúc của một ô điểm")
    public record Fingerprint(Integer questionCount, Integer unitsPerQuestion, Boolean omitted) {
    }

    @Schema(name = "ExamScoringUnit", description = "Một đơn vị (Môn hoặc Phần) ở cột trái bước 3")
    public record Unit(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String unitId,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "SUBJECT hoặc PART") String unitKind,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String name,
            List<String> subjectCodes,
            int questionCount,
            BigDecimal actualTotal,
            BigDecimal targetScale,
            boolean scaleMatch,
            boolean hasOverride,
            boolean needsReview,
            int missingRuleCount) {
    }

    @Schema(name = "ExamScoringBlockPoint", description = "Điểm thực tế của một khối khi ô PART_TOTAL giữ nguyên điểm khác nhau từng khối khớp tổng")
    public record BlockPoint(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String blockId,
            String blockName,
            int questionCount,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) BigDecimal pointsPerQuestion) {
    }

    @Schema(name = "ExamScoringCell", description = "Một dòng điểm cấp phần × dạng câu trong bảng điểm môn/phần đang chọn")
    public record Cell(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String cellKey,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String unitId,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String partId,
            String partName,
            Integer partOrder,
            String subjectCode,
            String optionId,
            String optionCode,
            String optionName,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String questionType,
            int requiredCount,
            int onPaperCount,
            Integer unitsPerQuestion,
            boolean omitted,
            boolean fromCluster,
            List<String> blockIds,
            ScoringRule effectiveRule,
            ScoringRule defaultRule,
            @Schema(description = "PART_OVERRIDE, SUBJECT_OVERRIDE, KIND_DEFAULT, EXAM_FALLBACK hoặc null")
            String level,
            String ruleTemplateCode,
            String ruleTemplateName,
            @Schema(description = "PER_QUESTION hoặc PART_TOTAL") String inputMode,
            BigDecimal partTotal,
            BigDecimal maxPerQuestion,
            BigDecimal cellMax,
            @Schema(description = "OFFICIAL, CONVENTION hoặc UNDEFINED") String status,
            String source,
            boolean overridden,
            boolean needsReview,
            Fingerprint fingerprint,
            Fingerprint previous,
            List<Issue> issues,
            List<BlockPoint> blockPoints) {
    }

    @Schema(name = "ExamScoringAutoChecks", description = "Kết quả kiểm tra tự động ở cột phải bước 3")
    public record AutoChecks(
            boolean scaleMatched,
            boolean questionCountMatched,
            boolean allTypesHaveRules,
            int conventionRuleCount,
            int undefinedRuleCount,
            int needsReviewCount,
            List<String> mismatchedUnitIds,
            boolean canCompleteStep3) {
    }

    @Schema(name = "ExamScoringResponse")
    public record Response(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID examId,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long revision,
            Source source,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "BY_SUBJECT hoặc BY_PART")
            String setupMode,
            List<KindDefault> kindDefaults,
            @Schema(description = "OFFICIAL, CONVENTION hoặc UNDEFINED") String kindDefaultsStatus,
            List<RuleTemplate> templates,
            List<Unit> units,
            List<Cell> cells,
            List<Override> overrides,
            ScoringRule examRule,
            ScoringSettings settings,
            AutoChecks checks,
            List<Issue> issues,
            BigDecimal examTotal,
            BigDecimal examTargetScale,
            boolean examComplete,
            boolean blocking,
            boolean hasOverrides) {
    }

    @Schema(name = "UpdateExamScoringRequest")
    public record UpdateRequest(
            @NotNull Long expectedRevision,
            @Valid ScoringRule examRule,
            @Valid @Size(max = 500) List<Override> overrides,
            @Size(max = 500) List<String> reviewedCellKeys,
            ScoringSettings settings) {
    }

    @Schema(name = "UpdateKindScoringDefaultRequest", description = "Cập nhật mặc định loại đề (hoặc mẫu dùng chung)")
    public record UpdateKindDefaultRequest(
            @Valid ScoringRule rule,
            String ruleTemplateCode,
            boolean updateSharedTemplate,
            @NotBlank @Schema(description = "OFFICIAL, CONVENTION hoặc UNDEFINED") String status,
            String source) {
    }

    @Schema(name = "CopyUnitScoringRequest", description = "Sao chép quy tắc ghi đè từ một môn/phần sang nhiều môn/phần khác")
    public record CopyUnitRequest(
            @NotNull Long expectedRevision,
            @NotBlank String sourceUnitId,
            @NotEmpty @Size(max = 50) List<String> targetUnitIds) {
    }

    @Schema(name = "RestoreExamScoringRequest", description = "Khôi phục mặc định cho toàn bài (EXAM), một môn/phần (UNIT) hoặc một dòng (CELL)")
    public record RestoreRequest(
            @NotNull Long expectedRevision,
            @NotNull @Schema(description = "EXAM, UNIT hoặc CELL") String scope,
            String targetId,
            @Schema(description = "false: chỉ xem trước các dòng sẽ đổi") boolean apply) {
    }

    @Schema(name = "ExamScoringRestoreChange", description = "Một ô sẽ đổi khi khôi phục mặc định")
    public record RestoreChange(
            String cellKey,
            String label,
            ScoringRule current,
            ScoringRule defaults,
            BigDecimal currentMax,
            BigDecimal defaultMax) {
    }

    @Schema(name = "ExamScoringRestoreResponse")
    public record RestoreResponse(List<RestoreChange> changes, boolean applied, Response scoring) {
    }

    @Schema(name = "ExamScoringTrialAnswer")
    public record TrialAnswer(
            String cellKey,
            String blockId,
            @Valid ScoringRule rule,
            Integer units,
            Integer correctUnits,
            Boolean blank,
            Integer correctSelected,
            Integer wrongSelected,
            Integer totalCorrect) {
    }

    @Schema(name = "ExamScoringTrialRequest", description = "Chấm thử quy tắc trực tiếp hoặc theo biểu điểm đang soạn/đã lưu")
    public record TrialRequest(
            @Valid UpdateRequest draft,
            @NotNull @Valid @Size(max = 500) List<TrialAnswer> answers) {
    }

    @Schema(name = "ExamScoringTrialLine")
    public record TrialLine(
            String cellKey,
            BigDecimal earned,
            BigDecimal max,
            String outcome,
            String reason,
            String level,
            ScoringRule rule) {
    }

    @Schema(name = "ExamScoringTrialResponse")
    public record TrialResponse(List<TrialLine> lines, BigDecimal total, BigDecimal max, String band) {
    }
}
