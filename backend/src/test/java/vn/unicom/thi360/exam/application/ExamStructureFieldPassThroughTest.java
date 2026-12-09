package vn.unicom.thi360.exam.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.exam.api.ExamOverviewRequest;
import vn.unicom.thi360.exam.domain.AnswerQuota;
import vn.unicom.thi360.exam.domain.AnswerQuotaOperator;
import vn.unicom.thi360.exam.domain.AnswerQuotas;
import vn.unicom.thi360.exam.domain.AudioRequirement;
import vn.unicom.thi360.exam.domain.CountRange;
import vn.unicom.thi360.exam.domain.ChildCondition;
import vn.unicom.thi360.exam.domain.DisplaySegment;
import vn.unicom.thi360.exam.domain.ExamPart;
import vn.unicom.thi360.exam.domain.ExamPartOption;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.ExamStructureCodec;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;
import vn.unicom.thi360.exam.domain.ExamStructureOps;
import vn.unicom.thi360.exam.domain.ExamStructureValidator;
import vn.unicom.thi360.exam.domain.ItemShape;
import vn.unicom.thi360.exam.domain.MapidMode;
import vn.unicom.thi360.exam.domain.MapidRule;
import vn.unicom.thi360.exam.domain.MapidRuleType;
import vn.unicom.thi360.exam.domain.MatrixUnit;
import vn.unicom.thi360.exam.domain.OptionKind;
import vn.unicom.thi360.exam.domain.QuestionBlock;
import vn.unicom.thi360.exam.domain.QuotaEnforcement;
import vn.unicom.thi360.exam.domain.SectionLayout;
import vn.unicom.thi360.exam.domain.TopicMatrixRow;
import vn.unicom.thi360.exam.domain.UnresolvedNode;
import vn.unicom.thi360.questionbank.spi.AnswerFormat;
import vn.unicom.thi360.questionbank.spi.QuestionType;

/**
 * BE-16 row 4: one structure that carries every new field goes through each stage that rebuilds
 * {@code ExamPart} or {@code ExamSection}, and is asserted after every stage. A stage that rebuilds a record
 * with an old constructor drops the new fields silently, which a save-then-read test never notices.
 */
class ExamStructureFieldPassThroughTest {
    private static final List<DisplaySegment> SEGMENTS = List.of(
            new DisplaySegment("P1", "Phần I", 1, 9, 36, new BigDecimal("50")),
            new DisplaySegment("P2", "Phần II", 10, 15, 6, new BigDecimal("100")));

    private final ExamStructureCodec codec = new ExamStructureCodec(new ObjectMapper());

    @Test
    void everyNewFieldSurvivesEachStage() {
        ExamStructureDocument stored = structure();
        ExamStructureValidator.validate(stored);
        assertIntact(stored, "fixture", true);

        ExamStructureDocument saved = codec.read(codec.writeString(stored));
        assertThat(saved).isEqualTo(stored);
        assertIntact(saved, "save and read", true);

        assertIntact(ExamStructureOps.assignMissingIds(saved), "assignMissingIds", true);
        assertIntact(ExamStructureOps.regenerateIds(saved), "exam clone (regenerateIds)", true);
        assertIntact(ExamStructureOps.restoreTemplateOwned(saved, saved, null), "restore, no template", true);
        assertIntact(ExamStructureOps.restoreTemplateOwned(saved, saved, saved), "restore, template-owned", true);

        assertIntact(ExamStructurePresentation.withPositionRanges(saved), "presentation", true);
    }

