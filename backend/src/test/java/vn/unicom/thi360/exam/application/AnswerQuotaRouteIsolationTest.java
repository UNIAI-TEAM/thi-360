package vn.unicom.thi360.exam.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import vn.unicom.thi360.exam.api.ExamPreviewController.Compliance;
import vn.unicom.thi360.exam.api.ExamPreviewController.SubjectAllocation;
import vn.unicom.thi360.exam.api.ExamPreviewController.SubjectQuotaRow;
import vn.unicom.thi360.exam.application.structure.KindCheckRules;
import vn.unicom.thi360.exam.domain.AnswerQuota;
import vn.unicom.thi360.exam.domain.AnswerQuotaPlan;
import vn.unicom.thi360.exam.domain.AnswerQuotaRoute;
import vn.unicom.thi360.exam.domain.AnswerQuotas;
import vn.unicom.thi360.exam.domain.Exam;
import vn.unicom.thi360.exam.domain.ExamKindStructureRules;
import vn.unicom.thi360.exam.domain.ExamPart;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.ExamStructureCodec;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;
import vn.unicom.thi360.exam.domain.MatrixUnit;
import vn.unicom.thi360.exam.domain.QuestionBlock;
import vn.unicom.thi360.exam.domain.solver.AnswerTerm;
import vn.unicom.thi360.exam.domain.solver.CountingUnit;
import vn.unicom.thi360.exam.domain.solver.GroupQuota;
import vn.unicom.thi360.exam.domain.solver.GroupWitness;
import vn.unicom.thi360.exam.domain.solver.PathCandidate;
import vn.unicom.thi360.exam.domain.solver.PathResult;
import vn.unicom.thi360.exam.domain.solver.QuestionPick;
import vn.unicom.thi360.exam.domain.solver.SectionOnPath;
import vn.unicom.thi360.exam.domain.solver.SolvePath;
import vn.unicom.thi360.exam.domain.solver.SolveStatus;
import vn.unicom.thi360.exam.domain.solver.SubjectWitness;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort;
import vn.unicom.thi360.questionbank.spi.QuestionType;

class AnswerQuotaRouteIsolationTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-01T10:00:00Z"), ZoneOffset.UTC);
    private static final String GOLDEN_LEGACY_ROUTE =
            "{\"pct\":{\"unrepresentable\":[],\"sectionPath\":[],\"quantitiesRows\":[5,5],\"presenter\":[{\"sectionId\":\"s-pct\",\"subjectCode\":\"TOAN\",\"optionId\":null,\"questionCount\":10,\"answerQuotas\":[{\"answerType\":\"SINGLE_CHOICE\",\"required\":5,\"achieved\":5},{\"answerType\":\"SHORT_ANSWER\",\"required\":5,\"achieved\":5}],\"byGrade\":[],\"byDifficulty\":[]}],\"previewSubject\":{\"sectionId\":\"s-pct\",\"subjectCode\":\"TOAN\",\"optionId\":null,\"questionCount\":10,\"answerQuotas\":[{\"answerType\":\"SINGLE_CHOICE\",\"required\":5,\"achieved\":5},{\"answerType\":\"SHORT_ANSWER\",\"required\":5,\"achieved\":5}],\"byGrade\":[],\"byDifficulty\":[],\"cells\":[]},\"compliance\":[{\"criterion\":\"ANSWER_TYPE:SINGLE_CHOICE\",\"scope\":\"SECTION:s-pct\",\"required\":5,\"actual\":5,\"enforcement\":\"REQUIRED\",\"basis\":\"QUESTION\",\"note\":null,\"originalRequired\":null,\"topicName\":null},{\"criterion\":\"ANSWER_TYPE:SHORT_ANSWER\",\"scope\":\"SECTION:s-pct\",\"required\":5,\"actual\":5,\"enforcement\":\"REQUIRED\",\"basis\":\"QUESTION\",\"note\":null,\"originalRequired\":null,\"topicName\":null}],\"snapshot\":{\"s-pct\":{\"10\":{\"answerQuotas\":[{\"answerType\":\"SINGLE_CHOICE\",\"value\":5},{\"answerType\":\"SHORT_ANSWER\",\"value\":5}],\"matrix\":null,\"blocks\":{\"b\":null}}}}},\"cnt\":{\"unrepresentable\":[],\"sectionPath\":[],\"quantitiesRows\":[7,3],\"presenter\":[{\"sectionId\":\"s-cnt\",\"subjectCode\":\"TOAN\",\"optionId\":null,\"questionCount\":10,\"answerQuotas\":[{\"answerType\":\"SINGLE_CHOICE\",\"required\":7,\"achieved\":7},{\"answerType\":\"SHORT_ANSWER\",\"required\":3,\"achieved\":3}],\"byGrade\":[],\"byDifficulty\":[]}],\"previewSubject\":{\"sectionId\":\"s-cnt\",\"subjectCode\":\"TOAN\",\"optionId\":null,\"questionCount\":10,\"answerQuotas\":[{\"answerType\":\"SINGLE_CHOICE\",\"required\":7,\"achieved\":7},{\"answerType\":\"SHORT_ANSWER\",\"required\":3,\"achieved\":3}],\"byGrade\":[],\"byDifficulty\":[],\"cells\":[]},\"compliance\":[{\"criterion\":\"ANSWER_TYPE:SINGLE_CHOICE\",\"scope\":\"SECTION:s-cnt\",\"required\":7,\"actual\":7,\"enforcement\":\"REQUIRED\",\"basis\":\"QUESTION\",\"note\":null,\"originalRequired\":null,\"topicName\":null},{\"criterion\":\"ANSWER_TYPE:SHORT_ANSWER\",\"scope\":\"SECTION:s-cnt\",\"required\":3,\"actual\":3,\"enforcement\":\"REQUIRED\",\"basis\":\"QUESTION\",\"note\":null,\"originalRequired\":null,\"topicName\":null}],\"snapshot\":{\"s-cnt\":{\"10\":{\"answerQuotas\":[{\"answerType\":\"SINGLE_CHOICE\",\"value\":7},{\"answerType\":\"SHORT_ANSWER\",\"value\":3}],\"matrix\":null,\"blocks\":{\"b\":null}}}}},\"dupUnrepresentable\":[{\"code\":\"ANSWER_QUOTA_DUPLICATE\",\"severity\":\"ERROR\",\"group\":\"MATRIX\",\"partId\":\"p\",\"partName\":\"Phần 1\",\"sectionId\":\"s-dup\",\"subjectCode\":\"TOAN\",\"blockId\":null,\"blockName\":null,\"optionId\":null,\"gradeCode\":null,\"difficultyCode\":null,\"dimension\":null,\"competencyCode\":null,\"answerType\":\"SINGLE_CHOICE\",\"subjectCount\":null,\"required\":null,\"available\":null,\"timeLimitSeconds\":null,\"questionCodes\":null,\"excludedPoints\":null,\"location\":{\"partId\":\"p\",\"sectionId\":\"s-dup\"},\"affectedCodes\":[],\"key\":\"ANSWER_QUOTA_DUPLICATE|s-dup||||||SINGLE_CHOICE|\"}]}";

    @Test
    void legacyListsMatchGoldenAndNeverTouchNewRouteClasses() throws Exception {
        try (MockedStatic<AnswerQuotaPlan> ignoredPlan = Mockito.mockStatic(AnswerQuotaPlan.class, inv -> {
                 throw new AssertionError("AnswerQuotaPlan must not be called for legacy lists: " + inv.getMethod());
             });
             MockedStatic<AnswerTerm> ignoredTerm = Mockito.mockStatic(AnswerTerm.class, inv -> {
                 throw new AssertionError("AnswerTerm must not be called for legacy lists: " + inv.getMethod());
             })) {
            assertThat(captureLegacySummaryJson()).isEqualTo(GOLDEN_LEGACY_ROUTE);
        }
    }

    @Test
    void tsaDecimalExactPercentRoutesThroughPlanInPreviewAndSnapshotWithoutTerms() throws Exception {
        var quotas = new AnswerQuotas(MatrixUnit.PERCENT, List.of(
                new AnswerQuota(QuestionType.SINGLE_CHOICE, BigDecimal.valueOf(50)),
                new AnswerQuota(QuestionType.SHORT_ANSWER, new BigDecimal("27.5")),
                new AnswerQuota(QuestionType.TRUE_FALSE, new BigDecimal("17.5")),
                new AnswerQuota(QuestionType.MATCHING, BigDecimal.valueOf(5))));
        var block = new QuestionBlock("b", "Nhóm", null, 40, null, null,
                null, null, null, null, null, BigDecimal.ONE, null, null, null, null, null, null, null, null,
                false, null, null);
        var section = new ExamSection("toan", "TOAN", 40, null, quotas, null, null, List.of(block));
        var doc = new ExamStructureDocument(List.of(new ExamPart("p", 1, "Toán", 55, 40, 40, 40,
                null, BigDecimal.valueOf(40), List.of(section), List.of())));
        JsonNode docJson = MAPPER.readTree(new ExamStructureCodec(MAPPER).writeString(doc));
        ExamKindStructureRules rules = tsaRules();

        var units = new ArrayList<QuestionSourcePort.Unit>();
        var quotaTypes = new ArrayList<String>();
        var picks = new ArrayList<QuestionPick>();
        var candMap = new LinkedHashMap<QuestionSourcePort.VersionKey, QuestionSourcePort.Candidate>();
        addUnits(units, quotaTypes, picks, candMap, QuestionType.SINGLE_CHOICE, 20);
        addUnits(units, quotaTypes, picks, candMap, QuestionType.SHORT_ANSWER, 11);
        addUnits(units, quotaTypes, picks, candMap, QuestionType.TRUE_FALSE, 7);
        addUnits(units, quotaTypes, picks, candMap, QuestionType.MATCHING, 2);

        var groupQuota = GroupQuota.single("b", 40);
        var solvePath = SolvePath.of(0, List.of(new SectionOnPath("TOAN", "toan", 40, null, List.of(groupQuota))));
        var witnesses = Map.of("b", new GroupWitness("b", picks));

        try (MockedStatic<AnswerQuotaPlan> planMock = Mockito.mockStatic(AnswerQuotaPlan.class, Mockito.CALLS_REAL_METHODS);
             MockedStatic<AnswerTerm> termMock = Mockito.mockStatic(AnswerTerm.class, Mockito.CALLS_REAL_METHODS)) {

            List<Integer> helperCounts = PercentQuotaCounts.answerQuotas(quotas, AnswerQuotaRoute.of(quotas, rules), 40);
            assertThat(helperCounts).containsExactly(20, 11, 7, 2);
            planMock.verify(() -> AnswerQuotaPlan.resolve(eq(quotas.items()), eq(MatrixUnit.PERCENT), eq(40)), times(1));

            SubjectAllocation subject = invokePreviewSubject(section, 40, null, units, quotaTypes, rules);
            assertThat(subject.answerQuotas()).containsExactly(
                    new SubjectQuotaRow("SINGLE_CHOICE", 20, 20),
                    new SubjectQuotaRow("SHORT_ANSWER", 11, 11),
                    new SubjectQuotaRow("TRUE_FALSE", 7, 7),
                    new SubjectQuotaRow("MATCHING", 2, 2));
            JsonNode subjectJson = MAPPER.valueToTree(subject.answerQuotas());
            for (JsonNode row : subjectJson) {
                assertThat(row.has("key")).isFalse();
                assertThat(row.has("operator")).isFalse();
                assertThat(row.has("answerFormats")).isFalse();
            }
            planMock.verify(() -> AnswerQuotaPlan.resolve(eq(quotas.items()), eq(MatrixUnit.PERCENT), eq(40)), times(2));

            List<Compliance> compliance = invokeComplianceEvaluate(doc, solvePath, witnesses, candMap, rules);
            assertThat(compliance).containsExactly(
                    new Compliance("ANSWER_TYPE:SINGLE_CHOICE", "SECTION:toan", BigDecimal.valueOf(20), BigDecimal.valueOf(20),
                            "REQUIRED", "QUESTION", null),
                    new Compliance("ANSWER_TYPE:SHORT_ANSWER", "SECTION:toan", BigDecimal.valueOf(11), BigDecimal.valueOf(11),
                            "REQUIRED", "QUESTION", null),
                    new Compliance("ANSWER_TYPE:TRUE_FALSE", "SECTION:toan", BigDecimal.valueOf(7), BigDecimal.valueOf(7),
                            "REQUIRED", "QUESTION", null),
                    new Compliance("ANSWER_TYPE:MATCHING", "SECTION:toan", BigDecimal.valueOf(2), BigDecimal.valueOf(2),
                            "REQUIRED", "QUESTION", null));
            planMock.verify(() -> AnswerQuotaPlan.resolve(eq(quotas.items()), eq(MatrixUnit.PERCENT), eq(40)), times(3));

            JsonNode snapshot = invokeResolvedQuotas(new ExamVersionSnapshot(MAPPER), docJson, Set.of("default"), rules);
            JsonNode quotaRows = snapshot.at("/toan/40/answerQuotas");
            assertThat(quotaRows).hasSize(4);
            assertThat(quotaRows.get(0).path("value").intValue()).isEqualTo(20);
            assertThat(quotaRows.get(1).path("value").intValue()).isEqualTo(11);
            assertThat(quotaRows.get(2).path("value").intValue()).isEqualTo(7);
            assertThat(quotaRows.get(3).path("value").intValue()).isEqualTo(2);
            for (JsonNode row : quotaRows) {
                assertThat(row.has("key")).isFalse();
                assertThat(row.has("operator")).isFalse();
                assertThat(row.has("answerFormats")).isFalse();
            }
            planMock.verify(() -> AnswerQuotaPlan.resolve(eq(quotas.items()), eq(MatrixUnit.PERCENT), eq(40)), times(4));

            termMock.verifyNoInteractions();
        }
    }

    @Test
    void tsaDecimalExactPercentRoutesThroughPlanInCheckPathWithoutTerms() throws Exception {
        var quotas = new AnswerQuotas(MatrixUnit.PERCENT, List.of(
                new AnswerQuota(QuestionType.SINGLE_CHOICE, BigDecimal.valueOf(50)),
                new AnswerQuota(QuestionType.SHORT_ANSWER, new BigDecimal("27.5")),
                new AnswerQuota(QuestionType.TRUE_FALSE, new BigDecimal("17.5")),
                new AnswerQuota(QuestionType.MATCHING, BigDecimal.valueOf(5))));
        var block = new QuestionBlock("b", "Nhóm", null, 40, null, null,
                null, null, null, null, null, BigDecimal.ONE, null, null, null, null, null, null, null, null,
                false, null, null);
        var section = new ExamSection("toan", "TOAN", 40, null, quotas, null, null, List.of(block));
        var doc = new ExamStructureDocument(List.of(new ExamPart("p", 1, "Toán", 55, 40, 40, 40,
                null, BigDecimal.valueOf(40), List.of(section), List.of())));
        ExamKindStructureRules rules = tsaRules();
        Exam exam = new Exam(UUID.randomUUID(), "TSA", "TSA", null, "SUBJECT", "PER_PART", 55,
                BigDecimal.valueOf(40), "RAW", CLOCK.instant(), UUID.randomUUID());
        exam.applyStructureSummary(40, false, false, 0);

        try (MockedStatic<AnswerQuotaPlan> planMock = Mockito.mockStatic(AnswerQuotaPlan.class, Mockito.CALLS_REAL_METHODS);
             MockedStatic<AnswerTerm> termMock = Mockito.mockStatic(AnswerTerm.class, Mockito.CALLS_REAL_METHODS)) {

            var checkRules = new ExamCheckRules(MAPPER, exam, doc, Map.of(), Map.of(),
                    ExamCheckRules.TemplateFacts.NONE, "TSA",
                    new ExamCheckRules.KindHook(new KindCheckRules(), null, rules));
            List<ObjectNode> preCheck = checkRules.unrepresentable();
            assertThat(preCheck).noneMatch(issue -> "MATRIX_NON_INTEGER".equals(issue.path("code").asText()));
            planMock.verify(() -> AnswerQuotaPlan.resolve(eq(quotas.items()), eq(MatrixUnit.PERCENT), eq(40)), times(1));

            int[] rows = invokeQuantitiesRows(
                    List.of(BigDecimal.valueOf(50), new BigDecimal("27.5"), new BigDecimal("17.5"), BigDecimal.valueOf(5)),
                    MatrixUnit.PERCENT, 40, rules);
            assertThat(rows).containsExactly(20, 11, 7, 2);

            termMock.verifyNoInteractions();
        }
    }

    private static String captureLegacySummaryJson() throws Exception {
        ObjectNode root = MAPPER.createObjectNode();

        var bcaPercent = legacyBcaCase("s-pct", MatrixUnit.PERCENT, 50, 50, QuestionType.SHORT_ANSWER, false);
        var bcaCount = legacyBcaCase("s-cnt", MatrixUnit.COUNT, 7, 3, QuestionType.SHORT_ANSWER, false);
        var bcaDup = legacyBcaCase("s-dup", MatrixUnit.PERCENT, 50, 50, QuestionType.SINGLE_CHOICE, true);

        root.set("pct", runLegacyCase(bcaPercent));
        root.set("cnt", runLegacyCase(bcaCount));

        var dupRules = new ExamCheckRules(MAPPER, bcaDup.exam(), bcaDup.document());
        root.set("dupUnrepresentable", MAPPER.valueToTree(dupRules.unrepresentable()));
        return MAPPER.writeValueAsString(root);
    }

    private static ObjectNode runLegacyCase(LegacyCase c) throws Exception {
        ObjectNode out = MAPPER.createObjectNode();
        var rules = new ExamCheckRules(MAPPER, c.exam(), c.document());
        out.set("unrepresentable", MAPPER.valueToTree(rules.unrepresentable()));
        out.set("sectionPath", MAPPER.valueToTree(rules.path(c.pathResult())));
        int[] qRows = ExamCheckQuantities.rows(
                c.section().answerQuotas().items().stream().map(AnswerQuota::value).toList(),
                c.section().answerQuotas().unit(), 10);
        out.set("quantitiesRows", MAPPER.valueToTree(qRows));

        var sources = new ExamCheckSources(c.solverCandidates(), CLOCK, CLOCK.instant().plusSeconds(30), 100);
        var issues = new ExamCheckIssues(MAPPER);
        var presenter = new ExamCheckPathPresenter(MAPPER, c.exam(), c.document(), issues,
                new ExamCheckSolverIssues(issues, c.document(), 30), sources);
        out.set("presenter", presenter.render(c.pathResult(), List.of()).path("subjects"));

        SubjectAllocation previewSubject = invokePreviewSubject(c.section(), 10, null,
                c.units(), c.quotaTypes(), null);
        out.set("previewSubject", MAPPER.valueToTree(previewSubject));

        List<Compliance> compliance = PreviewCompliance.evaluate(c.document(), c.solvePath(), c.witnesses(),
                c.candidates(), List.of(), List.of());
        out.set("compliance", MAPPER.valueToTree(compliance));

        JsonNode docJson = new ExamStructureCodec(MAPPER).write(c.document());
        out.set("snapshot", new ExamVersionSnapshot(MAPPER).resolvedQuotas(docJson, Set.of("default"), null));
        return out;
    }

    private record LegacyCase(
            Exam exam,
            ExamStructureDocument document,
            ExamSection section,
            SolvePath solvePath,
            PathResult pathResult,
            Map<String, GroupWitness> witnesses,
            Map<QuestionSourcePort.VersionKey, QuestionSourcePort.Candidate> candidates,
            SolverInputBuilder.SolverCandidates solverCandidates,
            List<QuestionSourcePort.Unit> units,
            List<String> quotaTypes) {
    }

    private static LegacyCase legacyBcaCase(String sectionId, MatrixUnit unit, int v1, int v2, QuestionType secondType,
            boolean duplicate) {
        var quotas = new AnswerQuotas(unit, List.of(
                new AnswerQuota(QuestionType.SINGLE_CHOICE, BigDecimal.valueOf(v1)),
                new AnswerQuota(secondType, BigDecimal.valueOf(v2))));
        var block = new QuestionBlock("b", "Nhóm", null, 10, null, null,
                null, null, null, null, null, BigDecimal.ONE, null, null, null, null, null, null, null, null,
                false, null, null);
        var section = new ExamSection(sectionId, "TOAN", 10, null, quotas, null, null, List.of(block));
        var part = new ExamPart("p", 1, "Phần 1", 30, 10, 10, 10, null, BigDecimal.valueOf(10),
                List.of(section), List.of());
        var doc = new ExamStructureDocument(List.of(part));

        var exam = new Exam(UUID.randomUUID(), "BCA-" + sectionId, "BCA", null, "FULL", "SHARED", 30,
                BigDecimal.valueOf(10), "RAW", CLOCK.instant(), UUID.randomUUID());
        exam.applyStructureSummary(10, false, false, 0);

        var units = new ArrayList<QuestionSourcePort.Unit>();
        var quotaTypes = new ArrayList<String>();
        var picks = new ArrayList<QuestionPick>();
        var candMap = new LinkedHashMap<QuestionSourcePort.VersionKey, QuestionSourcePort.Candidate>();
        var pathCands = new ArrayList<PathCandidate>();

        int c1 = unit == MatrixUnit.PERCENT ? 5 : v1;
        int c2 = unit == MatrixUnit.PERCENT ? 5 : v2;
        addUnitsWithPathCands(units, quotaTypes, picks, candMap, pathCands, QuestionType.SINGLE_CHOICE, c1, 0);
        addUnitsWithPathCands(units, quotaTypes, picks, candMap, pathCands, secondType, c2, 100);

        var groupQuota = GroupQuota.single("b", 10);
        var sectionOnPath = new SectionOnPath("TOAN", sectionId, 10, null, List.of(groupQuota));
        var solvePath = SolvePath.of(0, List.of(sectionOnPath));
        var groupWitness = new GroupWitness("b", picks);
        var pathResult = new PathResult(solvePath, duplicate ? SolveStatus.INVALID : SolveStatus.VALID,
                null, null, null, duplicate ? List.of() : List.of(new SubjectWitness("TOAN", 10, List.of(groupWitness))),
                List.of(), null);

        var solverCandidates = mock(SolverInputBuilder.SolverCandidates.class);
        when(solverCandidates.candidatesFor(groupQuota)).thenReturn(pathCands);
        when(solverCandidates.loadedCandidates()).thenReturn(candMap);

        return new LegacyCase(exam, doc, section, solvePath, pathResult,
                Map.of("b", groupWitness), candMap, solverCandidates, units, quotaTypes);
    }

    private static void addUnits(List<QuestionSourcePort.Unit> units, List<String> quotaTypes,
            List<QuestionPick> picks, Map<QuestionSourcePort.VersionKey, QuestionSourcePort.Candidate> candMap,
            QuestionType type, int count) {
        addUnitsWithPathCands(units, quotaTypes, picks, candMap, new ArrayList<>(), type, count, units.size());
    }

    private static void addUnitsWithPathCands(List<QuestionSourcePort.Unit> units, List<String> quotaTypes,
            List<QuestionPick> picks, Map<QuestionSourcePort.VersionKey, QuestionSourcePort.Candidate> candMap,
            List<PathCandidate> pathCands, QuestionType type, int count, int seedOffset) {
        for (int i = 0; i < count; i++) {
            UUID id = UUID.nameUUIDFromBytes(("q-" + (seedOffset + i)).getBytes());
            var u = new QuestionSourcePort.Unit(id, null, type, "G12", "NB", List.of(), List.of(), BigDecimal.ONE);
            units.add(u);
            quotaTypes.add(type.name());
            picks.add(new QuestionPick(id.toString(), 1));
            candMap.put(new QuestionSourcePort.VersionKey(id, 1),
                    new QuestionSourcePort.Candidate(id, 1, null, List.of(u), null, null));
            pathCands.add(PathCandidate.standalone(id.toString(), 1, type.name(), "G12", "NB", BigDecimal.ONE));
        }
    }

    private static ExamKindStructureRules tsaRules() {
        return new ExamKindStructureRules(60, 20, 1, null, null, false, false, null, null, true, null);
    }

    private static SubjectAllocation invokePreviewSubject(ExamSection section, Integer count, String optionId,
            List<QuestionSourcePort.Unit> units, List<String> quotaTypes, ExamKindStructureRules rules) {
        try {
            Method m = ExamPreviewService.class.getDeclaredMethod("subject", ExamSection.class, Integer.class,
                    String.class, List.class, List.class, ExamKindStructureRules.class);
            m.setAccessible(true);
            return (SubjectAllocation) m.invoke(null, section, count, optionId, units, quotaTypes, rules);
        } catch (NoSuchMethodException ex) {
            try {
                Class<?> builderClass = Class.forName(ExamPreviewService.class.getName() + "$PaperBuilder");
                Method old = builderClass.getDeclaredMethod("subject", ExamSection.class, Integer.class,
                        String.class, List.class, List.class);
                old.setAccessible(true);
                return (SubjectAllocation) old.invoke(null, section, count, optionId, units, quotaTypes);
            } catch (ReflectiveOperationException inner) {
                if (inner.getCause() instanceof RuntimeException runtime) throw runtime;
                throw new IllegalStateException(inner);
            }
        } catch (ReflectiveOperationException ex) {
            if (ex.getCause() instanceof RuntimeException runtime) throw runtime;
            throw new IllegalStateException(ex);
        }
    }

    @SuppressWarnings("unchecked")
    private static List<Compliance> invokeComplianceEvaluate(ExamStructureDocument document, SolvePath path,
            Map<String, GroupWitness> witnesses,
            Map<QuestionSourcePort.VersionKey, QuestionSourcePort.Candidate> candidates,
            ExamKindStructureRules rules) {
        try {
            Method m = PreviewCompliance.class.getDeclaredMethod("evaluate", ExamStructureDocument.class, SolvePath.class,
                    Map.class, Map.class, List.class, List.class, ExamKindStructureRules.class);
            m.setAccessible(true);
            return (List<Compliance>) m.invoke(null, document, path, witnesses, candidates, List.of(), List.of(), rules);
        } catch (NoSuchMethodException ex) {
            return PreviewCompliance.evaluate(document, path, witnesses, candidates, List.of(), List.of());
        } catch (ReflectiveOperationException ex) {
            if (ex.getCause() instanceof RuntimeException runtime) throw runtime;
            throw new IllegalStateException(ex);
        }
    }

    private static JsonNode invokeResolvedQuotas(ExamVersionSnapshot snapshot, JsonNode document,
            Set<String> selectedPaths, ExamKindStructureRules rules) {
        try {
            Method m = ExamVersionSnapshot.class.getDeclaredMethod("resolvedQuotas",
                    JsonNode.class, Set.class, ExamKindStructureRules.class);
            m.setAccessible(true);
            return (JsonNode) m.invoke(snapshot, document, selectedPaths, rules);
        } catch (NoSuchMethodException ex) {
            return snapshot.resolvedQuotas(document, selectedPaths, null);
        } catch (ReflectiveOperationException ex) {
            if (ex.getCause() instanceof RuntimeException runtime) throw runtime;
            throw new IllegalStateException(ex);
        }
    }

    private static int[] invokeQuantitiesRows(List<BigDecimal> values, MatrixUnit unit, int total,
            ExamKindStructureRules rules) {
        try {
            Method m = ExamCheckQuantities.class.getDeclaredMethod("rows", List.class, MatrixUnit.class, int.class,
                    ExamKindStructureRules.class);
            m.setAccessible(true);
            return (int[]) m.invoke(null, values, unit, total, rules);
        } catch (NoSuchMethodException ex) {
            return ExamCheckQuantities.rows(values, unit, total);
        } catch (ReflectiveOperationException ex) {
            if (ex.getCause() instanceof RuntimeException runtime) throw runtime;
            throw new IllegalStateException(ex);
        }
    }
}
