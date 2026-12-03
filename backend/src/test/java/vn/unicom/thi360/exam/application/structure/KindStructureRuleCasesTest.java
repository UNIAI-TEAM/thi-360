package vn.unicom.thi360.exam.application.structure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.DynamicTest.dynamicTest;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.MessageFormat;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.function.Executable;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.springframework.core.io.ClassPathResource;
import vn.unicom.thi360.exam.application.SubjectFormLimits;
import vn.unicom.thi360.exam.domain.AnswerQuota;
import vn.unicom.thi360.exam.domain.AnswerQuotaOperator;
import vn.unicom.thi360.exam.domain.AnswerQuotaPlan;
import vn.unicom.thi360.exam.domain.AnswerQuotas;
import vn.unicom.thi360.exam.domain.BlockMatrix;
import vn.unicom.thi360.exam.domain.ChildCondition;
import vn.unicom.thi360.exam.domain.CodeSource;
import vn.unicom.thi360.exam.domain.CountRange;
import vn.unicom.thi360.exam.domain.ExamContext;
import vn.unicom.thi360.exam.domain.ExamKindStructureRules;
import vn.unicom.thi360.exam.domain.ExamPart;
import vn.unicom.thi360.exam.domain.ExamPartOption;
import vn.unicom.thi360.exam.domain.ExamQuota;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.ExamStructureCodec;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;
import vn.unicom.thi360.exam.domain.ExamStructureInvalidException;
import vn.unicom.thi360.exam.domain.ExamStructureValidator;
import vn.unicom.thi360.exam.domain.ItemShape;
import vn.unicom.thi360.exam.domain.MapidMode;
import vn.unicom.thi360.exam.domain.MapidRule;
import vn.unicom.thi360.exam.domain.MapidRuleType;
import vn.unicom.thi360.exam.domain.MatrixCell;
import vn.unicom.thi360.exam.domain.MatrixDimensionValue;
import vn.unicom.thi360.exam.domain.MatrixMode;
import vn.unicom.thi360.exam.domain.MatrixUnit;
import vn.unicom.thi360.exam.domain.PartParticipation;
import vn.unicom.thi360.exam.domain.ParticipationMode;
import vn.unicom.thi360.exam.domain.QuestionBlock;
import vn.unicom.thi360.exam.domain.QuotaEnforcement;
import vn.unicom.thi360.exam.domain.SectionLayout;
import vn.unicom.thi360.exam.domain.TopicMatrixRow;
import vn.unicom.thi360.exam.domain.TopicQuota;
import vn.unicom.thi360.exam.domain.UnresolvedNode;
import vn.unicom.thi360.exam.domain.solver.AnswerTerm;
import vn.unicom.thi360.questionbank.spi.AnswerFormat;
import vn.unicom.thi360.questionbank.spi.QuestionType;
import vn.unicom.thi360.shared.api.BusinessRuleException;

class KindStructureRuleCasesTest {
    private static final ObjectMapper MAPPER = new ObjectMapper()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
    private static final ExamStructureCodec CODEC = new ExamStructureCodec(MAPPER);
    private static final ExamKindStructureRules TSA_RULES = loadTsaRules();
    private static final JsonNode SAVE_CASES = readCases("save-rules.json");
    private static final Set<String> ALLOWED_SCOPES = Set.of("FULL", "PART", "SUBJECT");
    private static final Set<String> ALLOWED_CASE_FIELDS = Set.of("name", "kind", "scope", "stored", "sent", "result");
    private static final Set<String> ALLOWED_TARGET_FIELDS = Set.of("sectionId", "blockId", "rowId", "position", "field");

    @Test
    void saveRulesJsonMatchesSchema() {
        assertMatchesSchema(SAVE_CASES);
    }

    @TestFactory
    Stream<DynamicTest> saveRuleCases() {
        List<DynamicTest> tests = new ArrayList<>();
        SAVE_CASES.path("cases").forEach(c -> tests.add(dynamicTest(c.path("name").asText(), () -> runCase(c))));
        assertThat(tests).isNotEmpty();
        return tests.stream();
    }

    @Test
    void p12_1aRejectsExactWholeListWithoutCallingAnswerQuotaPlanOrAnswerTerm() {
        JsonNode p12Case = findCase("P12-1a");
        ExamStructureDocument sent = CODEC.read(p12Case.path("sent"));
        ExamContext ctx = contextFor(p12Case);

        try (MockedStatic<AnswerQuotaPlan> plan = Mockito.mockStatic(AnswerQuotaPlan.class, inv -> {
            throw new AssertionError("AnswerQuotaPlan must not be called on non-flagged route: " + inv.getMethod());
        });
             MockedStatic<AnswerTerm> term = Mockito.mockStatic(AnswerTerm.class, inv -> {
                 throw new AssertionError("AnswerTerm must not be called on non-flagged route: " + inv.getMethod());
             })) {
            ExamStructureValidator.validate(sent, 8, TSA_RULES);
            assertThatThrownBy(() -> new KindSaveGate().check(ctx, null, sent, TSA_RULES))
                    .isInstanceOf(ExamStructureInvalidException.class)
                    .satisfies(ex -> assertThat(((ExamStructureInvalidException) ex).details())
                            .anySatisfy(d -> assertThat(d.code()).isEqualTo("PERCENT_TOTAL_INVALID")));
        }
    }

    @Test
    void preConversionRejectionCarriesNoConvertedCountInArgs() {
        JsonNode preConvCase = findCase("lỗi trước quy đổi");
        ExamStructureDocument sent = CODEC.read(preConvCase.path("sent"));
        ExamContext ctx = contextFor(preConvCase);

        ExamStructureValidator.validate(sent, 8, TSA_RULES);
        assertThatThrownBy(() -> new KindSaveGate().check(ctx, null, sent, TSA_RULES))
                .isInstanceOf(ExamStructureInvalidException.class)
                .satisfies(ex -> {
                    ExamStructureInvalidException invalid = (ExamStructureInvalidException) ex;
                    ExamStructureInvalidException.Detail detail = invalid.details().stream()
                            .filter(d -> "PERCENT_TOTAL_INVALID".equals(d.code()))
                            .findFirst()
                            .orElseThrow();
                    assertThat(detail.args()).containsExactly("100", "105");
                });
    }

    @Test
    void ac81ShrinkOutOfSetNamesPositionsAndTargetsSetSize() {
        JsonNode shrinkCase = findCase("rút cỡ chùm xuống 7 giữ 10 điều kiện vị trí");
        ExamStructureDocument sent = CODEC.read(shrinkCase.path("sent"));
        ExamContext ctx = contextFor(shrinkCase);

        ExamStructureValidator.validate(sent, 8, TSA_RULES);
        assertThatThrownBy(() -> new KindSaveGate().check(ctx, null, sent, TSA_RULES))
                .isInstanceOf(ExamStructureInvalidException.class)
                .satisfies(ex -> assertThat(((ExamStructureInvalidException) ex).details())
                        .anySatisfy(d -> {
                            assertThat(d.code()).isEqualTo("CHILD_CONDITION_OUT_OF_SET");
                            assertThat(d.field()).endsWith(".setSize");
                            assertThat(d.args()).contains("8–10");
                        }));
    }

