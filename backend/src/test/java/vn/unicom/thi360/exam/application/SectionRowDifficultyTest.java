package vn.unicom.thi360.exam.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import vn.unicom.thi360.exam.domain.Exam;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;
import vn.unicom.thi360.exam.domain.solver.PathResult;
import vn.unicom.thi360.exam.domain.solver.SectionOnPath;
import vn.unicom.thi360.exam.domain.solver.SolvePath;
import vn.unicom.thi360.exam.domain.solver.SolveStatus;

/** FTM R-16: every branch of the row and subject difficulty rule, on counts. */
class SectionRowDifficultyTest {
    private final ObjectMapper mapper = new ObjectMapper();

    // ---- R-16a: the rows never exceed the subject ----------------------------------------------------------

    @Test
    void rowsAboveTheSubjectAreReportedPerLevel() throws Exception {
        assertThat(find(10, matrix("NB=4,TH=6"), row(5, matrix("NB=5")), row(5, null))).containsExactly("NB 4 5");
        assertThat(find(10, matrix("NB=4,TH=6"), row(4, matrix("NB=4")), row(6, null))).isEmpty();
    }

    @Test
    void baCaseAllEasyRowsUnderAnAllHardSubjectReportsBothLevels() throws Exception {
        assertThat(find(50, matrix("VDC=50"), row(5, matrix("NB=5")), row(5, matrix("NB=5")), row(5, matrix("NB=5")),
                row(10, matrix("NB=5")), set(5, 5, matrix("NB=5"))))
                .containsExactlyInAnyOrder("VDC 50 0", "NB 0 25");
    }

    @Test
    void oldSp2eLiteratureRowsAreSummedAcrossTheirFourSets() throws Exception {
        assertThat(find(30, matrix("NB=9,TH=12,VD=9"), set(1, 8, matrix("NB=4,TH=4")), set(1, 8, matrix("NB=4,TH=4")),
                set(1, 7, matrix("NB=2,VD=5")), set(1, 7, null))).containsExactly("NB 9 10");
    }

    // ---- R-16b: every row declares ------------------------------------------------------------------------

    @Test
    void whenEveryRowDeclaresEachLevelMustBeEqual() throws Exception {
        assertThat(find(10, matrix("NB=6,TH=4"), row(5, matrix("NB=5")), row(5, matrix("TH=4,NB=1")))).isEmpty();
        assertThat(find(10, matrix("NB=6,TH=4"), row(5, matrix("NB=4")), row(5, matrix("TH=4"))))
                .containsExactly("NB 6 4");
        assertThat(find(10, matrix("NB=6,TH=4"), row(5, matrix("NB=4")), row(5, null))).as("one row open").isEmpty();
    }

    @Test
    void essayRowsParticipateInDifficultyChecks() throws Exception {
        String essay = "{\"id\":\"" + UUID.randomUUID() + "\",\"questionType\":\"ESSAY\",\"questionCount\":5,"
                + "\"matrix\":" + matrix("VDC=5") + "}";
        assertThat(find(10, matrix("NB=5,VDC=5"), row(5, matrix("NB=5")), essay)).isEmpty();
        assertThat(find(5, matrix("NB=5"), row(5, matrix("NB=5")), essay)).containsExactly("VDC 0 5");
        assertThat(find(5, matrix("NB=5"), essay)).containsExactlyInAnyOrder("NB 5 0", "VDC 0 5");
        String legacyFlag = essay.replace("{\"id\"", "{\"omitted\":true,\"id\"");
        assertThat(find(5, matrix("NB=5"), row(5, matrix("NB=5")), legacyFlag)).containsExactly("VDC 0 5");
    }

    // ---- R-16c and the meaning of "declared" ---------------------------------------------------------------

