package vn.unicom.thi360.exam.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.catalog.spi.CatalogItemView;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.exam.domain.ExamStructureOps;
import vn.unicom.thi360.exam.domain.Exam;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;
import vn.unicom.thi360.exam.domain.ExamTemplate;
import vn.unicom.thi360.exam.domain.solver.SolverLimits;
import vn.unicom.thi360.questionbank.spi.QuestionAttachmentPort;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort.Candidate;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort.Unit;
import vn.unicom.thi360.questionbank.spi.QuestionType;

/** BE-20 rows 1 to 4 and 8 to 9: row locks (H42), omitted groups (H43) and the scale rule (H49) on fake templates. */
class ExamCheckRowLockTests {
    private static final UUID KIND = UUID.randomUUID();
    private static final UUID SUBJECT_ITEM = UUID.randomUUID();

    private final ObjectMapper mapper = new ObjectMapper();
    private final Clock clock = Clock.fixed(Instant.parse("2026-11-18T10:00:00Z"), ZoneOffset.UTC);
    private final CatalogLookup catalog = mock(CatalogLookup.class);
    private final QuestionSourcePort source = mock(QuestionSourcePort.class);
    private final ExamTemplateService templates = mock(ExamTemplateService.class);
    private final Map<String, UUID> subjects = new HashMap<>();
    private final Map<UUID, List<Candidate>> candidates = new HashMap<>();
    private final SolverLimits limits = SolverLimits.defaults();

    // ---- rows 1 and 2: BLOCK_COUNT_LOCKED ------------------------------------------------------------------

    /** Part 1 of an H-SCA-like template: 20 single choice and 5 multiple choice, then a 3 x 4 set row. */
    private static final String ROWS = """
            {"parts":[{"id":"p1","name":"Part 1","questionCount":37,"sections":[
              {"id":"s1","subjectCode":"TOAN","questionCount":37,"blocks":[
                {"id":"b-single","name":"Single","templateGroupCode":"G1","questionType":"SINGLE_CHOICE","questionCount":20},
                {"id":"b-multi","name":"Multi","templateGroupCode":"G2","questionType":"MULTIPLE_CHOICE","questionCount":5},
                {"id":"b-set","name":"Set","templateGroupCode":"G3","questionType":"QUESTION_SET",
                 "childAnswerType":"SINGLE_CHOICE","setCount":3,"setSize":4}]}]}]}
            """;

    private ExamCheckRules rules(String exam, String omittedLocked) throws Exception {
        return new ExamCheckRules(mapper, exam(1), document(exam), Map.of(), Map.of(),
                new ExamCheckRules.TemplateFacts(null, omittedLocked == null ? null : document(omittedLocked)));
    }

    @Test
    void changingRowCountsSetsTypesOrAddingRemovingRowsIsNotLockedByTemplate() throws Exception {
        templateWith(false, ROWS);
        String edited = ROWS.replace("\"questionCount\":20", "\"questionCount\":22")
                .replace("\"MULTIPLE_CHOICE\",\"questionCount\":5", "\"SHORT_ANSWER\",\"questionCount\":3")
                .replace("\"setCount\":3", "\"setCount\":4")
                .replace("\"setSize\":4", "\"setSize\":5");
        Exam subject = scopedExam("SUBJECT", "T");
        var facts = new ExamCheckTemplateFacts(catalog, templates, mapper).of(subject);
        assertThat(facts.omittedLockedTemplate()).isNull();
        var rules = new ExamCheckRules(mapper, subject, document(edited), Map.of(), Map.of(), facts);
        assertThat(codes(rules.common())).doesNotContain("STRUCTURE_COUNT_LOCKED", "BLOCK_COUNT_LOCKED");
    }

    // ---- row 4: OMITTED_BLOCK_LOCKED -----------------------------------------------------------------------

    private static final String WRITING = """
            {"parts":[{"id":"p1","name":"Reading","questionCount":20,"sections":[
              {"id":"s1","subjectCode":"VAN","questionCount":20,"blocks":[
                {"id":"b-read","name":"Read","templateGroupCode":"R","questionType":"SINGLE_CHOICE","questionCount":20}]}]},
             {"id":"p2","name":"Writing","questionCount":0,"sections":[
              {"id":"s2","subjectCode":"VAN","questionCount":0,"blocks":[
                {"id":"b-write","name":"Write","templateGroupCode":"W","questionType":"ESSAY","questionCount":1,
                 "requiredPointsPerQuestion":30,"omitted":true}]}]}]}
            """;