    @Test
    void overviewApplyKeepsAudioConditionsAndSegments() {
        ExamStructureDocument stored = structure();

        var duration = ExamOverview.apply(stored, List.of(
                new ExamOverviewRequest.Row("p", null, null, null, null, 90, null)));
        assertIntact(duration, "overview: part duration", true);
        assertThat(duration.parts().getFirst().durationMinutes()).isEqualTo(90);

        var sectionCount = ExamOverview.apply(stored, List.of(
                new ExamOverviewRequest.Row("p", "s1", null, null, 8, null, null)));
        assertIntact(sectionCount, "overview: section row", true);

        // Valid at the starting count (8): segments cover 1..8 and sum to the part's 150 points.
        List<DisplaySegment> eight = List.of(
                new DisplaySegment("P1", "Phần I", 1, 5, 5, new BigDecimal("60")),
                new DisplaySegment("P2", "Phần II", 6, 8, 3, new BigDecimal("90")));
        ExamStructureDocument single = new ExamStructureDocument(List.of(new ExamPart("p", 1, "Phần", null, 8,
                null, null, null, new BigDecimal("150"), List.of(structure().parts().getFirst().sections().getFirst()),
                List.of(), List.of(), null, eight)));
        ExamStructureValidator.validate(single);
        var propagated = ExamOverview.apply(single, List.of(
                new ExamOverviewRequest.Row("p", null, null, null, 9, null, null)));
        assertThat(propagated.parts().getFirst().questionCount()).isEqualTo(9);
        assertThat(propagated.parts().getFirst().sections().getFirst().questionCount()).isEqualTo(9);
        // UNI-1769: changing questionCount away from template displaySegments drops stale segments so saving passes validation.
        assertThat(propagated.parts().getFirst().displaySegments()).isEmpty();
        ExamStructureValidator.validate(propagated);
    }

    @Test
    void checkInputsKeepTheNewFields() {
        ExamStructureDocument stored = structure();

        var otherSectionMasked = ExamCheckDraftInputs.maskSections(stored, Set.of("s2"));
        assertIntact(otherSectionMasked, "check input: another section masked", true);

        var optionMasked = DefaultExamChecker.maskInvalidOptions(stored, Set.of(new vn.unicom.thi360.exam.domain.solver.ChosenOption("p", "opt")));
        assertIntact(optionMasked, "check input: option masked", true);
        assertThat(optionMasked.parts().getFirst().options().getFirst().sections()).isEmpty();

        var maskedSection = ExamCheckDraftInputs.maskSections(stored, Set.of("s1"))
                .parts().getFirst().sections().getFirst();
        assertThat(maskedSection.audioRequirement()).as("masked section keeps its audio condition")
                .isEqualTo(AudioRequirement.REQUIRED);
        assertThat(ExamCheckDraftInputs.maskSections(stored, Set.of("s1")).parts().getFirst().displaySegments())
                .isEqualTo(SEGMENTS);
    }

    @Test
    void previewTargetKeepsTheNewFields() {
        var selection = PreviewSectionTarget.select(structure(), "s1", 8);

        assertIntact(selection.document(), "preview target", true);
        assertThat(selection.document().parts().getFirst().sections()).hasSize(1);
    }

    @Test
    void previewTargetFollowsEditedSubjectChoiceCountsByPick() {
        ExamSection ly = new ExamSection("s-ly", "LY", 23, null, null, null,
                vn.unicom.thi360.exam.domain.ChoiceGroup.NATURAL, List.of());
        ExamSection su = new ExamSection("s-su", "SU", 23, null, null, null,
                vn.unicom.thi360.exam.domain.ChoiceGroup.SOCIAL, List.of());
        ExamPartOption choice = new ExamPartOption("opt-sci", OptionKind.SUBJECT_CHOICE, "SCIENCE", "Khoa học",
                2, List.of(23, 22), List.of(ly, su), List.of(), null);
        ExamPart part = new ExamPart("p3", 3, "Phần 3", 60, 45, 45, 45,
                new vn.unicom.thi360.exam.domain.PartParticipation(vn.unicom.thi360.exam.domain.ParticipationMode.CHOICE, 1),
                new BigDecimal("45"), List.of(), List.of(choice));
        ExamStructureDocument doc = new ExamStructureDocument(List.of(part));

        var fullTarget = PreviewSectionTarget.select(doc, "s-ly", 23);
        assertThat(fullTarget.document().parts().getFirst().questionCount()).isEqualTo(23);
        assertThat(fullTarget.trim()).isFalse();

        var trimmedTarget = PreviewSectionTarget.select(doc, "s-ly", 22);
        assertThat(trimmedTarget.document().parts().getFirst().questionCount()).isEqualTo(23);
        assertThat(trimmedTarget.trim()).isTrue();
    }