    @Test
    void ac109GrowReportsBothTypeAndDifficultyCoverage() {
        JsonNode growCase = findCase("TSA AC 109 (2)");
        ExamStructureDocument sent = CODEC.read(growCase.path("sent"));
        ExamContext ctx = contextFor(growCase);

        ExamStructureValidator.validate(sent, 8, TSA_RULES);
        assertThatThrownBy(() -> new KindSaveGate().check(ctx, null, sent, TSA_RULES))
                .isInstanceOf(ExamStructureInvalidException.class)
                .satisfies(ex -> {
                    List<ExamStructureInvalidException.Detail> details = ((ExamStructureInvalidException) ex).details();
                    assertThat(details).anySatisfy(d -> {
                        assertThat(d.code()).isEqualTo("CHILD_TYPE_COVERAGE");
                        assertThat(d.field()).endsWith(".childConditions.answerType");
                        assertThat(d.args()).contains("11–12");
                    });
                    assertThat(details).anySatisfy(d -> {
                        assertThat(d.code()).isEqualTo("CHILD_DIFFICULTY_COVERAGE");
                        assertThat(d.field()).endsWith(".childConditions.difficultyCode");
                        assertThat(d.args()).contains("11–12");
                    });
                });

        List<KindRuleViolation> saveViolations = KindStructureRuleSet
                .check(ctx, TSA_RULES, null, sent, n -> null).stream()
                .filter(v -> v.severity() == KindRuleViolation.Severity.SAVE)
                .toList();
        assertThat(saveViolations).extracting(KindRuleViolation::code, KindRuleViolation::target)
                .contains(
                        tuple("CHILD_TYPE_COVERAGE",
                                new KindRuleViolation.Target("s-van", "b-van", null, null, "childConditions.answerType")),
                        tuple("CHILD_DIFFICULTY_COVERAGE",
                                new KindRuleViolation.Target("s-van", "b-van", null, null, "childConditions.difficultyCode"))
                );
    }

    @Test
    void ac109TypedFullWithSingleDifficultyReportsOnlyDifficulty() {
        JsonNode ac109Part3 = findCase("TSA AC 109 (3)");
        ExamStructureDocument sent = CODEC.read(ac109Part3.path("sent"));
        ExamContext ctx = contextFor(ac109Part3);

        ExamStructureValidator.validate(sent, 8, TSA_RULES);
        assertThatThrownBy(() -> new KindSaveGate().check(ctx, null, sent, TSA_RULES))
                .isInstanceOf(ExamStructureInvalidException.class)
                .satisfies(ex -> {
                    List<ExamStructureInvalidException.Detail> details = ((ExamStructureInvalidException) ex).details();
                    assertThat(details).noneMatch(d -> "CHILD_TYPE_COVERAGE".equals(d.code()));
                    assertThat(details).anySatisfy(d -> {
                        assertThat(d.code()).isEqualTo("CHILD_DIFFICULTY_COVERAGE");
                        assertThat(d.args()).contains("1, 3–10");
                    });
                });
    }

    @Test
    void ac104SingleDifficultyAtPosition2NamesMissingPositions() {
        JsonNode ac104Case = findCase("chỉ một điều kiện độ khó ở vị trí 2");
        ExamStructureDocument sent = CODEC.read(ac104Case.path("sent"));
        ExamContext ctx = contextFor(ac104Case);

        ExamStructureValidator.validate(sent, 8, TSA_RULES);
        assertThatThrownBy(() -> new KindSaveGate().check(ctx, null, sent, TSA_RULES))
                .isInstanceOf(ExamStructureInvalidException.class)
                .satisfies(ex -> assertThat(((ExamStructureInvalidException) ex).details())
                        .anySatisfy(d -> {
                            assertThat(d.code()).isEqualTo("CHILD_DIFFICULTY_COVERAGE");
                            assertThat(d.args()).contains("1, 3–10");
                        }));
    }

    @Test
    void questionCountNullDiagnosticsNeverLeakZeroOrLiteralNull() throws IOException {
        JsonNode frac99 = findCase("50,5 % + 48,5 %");
        ExamStructureDocument fracDoc = CODEC.read(frac99.path("sent"));
        ExamContext fracCtx = contextFor(frac99);
        assertThatThrownBy(() -> new KindSaveGate().check(fracCtx, null, fracDoc, TSA_RULES))
                .isInstanceOf(ExamStructureInvalidException.class)
                .satisfies(ex -> assertThat(((ExamStructureInvalidException) ex).details())
                        .anySatisfy(d -> {
                            assertThat(d.code()).isEqualTo("PERCENT_TOTAL_INVALID");
                            assertThat(d.args()).containsExactly("100", "99.0");
                            assertThat(d.args()).noneMatch(a -> "0".equals(a) || a.contains("null"));
                        }));

        JsonNode mixedOver = findCase("questionCount null với Đúng 60 % + Đúng 45 % + Ít nhất 1 %");
        ExamStructureDocument mixedDoc = CODEC.read(mixedOver.path("sent"));
        ExamContext mixedCtx = contextFor(mixedOver);
        assertThatThrownBy(() -> new KindSaveGate().check(mixedCtx, null, mixedDoc, TSA_RULES))
                .isInstanceOf(ExamStructureInvalidException.class)
                .satisfies(ex -> assertThat(((ExamStructureInvalidException) ex).details())
                        .anySatisfy(d -> {
                            assertThat(d.code()).isEqualTo("PERCENT_TOTAL_INVALID");
                            assertThat(d.args()).containsExactly("100", "105");
                            assertThat(d.args()).noneMatch(a -> "0".equals(a) || a.contains("null"));
                        }));

        JsonNode zeroPercent = findCase("questionCount null với dòng tỷ lệ 0 %");
        ExamStructureDocument zeroDoc = CODEC.read(zeroPercent.path("sent"));
        ExamContext zeroCtx = contextFor(zeroPercent);
        assertThatThrownBy(() -> new KindSaveGate().check(zeroCtx, null, zeroDoc, TSA_RULES))
                .isInstanceOf(ExamStructureInvalidException.class)
                .satisfies(ex -> {
                    ExamStructureInvalidException.Detail detail = ((ExamStructureInvalidException) ex).details().stream()
                            .filter(d -> "ROW_COUNT_NOT_POSITIVE".equals(d.code()))
                            .findFirst()
                            .orElseThrow();
                    assertThat(detail.args()).isEmpty();
                    assertThat(detail.messageKey()).isEqualTo("ROW_COUNT_NOT_POSITIVE_NO_TARGET");
                    for (String resource : List.of("messages.properties", "messages_vi.properties", "messages_en.properties")) {
                        Properties props = loadProperties(resource);
                        String template = props.getProperty(detail.messageKey());
                        assertThat(template).isNotBlank();
                        String formatted = MessageFormat.format(template, detail.args().toArray());
                        assertThat(formatted).doesNotContain("null").doesNotContain("{0}");
                    }
                });

        AnswerQuotas countWithAtLeast = new AnswerQuotas(MatrixUnit.COUNT, List.of(
                new AnswerQuota(QuestionType.SINGLE_CHOICE, BigDecimal.TEN),
                new AnswerQuota(QuestionType.SHORT_ANSWER, BigDecimal.valueOf(4), AnswerQuotaOperator.AT_LEAST,
                        Set.of(AnswerFormat.INTEGER))));
        QuestionBlock block = new QuestionBlock("b1", "B1", QuestionType.SINGLE_CHOICE, 10, null, null, null, null,
                null, null, null, BigDecimal.ONE, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null);
        ExamSection nullSection = new ExamSection("s-toan", "TOAN", null, null, countWithAtLeast, null, null,
                List.of(block), List.of(), null, null, List.of(), null, SectionLayout.CUSTOM, List.of());
        ExamPart part = new ExamPart("p-toan", 1, "Toán", 60, 40, 40, 40,
                new PartParticipation(ParticipationMode.ALL, null), BigDecimal.valueOf(40),
                List.of(nullSection), List.of());
        ExamStructureDocument countDoc = new ExamStructureDocument(List.of(part));
        ExamContext countCtx = new ExamContext("TSA", "SUBJECT", null, "TOAN", "PER_PART", 60, "STANDARD",
                BigDecimal.valueOf(40));
        ExamStructureValidator.validate(countDoc, 8, TSA_RULES);
        new KindSaveGate().check(countCtx, null, countDoc, TSA_RULES);
    }