    @Test
    void turningAnOmittedGroupBackOnIsNeverLockedByTemplate() throws Exception {
        String reenabled = WRITING.replace("\"omitted\":true", "\"omitted\":false");
        assertThat(codes(rules(reenabled, WRITING).common())).doesNotContain("OMITTED_BLOCK_LOCKED");
        assertThat(codes(rules(reenabled, null).common())).doesNotContain("OMITTED_BLOCK_LOCKED");
        assertThat(codes(rules(WRITING, WRITING).common())).doesNotContain("OMITTED_BLOCK_LOCKED");

        ExamStructureDocument copy = ExamStructureOps.regenerateIds(document(reenabled));
        assertThat(codes(rulesFor(copy, WRITING).common())).doesNotContain("OMITTED_BLOCK_LOCKED");
    }

    private ExamCheckRules rulesFor(ExamStructureDocument current, String omittedLocked) throws Exception {
        return new ExamCheckRules(mapper, exam(1), current, Map.of(), Map.of(),
                new ExamCheckRules.TemplateFacts(null, omittedLocked == null ? null : document(omittedLocked)));
    }

    // ---- rows 8 and 9: SCALE_INCLUDES_EXCLUDED_PART --------------------------------------------------------

    /** 20 questions of 6 points, and a writing part of one omitted group of 30 points: the paper holds 120. */
    private static final String VSAT_VAN = """
            {"parts":[{"id":"p1","name":"Reading","questionCount":20,"sections":[
              {"id":"s1","subjectCode":"VAN","questionCount":20,"blocks":[
                {"id":"b-read","name":"Read","questionType":"SINGLE_CHOICE","questionCount":20,"requiredPointsPerQuestion":6}]}]},
             {"id":"p4","name":"Viết","questionCount":0,"sections":[
              {"id":"s4","subjectCode":"VAN","questionCount":0,"blocks":[
                {"id":"b-write","name":"Write","questionType":"ESSAY","questionCount":1,
                 "requiredPointsPerQuestion":30,"omitted":true}]}]}]}
            """;

    @Test
    void aScaleThatCountsTheOmittedPartIsNamedAndReplacesThePointsMismatch() throws Exception {
        JsonNode result = checkScale(VSAT_VAN, true, "150");
        JsonNode issue = issue(result, "SCALE_INCLUDES_EXCLUDED_PART");
        assertThat(issue.path("severity").asText()).isEqualTo("ERROR");
        assertThat(issue.path("group").asText()).isEqualTo("POINTS");
        assertThat(issue.path("partId").asText()).isEqualTo("p4");
        assertThat(issue.path("partName").asText()).isEqualTo("Viết");
        assertThat(issue.path("required").decimalValue()).isEqualByComparingTo("150");
        assertThat(issue.path("available").decimalValue()).isEqualByComparingTo("120");
        assertThat(issue.path("excludedPoints").decimalValue()).isEqualByComparingTo("30");
        assertThat(issueCodes(result)).doesNotContain("POINTS_TOTAL_MISMATCH", "PART_EMPTY", "PART_TOTAL_MISMATCH",
                "PART_POINTS_MISMATCH");
    }

    @Test
    void anyOtherGapKeepsThePointsMismatchAsBefore() throws Exception {
        JsonNode other = checkScale(VSAT_VAN, true, "140");
        assertThat(issueCodes(other)).contains("POINTS_TOTAL_MISMATCH").doesNotContain("SCALE_INCLUDES_EXCLUDED_PART");
        assertThat(issue(other, "POINTS_TOTAL_MISMATCH").path("available").decimalValue()).isEqualByComparingTo("120");
        // SP2E-like structure: omitted writing of 4 points, scale 10 over a paper of 6 also names the omitted part.
        String sp2e = VSAT_VAN.replace("\"requiredPointsPerQuestion\":6", "\"requiredPointsPerQuestion\":0.3")
                .replace("\"requiredPointsPerQuestion\":30", "\"requiredPointsPerQuestion\":4");
        JsonNode result = checkScale(sp2e, false, "10");
        assertThat(issueCodes(result)).contains("SCALE_INCLUDES_EXCLUDED_PART").doesNotContain("POINTS_TOTAL_MISMATCH");
        assertThat(issue(result, "SCALE_INCLUDES_EXCLUDED_PART").path("excludedPoints").decimalValue())
                .isEqualByComparingTo("4");
    }

    @Test
    void theScaleRuleNamesTheOmittedPartOnlyWhenTheGapEqualsItsPointsNumerically() throws Exception {
        // 30.000 against a scale of 150.0: the same numbers with different scales still match.
        JsonNode equal = checkScale(VSAT_VAN.replace("\"requiredPointsPerQuestion\":30", "\"requiredPointsPerQuestion\":30.000"),
                true, "150.0");
        assertThat(issueCodes(equal)).contains("SCALE_INCLUDES_EXCLUDED_PART").doesNotContain("POINTS_TOTAL_MISMATCH");
        assertThat(issue(equal, "SCALE_INCLUDES_EXCLUDED_PART").path("excludedPoints").decimalValue()).isEqualByComparingTo("30");
        // 30.0000005 is not the gap of 30 (the tolerance only decides that a mismatch exists): no claim about its cause.
        JsonNode near = checkScale(VSAT_VAN.replace("\"requiredPointsPerQuestion\":30", "\"requiredPointsPerQuestion\":30.0000005"),
                true, "150");
        assertThat(issueCodes(near)).contains("POINTS_TOTAL_MISMATCH").doesNotContain("SCALE_INCLUDES_EXCLUDED_PART");
    }

