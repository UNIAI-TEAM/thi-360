package vn.unicom.thi360.exam.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.questionbank.spi.QuestionType;
import vn.unicom.thi360.shared.api.BusinessRuleException;

class ExamStructureValidatorTests {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void subjectChoiceCountsEachPickAsAPath() {
        List<ExamSection> subjects = sections("MATH", "VAN", "ANH", "LY", "HOA");
        ExamPartOption science = new ExamPartOption("option-science", OptionKind.SUBJECT_CHOICE,
                "SCIENCE", "Khoa học", 3, List.of(17, 17, 16), subjects, List.of(), null);
        ExamPartOption english = new ExamPartOption("option-english", OptionKind.SUBJECT,
                "ENGLISH", "Tiếng Anh", null, null, List.of(), List.of(), null);
        ExamPart part = new ExamPart("part-1", 1, "choice", 50, 50, 50, 50,
                new PartParticipation(ParticipationMode.CHOICE, 1), null, List.of(), List.of(science, english));

        assertThat(ExamStructureValidator.countPaths(new ExamStructureDocument(List.of(part)))).isEqualTo(11);
    }

    @Test
    void includeDescendantsIsRejected() {
        KnowledgeScope removedField = new KnowledgeScope(List.of(UUID.randomUUID()), List.of());
        removedField.captureLegacyField("includeDescendants", MAPPER.getNodeFactory().booleanNode(true));
        QuestionBlock block = new QuestionBlock("block", "single", QuestionType.SINGLE_CHOICE, 1,
                null, null, removedField, null, null, null, false, null, List.of(), null,
                true, false, List.of(), List.of(), null, List.of(), false, List.of(), null);
        ExamSection section = new ExamSection("section", "MATH", 1, null, null, null,
                null, List.of(block));
        ExamPart part = fixedPart("part", List.of(section));

        assertThatThrownBy(() -> ExamStructureValidator.validate(new ExamStructureDocument(List.of(part))))
                .isInstanceOf(BusinessRuleException.class)
                .extracting(ex -> ((BusinessRuleException) ex).getCode())
                .isEqualTo("EXAM_STRUCTURE_INVALID");
    }

    @Test
    void subjectChoiceWithMoreThanEightSubjectsIsRejected() {
        List<ExamSection> subjects = sections("A", "B", "C", "D", "E", "F", "G", "H", "I");
        ExamPartOption choice = new ExamPartOption("choice", OptionKind.SUBJECT_CHOICE,
                "SCIENCE", null, 3, List.of(1, 1, 1), subjects, List.of(), null);
        ExamPart part = new ExamPart("part", 1, "p", 9, 9, 9, 9,
                new PartParticipation(ParticipationMode.CHOICE, 1), null, List.of(), List.of(choice));

        assertThatThrownBy(() -> ExamStructureValidator.validate(new ExamStructureDocument(List.of(part))))
                .isInstanceOf(BusinessRuleException.class)
                .extracting(ex -> ((BusinessRuleException) ex).getCode())
                .isEqualTo("EXAM_STRUCTURE_INVALID");
    }

    @Test
    void moreThanTwoHundredPathsIsRejected() {
        List<ExamPart> parts = new ArrayList<>();
        for (int p = 0; p < 3; p++) {
            List<ExamSection> subjects = sections("A" + p, "B" + p, "C" + p, "D" + p, "E" + p);
            ExamPartOption choice = new ExamPartOption("choice-" + p, OptionKind.SUBJECT_CHOICE,
                    "SCIENCE-" + p, null, 3, List.of(1, 1, 1), subjects, List.of(), null);
            parts.add(new ExamPart("part-" + p, p + 1, "p", 1, 1, 1, 1,
                    new PartParticipation(ParticipationMode.CHOICE, 1), null, List.of(), List.of(choice)));
        }

        assertThatThrownBy(() -> ExamStructureValidator.validate(new ExamStructureDocument(parts)))
                .isInstanceOf(BusinessRuleException.class)
                .extracting(ex -> ((BusinessRuleException) ex).getCode())
                .isEqualTo("EXAM_PATH_LIMIT_EXCEEDED");
    }

