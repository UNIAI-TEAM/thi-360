package vn.unicom.thi360.exam.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import vn.unicom.thi360.exam.application.structure.KindCheckRules;
import vn.unicom.thi360.exam.domain.AnswerQuota;
import vn.unicom.thi360.exam.domain.AnswerQuotaOperator;
import vn.unicom.thi360.exam.domain.AnswerQuotaPlan;
import vn.unicom.thi360.exam.domain.AnswerQuotas;
import vn.unicom.thi360.exam.domain.CountRange;
import vn.unicom.thi360.exam.domain.Exam;
import vn.unicom.thi360.exam.domain.ExamContext;
import vn.unicom.thi360.exam.domain.ExamKindStructureRules;
import vn.unicom.thi360.exam.domain.ExamPart;
import vn.unicom.thi360.exam.domain.ExamPartOption;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;
import vn.unicom.thi360.exam.domain.MatrixUnit;
import vn.unicom.thi360.exam.domain.OptionKind;
import vn.unicom.thi360.exam.domain.PartParticipation;
import vn.unicom.thi360.exam.domain.ParticipationMode;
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

/** AC-10: luật danh sách chỉ tiêu dạng trộn, không lặp lỗi ở section, khóa và số đạt theo AnswerTerm.matches. */
class MixedQuotaCheckRulesTest {
    private static final Set<AnswerFormat> NUMERIC =
            Set.of(AnswerFormat.INTEGER, AnswerFormat.DECIMAL, AnswerFormat.FRACTION);
    private static final ExamKindStructureRules TSA_RULES = new ExamKindStructureRules(
            60, 20, 1,
            List.of(QuestionType.SINGLE_CHOICE, QuestionType.TRUE_FALSE, QuestionType.SHORT_ANSWER,
                    QuestionType.MATCHING),
            null, true, true, List.of("TOAN"), List.of("TOAN"), true, null);

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void acceptsValidMixedPercentCountAndDisjointFormatLists() {
        List<AnswerQuotas> valid = List.of(
                new AnswerQuotas(MatrixUnit.PERCENT, List.of(
                        new AnswerQuota(QuestionType.SINGLE_CHOICE, new BigDecimal("50")),
                        new AnswerQuota(QuestionType.SHORT_ANSWER, new BigDecimal("10"),
                                AnswerQuotaOperator.AT_LEAST, NUMERIC))),
                new AnswerQuotas(MatrixUnit.PERCENT, List.of(
                        new AnswerQuota(QuestionType.SINGLE_CHOICE, new BigDecimal("35")),
                        new AnswerQuota(QuestionType.TRUE_FALSE, new BigDecimal("35")),
                        new AnswerQuota(QuestionType.SHORT_ANSWER, new BigDecimal("10"),
                                AnswerQuotaOperator.AT_LEAST, null))),
                new AnswerQuotas(MatrixUnit.PERCENT, List.of(
                        new AnswerQuota(QuestionType.TRUE_FALSE, new BigDecimal("35")),
                        new AnswerQuota(QuestionType.SINGLE_CHOICE, new BigDecimal("35")),
                        new AnswerQuota(QuestionType.SHORT_ANSWER, new BigDecimal("10"),
                                AnswerQuotaOperator.AT_LEAST, null))),
                new AnswerQuotas(MatrixUnit.COUNT, List.of(
                        new AnswerQuota(QuestionType.SHORT_ANSWER, BigDecimal.ONE,
                                AnswerQuotaOperator.AT_LEAST, null))),
                new AnswerQuotas(MatrixUnit.COUNT, List.of(
                        new AnswerQuota(QuestionType.SINGLE_CHOICE, BigDecimal.TEN),
                        new AnswerQuota(QuestionType.SHORT_ANSWER, BigDecimal.ONE,
                                AnswerQuotaOperator.AT_LEAST, null))),
                new AnswerQuotas(MatrixUnit.COUNT, List.of(
                        new AnswerQuota(QuestionType.SHORT_ANSWER, BigDecimal.ONE,
                                AnswerQuotaOperator.AT_LEAST, Set.of(AnswerFormat.INTEGER)),
                        new AnswerQuota(QuestionType.SHORT_ANSWER, BigDecimal.ONE,
                                AnswerQuotaOperator.AT_LEAST, Set.of(AnswerFormat.DECIMAL))))
        );
        for (AnswerQuotas quotas : valid) {
            ExamCheckRules rules = tsaRules(13, quotas);
            assertThat(quotaIssueCodes(rules.unrepresentable())).isEmpty();
            assertThat(quotaIssueCodes(rules.path(pathResult(13)))).isEmpty();
        }

        AnswerQuotas twoDisjointExact = new AnswerQuotas(MatrixUnit.COUNT, List.of(
                new AnswerQuota(QuestionType.SHORT_ANSWER, new BigDecimal("5"),
                        AnswerQuotaOperator.EXACT, Set.of(AnswerFormat.INTEGER)),
                new AnswerQuota(QuestionType.SHORT_ANSWER, new BigDecimal("5"),
                        AnswerQuotaOperator.EXACT, Set.of(AnswerFormat.DECIMAL))));
        ExamCheckRules disjointRules = tsaRules(10, twoDisjointExact);
        assertThat(quotaIssueCodes(disjointRules.unrepresentable())).isEmpty();
        assertThat(quotaIssueCodes(disjointRules.path(pathResult(10)))).isEmpty();
    }