    private JsonNode checkScale(String structure, boolean omittedLocked, String scale) throws Exception {
        ExamTemplate template = mock(ExamTemplate.class);
        when(template.getCode()).thenReturn("T");
        when(template.isOmittedLocked()).thenReturn(omittedLocked);
        when(template.getStructure()).thenReturn(mapper.readTree(structure));
        TemplateFactsStubs.provenance(templates, "T", template);
        UUID subjectId = UUID.randomUUID();
        subjects.put("VAN", subjectId);
        List<Candidate> pool = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            UUID id = UUID.randomUUID();
            pool.add(new Candidate(id, 1, null, List.of(new Unit(id, null, QuestionType.SINGLE_CHOICE, "G", "D",
                    List.of(), List.of(), BigDecimal.ONE)), null));
        }
        candidates.put(subjectId, pool);
        Exam exam = new Exam(UUID.randomUUID(), "EXAM", "Exam", KIND, "FULL", "SHARED", 60, new BigDecimal(scale),
                "RAW", clock.instant(), UUID.randomUUID());
        exam.applyTemplate("T", null, null, "SHARED", 60, null, UUID.randomUUID(), clock.instant());
        exam.applyStructureSummary(20, false, false, 0);
        return check(exam, document(structure)).result();
    }

    // ---- section states: V1 omitted lock still marks its section; count/row locks no longer do ---------------

    @Test
    void aChangedRowStaysUnlockedInSectionStates() throws Exception {
        templateWith(false, ROWS);
        String edited = ROWS.replace("\"questionCount\":20", "\"questionCount\":22")
                .replace("\"MULTIPLE_CHOICE\",\"questionCount\":5", "\"MULTIPLE_CHOICE\",\"questionCount\":3");
        assertThat(sectionStates(scopedExam("SUBJECT", "T"), edited)).containsExactly("s1=NEEDS_CHECK");
        assertThat(sectionStates(scopedExam("PART", "T"), edited)).containsExactly("s1=NEEDS_CHECK");
    }

    @Test
    void anOmittedGroupSwitchedBackOnStaysUnlockedInSectionStates() throws Exception {
        String writing = WRITING.replace("\"id\":\"s2\",\"subjectCode\":\"VAN\"", "\"id\":\"s2\",\"subjectCode\":\"OTHER\"");
        String reenabled = writing.replace("\"omitted\":true", "\"omitted\":false")
                .replace("\"questionCount\":0", "\"questionCount\":1");
        templateWith(true, writing);
        assertThat(sectionStates(scopedExam("SUBJECT", "T"), reenabled)).containsExactly("s1=NEEDS_CHECK", "s2=NEEDS_CHECK");
        assertThat(sectionStates(scopedExam("SUBJECT", "T"), writing)).containsExactly("s1=NEEDS_CHECK", "s2=NEEDS_CHECK");
        templateWith(false, writing);
        assertThat(sectionStates(scopedExam("SUBJECT", "T"), reenabled)).containsExactly("s1=NEEDS_CHECK", "s2=NEEDS_CHECK");
    }

    private void templateWith(boolean omittedLocked, String structure) {
        ExamTemplate template = mock(ExamTemplate.class);
        when(template.getCode()).thenReturn("T");
        when(template.isOmittedLocked()).thenReturn(omittedLocked);
        when(template.getStructure()).thenReturn(readTree(structure));
        TemplateFactsStubs.provenance(templates, "T", template);
    }

    private List<String> sectionStates(Exam exam, String structure) throws Exception {
        var snapshots = mock(ExamCheckSnapshotReader.class);
        var input = new ExamCheckResultStore.Input(exam.getId(), 0, "hash",
                mapper.valueToTree(ExamCheckFingerprint.Config.from(exam)), null, catalog.revision(), "hash",
                mapper.createObjectNode());
        when(snapshots.read(exam.getId())).thenReturn(
                new ExamCheckSnapshotReader.Snapshot(exam, document(structure), input, null));
        var states = new ExamCheckUnitStates(snapshots, mock(ExamCheckUnitStore.class),
                new ExamCheckUnitFingerprint(mapper, new ExamCheckFingerprint(mapper)),
                new SolverInputBuilder(catalog, source, limits), limits, catalog, mapper, source,
                new ExamCheckTemplateFacts(catalog, templates, mapper));
        return states.states(exam.getId()).stream().map(state -> state.sectionId() + "=" + state.state()).toList();
    }

    // ---- harness -------------------------------------------------------------------------------------------

    private ExamChecker.Evaluation check(Exam exam, ExamStructureDocument document) {
        CatalogItemView kind = named("HSCA");
        CatalogItemView subject = named("VAN");
        when(catalog.findItem(KIND)).thenReturn(Optional.of(kind));
        when(catalog.findItem(SUBJECT_ITEM)).thenReturn(Optional.of(subject));
        when(catalog.findActiveItem(eq("SUBJECT"), any())).thenAnswer(invocation -> {
            UUID id = subjects.get(invocation.getArgument(1));
            if (id == null) return Optional.empty();
            CatalogItemView item = mock(CatalogItemView.class);
            when(item.id()).thenReturn(id);
            return Optional.of(item);
        });
        doAnswer(invocation -> candidates.getOrDefault(
                ((QuestionSourcePort.Filter) invocation.getArgument(0)).subjectId(), List.of()))
                .when(source).findCandidates(any(), anyInt());
        var unitStore = mock(ExamCheckUnitStore.class);
        when(unitStore.load(exam.getId())).thenReturn(Map.of());
        var unitEngine = new ExamCheckUnitEngine(unitStore,
                new ExamCheckUnitFingerprint(mapper, new ExamCheckFingerprint(mapper)), catalog, mapper, limits, clock);
        var checker = new DefaultExamChecker(new SolverInputBuilder(catalog, source, limits), limits, clock, mapper,
                catalog, source, mock(QuestionAttachmentPort.class), unitEngine,
                new ExamCheckTemplateFacts(catalog, templates, mapper));
        var input = new ExamCheckResultStore.Input(exam.getId(), 0, "hash",
                mapper.valueToTree(ExamCheckFingerprint.Config.from(exam)), null, catalog.revision(), "hash",
                mapper.createObjectNode());
        return checker.check(new ExamCheckSnapshotReader.Snapshot(exam, document, input, null),
                clock.instant().plusSeconds(30), Duration.ofSeconds(30), ExamCheckScope.from(null, null, null));
    }

    private static CatalogItemView named(String code) {
        CatalogItemView view = mock(CatalogItemView.class);
        when(view.code()).thenReturn(code);
        return view;
    }

    private Exam scopedExam(String scope, String templateCode) {
        Exam exam = new Exam(UUID.randomUUID(), "EXAM", "Exam", KIND, "FULL", "SHARED", 60, null, "RAW",
                clock.instant(), UUID.randomUUID());
        exam.changeScope(KIND, scope, "PART".equals(scope) ? java.util.List.of("P3") : java.util.List.of(), SUBJECT_ITEM, null, null, true, null,
                "SHARED", 60, null, UUID.randomUUID(), clock.instant());
        exam.applyTemplate(templateCode, null, null, "SHARED", 60, null, UUID.randomUUID(), clock.instant());
        return exam;
    }

    private Exam exam(int count) {
        Exam exam = new Exam(UUID.randomUUID(), "EXAM", "Exam", KIND, "FULL", "SHARED", 60, null, "RAW",
                clock.instant(), UUID.randomUUID());
        exam.applyStructureSummary(count, false, false, 0);
        return exam;
    }

    private JsonNode readTree(String json) {
        try {
            return mapper.readTree(json);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private ExamStructureDocument document(String json) throws Exception {
        return mapper.readValue(json, ExamStructureDocument.class);
    }

    private static ObjectNode at(List<ObjectNode> issues, String blockId) {
        return issues.stream().filter(issue -> blockId.equals(issue.path("blockId").asText(null))).findFirst()
                .orElseThrow(() -> new AssertionError("no issue at " + blockId + " in " + issues));
    }

    private static List<ObjectNode> of(List<ObjectNode> issues, String code) {
        return issues.stream().filter(issue -> code.equals(issue.path("code").asText())).toList();
    }

    private static List<String> codes(List<ObjectNode> issues) {
        return issues.stream().map(issue -> issue.path("code").asText()).toList();
    }

    private static List<String> issueCodes(JsonNode result) {
        return result.path("groups").findValuesAsText("code");
    }

    private static JsonNode issue(JsonNode result, String code) {
        return StreamSupport.stream(result.path("groups").findValues("issues").spliterator(), false)
                .flatMap(list -> StreamSupport.stream(list.spliterator(), false))
                .filter(issue -> code.equals(issue.path("code").asText()))
                .findFirst().orElseThrow(() -> new AssertionError(code + " missing in " + issueCodes(result)));
    }
}