    @Test
    void draftMayOmitQuestionCountsButIdsMustBeUnique() {
        ExamSection section = new ExamSection("section", "MATH", null, null, null, null,
                null, List.of(new QuestionBlock("block", "single", null, null, null, null,
                null, null, null, null, false, null, List.of(), null, true, false,
                List.of(), List.of(), null, List.of(), false, List.of(), null)));
        ExamPart part = fixedPart("part", List.of(section));
        ExamStructureValidator.validate(new ExamStructureDocument(List.of(part)));

        ExamPart duplicate = fixedPart("part", List.of());
        assertThatThrownBy(() -> ExamStructureValidator.validate(new ExamStructureDocument(List.of(part, duplicate))))
                .isInstanceOf(BusinessRuleException.class)
                .extracting(ex -> ((BusinessRuleException) ex).getCode())
                .isEqualTo("EXAM_STRUCTURE_INVALID");
    }

    @Test
    void jsonCodecRoundTripsB9Fields() {
        KnowledgeScope scope = new KnowledgeScope(List.of(UUID.randomUUID()), List.of("VACT-TOAN"));
        ExamSection section = new ExamSection("section", "MATH", 50, scope,
                new AnswerQuotas(MatrixUnit.COUNT, List.of(new AnswerQuota(QuestionType.SINGLE_CHOICE, java.math.BigDecimal.valueOf(35)))),
                null, null, List.of(new QuestionBlock("block", "single", null, null, null, null,
                null, null, null, "HSA_MATH_SINGLE", false, java.math.BigDecimal.ONE, List.of(), null,
                true, false, List.of(), List.of(), null, List.of(), false, List.of(), null)));
        ExamPart part = fixedPart("part", List.of(section));
        ExamStructureDocument original = new ExamStructureDocument(List.of(part));
        ExamStructureCodec codec = new ExamStructureCodec(MAPPER);

        ExamStructureDocument decoded = codec.read(codec.writeString(original));

        assertThat(decoded).isEqualTo(original);
        assertThat(decoded.parts().getFirst().sections().getFirst().answerQuotas().items()).hasSize(1);
    }

    @Test
    void b10ScienceChoiceGroupsAndSetCountsRoundTrip() {
        ExamSection physics = new ExamSection("physics", "LY", 17, null, null, null,
                ChoiceGroup.NATURAL, List.of());
        ExamSection history = new ExamSection("history", "SU", 16, null, null, null,
                ChoiceGroup.SOCIAL, List.of());
        QuestionBlock literatureSet = new QuestionBlock("lit-set", "Đọc ngữ liệu",
                QuestionType.QUESTION_SET, null, 5, 5, null, null, null, null,
                false, null, List.of(), null, true, false, List.of(), List.of(), null,
                List.of(), false, List.of(), null);
        ExamSection literature = new ExamSection("literature", "VAN", null, null, null, null,
                null, List.of(literatureSet));
        ExamStructureDocument document = new ExamStructureDocument(List.of(
                fixedPart("part", List.of(physics, history, literature))));

        ExamStructureDocument decoded = new ExamStructureCodec(MAPPER)
                .read(new ExamStructureCodec(MAPPER).writeString(document));

        assertThat(decoded.parts().getFirst().sections().get(0).choiceGroup()).isEqualTo(ChoiceGroup.NATURAL);
        assertThat(decoded.parts().getFirst().sections().get(1).choiceGroup()).isEqualTo(ChoiceGroup.SOCIAL);
        assertThat(decoded.parts().getFirst().sections().get(2).blocks().getFirst().setCount()).isEqualTo(5);
        assertThat(decoded.parts().getFirst().sections().get(2).blocks().getFirst().setSize()).isEqualTo(5);
    }