    @Test
    void rejectsOverlapsMismatchesAndMissingTargetInUnrepresentableWithoutRepeatingInSection() {
        AnswerQuotas overlappingFormats = new AnswerQuotas(MatrixUnit.COUNT, List.of(
                new AnswerQuota(QuestionType.SHORT_ANSWER, BigDecimal.ONE,
                        AnswerQuotaOperator.AT_LEAST, Set.of(AnswerFormat.INTEGER, AnswerFormat.DECIMAL)),
                new AnswerQuota(QuestionType.SHORT_ANSWER, BigDecimal.ONE,
                        AnswerQuotaOperator.AT_LEAST, Set.of(AnswerFormat.DECIMAL))));
        assertThat(quotaIssueCodes(tsaRules(13, overlappingFormats).unrepresentable()))
                .containsExactly("ANSWER_QUOTA_DUPLICATE");

        AnswerQuotas exactNinetyNinePercent = new AnswerQuotas(MatrixUnit.PERCENT, List.of(
                new AnswerQuota(QuestionType.SINGLE_CHOICE, new BigDecimal("50")),
                new AnswerQuota(QuestionType.TRUE_FALSE, new BigDecimal("49"))));
        ExamCheckRules legacyPercentRules = tsaRules(13, exactNinetyNinePercent);
        assertThat(quotaIssueCodes(legacyPercentRules.unrepresentable())).isEmpty();
        assertThat(quotaIssueCodes(legacyPercentRules.path(pathResult(13)))).containsExactly("PERCENT_TOTAL_INVALID");

        AnswerQuotas exactTwelveCount = new AnswerQuotas(MatrixUnit.COUNT, List.of(
                new AnswerQuota(QuestionType.SINGLE_CHOICE, new BigDecimal("12"))));
        ExamCheckRules legacyCountRules = tsaRules(13, exactTwelveCount);
        assertThat(quotaIssueCodes(legacyCountRules.unrepresentable())).isEmpty();
        assertThat(quotaIssueCodes(legacyCountRules.path(pathResult(13)))).containsExactly("ANSWER_QUOTA_TOTAL_MISMATCH");

        AnswerQuotas overFourteen = new AnswerQuotas(MatrixUnit.PERCENT, List.of(
                new AnswerQuota(QuestionType.SINGLE_CHOICE, new BigDecimal("50")),
                new AnswerQuota(QuestionType.SHORT_ANSWER, new BigDecimal("50"), AnswerQuotaOperator.AT_LEAST, null)));
        assertSingleUnrepresentableMismatch(overFourteen, "ANSWER_QUOTA_TOTAL_MISMATCH", 13, 14);

        AnswerQuotas ninetyPlusFifteen = new AnswerQuotas(MatrixUnit.PERCENT, List.of(
                new AnswerQuota(QuestionType.SINGLE_CHOICE, new BigDecimal("90")),
                new AnswerQuota(QuestionType.SHORT_ANSWER, new BigDecimal("15"), AnswerQuotaOperator.AT_LEAST, null)));
        assertSingleUnrepresentableMismatch(ninetyPlusFifteen, "ANSWER_QUOTA_TOTAL_MISMATCH", 13, 14);

        AnswerQuotas exactOverHundred = new AnswerQuotas(MatrixUnit.PERCENT, List.of(
                new AnswerQuota(QuestionType.SINGLE_CHOICE, new BigDecimal("105")),
                new AnswerQuota(QuestionType.SHORT_ANSWER, BigDecimal.TEN, AnswerQuotaOperator.AT_LEAST, null)));
        assertSingleUnrepresentableMismatch(exactOverHundred, "PERCENT_TOTAL_INVALID", 100, 105);

        AnswerQuotas mixed = new AnswerQuotas(MatrixUnit.PERCENT, List.of(
                new AnswerQuota(QuestionType.SINGLE_CHOICE, new BigDecimal("50")),
                new AnswerQuota(QuestionType.SHORT_ANSWER, BigDecimal.TEN, AnswerQuotaOperator.AT_LEAST, NUMERIC)));
        List<ObjectNode> missingTargetIssues = tsaRules(null, mixed).unrepresentable();
        assertThat(missingTargetIssues).extracting(issue -> issue.path("code").asText())
                .contains("SECTION_INCOMPLETE");
    }

