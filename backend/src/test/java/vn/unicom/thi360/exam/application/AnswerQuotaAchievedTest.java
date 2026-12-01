package vn.unicom.thi360.exam.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.exam.api.ExamPreviewController.Compliance;
import vn.unicom.thi360.exam.api.ExamPreviewController.SubjectAllocation;
import vn.unicom.thi360.exam.api.ExamPreviewController.SubjectQuotaRow;
import vn.unicom.thi360.exam.domain.AnswerQuota;
import vn.unicom.thi360.exam.domain.AnswerQuotaOperator;
import vn.unicom.thi360.exam.domain.AnswerQuotas;
import vn.unicom.thi360.exam.domain.Exam;
import vn.unicom.thi360.exam.domain.ExamKindStructureRules;
import vn.unicom.thi360.exam.domain.ExamPart;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;
import vn.unicom.thi360.exam.domain.MatrixUnit;
import vn.unicom.thi360.exam.domain.QuestionBlock;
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
import vn.unicom.thi360.questionbank.spi.AnswerFormat;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort;
import vn.unicom.thi360.questionbank.spi.QuestionType;

class AnswerQuotaAchievedTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-01T10:00:00Z"), ZoneOffset.UTC);
    private static final Set<AnswerFormat> NUMERIC_FORMATS =
            Set.of(AnswerFormat.INTEGER, AnswerFormat.DECIMAL, AnswerFormat.FRACTION);
    private static final String NUMERIC_KEY = "SHORT_ANSWER{DECIMAL,FRACTION,INTEGER}";

    @Test
    void previewSubjectAndComplianceCountNumericShortAnswerChildren() {
        var hoa = hoaNumericSection();
        var paper = buildHoaPaper(hoa);

        SubjectAllocation allocation = invokePreviewSubject(hoa, 13, null, paper.units(), paper.quotaTypes(), tsaRules());
        assertThat(allocation.answerQuotas()).containsExactly(new SubjectQuotaRow(
                "SHORT_ANSWER", 1, 1, NUMERIC_KEY, "AT_LEAST", List.of("DECIMAL", "FRACTION", "INTEGER")));

        List<Compliance> compliance = invokeComplianceEvaluate(paper.document(), paper.solvePath(), paper.witnesses(),
                paper.candidates(), tsaRules());
        assertThat(compliance).contains(new Compliance(
                "ANSWER_TYPE:" + NUMERIC_KEY, "SECTION:hoa", BigDecimal.ONE, BigDecimal.ONE,
                "REQUIRED", "QUESTION", null, null, null, "AT_LEAST"));
    }

    @Test
    void previewSubjectAndComplianceSeparateDisjointExactFormatQuotas() {
        var section = twoExactFormatsSection();
        var fiveFive = buildTwoFormatPaper(section, 5, 5);

        SubjectAllocation alloc55 = invokePreviewSubject(section, 10, null, fiveFive.units(), fiveFive.quotaTypes(), tsaRules());
        assertThat(alloc55.answerQuotas()).containsExactly(
                new SubjectQuotaRow("SHORT_ANSWER", 5, 5, "SHORT_ANSWER{INTEGER}", null, List.of("INTEGER")),
                new SubjectQuotaRow("SHORT_ANSWER", 5, 5, "SHORT_ANSWER{DECIMAL}", null, List.of("DECIMAL")));

        List<Compliance> comp55 = invokeComplianceEvaluate(fiveFive.document(), fiveFive.solvePath(), fiveFive.witnesses(),
                fiveFive.candidates(), tsaRules());
        assertThat(comp55).contains(
                new Compliance("ANSWER_TYPE:SHORT_ANSWER{INTEGER}", "SECTION:sec", BigDecimal.valueOf(5), BigDecimal.valueOf(5),
                        "REQUIRED", "QUESTION", null, null, null, null),
                new Compliance("ANSWER_TYPE:SHORT_ANSWER{DECIMAL}", "SECTION:sec", BigDecimal.valueOf(5), BigDecimal.valueOf(5),
                        "REQUIRED", "QUESTION", null, null, null, null));

        var sixFour = buildTwoFormatPaper(section, 6, 4);
        SubjectAllocation alloc64 = invokePreviewSubject(section, 10, null, sixFour.units(), sixFour.quotaTypes(), tsaRules());
        assertThat(alloc64.answerQuotas()).containsExactly(
                new SubjectQuotaRow("SHORT_ANSWER", 5, 6, "SHORT_ANSWER{INTEGER}", null, List.of("INTEGER")),
                new SubjectQuotaRow("SHORT_ANSWER", 5, 4, "SHORT_ANSWER{DECIMAL}", null, List.of("DECIMAL")));

        List<Compliance> comp64 = invokeComplianceEvaluate(sixFour.document(), sixFour.solvePath(), sixFour.witnesses(),
                sixFour.candidates(), tsaRules());
        assertThat(comp64).contains(
                new Compliance("ANSWER_TYPE:SHORT_ANSWER{INTEGER}", "SECTION:sec", BigDecimal.valueOf(5), BigDecimal.valueOf(6),
                        "REQUIRED", "QUESTION", null, null, null, null),
                new Compliance("ANSWER_TYPE:SHORT_ANSWER{DECIMAL}", "SECTION:sec", BigDecimal.valueOf(5), BigDecimal.valueOf(4),
                        "REQUIRED", "QUESTION", null, null, null, null));
    }

    @Test
    void checkPresenterCountsNumericShortAnswerChildren() {
        var hoa = hoaNumericSection();
        var paper = buildHoaPaper(hoa);
        JsonNode rendered = renderPresenter(paper, tsaRules());
        JsonNode rows = rendered.path("subjects").get(0).path("answerQuotas");
        assertThat(rows).hasSize(1);
        JsonNode row = rows.get(0);
        assertThat(row.path("answerType").asText()).isEqualTo("SHORT_ANSWER");
        assertThat(row.path("required").asInt()).isEqualTo(1);
        assertThat(row.path("achieved").asInt()).isEqualTo(1);
        assertThat(row.path("key").asText()).isEqualTo(NUMERIC_KEY);
        assertThat(row.path("operator").asText()).isEqualTo("AT_LEAST");
        assertThat(row.path("answerFormats").toString()).isEqualTo("[\"DECIMAL\",\"FRACTION\",\"INTEGER\"]");
    }

    @Test
    void checkPresenterSeparatesDisjointExactFormatQuotas() {
        var section = twoExactFormatsSection();
        var fiveFive = buildTwoFormatPaper(section, 5, 5);
        JsonNode rows55 = renderPresenter(fiveFive, tsaRules()).path("subjects").get(0).path("answerQuotas");
        assertThat(rows55).hasSize(2);
        assertThat(rows55.get(0).path("key").asText()).isEqualTo("SHORT_ANSWER{INTEGER}");
        assertThat(rows55.get(0).path("achieved").asInt()).isEqualTo(5);
        assertThat(rows55.get(0).has("operator")).isFalse();
        assertThat(rows55.get(1).path("key").asText()).isEqualTo("SHORT_ANSWER{DECIMAL}");
        assertThat(rows55.get(1).path("achieved").asInt()).isEqualTo(5);
        assertThat(rows55.get(1).has("operator")).isFalse();

        var sixFour = buildTwoFormatPaper(section, 6, 4);
        JsonNode rows64 = renderPresenter(sixFour, tsaRules()).path("subjects").get(0).path("answerQuotas");
        assertThat(rows64).hasSize(2);
        assertThat(rows64.get(0).path("key").asText()).isEqualTo("SHORT_ANSWER{INTEGER}");
        assertThat(rows64.get(0).path("achieved").asInt()).isEqualTo(6);
        assertThat(rows64.get(1).path("key").asText()).isEqualTo("SHORT_ANSWER{DECIMAL}");
        assertThat(rows64.get(1).path("achieved").asInt()).isEqualTo(4);
    }

    private record SyntheticPaper(
            ExamStructureDocument document,
            SolvePath solvePath,
            Map<String, GroupWitness> witnesses,
            Map<QuestionSourcePort.VersionKey, QuestionSourcePort.Candidate> candidates,
            List<QuestionSourcePort.Unit> units,
            List<String> quotaTypes,
            PathResult pathResult,
            SolverInputBuilder.SolverCandidates solverCandidates) {
    }

    private static ExamSection hoaNumericSection() {
        var quotas = new AnswerQuotas(MatrixUnit.COUNT, List.of(
                new AnswerQuota(QuestionType.SHORT_ANSWER, BigDecimal.ONE, AnswerQuotaOperator.AT_LEAST, NUMERIC_FORMATS)));
        var setBlock = new QuestionBlock("hoa-set", "Khoa học chùm", QuestionType.QUESTION_SET, 13, null, null,
                null, null, null, null, null, BigDecimal.ONE, null, null, null, null, null, null, null, null,
                false, null, null);
        return new ExamSection("hoa", "HOA", 13, null, quotas, null, null, List.of(setBlock));
    }

    private static ExamSection twoExactFormatsSection() {
        var quotas = new AnswerQuotas(MatrixUnit.COUNT, List.of(
                new AnswerQuota(QuestionType.SHORT_ANSWER, BigDecimal.valueOf(5), AnswerQuotaOperator.EXACT,
                        Set.of(AnswerFormat.INTEGER)),
                new AnswerQuota(QuestionType.SHORT_ANSWER, BigDecimal.valueOf(5), AnswerQuotaOperator.EXACT,
                        Set.of(AnswerFormat.DECIMAL))));
        var block = new QuestionBlock("b", "Nhóm", QuestionType.SHORT_ANSWER, 10, null, null,
                null, null, null, null, null, BigDecimal.ONE, null, null, null, null, null, null, null, null,
                false, null, null);
        return new ExamSection("sec", "HOA", 10, null, quotas, null, null, List.of(block));
    }

    private static SyntheticPaper buildHoaPaper(ExamSection hoa) {
        UUID setId = UUID.randomUUID();
        List<QuestionSourcePort.Unit> units = new ArrayList<>();
        List<CountingUnit> countingUnits = new ArrayList<>();
        List<String> quotaTypes = new ArrayList<>();

        UUID decimalChildId = UUID.randomUUID();
        units.add(unit(decimalChildId, QuestionType.SHORT_ANSWER, AnswerFormat.DECIMAL));
        countingUnits.add(countingUnit(decimalChildId, QuestionType.SHORT_ANSWER, AnswerFormat.DECIMAL));
        quotaTypes.add("SHORT_ANSWER");

        UUID unformattedChildId = UUID.randomUUID();
        units.add(unit(unformattedChildId, QuestionType.SHORT_ANSWER, null));
        countingUnits.add(countingUnit(unformattedChildId, QuestionType.SHORT_ANSWER, null));
        quotaTypes.add("SHORT_ANSWER");

        for (int i = 0; i < 11; i++) {
            UUID scId = UUID.randomUUID();
            units.add(unit(scId, QuestionType.SINGLE_CHOICE, null));
            countingUnits.add(countingUnit(scId, QuestionType.SINGLE_CHOICE, null));
            quotaTypes.add("SINGLE_CHOICE");
        }

        var cand = new QuestionSourcePort.Candidate(setId, 1, setId, units, null, null);
        var candKey = new QuestionSourcePort.VersionKey(setId, 1);
        var groupQuota = GroupQuota.rangedSet("hoa-set", 13, new GroupQuota.SetRange(2, 3, 3, 5), null);
        var sectionOnPath = new SectionOnPath("HOA", "hoa", 13, null, List.of(groupQuota));
        var solvePath = SolvePath.of(0, List.of(sectionOnPath));
        var groupWitness = new GroupWitness("hoa-set", List.of(new QuestionPick(setId.toString(), 1)));
        var pathResult = new PathResult(solvePath, SolveStatus.VALID, null, null, null,
                List.of(new SubjectWitness("HOA", 13, List.of(groupWitness))), List.of(), null);

        var solverCandidates = mock(SolverInputBuilder.SolverCandidates.class);
        var pathCand = new PathCandidate(setId.toString(), 1, setId.toString(), null, countingUnits);
        when(solverCandidates.candidatesFor(groupQuota)).thenReturn(List.of(pathCand));
        when(solverCandidates.loadedCandidates()).thenReturn(Map.of(candKey, cand));

        var doc = new ExamStructureDocument(List.of(new ExamPart("p", 1, "P", 20, 13, 13, 13,
                null, BigDecimal.valueOf(13), List.of(hoa), List.of())));
        return new SyntheticPaper(doc, solvePath, Map.of("hoa-set", groupWitness), Map.of(candKey, cand),
                units, quotaTypes, pathResult, solverCandidates);
    }

    private static SyntheticPaper buildTwoFormatPaper(ExamSection section, int integerCount, int decimalCount) {
        List<QuestionSourcePort.Unit> units = new ArrayList<>();
        List<String> quotaTypes = new ArrayList<>();
        List<QuestionPick> picks = new ArrayList<>();
        Map<QuestionSourcePort.VersionKey, QuestionSourcePort.Candidate> candMap = new java.util.LinkedHashMap<>();
        List<PathCandidate> pathCands = new ArrayList<>();

        for (int i = 0; i < integerCount; i++) {
            UUID id = UUID.randomUUID();
            var u = unit(id, QuestionType.SHORT_ANSWER, AnswerFormat.INTEGER);
            units.add(u);
            quotaTypes.add("SHORT_ANSWER");
            picks.add(new QuestionPick(id.toString(), 1));
            candMap.put(new QuestionSourcePort.VersionKey(id, 1),
                    new QuestionSourcePort.Candidate(id, 1, null, List.of(u), null, null));
            pathCands.add(new PathCandidate(id.toString(), 1, null, null,
                    List.of(countingUnit(null, QuestionType.SHORT_ANSWER, AnswerFormat.INTEGER))));
        }
        for (int i = 0; i < decimalCount; i++) {
            UUID id = UUID.randomUUID();
            var u = unit(id, QuestionType.SHORT_ANSWER, AnswerFormat.DECIMAL);
            units.add(u);
            quotaTypes.add("SHORT_ANSWER");
            picks.add(new QuestionPick(id.toString(), 1));
            candMap.put(new QuestionSourcePort.VersionKey(id, 1),
                    new QuestionSourcePort.Candidate(id, 1, null, List.of(u), null, null));
            pathCands.add(new PathCandidate(id.toString(), 1, null, null,
                    List.of(countingUnit(null, QuestionType.SHORT_ANSWER, AnswerFormat.DECIMAL))));
        }

        var groupQuota = GroupQuota.single("b", 10);
        var sectionOnPath = new SectionOnPath("HOA", "sec", 10, null, List.of(groupQuota));
        var solvePath = SolvePath.of(0, List.of(sectionOnPath));
        var groupWitness = new GroupWitness("b", picks);
        var pathResult = new PathResult(solvePath, SolveStatus.VALID, null, null, null,
                List.of(new SubjectWitness("HOA", 10, List.of(groupWitness))), List.of(), null);

        var solverCandidates = mock(SolverInputBuilder.SolverCandidates.class);
        when(solverCandidates.candidatesFor(groupQuota)).thenReturn(pathCands);
        when(solverCandidates.loadedCandidates()).thenReturn(candMap);

        var doc = new ExamStructureDocument(List.of(new ExamPart("p", 1, "P", 20, 10, 10, 10,
                null, BigDecimal.valueOf(10), List.of(section), List.of())));
        return new SyntheticPaper(doc, solvePath, Map.of("b", groupWitness), candMap,
                units, quotaTypes, pathResult, solverCandidates);
    }

    private static QuestionSourcePort.Unit unit(UUID id, QuestionType type, AnswerFormat format) {
        return new QuestionSourcePort.Unit(id, null, type, "G12", "NB", List.of(), List.of(), BigDecimal.ONE,
                null, null, 1, null, null, null, format, false);
    }

    private static CountingUnit countingUnit(UUID childId, QuestionType type, AnswerFormat format) {
        return new CountingUnit(childId == null ? null : childId.toString(), type.name(), "G12", "NB",
                List.of(), List.of(), BigDecimal.ONE, type.name(), format == null ? null : format.name(), null, null);
    }

    private static ExamKindStructureRules tsaRules() {
        return new ExamKindStructureRules(60, 20, 1, null, null, false, false, null, null, true, null);
    }

    private static JsonNode renderPresenter(SyntheticPaper paper, ExamKindStructureRules rules) {
        var sources = new ExamCheckSources(paper.solverCandidates(), CLOCK, CLOCK.instant().plusSeconds(30), 100);
        var exam = new Exam(UUID.randomUUID(), "TSA", "TSA", null, "SUBJECT", "PER_PART", 20,
                BigDecimal.valueOf(13), "RAW", CLOCK.instant(), UUID.randomUUID());
        var issues = new ExamCheckIssues(MAPPER);
        var solverIssues = new ExamCheckSolverIssues(issues, paper.document(), 30);
        ExamCheckPathPresenter presenter = createPresenter(exam, paper.document(), issues, solverIssues, sources, rules);
        return presenter.render(paper.pathResult(), List.of());
    }

    private static ExamCheckPathPresenter createPresenter(Exam exam, ExamStructureDocument document,
            ExamCheckIssues issues, ExamCheckSolverIssues solverIssues, ExamCheckSources sources,
            ExamKindStructureRules rules) {
        try {
            var ctor = ExamCheckPathPresenter.class.getDeclaredConstructor(ObjectMapper.class, Exam.class,
                    ExamStructureDocument.class, ExamCheckIssues.class, ExamCheckSolverIssues.class,
                    ExamCheckSources.class, ExamKindStructureRules.class);
            ctor.setAccessible(true);
            return ctor.newInstance(MAPPER, exam, document, issues, solverIssues, sources, rules);
        } catch (NoSuchMethodException ex) {
            return new ExamCheckPathPresenter(MAPPER, exam, document, issues, solverIssues, sources);
        } catch (ReflectiveOperationException ex) {
            if (ex.getCause() instanceof RuntimeException runtime) throw runtime;
            throw new IllegalStateException(ex);
        }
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
}