    @Test
    void aSideThatDeclaresNothingHasNoIssue() throws Exception {
        assertThat(find(10, null, row(10, matrix("NB=10")))).isEmpty();
        assertThat(find(10, matrix("NB=0,TH=0"), row(10, matrix("NB=10")))).isEmpty();
        assertThat(find(10, matrix("NB=10"), row(10, null))).isEmpty();
        assertThat(find(10, matrix("NB=10"), row(10, matrix("TH=0")))).isEmpty();
    }

    @Test
    void aCompleteSubjectCapsItsEmptyAndZeroLevelsAtZero() throws Exception {
        assertThat(find(10, matrix("NB=10"), row(5, matrix("TH=2")), row(5, null))).containsExactly("TH 0 2");
        assertThat(find(10, matrix("NB=10,TH=0"), row(5, matrix("TH=2")), row(5, null))).containsExactly("TH 0 2");
    }

    @Test
    void anIncompleteSubjectLeavesItsEmptyAndZeroLevelsUncappedUntilEveryRowDeclares() throws Exception {
        assertThat(find(10, matrix("NB=4,TH=0"), row(5, matrix("TH=5")), row(5, null))).isEmpty();
        assertThat(find(10, matrix("NB=4"), row(5, matrix("NB=5")), row(5, null))).containsExactly("NB 4 5");
        assertThat(find(10, matrix("NB=4"), row(5, matrix("TH=5")), row(5, matrix("VD=5"))))
                .as("every level must be equal once every row declares")
                .containsExactlyInAnyOrder("NB 4 0", "TH 0 5", "VD 0 5");
        assertThat(find(50, matrix("NB=0,TH=40"), row(50, matrix("NB=5,TH=40")))).containsExactly("NB 0 5");
        assertThat(find(50, matrix("TH=40"), row(50, matrix("NB=5,TH=40")))).containsExactly("NB 0 5");
    }

    // ---- counts -------------------------------------------------------------------------------------------

    @Test
    void percentagesBecomeCountsWithTheRoundingOfTheSolver() throws Exception {
        // 33, 33, 34 percent of 10 questions is 3, 3, 4.
        assertThat(find(10, percent("NB=33,TH=33,VD=34"), row(10, matrix("NB=3,TH=3,VD=4")))).isEmpty();
        assertThat(find(10, percent("NB=33,TH=33,VD=34"), row(10, matrix("NB=4,TH=3,VD=3"))))
                .containsExactlyInAnyOrder("NB 3 4", "VD 4 3");
        assertThat(find(10, matrix("NB=5,TH=5"), row(4, percent("NB=50,TH=50")), row(6, percent("NB=50,TH=50")))).isEmpty();
    }

    @Test
    void percentagesThatDoNotAddUpTakeNoPart() throws Exception {
        assertThat(find(10, percent("NB=60"), row(10, matrix("TH=10")))).isEmpty();
        assertThat(find(10, matrix("NB=10"), row(5, percent("TH=50")), row(5, matrix("NB=5")))).isEmpty();
    }

    @Test
    void combinedMatricesCountTheirDifficultyColumn() throws Exception {
        assertThat(find(10, combined("G11/NB=3,G12/NB=3,G12/TH=4"), row(10, combined("G10/NB=6,G12/TH=4")))).isEmpty();
        assertThat(find(10, combined("G11/NB=3,G12/NB=3,G12/TH=4"), row(10, matrix("NB=7,TH=3"))))
                .containsExactlyInAnyOrder("NB 6 7", "TH 4 3");
    }

    @Test
    void theRemainderRowTakesWhatTheOthersLeave() throws Exception {
        assertThat(find(10, matrix("NB=5,TH=5"), row(4, matrix("TH=4")), row(null, percent("NB=100"))))
                .containsExactlyInAnyOrder("NB 5 6", "TH 5 4");
    }