    @Test
    void subjectChoiceResolvesTheListAtEveryPickCount() {
        AnswerQuotas mixed = new AnswerQuotas(MatrixUnit.PERCENT, List.of(
                new AnswerQuota(QuestionType.SINGLE_CHOICE, new BigDecimal("50")),
                new AnswerQuota(QuestionType.SHORT_ANSWER, new BigDecimal("50"), AnswerQuotaOperator.AT_LEAST, null)));
        List<ExamSection> subjects = new ArrayList<>();
        for (String code : List.of("LY", "HOA", "SU", "DIA")) {
            QuestionBlock block = new QuestionBlock("b-" + code, "Đơn", QuestionType.SINGLE_CHOICE, null, null, null,
                    null, null, null, null, null, BigDecimal.ONE, null, null, null, null, null, null, null, null,
                    false, null, null);
            subjects.add(new ExamSection("s-" + code, code, 18, null, mixed, null, null, List.of(block)));
        }
        ExamPartOption choice = new ExamPartOption("opt", OptionKind.SUBJECT_CHOICE, "SC", "Tự chọn", 3,
                List.of(18, 18, 17), subjects, List.of(), true);
        ExamPart part = new ExamPart("p", 1, "Tự chọn", 60, 53, 53, 53,
                new PartParticipation(ParticipationMode.CHOICE, 1), BigDecimal.valueOf(53), List.of(), List.of(choice));
        Exam exam = new Exam(UUID.randomUUID(), "TSA-SC", "TSA SC", null, "FULL", "PER_PART", 60,
                BigDecimal.valueOf(53), "RAW", Instant.EPOCH, UUID.randomUUID());
        exam.applyStructureSummary(53, false, false, 0);
        ExamCheckRules rules = new ExamCheckRules(mapper, exam, new ExamStructureDocument(List.of(part)), Map.of(),
                Map.of(), ExamCheckRules.TemplateFacts.NONE, "TSA",
                new ExamCheckRules.KindHook(new KindCheckRules(), ExamContext.of(exam, "TSA", null), TSA_RULES));

        assertThat(rules.unrepresentable()).filteredOn(issue ->
                        AnswerQuotaPlan.TOTAL_MISMATCH.equals(issue.path("code").asText()))
                .isNotEmpty()
                .allSatisfy(issue -> {
                    assertThat(issue.path("required").asInt()).isEqualTo(17);
                    assertThat(issue.path("available").asInt()).isEqualTo(18);
                });
    }