    @Test
    void falseMixBlocksNormalizesToNullAndIsOmittedFromJson() {
        ExamSection unmixed = new ExamSection("s-off", "TOAN", 5, null, null, null, null, List.of(), List.of(),
                null, null, null, false);
        assertThat(unmixed.mixBlocks()).isNull();
        assertThat(unmixed.isMixBlocks()).isFalse();
        String json = codec.writeString(new ExamStructureDocument(List.of(
                new ExamPart("p", 1, "Phần", 60, 5, null, null, null, null, List.of(unmixed), List.of()))));
        assertThat(json).doesNotContain("mixBlocks");

        var schemas = io.swagger.v3.core.converter.ModelConverters.getInstance().readAll(ExamSection.class);
        var sectionSchema = schemas.get("ExamSection");
        assertThat(sectionSchema.getProperties()).containsKey("mixBlocks").doesNotContainKey("isMixBlocks");
        var mixSchema = (io.swagger.v3.oas.models.media.Schema<?>) sectionSchema.getProperties().get("mixBlocks");
        assertThat(mixSchema.getType()).isEqualTo("boolean");
    }

    /** UNI-2941 (plan T1 AC-4): every field of plan B1 survives each stage that rebuilds a block or a section. */
    @Test
    void tsaStructureFieldsSurviveEachStage() {
        ExamStructureDocument stored = tsaStructure();
        String topicRowId = stored.parts().getFirst().sections().getFirst().topicMatrix().getFirst().id();

        ExamStructureDocument saved = codec.read(codec.writeString(stored));
        assertThat(saved).isEqualTo(stored);
        List<java.util.Map.Entry<String, ExamStructureDocument>> stages = List.of(
                java.util.Map.entry("save and read", saved),
                java.util.Map.entry("assignMissingIds", ExamStructureOps.assignMissingIds(saved)),
                java.util.Map.entry("exam clone (regenerateIds)", ExamStructureOps.regenerateIds(saved)),
                java.util.Map.entry("restore, no template", ExamStructureOps.restoreTemplateOwned(saved, saved, null)),
                java.util.Map.entry("restore, template-owned", ExamStructureOps.restoreTemplateOwned(saved, saved, saved)),
                java.util.Map.entry("presentation", ExamStructurePresentation.withPositionRanges(saved)),
                java.util.Map.entry("overview: section row", ExamOverview.apply(saved, List.of(
                        new ExamOverviewRequest.Row("p", "s1", null, null, 12, null, null)))),
                java.util.Map.entry("preview target", PreviewSectionTarget.select(saved, "s1", 10).document()));
        for (var stage : stages) {
            assertTsaIntact(stage.getValue(), stage.getKey());
        }
        assertThat(ExamStructureOps.regenerateIds(saved).parts().getFirst().sections().getFirst().topicMatrix()
                .getFirst().id()).as("clone gives the topic row a new id").isNotEqualTo(topicRowId);
        assertThat(ExamStructureOps.assignMissingIds(saved).parts().getFirst().sections().getFirst().topicMatrix()
                .getFirst().id()).isEqualTo(topicRowId);
    }