    @Test
    void enforcementDoesNotMatterButTheBasisDoes() throws Exception {
        String reference = "{\"difficultyEnforcement\":\"REFERENCE\",\"gradeEnforcement\":\"REFERENCE\",";
        assertThat(find(10, matrix("NB=10").replaceFirst("\\{", reference),
                row(10, matrix("TH=10").replaceFirst("\\{", reference)))).containsExactlyInAnyOrder("NB 10 0", "TH 0 10");
        for (String basis : List.of("POINTS", "PROMPT")) {
            String other = "{\"basis\":\"" + basis + "\",";
            assertThat(find(10, matrix("NB=10").replaceFirst("\\{", other), row(10, matrix("TH=10")))).isEmpty();
            assertThat(find(10, matrix("NB=10"), row(10, matrix("TH=10").replaceFirst("\\{", other)))).isEmpty();
        }
    }

    // ---- where sections live --------------------------------------------------------------------------------

    @Test
    void poolSectionsAndOptionSectionsFollowTheSameRule() throws Exception {
        String open = section(null, matrix("NB=17"), row(17, matrix("TH=17")));
        String fixed = section(17, matrix("NB=17"), row(17, matrix("TH=17")));
        assertThat(levels("{\"parts\":[{\"id\":\"p\",\"options\":[{\"id\":\"o\",\"kind\":\"SUBJECT_CHOICE\","
                + "\"countsByPick\":[17,16],\"sections\":[" + open + "]}]}]}")).containsExactlyInAnyOrder("NB 17 0", "TH 0 17");
        assertThat(levels("{\"parts\":[{\"id\":\"p\",\"subjectPool\":[" + fixed + "]}]}"))
                .containsExactlyInAnyOrder("NB 17 0", "TH 0 17");
        assertThat(levels("{\"parts\":[{\"id\":\"p\",\"sections\":[" + open + "]}]}")).as("no known count").isEmpty();
    }

    // ---- the issue of the check -----------------------------------------------------------------------------

    @Test
    void theCheckReportsOneIssuePerLevelAtTheSubject() throws Exception {
        ExamStructureDocument document = document("{\"parts\":[{\"id\":\"p\",\"questionCount\":10,\"sections\":["
                + section(10, matrix("NB=10"), row(10, matrix("TH=10"))) + "]}]}");
        List<ObjectNode> issues = issues("STANDARD", document);
        assertThat(issues).extracting(issue -> issue.path("difficultyCode").asText()).containsExactlyInAnyOrder("NB", "TH");
        ObjectNode first = issues.stream().filter(issue -> "NB".equals(issue.path("difficultyCode").asText()))
                .findFirst().orElseThrow();
        assertThat(first.path("group").asText()).isEqualTo("MATRIX");
        assertThat(first.path("severity").asText()).isEqualTo("ERROR");
        assertThat(first.path("dimension").asText()).isEqualTo("DIFFICULTY");
        assertThat(first.path("sectionId").asText()).isEqualTo("s");
        assertThat(first.path("subjectCode").asText()).isEqualTo("VAN");
        assertThat(first.path("blockId").isNull()).isTrue();
        assertThat(first.path("required").asInt()).isEqualTo(10);
        assertThat(first.path("available").asInt()).isZero();
        assertThat(issues).extracting(issue -> issue.path("key").asText()).doesNotHaveDuplicates();
        assertThat(issues("REVIEW", document)).as("a review exam keeps its own screen").isEmpty();
    }

    @Test
    void percentRowsResolveTheirDenominatorsInOrderAndIgnoreIncompleteTotals() throws Exception {
        assertThat(find(9, matrix("NB=5,TH=4"),
                percentRow("50", percent("NB=100")),
                percentRow("50", percent("TH=100")))).isEmpty();
        assertThat(find(9, matrix("NB=5,TH=4"),
                percentRow("50", percent("TH=100")),
                percentRow("50", percent("NB=100"))))
                .containsExactlyInAnyOrder("NB 5 4", "TH 4 5");
        assertThat(find(9, matrix("NB=5,TH=4"),
                percentRow("50", percent("NB=100")),
                percentRow("40", percent("TH=100")))).isEmpty();
        assertThat(find(9, matrix("NB=5,TH=4"),
                percentRow("60", percent("NB=100")),
                percentRow("50", percent("TH=100")))).isEmpty();
    }