    @Test
    void legacyBcaDuplicateUsesSetAddWithoutCallingAnswerQuotaPlan() {
        AnswerQuotas duplicate = new AnswerQuotas(MatrixUnit.PERCENT, List.of(
                new AnswerQuota(QuestionType.SINGLE_CHOICE, new BigDecimal("50")),
                new AnswerQuota(QuestionType.SINGLE_CHOICE, new BigDecimal("50"))));
        ExamSection section = new ExamSection("s", "TOAN", 10, null, duplicate, null, null,
                List.of(new QuestionBlock("b", "b", QuestionType.SINGLE_CHOICE, 10, null, null, null, null, null, null,
                        null, BigDecimal.ONE, null, null, null, null, null, null, null, null, null, null, null)));
        ExamStructureDocument doc = new ExamStructureDocument(List.of(new ExamPart("p", 1, "Toán", 60, 10, 10, 10,
                new PartParticipation(ParticipationMode.ALL, null), BigDecimal.TEN, List.of(section), List.of())));
        Exam exam = new Exam(UUID.randomUUID(), "BCA-1", "BCA", null, "SUBJECT", "PER_PART", 60,
                BigDecimal.TEN, "RAW", Instant.EPOCH, UUID.randomUUID());
        exam.applyStructureSummary(10, false, false, 0);

        try (var planMock = Mockito.mockStatic(AnswerQuotaPlan.class, invocation -> {
            throw new AssertionError("legacy list must not call AnswerQuotaPlan: " + invocation.getMethod());
        })) {
            ExamCheckRules rules = new ExamCheckRules(mapper, exam, doc);
            assertThat(quotaIssueCodes(rules.unrepresentable())).containsExactly("ANSWER_QUOTA_DUPLICATE");
            planMock.verifyNoInteractions();
        }
    }