    @Test
    void tsaScienceStructuresNeverProduceHsaQdaLimits() {
        for (String subject : List.of("LY", "HOA", "SINH")) {
            assertThat(SubjectFormLimits.of("TSA", subject)).isEmpty();
            QuestionBlock noShortAnswer = new QuestionBlock("b-" + subject, subject, QuestionType.QUESTION_SET, 13,
                    null, null, null, null, QuestionType.SINGLE_CHOICE, null, null, BigDecimal.ONE, null, null,
                    null, null, null, null, null, null, null, null, null, null,
                    new CountRange(3, 3), new CountRange(4, 5), null, null);
            ExamSection validSection = new ExamSection("s-" + subject, subject, 13, null,
                    new AnswerQuotas(MatrixUnit.COUNT, List.of(new AnswerQuota(QuestionType.SHORT_ANSWER, BigDecimal.ONE,
                            AnswerQuotaOperator.AT_LEAST, Set.of(AnswerFormat.INTEGER)))),
                    null, null, List.of(noShortAnswer), List.of(), null, null, List.of(), null, null, List.of());
            ExamPart validPart = new ExamPart("p-" + subject, 1, subject, 20, 13, 13, 13,
                    new PartParticipation(ParticipationMode.ALL, null), BigDecimal.valueOf(13),
                    List.of(validSection), List.of());
            ExamStructureDocument validDoc = new ExamStructureDocument(List.of(validPart));
            ExamContext ctx = new ExamContext("TSA", "SUBJECT", null, subject, "PER_PART", 20, "STANDARD",
                    BigDecimal.valueOf(13));
            assertThat(KindStructureRuleSet.check(ctx, TSA_RULES, validDoc, validDoc, n -> null)).isEmpty();

            ExamSection invalidSection = new ExamSection("s-" + subject, subject, 13, null, null, null, null,
                    List.of(new QuestionBlock("b-" + subject, subject, QuestionType.QUESTION_SET, 13,
                            null, null, null, null, QuestionType.SINGLE_CHOICE, null, null, BigDecimal.ONE, null, null,
                            null, null, null, null, null, null, null, null, null, null,
                            new CountRange(1, 2), new CountRange(3, 3), null, null)),
                    List.of(), null, null, List.of(), null, null, List.of());
            ExamPart invalidPart = new ExamPart("p-" + subject, 1, subject, 20, 13, 13, 13,
                    new PartParticipation(ParticipationMode.ALL, null), BigDecimal.valueOf(13),
                    List.of(invalidSection), List.of());
            ExamStructureDocument invalidDoc = new ExamStructureDocument(List.of(invalidPart));
            List<KindRuleViolation> violations = KindStructureRuleSet.check(ctx, TSA_RULES, invalidDoc, invalidDoc,
                    n -> null);
            assertThat(violations).extracting(KindRuleViolation::code)
                    .doesNotContain("SECTION_SET_COUNT_RANGE", "SHORT_ANSWER_MIN");
        }
    }

    @Nested
    class SubjectDurationRules {
        @Test
        void subjectPerPartRequiresPositiveDurationOnEveryPart() {
            ExamStructureDocument missingPartDuration = scienceDoc(List.of(partOf("p1", null)));
            ExamStructureDocument zeroPartDuration = scienceDoc(List.of(partOf("p1", 0)));
            ExamStructureDocument emptyParts = scienceDoc(List.of());
            ExamStructureDocument secondPartNull = scienceDoc(List.of(partOf("p1", 20), partOf("p2", null)));
            ExamStructureDocument validPartDuration = scienceDoc(List.of(partOf("p1", 20)));

            ExamContext perPartCtxNull = new ExamContext("TSA", "SUBJECT", null, "HOA", "PER_PART", null, "STANDARD",
                    BigDecimal.valueOf(13));
            ExamContext perPartCtx30 = new ExamContext("TSA", "SUBJECT", null, "HOA", "PER_PART", 30, "STANDARD",
                    BigDecimal.valueOf(13));
            ExamContext partScopeCtx = new ExamContext("TSA", "PART", "PART_3", null, "PER_PART", null, "STANDARD",
                    BigDecimal.valueOf(13));

            assertHasDurationError(perPartCtxNull, missingPartDuration);
            assertHasDurationError(perPartCtxNull, zeroPartDuration);
            assertHasDurationError(perPartCtx30, missingPartDuration);
            assertHasDurationError(perPartCtxNull, emptyParts);
            assertHasDurationError(perPartCtxNull, secondPartNull);
            assertThat(KindStructureRuleSet.check(perPartCtxNull, TSA_RULES, validPartDuration, validPartDuration,
                    n -> null)).isEmpty();
            assertThat(KindStructureRuleSet.check(partScopeCtx, TSA_RULES, missingPartDuration, missingPartDuration,
                    n -> null)).noneMatch(v -> "EXAM_DURATION_REQUIRED".equals(v.code()));
        }

        @Test
        void subjectSharedTimingRequiresPositiveExamDuration() {
            ExamStructureDocument docWithPart = scienceDoc(List.of(partOf("p1", 20)));
            ExamStructureDocument docWithoutPart = scienceDoc(List.of(partOf("p1", null)));

            ExamContext sharedNull = new ExamContext("TSA", "SUBJECT", null, "HOA", "SHARED", null, "STANDARD",
                    BigDecimal.valueOf(13));
            ExamContext sharedZero = new ExamContext("TSA", "SUBJECT", null, "HOA", "SHARED", 0, "STANDARD",
                    BigDecimal.valueOf(13));
            ExamContext sharedPositive = new ExamContext("TSA", "SUBJECT", null, "HOA", "SHARED", 30, "STANDARD",
                    BigDecimal.valueOf(13));

            assertHasDurationError(sharedNull, docWithPart);
            assertHasDurationError(sharedZero, docWithPart);
            assertThat(KindStructureRuleSet.check(sharedPositive, TSA_RULES, docWithoutPart, docWithoutPart,
                    n -> null)).isEmpty();
        }

        private void assertHasDurationError(ExamContext ctx, ExamStructureDocument doc) {
            List<KindRuleViolation> violations = KindStructureRuleSet.check(ctx, TSA_RULES, doc, doc, n -> null);
            assertThat(violations).contains(new KindRuleViolation("EXAM_DURATION_REQUIRED",
                    KindRuleViolation.Severity.CHECK,
                    new KindRuleViolation.Target(null, null, null, null, "durationMinutes")));
        }

        private ExamPart partOf(String id, Integer durationMinutes) {
            QuestionBlock block = new QuestionBlock("b-" + id, "Hóa", QuestionType.QUESTION_SET, 13, null, null, null,
                    null, null, null, null, BigDecimal.ONE, null, null, null, null, null, null, null, null, null, null,
                    null, null, new CountRange(2, 3), new CountRange(3, 5), null, null);
            ExamSection section = new ExamSection("s-" + id, "HOA", 13, null,
                    new AnswerQuotas(MatrixUnit.COUNT, List.of(new AnswerQuota(QuestionType.SHORT_ANSWER, BigDecimal.ONE,
                            AnswerQuotaOperator.AT_LEAST, Set.of(AnswerFormat.INTEGER)))),
                    null, null, List.of(block), List.of(), null, null, List.of(), null, null, List.of());
            return new ExamPart(id, 1, "Hóa", durationMinutes, 13, 13, 13,
                    new PartParticipation(ParticipationMode.ALL, null), BigDecimal.valueOf(13),
                    List.of(section), List.of());
        }

        private ExamStructureDocument scienceDoc(List<ExamPart> parts) {
            return new ExamStructureDocument(parts);
        }
    }

    @Nested
    class TopicMatrixSourceConflicts {
        private final UUID root = UUID.fromString("00000000-0000-7000-8200-000000000001");
        private final UUID ly12 = UUID.fromString("00000000-0000-7000-8200-000000000002");
        private final UUID ly12_834 = UUID.fromString("00000000-0000-7000-8200-000000000003");
        private final UUID ly12_834_sub = UUID.fromString("00000000-0000-7000-8200-000000000004");
        private final UUID ly12_834_leaf = UUID.fromString("00000000-0000-7000-8200-000000000005");
        private final UUID ly12_834_other = UUID.fromString("00000000-0000-7000-8200-000000000006");
        private final UUID ly12_851 = UUID.fromString("00000000-0000-7000-8200-000000000007");
        private final Map<UUID, UUID> parents = Map.of(
                ly12, root,
                ly12_834, ly12,
                ly12_834_sub, ly12_834,
                ly12_834_leaf, ly12_834_sub,
                ly12_834_other, ly12_834,
                ly12_851, ly12
        );