    @Test
    void fractionalSubjectPercentagesEnforceRowDifficultyCap() throws Exception {
        String subject = percent("NB=10,TH=42.5,VD=35,VDC=12.5");
        assertThat(find(40, subject, row(18, matrix("TH=18")), row(22, null)))
                .containsExactly("TH 17 18");
        assertThat(find(40, subject, row(17, matrix("TH=17")), row(23, null)))
                .isEmpty();
    }

    private List<ObjectNode> issues(String buildMode, ExamStructureDocument document) {
        Exam exam = new Exam(UUID.randomUUID(), "EXAM", "Exam", UUID.randomUUID(), "FULL", "SHARED", 60, null, "RAW",
                Instant.EPOCH, UUID.randomUUID());
        ReflectionTestUtils.setField(exam, "buildMode", buildMode);
        var path = SolvePath.of(0, List.of(new SectionOnPath("VAN", "s", 10, null, List.of())));
        return new ExamCheckRules(mapper, exam, document)
                .path(new PathResult(path, SolveStatus.VALID, null, null, null, List.of(), List.of(), null)).stream()
                .filter(issue -> SectionRowDifficulty.CODE.equals(issue.path("code").asText())).toList();
    }

    private List<String> find(Integer count, String matrix, String... rows) throws Exception {
        return levels("{\"parts\":[{\"id\":\"p\",\"sections\":[" + section(count, matrix, rows) + "]}]}");
    }

    private List<String> levels(String document) throws Exception {
        return SectionRowDifficulty.find(document(document)).stream()
                .map(found -> found.difficultyCode() + " " + found.subject() + " " + found.rows()).toList();
    }

    private ExamStructureDocument document(String json) throws Exception {
        return mapper.readValue(json, ExamStructureDocument.class);
    }

    private static String section(Integer count, String matrix, String... rows) {
        return "{\"id\":\"s\",\"subjectCode\":\"VAN\",\"questionCount\":" + count + ",\"matrix\":" + matrix
                + ",\"blocks\":[" + String.join(",", rows) + "]}";
    }

    private static String row(Integer count, String matrix) {
        return "{\"id\":\"" + UUID.randomUUID() + "\",\"questionType\":\"SINGLE_CHOICE\",\"questionCount\":" + count
                + ",\"matrix\":" + matrix + "}";
    }

    private static String percentRow(String percent, String matrix) {
        return "{\"id\":\"" + UUID.randomUUID() + "\",\"questionType\":\"SINGLE_CHOICE\",\"questionPercent\":"
                + percent + ",\"matrix\":" + matrix + "}";
    }

    private static String set(int sets, int size, String matrix) {
        return "{\"id\":\"" + UUID.randomUUID() + "\",\"questionType\":\"QUESTION_SET\",\"childAnswerType\":\"SINGLE_CHOICE\","
                + "\"setCount\":" + sets + ",\"setSize\":" + size + ",\"matrix\":" + matrix + "}";
    }

    private static String matrix(String values) {
        return separate("COUNT", values);
    }

    private static String percent(String values) {
        return separate("PERCENT", values);
    }

    private static String separate(String unit, String values) {
        return "{\"mode\":\"SEPARATE\",\"unit\":\"" + unit + "\",\"byDifficulty\":["
                + String.join(",", Arrays.stream(values.split(",")).map(value -> value.split("="))
                        .map(value -> "{\"code\":\"" + value[0] + "\",\"value\":" + value[1] + "}").toList()) + "]}";
    }

    private static String combined(String values) {
        return "{\"mode\":\"COMBINED\",\"unit\":\"COUNT\",\"cells\":["
                + String.join(",", Arrays.stream(values.split(",")).map(value -> value.split("[/=]"))
                        .map(value -> "{\"gradeCode\":\"" + value[0] + "\",\"difficultyCode\":\"" + value[1]
                                + "\",\"value\":" + value[2] + "}").toList()) + "]}";
    }
}