    @Test
    void rejectsFractionalMatrixAndAnswerQuotaValues() {
        BlockMatrix fractionalMatrix = new BlockMatrix(MatrixMode.SEPARATE, MatrixUnit.PERCENT,
                List.of(), List.of(new MatrixDimensionValue("G10", new BigDecimal("33.5"))),
                List.of(), List.of());
        AnswerQuotas fractionalAnswer = new AnswerQuotas(MatrixUnit.COUNT,
                List.of(new AnswerQuota(QuestionType.SINGLE_CHOICE, new BigDecimal("1.5"))));
        for (ExamSection section : List.of(
                new ExamSection("s1", "MATH", 1, null, null, fractionalMatrix, null, List.of()),
                new ExamSection("s2", "MATH", 1, null, fractionalAnswer, null, null, List.of()))) {
            assertThatThrownBy(() -> ExamStructureValidator.validate(
                    new ExamStructureDocument(List.of(fixedPart("p", List.of(section))))))
                    .isInstanceOf(BusinessRuleException.class)
                    .extracting(ex -> ((BusinessRuleException) ex).getCode())
                    .isEqualTo("EXAM_STRUCTURE_INVALID");
        }
    }

    // ---- UNI-2941 (plan T1 AC-8, AC-10; B9 L4-L6; P-18): value rules of a kind with structure rules ----

    private static final ExamKindStructureRules TSA = new ExamKindStructureRules(60, 20, 1,
            List.of(QuestionType.SINGLE_CHOICE, QuestionType.TRUE_FALSE, QuestionType.SHORT_ANSWER,
                    QuestionType.MATCHING), null, true, true, List.of("TOAN"), List.of("TOAN"), true, null);

    @Test
    void kindWithRulesTakesOneDecimalPercentsInMatricesQuotasAndRows() {
        BlockMatrix subjectMatrix = percentMatrix(QuotaBasis.QUESTION, List.of(d("G10", "15"), d("G11", "37.5"),
                d("G12", "47.5")), List.of(d("NB", "10"), d("TH", "42.5"), d("VD", "35"), d("VDC", "12.5")));
        BlockMatrix rowMatrix = percentMatrix(QuotaBasis.QUESTION, List.of(), List.of(d("NB", "33.3"), d("TH", "66.7")));
        AnswerQuotas quotas = new AnswerQuotas(MatrixUnit.PERCENT, List.of(q(QuestionType.SINGLE_CHOICE, "50"),
                q(QuestionType.SHORT_ANSWER, "27.5"), q(QuestionType.TRUE_FALSE, "17.5"), q(QuestionType.MATCHING, "5")));
        ExamSection section = new ExamSection("s", "TOAN", 40, null, quotas, subjectMatrix, null, List.of(
                percentRow("a", "33.3", rowMatrix), percentRow("b", "66.7", null)));

        ExamStructureValidator.validate(document(section), 8, TSA);
    }