        @Test
        void ac106aNoConflictWhenRowSharesOneNodeWithSubjectSource() {
            TopicMatrixRow row = new TopicMatrixRow("tm-thermal", "Vật lí nhiệt, khí lí tưởng", "12",
                    List.of(ly12_834, ly12_851), List.of(),
                    List.of(new TopicMatrixRow.Cell("NB", 1), new TopicMatrixRow.Cell("VD", 1)),
                    QuotaEnforcement.REQUIRED);
            List<KindRuleViolation> violations = checkTopicMatrix(
                    List.of(sourceRule("r1", ly12_834)), List.of(row));
            assertThat(violations).isEmpty();
        }

        @Test
        void ac106dConflictAtRowWhenRowNodesAreDisjointFromSubjectSource() {
            TopicMatrixRow row = new TopicMatrixRow("tm-thermal", "Vật lí nhiệt, khí lí tưởng", "12",
                    List.of(ly12_851), List.of(),
                    List.of(new TopicMatrixRow.Cell("NB", 1), new TopicMatrixRow.Cell("VD", 1)),
                    QuotaEnforcement.REQUIRED);
            List<KindRuleViolation> violations = checkTopicMatrix(
                    List.of(sourceRule("r1", ly12_834)), List.of(row));
            assertThat(violations).hasSize(1);
            KindRuleViolation v = violations.getFirst();
            assertThat(v.code()).isEqualTo("TOPIC_MATRIX_SOURCE_CONFLICT");
            assertThat(v.severity()).isEqualTo(KindRuleViolation.Severity.CHECK);
            assertThat(v.target()).isEqualTo(
                    new KindRuleViolation.Target("s-ly", null, "tm-thermal", null, "topicMatrix"));
        }

        @Test
        void bothAncestorDirectionsHaveNoConflict() {
            TopicMatrixRow descendantRow = new TopicMatrixRow("tm-desc", "Nhánh con", "12",
                    List.of(ly12_834_leaf), List.of(), List.of(new TopicMatrixRow.Cell("NB", 1)),
                    QuotaEnforcement.REQUIRED);
            assertThat(checkTopicMatrix(List.of(sourceRule("r1", ly12_834)), List.of(descendantRow))).isEmpty();

            TopicMatrixRow ancestorRow = new TopicMatrixRow("tm-anc", "Nhánh cha", "12",
                    List.of(ly12_834), List.of(), List.of(new TopicMatrixRow.Cell("NB", 1)),
                    QuotaEnforcement.REQUIRED);
            assertThat(checkTopicMatrix(List.of(sourceRule("r1", ly12_834_leaf)), List.of(ancestorRow))).isEmpty();
        }

        @Test
        void twoSubjectSourceRulesRequireRowToMeetBothSourcesThroughOneNode() {
            List<MapidRule> nestedSources = List.of(sourceRule("r1", ly12_834), sourceRule("r2", ly12_834_sub));
            TopicMatrixRow meetsBoth = new TopicMatrixRow("tm-ok", "Trong cả hai", "12",
                    List.of(ly12_834_leaf), List.of(), List.of(new TopicMatrixRow.Cell("NB", 1)),
                    QuotaEnforcement.REQUIRED);
            TopicMatrixRow meetsOnlyOuter = new TopicMatrixRow("tm-other", "Ngoài nguồn thứ hai", "12",
                    List.of(ly12_834_other), List.of(), List.of(new TopicMatrixRow.Cell("NB", 1)),
                    QuotaEnforcement.REQUIRED);
            List<KindRuleViolation> nestedViolations = checkTopicMatrix(nestedSources, List.of(meetsBoth, meetsOnlyOuter));
            assertThat(nestedViolations).extracting(KindRuleViolation::code, KindRuleViolation::target)
                    .containsExactly(tuple("TOPIC_MATRIX_SOURCE_CONFLICT",
                            new KindRuleViolation.Target("s-ly", null, "tm-other", null, "topicMatrix")));

            List<MapidRule> disjointSources = List.of(sourceRule("r1", ly12_834), sourceRule("r2", ly12_851));
            TopicMatrixRow splitAcrossNodes = new TopicMatrixRow("tm-split", "Tách hai nút", "12",
                    List.of(ly12_834, ly12_851), List.of(), List.of(new TopicMatrixRow.Cell("NB", 1)),
                    QuotaEnforcement.REQUIRED);
            List<KindRuleViolation> disjointViolations = checkTopicMatrix(disjointSources, List.of(splitAcrossNodes));
            assertThat(disjointViolations).extracting(KindRuleViolation::code, KindRuleViolation::target)
                    .containsExactly(tuple("TOPIC_MATRIX_SOURCE_CONFLICT",
                            new KindRuleViolation.Target("s-ly", null, "tm-split", null, "topicMatrix")));
        }

        @Test
        void referenceRowNeverConflictsEvenWhenDisjoint() {
            TopicMatrixRow referenceRow = new TopicMatrixRow("tm-ref", "Chỉ đối chiếu", "12",
                    List.of(ly12_851), List.of(), List.of(new TopicMatrixRow.Cell("VD", 1)),
                    QuotaEnforcement.REFERENCE);
            assertThat(checkTopicMatrix(List.of(sourceRule("r1", ly12_834)), List.of(referenceRow))).isEmpty();
        }

        @Test
        void cyclicParentOfTerminatesWithoutHang() {
            UUID cycA = UUID.fromString("00000000-0000-7000-8200-0000000000a1");
            UUID cycB = UUID.fromString("00000000-0000-7000-8200-0000000000b2");
            UUID sourceC = UUID.fromString("00000000-0000-7000-8200-0000000000c3");
            Map<UUID, UUID> cyclic = Map.of(cycA, cycB, cycB, cycA);
            TopicMatrixRow row = new TopicMatrixRow("tm-cyc", "Vòng lặp", "12", List.of(cycA), List.of(),
                    List.of(new TopicMatrixRow.Cell("NB", 1)), QuotaEnforcement.REQUIRED);
            ExamSection ly = new ExamSection("s-ly", "LY", 14, null,
                    new AnswerQuotas(MatrixUnit.COUNT, List.of(new AnswerQuota(QuestionType.SHORT_ANSWER,
                            BigDecimal.ONE, AnswerQuotaOperator.AT_LEAST,
                            Set.of(AnswerFormat.INTEGER, AnswerFormat.DECIMAL, AnswerFormat.FRACTION)))),
                    null, null,
                    List.of(new QuestionBlock("b-ly", "Vật lí chùm", QuestionType.QUESTION_SET, 14, null, null, null,
                            null, null, null, null, BigDecimal.ONE, null, null, null, null, null, null, null,
                            null, null, null, null, null, new CountRange(3, 3), new CountRange(4, 5), null, null)),
                    List.of(), null, MapidMode.MATRIX, List.of(sourceRule("r1", sourceC)), null, null, List.of(row));
            ExamPart part = new ExamPart("p-kh", 1, "Khoa học", 60, 14, 14, 14,
                    new PartParticipation(ParticipationMode.ALL, null), BigDecimal.valueOf(14), List.of(ly), List.of());
            ExamStructureDocument doc = new ExamStructureDocument(List.of(part));
            ExamContext ctx = new ExamContext("TSA", "SUBJECT", null, "LY", "PER_PART", 60, "STANDARD",
                    BigDecimal.valueOf(14));

            List<KindRuleViolation> violations = assertTimeoutPreemptively(Duration.ofSeconds(1),
                    () -> KindStructureRuleSet.check(ctx, TSA_RULES, doc, doc, cyclic::get));
            assertThat(violations).extracting(KindRuleViolation::code, KindRuleViolation::target)
                    .containsExactly(tuple("TOPIC_MATRIX_SOURCE_CONFLICT",
                            new KindRuleViolation.Target("s-ly", null, "tm-cyc", null, "topicMatrix")));
        }

