package vn.unicom.thi360.exam.api;
import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** OpenAPI shapes for the structured checker result. */
public final class ExamCheckApiModels {
    private ExamCheckApiModels() { }

    @Schema(name = "ExamIssueLocation")
    public record Location(String partId, String sectionId, String blockId, Integer slotIndex,
                           Integer childPosition, String pathId) { }
    @Schema(name = "ExamSectionState")
    public record SectionState(String partId, String sectionId, String subjectCode,
            @Schema(allowableValues = {"INCOMPLETE", "CHECKED", "NEEDS_CHECK"}) String state) { }
    @Schema(name = "ExamIssueTarget", description = "Where a TSA issue points: blockId a row that takes questions,"
            + " rowId a topic-matrix row, position a child position of a set")
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Target(String partId, String sectionId, String blockId, String rowId, Integer position) { }
    @Schema(name = "ExamIssueMessage", description = "Message of a TSA issue in both languages, written by the check")
    public record Message(String vi, String en) { }
    @Schema(name = "ExamCheckIssue")
    public record Issue(String key, String code, String severity, String group, String partId,
                        String partName, String sectionId, String subjectCode, String blockId,
                        String blockName, String optionId, String gradeCode, String difficultyCode,
                        String dimension, String competencyCode, String answerType, Integer subjectCount,
                        BigDecimal required, BigDecimal available, Long timeLimitSeconds, List<String> questionCodes,
                        BigDecimal excludedPoints, Location location, List<String> affectedCodes,
                        @Schema(description = "MAPID rule (UNI-2758) the issue names; the web scrolls to mapid-rule-<ruleId>")
                        String ruleId,
                        @Schema(description = "Every rule of a MAPID_RULE_CONFLICT, in declaration order")
                        List<String> ruleIds,
                        @Schema(description = "Kind of a MAPID_RULE_CONFLICT")
                        String conflictKind,
                        @Schema(description = "Node ids of the rule a shortage names")
                        List<String> nodeIds,
                        @Schema(description = "Whole sets the group needs (set-unit shortage of a SOURCE rule)")
                        Long requiredSets,
                        @Schema(description = "Whole sets the source holds for the group")
                        Long availableSets,
                        @Schema(description = "Single questions of the subject that match the group's source nodes")
                        Long availableSingles,
                        @JsonInclude(JsonInclude.Include.NON_NULL)
                        @Schema(requiredMode = Schema.RequiredMode.NOT_REQUIRED, description = "Topic-matrix row a TSA issue names")
                        String rowId,
                        @JsonInclude(JsonInclude.Include.NON_NULL)
                        @Schema(requiredMode = Schema.RequiredMode.NOT_REQUIRED, description = "Rows that share the source of a SHARED_SOURCE_SHORTAGE, in row order")
                        List<String> blockIds,
                        @JsonInclude(JsonInclude.Include.NON_NULL)
                        @Schema(requiredMode = Schema.RequiredMode.NOT_REQUIRED, description = "Required topic-matrix rows that share the source of a TOPIC_CELL_SHORTAGE, in table order")
                        List<String> rowIds,
                        @JsonInclude(JsonInclude.Include.NON_NULL)
                        @Schema(requiredMode = Schema.RequiredMode.NOT_REQUIRED, description = "Value a set child of SET_REJECTED_AT_POSITION must have (raw code)")
                        String expected,
                        @JsonInclude(JsonInclude.Include.NON_NULL)
                        @Schema(requiredMode = Schema.RequiredMode.NOT_REQUIRED, description = "Value the set child of SET_REJECTED_AT_POSITION has (raw code); absent when none")
                        String actual,
                        @JsonInclude(JsonInclude.Include.NON_NULL)
                        @Schema(requiredMode = Schema.RequiredMode.NOT_REQUIRED)
                        Target target,
                        @JsonInclude(JsonInclude.Include.NON_NULL)
                        @Schema(requiredMode = Schema.RequiredMode.NOT_REQUIRED)
                        Message message) { }
    @Schema(name = "ExamCheckGroup")
    public record Group(String group, String status, List<Issue> issues) { }
    @Schema(name = "ExamCheckChoice")
    public record Choice(String partId, String optionId, String kind, String code, String name) { }
    @Schema(name = "ExamCheckDimension")
    public record Dimension(String code, @Schema(format = "decimal") BigDecimal required) { }
    @Schema(name = "ExamCheckCell")
    public record Cell(String gradeCode, String difficultyCode, @Schema(format = "decimal") BigDecimal required) { }
    @Schema(name = "ExamCheckRequirement")
    public record Requirement(String mode, List<Cell> cells, List<Dimension> byGrade,
                              List<Dimension> byDifficulty, List<Dimension> byCompetency) { }
    @Schema(name = "ExamCheckBlock")
    public record Block(String partId, String partName, Integer partOrder, String sectionId,
                        String subjectCode, String optionId, String blockId, String blockName,
                        String questionType, int required, Integer setCount, Integer setSize,
                        Long available, Long availableSets, Requirement requirement, String result, List<Issue> issues) { }
    /**
     * {@code key}, {@code operator}, {@code answerFormats} only on a list that has terms (plan B1 "Khóa của mục"):
     * {@code key} on every row, {@code operator} only on an {@code AT_LEAST} row, {@code answerFormats} only when not
     * empty; a list without terms carries none of them.
     */
    @Schema(name = "ExamCheckAnswerQuota")
    public record AnswerQuota(String answerType, int required, Integer achieved,
            @JsonInclude(JsonInclude.Include.NON_NULL)
            @Schema(requiredMode = Schema.RequiredMode.NOT_REQUIRED, description = "Identity of the item: the answer type, then the sorted formats in braces")
            String key,
            @JsonInclude(JsonInclude.Include.NON_NULL)
            @Schema(requiredMode = Schema.RequiredMode.NOT_REQUIRED, allowableValues = {"AT_LEAST"})
            String operator,
            @JsonInclude(JsonInclude.Include.NON_NULL)
            @Schema(requiredMode = Schema.RequiredMode.NOT_REQUIRED)
            List<String> answerFormats) {
        public AnswerQuota(String answerType, int required, Integer achieved) {
            this(answerType, required, achieved, null, null, null);
        }
    }
    @Schema(name = "ExamCheckSubjectDimension")
    public record SubjectDimension(String code, @Schema(format = "decimal") BigDecimal required,
                                   @Schema(format = "decimal") BigDecimal achieved) { }
    @Schema(name = "ExamCheckSubject")
    public record Subject(String sectionId, String subjectCode, String optionId, Integer questionCount,
                          List<AnswerQuota> answerQuotas, List<SubjectDimension> byGrade,
                          List<SubjectDimension> byDifficulty) { }
    @Schema(name = "ExamCheckSelection")
    public record Selection(List<String> subjectCodes, List<Integer> counts, String result, List<Issue> issues) { }
    @Schema(name = "ExamCheckPath")
    public record Path(String pathId, List<Choice> choices, String result, List<String> partIds,
                       int totalQuestions, int totalMinutes, BigDecimal totalPoints, List<Block> blocks,
                       List<Subject> subjects, List<Selection> selections, List<Issue> issues) { }
    @Schema(name = "ExamCheckResult")
    public record Result(UUID examId, Instant checkedAt, double durationSeconds, long timeLimitSeconds,
                         boolean stale, String invalidReason, String status, int issueCount, List<Path> paths,
                         List<Group> groups, int partCount, BigDecimal totalPoints, int printedQuestions,
                         BigDecimal maxScore, @Schema(types = {"array", "null"}) List<SectionState> sectionStates,
                         @Schema(description = "Nhóm Thông tin bán, tính lúc đọc từ bản làm việc; không nằm trong groups[]"
                                 + " và không lưu vào kết quả kiểm tra", requiredMode = Schema.RequiredMode.NOT_REQUIRED)
                         ExamListingCheckResult listingCheck) { }
    @Schema(name = "ExamCheckRun")
    public record Run(UUID runId, String state, Result result, String errorCode) { }
}