    @Test
    void kindWithRulesRejectsPercentValuesOutsideTheRule() {
        assertField(TSA, sectionWithQuotas(MatrixUnit.PERCENT, q(QuestionType.SINGLE_CHOICE, "37.55")), "sections.answerQuotas");
        assertField(TSA, sectionWithQuotas(MatrixUnit.PERCENT, q(QuestionType.SINGLE_CHOICE, "101")), "sections.answerQuotas");
        assertField(TSA, sectionWithQuotas(MatrixUnit.PERCENT, q(QuestionType.SINGLE_CHOICE, "-5")), "sections.answerQuotas");
        assertField(TSA, sectionWithQuotas(MatrixUnit.COUNT, q(QuestionType.SINGLE_CHOICE, "0")), "sections.answerQuotas");
        assertField(TSA, sectionWithQuotas(MatrixUnit.COUNT, q(QuestionType.SINGLE_CHOICE, "9999999999")),
                "sections.answerQuotas");
        assertField(TSA, sectionWithMatrix(percentMatrix(QuotaBasis.QUESTION, List.of(),
                List.of(d("NB", "37.55"), d("TH", "62.45")))), "sections.matrix.byDifficulty");
        assertField(TSA, sectionWithMatrix(new BlockMatrix(MatrixMode.SEPARATE, MatrixUnit.COUNT, List.of(), List.of(),
                List.of(d("NB", "4.5")), List.of())), "sections.matrix.byDifficulty");
        assertField(TSA, sectionWithMatrix(new BlockMatrix(MatrixMode.SEPARATE, MatrixUnit.PERCENT, List.of(), List.of(),
                List.of(d("NB", "37.5"), d("TH", "62.5")), List.of(), QuotaEnforcement.REFERENCE,
                QuotaEnforcement.REFERENCE, QuotaBasis.POINTS)), "sections.matrix.byDifficulty");
        assertField(TSA, new ExamSection("s", "TOAN", 10, null, null, null, null,
                List.of(percentRow("a", "37.55", null))), "blocks.questionPercent");
    }

    @Test
    void kindWithoutRulesKeepsTodaysValueRules() {
        ExamStructureValidator.validate(document(sectionWithQuotas(MatrixUnit.COUNT, q(QuestionType.SINGLE_CHOICE, "0"))), 8, null);
        ExamStructureValidator.validate(document(sectionWithQuotas(MatrixUnit.PERCENT, q(QuestionType.SINGLE_CHOICE, "105"))), 8, null);
        assertField(null, sectionWithQuotas(MatrixUnit.PERCENT, q(QuestionType.SINGLE_CHOICE, "37.5")), "sections.answerQuotas");
        assertField(null, sectionWithMatrix(percentMatrix(QuotaBasis.QUESTION, List.of(),
                List.of(d("NB", "10"), d("TH", "42.5"), d("VD", "35"), d("VDC", "12.5")))), "sections.matrix.byDifficulty");
        assertField(null, new ExamSection("s", "TOAN", 10, null, null, null, null,
                List.of(percentRow("a", "100", null))), "blocks.questionPercent");
    }

    @Test
    void kindWithoutRulesRejectsAtLeastAndFormatSetsButNormalizesExplicitExact() throws Exception {
        AnswerQuota atLeast = new AnswerQuota(QuestionType.SHORT_ANSWER, new BigDecimal("1"), AnswerQuotaOperator.AT_LEAST, null);
        AnswerQuota formats = new AnswerQuota(QuestionType.SHORT_ANSWER, new BigDecimal("1"), null,
                java.util.Set.of(vn.unicom.thi360.questionbank.spi.AnswerFormat.INTEGER));
        assertField(null, sectionWithQuotas(MatrixUnit.COUNT, atLeast, q(QuestionType.SINGLE_CHOICE, "9")), "sections.answerQuotas");
        assertField(null, sectionWithQuotas(MatrixUnit.COUNT, formats, q(QuestionType.SINGLE_CHOICE, "9")), "sections.answerQuotas");
        ExamStructureValidator.validate(document(sectionWithQuotas(MatrixUnit.COUNT, atLeast, q(QuestionType.SINGLE_CHOICE, "9"))), 8, TSA);

        ExamStructureCodec codec = new ExamStructureCodec(MAPPER);
        ExamStructureDocument explicit = codec.read("{\"parts\":[{\"id\":\"p\",\"sections\":[{\"id\":\"s\",\"subjectCode\":\"TOAN\","
                + "\"answerQuotas\":{\"unit\":\"COUNT\",\"items\":[{\"answerType\":\"SINGLE_CHOICE\",\"value\":10,"
                + "\"operator\":\"EXACT\",\"answerFormats\":[]}]}}]}]}");
        ExamStructureValidator.validate(explicit, 8, null);
        ExamStructureDocument plain = document(sectionWithQuotas(MatrixUnit.COUNT, q(QuestionType.SINGLE_CHOICE, "10")));
        assertThat(codec.writeString(explicit)).doesNotContain("operator").doesNotContain("answerFormats");
        assertThat(explicit.parts().getFirst().sections().getFirst().answerQuotas())
                .isEqualTo(plain.parts().getFirst().sections().getFirst().answerQuotas());
    }