        private MapidRule sourceRule(String id, UUID nodeId) {
            return new MapidRule(id, MapidRuleType.SOURCE, null, List.of(nodeId), null, null, null);
        }

        private List<KindRuleViolation> checkTopicMatrix(List<MapidRule> rules, List<TopicMatrixRow> rows) {
            ExamSection ly = new ExamSection("s-ly", "LY", 14, null,
                    new AnswerQuotas(MatrixUnit.COUNT, List.of(new AnswerQuota(QuestionType.SHORT_ANSWER,
                            BigDecimal.ONE, AnswerQuotaOperator.AT_LEAST,
                            Set.of(AnswerFormat.INTEGER, AnswerFormat.DECIMAL, AnswerFormat.FRACTION)))),
                    null, null,
                    List.of(new QuestionBlock("b-ly", "Vật lí chùm", QuestionType.QUESTION_SET, 14, null, null, null,
                            null, null, null, null, BigDecimal.ONE, null, null, null, null, null, null, null,
                            null, null, null, null, null, new CountRange(3, 3), new CountRange(4, 5), null, null)),
                    List.of(), null, MapidMode.MATRIX, rules, null, null, rows);
            ExamPart part = new ExamPart("p-kh", 1, "Khoa học", 60, 14, 14, 14,
                    new PartParticipation(ParticipationMode.ALL, null), BigDecimal.valueOf(14), List.of(ly), List.of());
            ExamStructureDocument doc = new ExamStructureDocument(List.of(part));
            ExamContext ctx = new ExamContext("TSA", "SUBJECT", null, "LY", "PER_PART", 60, "STANDARD",
                    BigDecimal.valueOf(14));
            return KindStructureRuleSet.check(ctx, TSA_RULES, doc, doc, parents::get);
        }
    }

    @Nested
    class JunkBodies {
        @Test
        void setSizeMaxIntWithDifficultyConditionRejectsWithoutTimeoutOrOom() {
            QuestionBlock block = new QuestionBlock("b-van", "Đọc hiểu", QuestionType.QUESTION_SET,
                    Integer.MAX_VALUE, 1, Integer.MAX_VALUE, null, null, null, null, null, BigDecimal.ONE,
                    null, null, null, null, null,
                    List.of(new ChildCondition(1, 1, List.of(), null, null, "NB", null)),
                    null, null, null, null, null, null, null, null, null, null);
            ExamStructureDocument doc = singlePartDoc("VAN", 20, List.of(block), null, null);
            assertTimeoutPreemptively(Duration.ofSeconds(2), () -> assertRejectedCleanly(doc, "PART"));
        }

        @Test
        void hugeMatrixCountValuesAreRejectedWithoutArithmeticOverflow() {
            BlockMatrix subjectCap = new BlockMatrix(MatrixMode.SEPARATE, MatrixUnit.COUNT, null, List.of(),
                    List.of(new MatrixDimensionValue("TH", BigDecimal.ONE)), List.of());
            BlockMatrix hugeRow = new BlockMatrix(MatrixMode.SEPARATE, MatrixUnit.COUNT, null, List.of(),
                    List.of(new MatrixDimensionValue("TH", new BigDecimal("999999999999999999999999999999"))),
                    List.of());
            ExamStructureDocument docHuge = singlePartDoc("TOAN", 40,
                    List.of(row("b1", QuestionType.SINGLE_CHOICE, 20, hugeRow)), subjectCap, null);
            assertRejectedCleanly(docHuge, "SUBJECT");

            BlockMatrix subjectTen = new BlockMatrix(MatrixMode.SEPARATE, MatrixUnit.COUNT, null, List.of(),
                    List.of(new MatrixDimensionValue("TH", BigDecimal.TEN)), List.of());
            BlockMatrix maxRow = new BlockMatrix(MatrixMode.SEPARATE, MatrixUnit.COUNT, null, List.of(),
                    List.of(new MatrixDimensionValue("TH", BigDecimal.valueOf(Integer.MAX_VALUE))), List.of());
            ExamStructureDocument docOverflowSum = singlePartDoc("TOAN", 40,
                    List.of(row("b1", QuestionType.SINGLE_CHOICE, 20, maxRow),
                            row("b2", QuestionType.SHORT_ANSWER, 20, maxRow)),
                    subjectTen, null);
            assertRejectedCleanly(docOverflowSum, "SUBJECT");
        }

        @Test
        void reversedAndHalfNullRangesAreRejectedCleanly() {
            List<QuestionBlock> badRanges = List.of(
                    ranged("b1", 10, new CountRange(3, 2), new CountRange(3, 5)),
                    ranged("b1", 10, new CountRange(2, 3), new CountRange(5, 3)),
                    ranged("b1", 10, new CountRange(null, 3), new CountRange(3, 5)),
                    ranged("b1", 10, new CountRange(2, null), new CountRange(3, 5)),
                    ranged("b1", 10, new CountRange(2, 3), new CountRange(null, 5)),
                    ranged("b1", 10, new CountRange(2, 3), new CountRange(3, null)),
                    ranged("b1", 10, new CountRange(2, 3), null),
                    ranged("b1", 10, null, new CountRange(3, 5))
            );
            for (QuestionBlock block : badRanges) {
                assertRejectedCleanly(singlePartDoc("VAN", 10, List.of(block), null, null), "PART");
            }
        }

        @Test
        void nullListItemsThrowBusinessOrStructureExceptionNeverNpe() {
            ExamStructureDocument valid = CODEC.read(findCase("TSA FULL hợp lệ làm gốc đối chiếu").path("sent"));
            ExamPart basePart = valid.parts().getFirst();
            ExamSection baseSection = basePart.sections().getFirst();
            QuestionBlock baseBlock = baseSection.blocks().getFirst();

            Map<String, ExamStructureDocument> docsWithNulls = new LinkedHashMap<>();
            docsWithNulls.put("parts=[null]", new ExamStructureDocument(java.util.Collections.singletonList(null)));
            docsWithNulls.put("sections=[null]", wrapPart(partWith(java.util.Collections.singletonList(null), List.of(), List.of())));
            docsWithNulls.put("blocks=[null]", wrapSection(sectionWith(java.util.Collections.singletonList(null), null, null, List.of(), List.of(), List.of())));
            docsWithNulls.put("answerQuotas.items=[null]", wrapSection(sectionWith(List.of(baseBlock),
                    new AnswerQuotas(MatrixUnit.COUNT, java.util.Collections.singletonList(null)), null, List.of(), List.of(), List.of())));
            docsWithNulls.put("matrix.byDifficulty=[null]", wrapSection(sectionWith(List.of(baseBlock), null,
                    new BlockMatrix(MatrixMode.SEPARATE, MatrixUnit.COUNT, null, List.of(),
                            java.util.Collections.singletonList(null), List.of()),
                    List.of(), List.of(), List.of())));
            docsWithNulls.put("topicQuotas=[null]", wrapSection(sectionWith(List.of(baseBlock), null, null,
                    java.util.Collections.singletonList(null), List.of(), List.of())));
            docsWithNulls.put("mapidRules=[null]", wrapSection(new ExamSection("s-toan", "TOAN", 40, null, null, null, null,
                    List.of(baseBlock), List.of(), null, MapidMode.MATRIX,
                    java.util.Collections.singletonList(null), null, SectionLayout.CUSTOM, List.of())));
            docsWithNulls.put("mapidRules[].nodeIds=[null]", wrapSection(new ExamSection("s-toan", "TOAN", 40, null, null, null, null,
                    List.of(baseBlock), List.of(), null, MapidMode.MATRIX,
                    List.of(new MapidRule("r1", MapidRuleType.SOURCE, null,
                            java.util.Collections.singletonList((UUID) null), null, null, null)),
                    null, SectionLayout.CUSTOM, List.of())));
            docsWithNulls.put("mapidRules[].unresolved=[null]", wrapSection(new ExamSection("s-toan", "TOAN", 40, null, null, null, null,
                    List.of(baseBlock), List.of(), null, MapidMode.MATRIX,
                    List.of(new MapidRule("r1", MapidRuleType.SOURCE, null, List.of(), null, null, null,
                            java.util.Collections.singletonList((UnresolvedNode) null))),
                    null, SectionLayout.CUSTOM, List.of())));
            docsWithNulls.put("examQuotas=[null]", new ExamStructureDocument(List.of(basePart), java.util.Collections.singletonList((ExamQuota) null)));
            docsWithNulls.put("options=[null]", wrapPart(partWith(List.of(), java.util.Collections.singletonList((ExamPartOption) null), List.of())));
            docsWithNulls.put("subjectPool=[null]", wrapPart(new ExamPart("p-pool", 1, "Pool", 60, 40, 40, 40,
                    new PartParticipation(ParticipationMode.ALL, null), BigDecimal.valueOf(40),
                    List.of(), List.of(), java.util.Collections.singletonList((ExamSection) null),
                    new CodeSource("GLOBAL_LIST", "SCIENCE"))));
            docsWithNulls.put("topicMatrix=[null]", wrapSection(sectionWith(List.of(baseBlock), null, null, List.of(), List.of(),
                    Collections.singletonList((TopicMatrixRow) null))));

            List<Executable> assertions = docsWithNulls.entrySet().stream()
                    .<Executable>map(entry -> () -> assertRejectedCleanly(entry.getValue(), "FULL", entry.getKey()))
                    .toList();
            assertAll(assertions);
        }