    @Test
    void presenterFormatsKeysOperatorsAndAchievedCountsByAnswerTerm() {
        AnswerQuotas sixty = new AnswerQuotas(MatrixUnit.PERCENT, List.of(
                new AnswerQuota(QuestionType.SINGLE_CHOICE, new BigDecimal("50")),
                new AnswerQuota(QuestionType.SHORT_ANSWER, BigDecimal.TEN, AnswerQuotaOperator.AT_LEAST, NUMERIC)));
        JsonNode sixtyRows = renderSubjectQuotas(13, sixty, List.of(), List.of());
        assertThat(sixtyRows).hasSize(2);
        assertThat(sixtyRows.get(0).path("answerType").asText()).isEqualTo("SINGLE_CHOICE");
        assertThat(sixtyRows.get(0).path("key").asText()).isEqualTo("SINGLE_CHOICE");
        assertThat(sixtyRows.get(0).path("required").asInt()).isEqualTo(7);
        assertThat(sixtyRows.get(0).has("operator")).isFalse();
        assertThat(sixtyRows.get(0).has("answerFormats")).isFalse();

        assertThat(sixtyRows.get(1).path("answerType").asText()).isEqualTo("SHORT_ANSWER");
        assertThat(sixtyRows.get(1).path("key").asText()).isEqualTo("SHORT_ANSWER{DECIMAL,FRACTION,INTEGER}");
        assertThat(sixtyRows.get(1).path("operator").asText()).isEqualTo("AT_LEAST");
        assertThat(texts(sixtyRows.get(1).path("answerFormats")))
                .containsExactly("DECIMAL", "FRACTION", "INTEGER");
        assertThat(sixtyRows.get(1).path("required").asInt()).isEqualTo(2);

        AnswerQuotas eighty = new AnswerQuotas(MatrixUnit.PERCENT, List.of(
                new AnswerQuota(QuestionType.SINGLE_CHOICE, new BigDecimal("35")),
                new AnswerQuota(QuestionType.TRUE_FALSE, new BigDecimal("35")),
                new AnswerQuota(QuestionType.SHORT_ANSWER, BigDecimal.TEN, AnswerQuotaOperator.AT_LEAST, null)));
        JsonNode eightyRows = renderSubjectQuotas(13, eighty, List.of(), List.of());
        assertThat(eightyRows).extracting(node -> node.path("required").asInt()).containsExactly(5, 4, 2);

        AnswerQuotas eightyReversed = new AnswerQuotas(MatrixUnit.PERCENT, List.of(
                new AnswerQuota(QuestionType.TRUE_FALSE, new BigDecimal("35")),
                new AnswerQuota(QuestionType.SINGLE_CHOICE, new BigDecimal("35")),
                new AnswerQuota(QuestionType.SHORT_ANSWER, BigDecimal.TEN, AnswerQuotaOperator.AT_LEAST, null)));
        JsonNode reversedRows = renderSubjectQuotas(13, eightyReversed, List.of(), List.of());
        assertThat(reversedRows).extracting(node -> node.path("required").asInt()).containsExactly(5, 4, 2);

        AnswerQuotas numericAtLeastOne = new AnswerQuotas(MatrixUnit.COUNT, List.of(
                new AnswerQuota(QuestionType.SHORT_ANSWER, BigDecimal.ONE, AnswerQuotaOperator.AT_LEAST, NUMERIC)));
        List<UnitSpec> mixedShortAnswers = new ArrayList<>();
        mixedShortAnswers.add(new UnitSpec(QuestionType.SHORT_ANSWER, AnswerFormat.DECIMAL, true));
        mixedShortAnswers.add(new UnitSpec(QuestionType.SHORT_ANSWER, null, true));
        for (int i = 0; i < 11; i++) {
            mixedShortAnswers.add(new UnitSpec(QuestionType.SINGLE_CHOICE, null, false));
        }
        JsonNode achievedWithWitness = renderSubjectQuotas(13, numericAtLeastOne, mixedShortAnswers, mixedShortAnswers);
        assertThat(achievedWithWitness).hasSize(1);
        assertThat(achievedWithWitness.get(0).path("key").asText()).isEqualTo("SHORT_ANSWER{DECIMAL,FRACTION,INTEGER}");
        assertThat(achievedWithWitness.get(0).path("operator").asText()).isEqualTo("AT_LEAST");
        assertThat(achievedWithWitness.get(0).path("achieved").asInt()).isEqualTo(1);

        JsonNode achievedFallback = renderSubjectQuotas(13, numericAtLeastOne, List.of(), mixedShortAnswers);
        assertThat(achievedFallback.get(0).path("achieved").asInt()).isEqualTo(1);

        AnswerQuotas twoExactFormats = new AnswerQuotas(MatrixUnit.COUNT, List.of(
                new AnswerQuota(QuestionType.SHORT_ANSWER, BigDecimal.valueOf(5),
                        AnswerQuotaOperator.EXACT, Set.of(AnswerFormat.INTEGER)),
                new AnswerQuota(QuestionType.SHORT_ANSWER, BigDecimal.valueOf(5),
                        AnswerQuotaOperator.EXACT, Set.of(AnswerFormat.DECIMAL))));
        List<UnitSpec> fiveAndFive = new ArrayList<>();
        for (int i = 0; i < 5; i++) fiveAndFive.add(new UnitSpec(QuestionType.SHORT_ANSWER, AnswerFormat.INTEGER, false));
        for (int i = 0; i < 5; i++) fiveAndFive.add(new UnitSpec(QuestionType.SHORT_ANSWER, AnswerFormat.DECIMAL, false));
        JsonNode fiveFiveRows = renderSubjectQuotas(10, twoExactFormats, fiveAndFive, fiveAndFive);
        assertThat(fiveFiveRows.get(0).path("key").asText()).isEqualTo("SHORT_ANSWER{INTEGER}");
        assertThat(fiveFiveRows.get(0).has("operator")).isFalse();
        assertThat(fiveFiveRows.get(0).path("achieved").asInt()).isEqualTo(5);
        assertThat(fiveFiveRows.get(1).path("key").asText()).isEqualTo("SHORT_ANSWER{DECIMAL}");
        assertThat(fiveFiveRows.get(1).has("operator")).isFalse();
        assertThat(fiveFiveRows.get(1).path("achieved").asInt()).isEqualTo(5);

        List<UnitSpec> sixAndFour = new ArrayList<>();
        for (int i = 0; i < 6; i++) sixAndFour.add(new UnitSpec(QuestionType.SHORT_ANSWER, AnswerFormat.INTEGER, false));
        for (int i = 0; i < 4; i++) sixAndFour.add(new UnitSpec(QuestionType.SHORT_ANSWER, AnswerFormat.DECIMAL, false));
        JsonNode sixFourRows = renderSubjectQuotas(10, twoExactFormats, sixAndFour, sixAndFour);
        assertThat(sixFourRows.get(0).path("achieved").asInt()).isEqualTo(6);
        assertThat(sixFourRows.get(1).path("achieved").asInt()).isEqualTo(4);
    }