    private static void assertTsaIntact(ExamStructureDocument document, String stage) {
        ExamSection section = document.parts().getFirst().sections().getFirst();
        ExamSection original = tsaStructure().parts().getFirst().sections().getFirst();
        assertThat(section.layoutMode()).as(stage + ": layoutMode").isEqualTo(SectionLayout.CUSTOM);
        assertThat(section.topicMatrix()).as(stage + ": topicMatrix").hasSize(1);
        assertThat(section.topicMatrix().getFirst()).usingRecursiveComparison().ignoringFields("id")
                .as(stage + ": topic row").isEqualTo(original.topicMatrix().getFirst());
        assertThat(section.answerQuotas()).as(stage + ": answerQuotas").isEqualTo(original.answerQuotas());
        assertThat(section.mapidRules().getFirst().unresolved()).as(stage + ": unresolved")
                .isEqualTo(original.mapidRules().getFirst().unresolved());
        QuestionBlock row = section.blocks().getFirst();
        assertThat(row.questionPercent()).as(stage + ": questionPercent").isEqualByComparingTo("33.3");
        assertThat(row.positionRow()).as(stage + ": positionRow").isTrue();
        assertThat(row.topicLabel()).as(stage + ": topicLabel").isEqualTo("Tổng hợp");
        QuestionBlock set = section.blocks().get(1);
        assertThat(set.setCountRange()).as(stage + ": setCountRange").isEqualTo(new CountRange(2, 3));
        assertThat(set.setSizeRange()).as(stage + ": setSizeRange").isEqualTo(new CountRange(3, 5));
        ChildCondition condition = set.childConditions().getFirst();
        assertThat(condition.difficultyCode()).as(stage + ": difficultyCode").isEqualTo("TH");
        assertThat(condition.label()).as(stage + ": label").isEqualTo("Ý chính");
        assertThat(condition.itemShape().statementsIn()).as(stage + ": statementsIn").containsExactly(3, 4);
        assertThat(condition.itemShape().optionsIn()).as(stage + ": optionsIn").containsExactly(4);
    }

    private static ExamStructureDocument tsaStructure() {
        QuestionBlock row = new QuestionBlock("r1", "Dòng", QuestionType.SINGLE_CHOICE, null, null, null, null, null,
                null, null, false, BigDecimal.ONE, List.of(), null, true, false, List.of(), List.of(), null, List.of(),
                false, List.of(), null, new BigDecimal("33.3"), null, null, true, "Tổng hợp");
        QuestionBlock set = new QuestionBlock("r2", "Chùm", QuestionType.QUESTION_SET, 12, null, null, null, null,
                null, null, false, BigDecimal.ONE, List.of(), null, true, false, List.of(),
                List.of(new ChildCondition(1, 1, List.of(), QuestionType.TRUE_FALSE,
                        new ItemShape(null, null, null, null, List.of(3, 4), List.of(4)), "TH", "Ý chính")),
                null, List.of(), false, List.of(), null, null, new CountRange(2, 3), new CountRange(3, 5), null, null);
        AnswerQuotas quotas = new AnswerQuotas(MatrixUnit.PERCENT, List.of(
                new AnswerQuota(QuestionType.SINGLE_CHOICE, new BigDecimal("50")),
                new AnswerQuota(QuestionType.SHORT_ANSWER, new BigDecimal("10"), AnswerQuotaOperator.AT_LEAST,
                        java.util.Set.of(AnswerFormat.INTEGER, AnswerFormat.DECIMAL, AnswerFormat.FRACTION))));
        MapidRule source = new MapidRule("m1", MapidRuleType.SOURCE, null, List.of(), null, null, null,
                List.of(new UnresolvedNode("TOAN12-1", "Hàm số")));
        TopicMatrixRow topic = new TopicMatrixRow("t1", "Động học", "G10", List.of(), List.of(
                new UnresolvedNode("LY10-1", "Động học")), List.of(new TopicMatrixRow.Cell("NB", 1)),
                QuotaEnforcement.REQUIRED);
        ExamSection section = new ExamSection("s1", "TOAN", 10, null, quotas, null, null, List.of(row, set),
                List.of(), null, MapidMode.MATRIX, List.of(source), null, SectionLayout.CUSTOM, List.of(topic));
        return new ExamStructureDocument(List.of(new ExamPart("p", 1, "Phần", 60, 10, null, null, null,
                new BigDecimal("10"), List.of(section), List.of())));
    }