        @Test
        void nullAndBlankMatrixCodesAreRejectedForTsaAndKeptForLegacyKinds() {
            QuestionBlock validRow = row("b1", QuestionType.SINGLE_CHOICE, 40, null);
            Map<String, ExamStructureDocument> invalidDocs = new LinkedHashMap<>();
            invalidDocs.put("sections.matrix.byGrade", wrapSection(sectionWith(List.of(validRow), null,
                    new BlockMatrix(MatrixMode.SEPARATE, MatrixUnit.COUNT, List.of(),
                            List.of(new MatrixDimensionValue(null, BigDecimal.TEN)), List.of(), List.of()),
                    List.of(), List.of(), List.of())));
            invalidDocs.put("sections.matrix.byDifficulty", wrapSection(sectionWith(List.of(validRow), null,
                    new BlockMatrix(MatrixMode.SEPARATE, MatrixUnit.COUNT, List.of(), List.of(),
                            List.of(new MatrixDimensionValue("   ", BigDecimal.TEN)), List.of()),
                    List.of(), List.of(), List.of())));
            invalidDocs.put("sections.matrix.byCompetency", wrapSection(sectionWith(List.of(validRow), null,
                    new BlockMatrix(MatrixMode.SEPARATE, MatrixUnit.COUNT, List.of(), List.of(), List.of(),
                            List.of(new MatrixDimensionValue("", BigDecimal.TEN))),
                    List.of(), List.of(), List.of())));
            invalidDocs.put("sections.matrix.cells", wrapSection(sectionWith(List.of(validRow), null,
                    new BlockMatrix(MatrixMode.COMBINED, MatrixUnit.COUNT,
                            List.of(new MatrixCell(null, "NB", BigDecimal.TEN)), List.of(), List.of(), List.of()),
                    List.of(), List.of(), List.of())));
            invalidDocs.put("blocks.matrix.byDifficulty", wrapSection(sectionWith(
                    List.of(row("b1", QuestionType.SINGLE_CHOICE, 40, new BlockMatrix(MatrixMode.SEPARATE,
                            MatrixUnit.COUNT, List.of(), List.of(),
                            List.of(new MatrixDimensionValue(null, BigDecimal.TEN)), List.of()))),
                    null, null, List.of(), List.of(), List.of())));
            invalidDocs.put("blocks.matrix.cells", wrapSection(sectionWith(
                    List.of(row("b1", QuestionType.SINGLE_CHOICE, 40, new BlockMatrix(MatrixMode.COMBINED,
                            MatrixUnit.COUNT, List.of(new MatrixCell("G12", " ", BigDecimal.TEN)),
                            List.of(), List.of(), List.of()))),
                    null, null, List.of(), List.of(), List.of())));

            for (Map.Entry<String, ExamStructureDocument> entry : invalidDocs.entrySet()) {
                assertFieldInvalid(entry.getValue(), entry.getKey());
                ExamStructureValidator.validate(entry.getValue(), 8, null);
            }
        }