    private void assertSingleUnrepresentableMismatch(AnswerQuotas quotas, String expectedCode,
            int expectedRequired, int expectedAvailable) {
        ExamCheckRules rules = tsaRules(13, quotas);
        List<ObjectNode> preSolve = rules.unrepresentable().stream()
                .filter(issue -> expectedCode.equals(issue.path("code").asText())).toList();
        assertThat(preSolve).singleElement().satisfies(issue -> {
            assertThat(issue.path("required").asInt()).isEqualTo(expectedRequired);
            assertThat(issue.path("available").asInt()).isEqualTo(expectedAvailable);
        });
        assertThat(quotaIssueCodes(rules.path(pathResult(13)))).doesNotContain(expectedCode);
    }

    private ExamCheckRules tsaRules(Integer count, AnswerQuotas quotas) {
        int blockCount = count == null ? 13 : count;
        QuestionBlock block = new QuestionBlock("b", "Hóa", QuestionType.QUESTION_SET, blockCount, null, null, null,
                null, null, null, null, BigDecimal.ONE, null, null, null, null, null, null, null, null, null, null,
                null, null, new CountRange(2, 3), new CountRange(3, 5), null, null);
        ExamSection section = new ExamSection("s", "HOA", count, null, quotas, null, null, List.of(block));
        int partCount = count == null ? 13 : count;
        ExamPart part = new ExamPart("p", 1, "Khoa học", 60, partCount, partCount, partCount,
                new PartParticipation(ParticipationMode.ALL, null), BigDecimal.valueOf(partCount),
                List.of(section), List.of());
        Exam exam = new Exam(UUID.randomUUID(), "TSA-HOA", "TSA Hóa", null, "SUBJECT", "PER_PART", 60,
                BigDecimal.valueOf(partCount), "RAW", Instant.EPOCH, UUID.randomUUID());
        exam.applyStructureSummary(partCount, false, false, 0);
        ExamCheckRules.KindHook hook = new ExamCheckRules.KindHook(new KindCheckRules(),
                ExamContext.of(exam, "TSA", "HOA"), TSA_RULES);
        return new ExamCheckRules(mapper, exam, new ExamStructureDocument(List.of(part)),
                Map.of(), Map.of(), ExamCheckRules.TemplateFacts.NONE, "TSA", hook);
    }