    private static void assertIntact(ExamStructureDocument document, String stage, boolean segments) {
        ExamPart part = document.parts().getFirst();
        ExamSection section = part.sections().getFirst();
        assertThat(section.audioRequirement()).as(stage + ": audioRequirement")
                .isEqualTo(AudioRequirement.REQUIRED);
        assertThat(section.isMixBlocks()).as(stage + ": mixBlocks").isTrue();
        QuestionBlock block = section.blocks().getFirst();
        assertThat(block.childConditions()).as(stage + ": child conditions").hasSize(2);
        ChildCondition first = block.childConditions().getFirst();
        assertThat(first.from()).as(stage).isEqualTo(1);
        assertThat(first.to()).as(stage).isEqualTo(2);
        assertThat(first.answerType()).as(stage + ": answerType 1-2").isEqualTo(QuestionType.TRUE_FALSE);
        assertThat(first.itemShape()).as(stage + ": condition itemShape")
                .isEqualTo(new ItemShape(4, null, null, null));
        ChildCondition second = block.childConditions().get(1);
        assertThat(second.answerType()).as(stage + ": answerType 3-8").isEqualTo(QuestionType.SINGLE_CHOICE);
        assertThat(second.itemShape().options()).as(stage + ": condition options").isEqualTo(4);
        assertThat(block.itemShape().options()).as(stage + ": block itemShape.options").isEqualTo(4);
        if (part.sections().size() > 1) {
            assertThat(part.sections().get(1).audioRequirement()).as(stage + ": second section")
                    .isEqualTo(AudioRequirement.FORBIDDEN);
            assertThat(part.sections().get(1).isMixBlocks()).as(stage + ": second section mixBlocks")
                    .isFalse();
        }
        if (segments) {
            assertThat(part.displaySegments()).as(stage + ": displaySegments").isEqualTo(SEGMENTS);
        }
    }

    private static ExamStructureDocument structure() {
        QuestionBlock set = new QuestionBlock("b1", "Bài đọc dùng chung", QuestionType.QUESTION_SET, null, 1, 8,
                null, null, null, null, false, new BigDecimal("6"), List.of(), null, true, false, List.of(),
                List.of(new ChildCondition(1, 2, List.of(), QuestionType.TRUE_FALSE, new ItemShape(4, null, null)),
                        new ChildCondition(3, 8, List.of(), QuestionType.SINGLE_CHOICE,
                                new ItemShape(null, null, null, 4))),
                new ItemShape(null, null, null, 4), List.of(), false, List.of(), null);
        QuestionBlock single = new QuestionBlock("b2", "Câu đơn", QuestionType.SINGLE_CHOICE, 7, null, null,
                null, null, null, null, false, null, List.of(), null, true, false, List.of(), List.of(), null,
                List.of(), false, List.of(), null);
        QuestionBlock optionBlock = new QuestionBlock("b3", "Câu của tùy chọn", QuestionType.SINGLE_CHOICE, 1, null,
                null, null, null, null, null, false, null, List.of(), null, true, false, List.of(), List.of(), null,
                List.of(), false, List.of(), null);
        ExamSection listening = new ExamSection("s1", "ANH", 8, null, null, null, null, List.of(set), List.of(),
                AudioRequirement.REQUIRED, null, null, true);
        ExamSection reading = new ExamSection("s2", "ANH", 7, null, null, null, null, List.of(single), List.of(),
                AudioRequirement.FORBIDDEN, null, null, false);
        ExamPartOption option = new ExamPartOption("opt", OptionKind.SUBJECT, "ANH", "Tùy chọn", null, null,
                List.of(new ExamSection("s3", "ANH", 1, null, null, null, null, List.of(optionBlock), List.of(),
                        AudioRequirement.REQUIRED)), List.of(), true);
        return new ExamStructureDocument(List.of(new ExamPart("p", 1, "Phần", 60, 15, null, null, null,
                new BigDecimal("150"), List.of(listening, reading), List.of(option), List.of(), null, SEGMENTS)));
    }
}