        @Test
        void halfNullChildConditionsTopicMatrixJunkAndNegativeItemShapeInListsAreRejectedOnlyWithRules() {
            QuestionBlock halfNullTo = new QuestionBlock("b1", "B1", QuestionType.QUESTION_SET, 20, 2, 10, null,
                    null, null, null, null, BigDecimal.ONE, null, null, null, null, null,
                    List.of(new ChildCondition(1, null, List.of())), null, null, null, null, null, null, null, null,
                    null, null);
            QuestionBlock halfNullFrom = new QuestionBlock("b1", "B1", QuestionType.QUESTION_SET, 20, 2, 10, null,
                    null, null, null, null, BigDecimal.ONE, null, null, null, null, null,
                    List.of(new ChildCondition(null, 5, List.of())), null, null, null, null, null, null, null, null,
                    null, null);
            assertFieldInvalid(singlePartDoc("VAN", 20, List.of(halfNullTo), null, null), "blocks.childConditions");
            assertFieldInvalid(singlePartDoc("VAN", 20, List.of(halfNullFrom), null, null), "blocks.childConditions");
            ExamStructureValidator.validate(singlePartDoc("VAN", 20, List.of(halfNullTo), null, null), 8, null);

            QuestionBlock validRow = row("b1", QuestionType.SINGLE_CHOICE, 40, null);
            List<TopicMatrixRow> badRows = List.of(
                    new TopicMatrixRow(null, "R", "G12", List.of(), List.of(), List.of(), QuotaEnforcement.REQUIRED),
                    new TopicMatrixRow("  ", "R", "G12", List.of(), List.of(), List.of(), QuotaEnforcement.REQUIRED),
                    new TopicMatrixRow("tm1", "R", null, List.of(), List.of(),
                            List.of(new TopicMatrixRow.Cell("NB", 1)), QuotaEnforcement.REQUIRED),
                    new TopicMatrixRow("tm1", "R", "   ", List.of(), List.of(),
                            List.of(new TopicMatrixRow.Cell("NB", 1)), QuotaEnforcement.REQUIRED),
                    new TopicMatrixRow("tm1", "R", "G12", Collections.singletonList((UUID) null), List.of(),
                            List.of(), QuotaEnforcement.REQUIRED),
                    new TopicMatrixRow("tm1", "R", "G12", List.of(),
                            Collections.singletonList((UnresolvedNode) null), List.of(), QuotaEnforcement.REQUIRED),
                    new TopicMatrixRow("tm1", "R", "G12", List.of(),
                            List.of(new UnresolvedNode("  ", "Blank")), List.of(), QuotaEnforcement.REQUIRED),
                    new TopicMatrixRow("tm1", "R", "G12", List.of(), List.of(),
                            List.of(new TopicMatrixRow.Cell("  ", 1)), QuotaEnforcement.REQUIRED),
                    new TopicMatrixRow("tm1", "R", "G12", List.of(), List.of(),
                            List.of(new TopicMatrixRow.Cell("NB", null)), QuotaEnforcement.REQUIRED),
                    new TopicMatrixRow("tm1", "R", "G12", List.of(), List.of(),
                            List.of(new TopicMatrixRow.Cell("NB", -1)), QuotaEnforcement.REQUIRED),
                    new TopicMatrixRow("tm1", "R", "G12", List.of(), List.of(),
                            List.of(new TopicMatrixRow.Cell("NB", 1), new TopicMatrixRow.Cell("NB", 2)),
                            QuotaEnforcement.REQUIRED),
                    new TopicMatrixRow("tm1", "R", "G12", List.of(), List.of(),
                            List.of(new TopicMatrixRow.Cell("NB", 0), new TopicMatrixRow.Cell("NB", 0)),
                            QuotaEnforcement.REQUIRED)
            );
            for (TopicMatrixRow badRow : badRows) {
                ExamStructureDocument badDoc = wrapSection(sectionWith(List.of(validRow), null, null, List.of(),
                        List.of(), List.of(badRow)));
                assertFieldInvalid(badDoc, "sections.topicMatrix");
                ExamStructureValidator.validate(badDoc, 8, null);
            }

            ExamStructureDocument duplicateIdDoc = wrapSection(sectionWith(List.of(validRow), null, null, List.of(),
                    List.of(), List.of(
                            new TopicMatrixRow("dup", "R1", "G12", List.of(), List.of(),
                                    List.of(new TopicMatrixRow.Cell("NB", 0)), QuotaEnforcement.REQUIRED),
                            new TopicMatrixRow("dup", "R2", "G12", List.of(), List.of(),
                                    List.of(new TopicMatrixRow.Cell("NB", 0)), QuotaEnforcement.REQUIRED))));
            assertFieldInvalid(duplicateIdDoc, "sections.topicMatrix");

            ExamKindStructureRules noUnresolved = new ExamKindStructureRules(60, 20, 1,
                    List.of(QuestionType.SINGLE_CHOICE), Map.of(), true, true, List.of("TOAN"), List.of("TOAN"),
                    false, Map.of());
            ExamStructureDocument disallowedUnresolved = wrapSection(sectionWith(List.of(validRow), null, null,
                    List.of(), List.of(), List.of(new TopicMatrixRow("tm1", "R", "G12", List.of(),
                            List.of(new UnresolvedNode("CODE1", "Topic")), List.of(), QuotaEnforcement.REQUIRED))));
            assertThatThrownBy(() -> ExamStructureValidator.validate(disallowedUnresolved, 8, noUnresolved))
                    .isInstanceOf(ExamStructureInvalidException.class)
                    .satisfies(ex -> assertThat(((ExamStructureInvalidException) ex).details())
                            .anySatisfy(d -> {
                                assertThat(d.code()).isEqualTo("STRUCTURE_FIELD_INVALID");
                                assertThat(d.field()).isEqualTo("sections.topicMatrix");
                            }));

            ExamStructureDocument validZeroEmptyTopic = wrapSection(sectionWith(List.of(validRow), null, null,
                    List.of(), List.of(), List.of(new TopicMatrixRow("tm-ok", "Ok", "G12", List.of(), List.of(),
                            List.of(new TopicMatrixRow.Cell("NB", 0)), QuotaEnforcement.REQUIRED))));
            ExamStructureValidator.validate(validZeroEmptyTopic, 8, TSA_RULES);

            assertThatThrownBy(() -> MAPPER.readValue("""
                    {"id":"tm1","name":"R","gradeCode":"G12","nodeIds":[],"cells":[null],"enforcement":"REQUIRED"}
                    """, TopicMatrixRow.class)).isInstanceOf(JsonMappingException.class);

            QuestionBlock negBlockStatementsIn = new QuestionBlock("b1", "B1", QuestionType.TRUE_FALSE, 40, null, null,
                    null, null, null, null, null, BigDecimal.ONE, null, null, null, null, null, null,
                    new ItemShape(null, null, null, null, List.of(-5), null), null, null, null, null, null, null,
                    null, null, null);
            QuestionBlock negBlockOptionsIn = new QuestionBlock("b1", "B1", QuestionType.SINGLE_CHOICE, 40, null, null,
                    null, null, null, null, null, BigDecimal.ONE, null, null, null, null, null, null,
                    new ItemShape(null, null, null, null, null, List.of(-1)), null, null, null, null, null, null,
                    null, null, null);
            QuestionBlock negCondStatementsIn = new QuestionBlock("b1", "B1", QuestionType.QUESTION_SET, 20, 2, 10,
                    null, null, null, null, null, BigDecimal.ONE, null, null, null, null, null,
                    List.of(new ChildCondition(1, 10, List.of(), QuestionType.TRUE_FALSE,
                            new ItemShape(null, null, null, null, List.of(-2), null), "NB", null)),
                    null, null, null, null, null, null, null, null, null, null);
            assertFieldInvalid(singlePartDoc("TOAN", 40, List.of(negBlockStatementsIn), null, null),
                    "blocks.itemShape.statementsIn");
            assertFieldInvalid(singlePartDoc("TOAN", 40, List.of(negBlockOptionsIn), null, null),
                    "blocks.itemShape.optionsIn");
            assertFieldInvalid(singlePartDoc("VAN", 20, List.of(negCondStatementsIn), null, null),
                    "blocks.childConditions.itemShape.statementsIn");
            ExamStructureValidator.validate(singlePartDoc("TOAN", 40, List.of(negBlockStatementsIn), null, null), 8,
                    null);
        }

        private void assertFieldInvalid(ExamStructureDocument doc, String expectedField) {
            assertThatThrownBy(() -> ExamStructureValidator.validate(doc, 8, TSA_RULES))
                    .isInstanceOf(ExamStructureInvalidException.class)
                    .satisfies(ex -> assertThat(((ExamStructureInvalidException) ex).details())
                            .anySatisfy(d -> {
                                assertThat(d.code()).isEqualTo("STRUCTURE_FIELD_INVALID");
                                assertThat(d.field()).isEqualTo(expectedField);
                            }));
        }

        private void assertRejectedCleanly(ExamStructureDocument doc, String scope) {
            assertRejectedCleanly(doc, scope, doc.toString());
        }

        private void assertRejectedCleanly(ExamStructureDocument doc, String scope, String label) {
            ExamContext ctx = new ExamContext("TSA", scope, null, null, "PER_PART", 60, "STANDARD",
                    BigDecimal.valueOf(100));
            Throwable caught = null;
            try {
                ExamStructureValidator.validate(doc, 8, TSA_RULES);
                new KindSaveGate().check(ctx, null, doc, TSA_RULES);
            } catch (Throwable ex) {
                caught = ex;
            }
            assertThat(caught).as("Expected rejection for %s", label)
                    .isNotNull()
                    .satisfies(ex -> assertThat(ex instanceof ExamStructureInvalidException
                            || ex instanceof BusinessRuleException)
                            .as("Unexpected exception type %s for %s", ex.getClass().getName(), label)
                            .isTrue());
        }

        private QuestionBlock row(String id, QuestionType type, int count, BlockMatrix matrix) {
            return new QuestionBlock(id, id, type, count, null, null, null, matrix, null, null, null,
                    BigDecimal.ONE, null, null, null, null, null, null, null, null, null, null, null,
                    null, null, null, null, null);
        }

        private QuestionBlock ranged(String id, int total, CountRange sets, CountRange size) {
            return new QuestionBlock(id, id, QuestionType.QUESTION_SET, total, null, null, null, null, null,
                    null, null, BigDecimal.ONE, null, null, null, null, null, null, null, null, null, null,
                    null, null, sets, size, null, null);
        }

        private ExamStructureDocument singlePartDoc(String subject, int count, List<QuestionBlock> blocks,
                BlockMatrix matrix, AnswerQuotas quotas) {
            ExamSection section = new ExamSection("s-" + subject.toLowerCase(), subject, count, null, quotas, matrix,
                    null, blocks, List.of(), null, null, List.of(), null,
                    "TOAN".equals(subject) ? SectionLayout.CUSTOM : null, List.of());
            return wrapSection(section);
        }

        private ExamStructureDocument wrapSection(ExamSection section) {
            return wrapPart(partWith(List.of(section), List.of(), List.of()));
        }

        private ExamStructureDocument wrapPart(ExamPart part) {
            return new ExamStructureDocument(List.of(part));
        }

        private ExamPart partWith(List<ExamSection> sections, List<ExamPartOption> options, List<ExamSection> pool) {
            return new ExamPart("p1", 1, "Part 1", 60, 40, 40, 40,
                    new PartParticipation(ParticipationMode.ALL, null), BigDecimal.valueOf(40),
                    sections, options, pool, null);
        }