    private JsonNode renderSubjectQuotas(int count, AnswerQuotas quotas,
            List<UnitSpec> witnessSpecs, List<UnitSpec> poolSpecs) {
        QuestionBlock block = new QuestionBlock("b", "Hóa", QuestionType.QUESTION_SET, count, null, null, null,
                null, null, null, null, BigDecimal.ONE, null, null, null, null, null, null, null, null, null, null,
                null, null, new CountRange(2, 3), new CountRange(3, 5), null, null);
        ExamSection section = new ExamSection("s", "HOA", count, null, quotas, null, null, List.of(block));
        ExamPart part = new ExamPart("p", 1, "Khoa học", 60, count, count, count,
                new PartParticipation(ParticipationMode.ALL, null), BigDecimal.valueOf(count),
                List.of(section), List.of());
        ExamStructureDocument doc = new ExamStructureDocument(List.of(part));

        GroupQuota group = GroupQuota.rangedSet("b", count, new GroupQuota.SetRange(2, 3, 3, 5), null);
        SectionOnPath sectionOnPath = new SectionOnPath("HOA", "s", count, null, List.of(group));

        List<PathCandidate> poolCandidates = new ArrayList<>();
        Map<QuestionSourcePort.VersionKey, QuestionSourcePort.Candidate> loaded = new LinkedHashMap<>();
        for (int i = 0; i < poolSpecs.size(); i++) {
            UnitSpec spec = poolSpecs.get(i);
            UUID qId = UUID.randomUUID();
            String childId = spec.child() ? UUID.randomUUID().toString() : null;
            CountingUnit cu = new CountingUnit(childId, spec.type().name(), "G12", "NB", List.of(), List.of(),
                    BigDecimal.ONE, spec.type().name(), spec.format() == null ? null : spec.format().name(), null, null);
            poolCandidates.add(new PathCandidate(qId.toString(), 1, null, null, List.of(cu)));
        }

        List<QuestionPick> picks = new ArrayList<>();
        if (!witnessSpecs.isEmpty()) {
            UUID setId = UUID.randomUUID();
            List<QuestionSourcePort.Unit> units = new ArrayList<>();
            for (UnitSpec spec : witnessSpecs) {
                units.add(new QuestionSourcePort.Unit(UUID.randomUUID(), null, spec.type(), "G12", "NB",
                        List.of(), List.of(), BigDecimal.ONE, null, null, 1, null, null, null,
                        spec.format(), false));
            }
            loaded.put(new QuestionSourcePort.VersionKey(setId, 1),
                    new QuestionSourcePort.Candidate(setId, 1, setId, units, null, null));
            picks.add(new QuestionPick(setId.toString(), 1));
        }

        List<SubjectWitness> witnesses = witnessSpecs.isEmpty() ? List.of()
                : List.of(new SubjectWitness("HOA", count, List.of(new GroupWitness("b", picks))));
        SolveStatus status = witnessSpecs.isEmpty() ? SolveStatus.INVALID : SolveStatus.VALID;
        PathResult result = new PathResult(SolvePath.of(0, List.of(sectionOnPath)), status,
                null, null, null, witnesses, List.of(), null);

        SolverInputBuilder.SolverCandidates candidates = Mockito.mock(SolverInputBuilder.SolverCandidates.class);
        Mockito.when(candidates.candidatesFor(group)).thenReturn(poolCandidates);
        Mockito.when(candidates.loadedCandidates()).thenReturn(loaded);

        Clock clock = Clock.systemUTC();
        ExamCheckSources sources = new ExamCheckSources(candidates, clock, clock.instant().plusSeconds(30), 100);
        Exam exam = new Exam(UUID.randomUUID(), "TSA-HOA", "TSA Hóa", null, "SUBJECT", "PER_PART", 60,
                BigDecimal.valueOf(count), "RAW", clock.instant(), UUID.randomUUID());
        ExamCheckIssues issues = new ExamCheckIssues(mapper);
        ExamCheckPathPresenter presenter = new ExamCheckPathPresenter(mapper, exam, doc, issues,
                new ExamCheckSolverIssues(issues, doc, 30), sources, TSA_RULES);
        ObjectNode rendered = presenter.render(result, List.of());
        return rendered.path("subjects").get(0).path("answerQuotas");
    }

    private static PathResult pathResult(int count) {
        return new PathResult(SolvePath.of(0, List.of(new SectionOnPath("HOA", "s", count, null, List.of()))),
                SolveStatus.VALID, null, null, null, List.of(), List.of(), null);
    }

    private static List<String> quotaIssueCodes(List<ObjectNode> issues) {
        return issues.stream()
                .map(issue -> issue.path("code").asText())
                .filter(code -> code.equals("ANSWER_QUOTA_DUPLICATE")
                        || code.equals("PERCENT_TOTAL_INVALID")
                        || code.equals("ANSWER_QUOTA_TOTAL_MISMATCH")
                        || code.equals("MATRIX_NON_INTEGER"))
                .toList();
    }

    private static List<String> texts(JsonNode array) {
        List<String> out = new ArrayList<>();
        array.forEach(node -> out.add(node.asText()));
        return out;
    }

    private record UnitSpec(QuestionType type, AnswerFormat format, boolean child) {
    }
}