    @Test
    void unresolvedMapidCodesOnlyForAKindThatAllowsThem() {
        MapidRule unresolvedOnly = new MapidRule("r1", MapidRuleType.SOURCE, null, List.of(), null, null, null,
                List.of(new UnresolvedNode("TOAN12-1", "Hàm số")));
        MapidRule empty = new MapidRule("r1", MapidRuleType.SOURCE, null, List.of(), null, null, null, List.of());

        ExamStructureValidator.validate(document(mapidSection(unresolvedOnly)), 8, TSA);
        assertField(TSA, mapidSection(empty), "sections.mapidRules");
        assertField(null, mapidSection(unresolvedOnly), "sections.mapidRules");
        assertField(null, mapidSection(empty), "sections.mapidRules");
    }

    private static void assertField(ExamKindStructureRules rules, ExamSection section, String field) {
        assertThatThrownBy(() -> ExamStructureValidator.validate(document(section), 8, rules))
                .isInstanceOf(ExamStructureInvalidException.class)
                .extracting(ex -> ((ExamStructureInvalidException) ex).details().getFirst().field())
                .isEqualTo(field);
    }

    private static ExamStructureDocument document(ExamSection section) {
        return new ExamStructureDocument(List.of(fixedPart("p", List.of(section))));
    }

    private static ExamSection sectionWithQuotas(MatrixUnit unit, AnswerQuota... items) {
        return new ExamSection("s", "HOA", 13, null, new AnswerQuotas(unit, List.of(items)), null, null, List.of());
    }

    private static ExamSection sectionWithMatrix(BlockMatrix matrix) {
        return new ExamSection("s", "TOAN", 40, null, null, matrix, null, List.of());
    }

    private static ExamSection mapidSection(MapidRule rule) {
        return new ExamSection("s", "TOAN", 10, null, null, null, null, List.of(), List.of(), null, MapidMode.MATRIX,
                List.of(rule));
    }

    private static BlockMatrix percentMatrix(QuotaBasis basis, List<MatrixDimensionValue> grades,
            List<MatrixDimensionValue> difficulties) {
        return new BlockMatrix(MatrixMode.SEPARATE, MatrixUnit.PERCENT, List.of(), grades, difficulties, List.of(),
                QuotaEnforcement.REQUIRED, QuotaEnforcement.REQUIRED, basis);
    }

    private static QuestionBlock percentRow(String id, String percent, BlockMatrix matrix) {
        return new QuestionBlock(id, null, QuestionType.SINGLE_CHOICE, null, null, null, null, matrix, null, null,
                null, BigDecimal.ONE, null, null, null, null, null, null, null, null, null, null, null,
                new BigDecimal(percent), null, null, null, null);
    }

    private static MatrixDimensionValue d(String code, String value) {
        return new MatrixDimensionValue(code, new BigDecimal(value));
    }

    private static AnswerQuota q(QuestionType type, String value) {
        return new AnswerQuota(type, new BigDecimal(value));
    }

    private static ExamPart fixedPart(String id, List<ExamSection> sections) {
        return new ExamPart(id, 1, "part", 1, null, null, null,
                new PartParticipation(ParticipationMode.ALL, null), null, sections, List.of());
    }

    private static List<ExamSection> sections(String... codes) {
        List<ExamSection> result = new ArrayList<>();
        for (int i = 0; i < codes.length; i++) {
            result.add(new ExamSection("section-" + codes[i], codes[i], null, null, null, null,
                    null, List.of()));
        }
        return result;
    }
}