        private ExamSection sectionWith(List<QuestionBlock> blocks, AnswerQuotas quotas, BlockMatrix matrix,
                List<TopicQuota> topicQuotas, List<MapidRule> mapidRules, List<TopicMatrixRow> topicMatrix) {
            return new ExamSection("s-toan", "TOAN", 40, null, quotas, matrix, null, blocks, topicQuotas,
                    null, null, mapidRules, null, SectionLayout.CUSTOM, topicMatrix);
        }
    }

    static void assertMatchesSchema(JsonNode root) {
        assertThat(root.isObject()).isTrue();
        assertThat(root.has("cases") && root.get("cases").isArray()).isTrue();
        assertThat(root.get("cases").size()).isPositive();
        for (JsonNode c : root.get("cases")) {
            assertThat(c.isObject()).isTrue();
            c.fieldNames().forEachRemaining(field -> assertThat(ALLOWED_CASE_FIELDS).contains(field));
            assertThat(c.path("name").isTextual()).isTrue();
            assertThat(c.path("kind").isTextual()).isTrue();
            assertThat(ALLOWED_SCOPES).contains(c.path("scope").asText());
            assertThat(!c.has("stored") || c.get("stored").isNull() || c.get("stored").isObject()).isTrue();
            assertThat(c.has("sent") && c.get("sent").isObject()).isTrue();
            assertThat(c.has("result")).isTrue();
            JsonNode result = c.get("result");
            if (result.isTextual()) {
                assertThat(result.asText()).isEqualTo("accept");
            } else {
                assertThat(result.isObject()).isTrue();
                result.fieldNames().forEachRemaining(field -> assertThat(Set.of("code", "target")).contains(field));
                assertThat(result.has("code") && result.get("code").isTextual()).isTrue();
                assertThat(result.has("target") && result.get("target").isObject()).isTrue();
                JsonNode target = result.get("target");
                target.fieldNames().forEachRemaining(field -> {
                    assertThat(ALLOWED_TARGET_FIELDS).contains(field);
                    if ("position".equals(field)) {
                        assertThat(target.get(field).isIntegralNumber()).isTrue();
                    } else {
                        assertThat(target.get(field).isTextual()).isTrue();
                    }
                });
            }
        }
    }

    static void runCase(JsonNode c) {
        String kind = c.path("kind").asText();
        ExamKindStructureRules rules = "TSA".equals(kind) ? TSA_RULES : null;
        ExamStructureDocument stored = c.has("stored") && !c.get("stored").isNull()
                ? CODEC.read(c.get("stored")) : null;
        ExamStructureDocument sent = CODEC.read(c.get("sent"));
        ExamContext ctx = contextFor(c);
        KindSaveGate gate = new KindSaveGate();
        JsonNode expected = c.get("result");

        if (expected.isTextual() && "accept".equals(expected.asText())) {
            ExamStructureValidator.validate(sent, 8, rules);
            gate.check(ctx, stored, sent, rules);
            if (rules != null) {
                List<KindRuleViolation> saveViolations = KindStructureRuleSet
                        .check(ctx, rules, stored, sent, n -> null).stream()
                        .filter(v -> v.severity() == KindRuleViolation.Severity.SAVE)
                        .toList();
                assertThat(saveViolations).isEmpty();
            }
            return;
        }

        String expectedCode = expected.path("code").asText();
        JsonNode targetNode = expected.path("target");
        KindRuleViolation.Target expectedTarget = new KindRuleViolation.Target(
                textOrNull(targetNode, "sectionId"),
                textOrNull(targetNode, "blockId"),
                textOrNull(targetNode, "rowId"),
                targetNode.has("position") ? targetNode.get("position").intValue() : null,
                textOrNull(targetNode, "field"));

        try {
            ExamStructureValidator.validate(sent, 8, rules);
        } catch (ExamStructureInvalidException ex) {
            assertThat(expectedTarget.sectionId()).isNull();
            assertThat(expectedTarget.blockId()).isNull();
            assertThat(expectedTarget.rowId()).isNull();
            assertThat(expectedTarget.position()).isNull();
            assertThat(ex.details()).anySatisfy(detail -> {
                assertThat(detail.code()).isEqualTo(expectedCode);
                assertThat(detail.field()).isEqualTo(expectedTarget.field());
            });
            return;
        } catch (BusinessRuleException ex) {
            assertThat(ex.getCode()).isEqualTo(expectedCode);
            assertThat(expectedTarget).isEqualTo(new KindRuleViolation.Target(null, null, null, null, null));
            return;
        }

        assertThat(rules).as("Non-TSA rejection should be caught by validator: %s", c.path("name").asText()).isNotNull();
        assertThatThrownBy(() -> gate.check(ctx, stored, sent, rules))
                .isInstanceOf(ExamStructureInvalidException.class)
                .satisfies(ex -> assertThat(((ExamStructureInvalidException) ex).details())
                        .anySatisfy(d -> assertThat(d.code()).isEqualTo(expectedCode)));

        List<KindRuleViolation> saveViolations = KindStructureRuleSet
                .check(ctx, rules, stored, sent, n -> null).stream()
                .filter(v -> v.severity() == KindRuleViolation.Severity.SAVE)
                .toList();
        assertThat(saveViolations).anySatisfy(v -> {
            assertThat(v.code()).isEqualTo(expectedCode);
            assertThat(v.target()).isEqualTo(expectedTarget);
        });
    }

    static JsonNode readCases(String file) {
        try {
            return MAPPER.readTree(casesDir().resolve(file).toFile());
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    private static ExamContext contextFor(JsonNode c) {
        return new ExamContext(c.path("kind").asText(), c.path("scope").asText(), null, null,
                "PER_PART", 60, "STANDARD", BigDecimal.valueOf(100));
    }

    private static JsonNode findCase(String namePart) {
        for (JsonNode c : SAVE_CASES.path("cases")) {
            if (c.path("name").asText().contains(namePart)) {
                return c;
            }
        }
        throw new IllegalStateException("Missing case containing: " + namePart);
    }

    private static String textOrNull(JsonNode node, String field) {
        return node.has(field) && !node.get(field).isNull() ? node.get(field).asText() : null;
    }

    private static Properties loadProperties(String resourceName) throws IOException {
        Properties props = new Properties();
        try (InputStreamReader reader = new InputStreamReader(
                new ClassPathResource(resourceName).getInputStream(), StandardCharsets.UTF_8)) {
            props.load(reader);
        }
        return props;
    }

    private static Path casesDir() {
        for (Path candidate : List.of(Path.of("..", "contracts", "exam-structure", "cases"),
                Path.of("contracts", "exam-structure", "cases"))) {
            if (Files.isDirectory(candidate)) {
                return candidate.normalize();
            }
        }
        throw new IllegalStateException("Could not locate contracts/exam-structure/cases");
    }

    static ExamKindStructureRules loadTsaRules() {
        String sql = readTsaMigrationSql();
        Matcher matcher = Pattern.compile("SET\\s+structure_rules\\s*=\\s*'(\\{.*?\\})'::jsonb", Pattern.DOTALL)
                .matcher(sql);
        if (!matcher.find()) {
            throw new IllegalStateException("Could not locate structure_rules JSON in TSA migration SQL");
        }
        try {
            return MAPPER.readValue(matcher.group(1), ExamKindStructureRules.class);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    private static String readTsaMigrationSql() {
        String resource = "/db/migration/exam/V202612020131__tsa_kind_profile.sql";
        try (InputStream stream = KindStructureRuleCasesTest.class.getResourceAsStream(resource)) {
            if (stream != null) {
                return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            }
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
        for (Path candidate : List.of(
                Path.of("src", "main", "resources", "db", "migration", "exam", "V202612020131__tsa_kind_profile.sql"),
                Path.of("backend", "src", "main", "resources", "db", "migration", "exam",
                        "V202612020131__tsa_kind_profile.sql"))) {
            if (Files.isRegularFile(candidate)) {
                try {
                    return Files.readString(candidate, StandardCharsets.UTF_8);
                } catch (IOException ex) {
                    throw new UncheckedIOException(ex);
                }
            }
        }
        throw new IllegalStateException("Could not locate V202612020131__tsa_kind_profile.sql");
    }
}
