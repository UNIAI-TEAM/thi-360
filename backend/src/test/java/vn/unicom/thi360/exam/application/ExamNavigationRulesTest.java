package vn.unicom.thi360.exam.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.exam.api.ExamErrorCodes;
import vn.unicom.thi360.exam.domain.CodeSource;
import vn.unicom.thi360.exam.domain.ExamPart;
import vn.unicom.thi360.exam.domain.ExamPartOption;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;
import vn.unicom.thi360.exam.domain.OptionKind;
import vn.unicom.thi360.exam.domain.PartParticipation;
import vn.unicom.thi360.exam.domain.ParticipationMode;
import vn.unicom.thi360.shared.api.BusinessRuleException;
import vn.unicom.thi360.shared.web.AppMessages;

class ExamNavigationRulesTest {

    private AppMessages messages;

    @BeforeEach
    void setUp() {
        messages = mock(AppMessages.class);
        when(messages.get(anyString())).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void defaultsPreserveExistingBehaviorPerExamKind() {
        assertThat(ExamNavigationRules.defaultNavigationMode("THPTQG", "SHARED", 3)).isEqualTo("FREE");
        assertThat(ExamNavigationRules.defaultNavigationMode("THPTQG", "PER_PART", 1)).isEqualTo("FREE");
        assertThat(ExamNavigationRules.defaultNavigationMode("THPTQG", "PER_PART", 3)).isEqualTo("SEQUENTIAL");
        for (String kind : List.of("HSA", "QDA", "BCA", "VACT", "SPT", "SP2E", "HSCA", "VSAT", "TSA")) {
            assertThat(ExamNavigationRules.defaultNavigationMode(kind, "SHARED", 3)).isEqualTo("SEQUENTIAL");
            assertThat(ExamNavigationRules.defaultNavigationMode(kind, "PER_PART", 3)).isEqualTo("SEQUENTIAL");
        }
    }

    @Test
    void mergesTsaMultiPartAndInfersSharedTimingWhenOmitted() {
        ExamStructureDocument doc = multiPartFixed(60, 30, 60);
        ExamNavigationRules.Resolved resolved = ExamNavigationRules.resolve(
                "TSA", "FULL", doc, "PER_PART", null, null, "FREE", messages);
        assertThat(resolved.timing()).isEqualTo("SHARED");
        assertThat(resolved.navigationMode()).isEqualTo("FREE");
        assertThat(ExamNavigationRules.sumPartDurations(doc)).isEqualTo(150);

        ExamStructureDocument cleared = ExamNavigationRules.clearPartDurations(doc);
        assertThat(cleared.parts()).allSatisfy(p -> assertThat(p.durationMinutes()).isNull());
    }

    @Test
    void splitsThptqgMultiPartToSequentialPerPart() {
        ExamStructureDocument doc = multiPartFixed(null, null, null);
        ExamNavigationRules.Resolved resolved = ExamNavigationRules.resolve(
                "THPTQG", "SUBJECT", doc, "SHARED", null, "PER_PART", "SEQUENTIAL", messages);
        assertThat(resolved.timing()).isEqualTo("PER_PART");
        assertThat(resolved.navigationMode()).isEqualTo("SEQUENTIAL");
    }

    @Test
    void rejectsFreeWithPerPartOnMultiPartExam() {
        ExamStructureDocument doc = multiPartFixed(60, 30);
        assertThatThrownBy(() -> ExamNavigationRules.resolve(
                "TSA", "FULL", doc, "PER_PART", null, "PER_PART", "FREE", messages))
                .isInstanceOf(BusinessRuleException.class)
                .hasFieldOrPropertyWithValue("code", ExamErrorCodes.NAVIGATION_INVALID);
    }

    @Test
    void rejectsInvalidValues() {
        ExamStructureDocument doc = multiPartFixed(60, 30);
        assertThatThrownBy(() -> ExamNavigationRules.resolve(
                "TSA", "FULL", doc, "PER_PART", null, "BAD", null, messages))
                .isInstanceOf(BusinessRuleException.class)
                .hasFieldOrPropertyWithValue("code", ExamErrorCodes.NAVIGATION_INVALID);
        assertThatThrownBy(() -> ExamNavigationRules.resolve(
                "TSA", "FULL", doc, "PER_PART", null, null, "RANDOM", messages))
                .isInstanceOf(BusinessRuleException.class)
                .hasFieldOrPropertyWithValue("code", ExamErrorCodes.NAVIGATION_INVALID);
    }

    @Test
    void blocksMergeForSequentialMultiPartAfterStartChoiceButKeepsThptqgFree() {
        ExamPart fixed = fixedPart("p1", 1, 75);
        ExamPart hsaChoice = new ExamPart("p3", 3, "Phần 3", 60, 50, 50, 50,
                new PartParticipation(ParticipationMode.CHOICE, 1), null, List.of(),
                List.of(new ExamPartOption("o1", OptionKind.SUBJECT, "ANH", "Tiếng Anh", null, null, List.of(), List.of(), null)));
        ExamStructureDocument hsaFull = new ExamStructureDocument(List.of(fixed, hsaChoice));

        assertThat(ExamNavigationRules.hasAfterStartChoice(hsaFull)).isTrue();
        assertThat(ExamNavigationRules.blocksMerge("HSA", hsaFull)).isTrue();
        assertThatThrownBy(() -> ExamNavigationRules.resolve(
                "HSA", "FULL", hsaFull, "PER_PART", null, "SHARED", "FREE", messages))
                .isInstanceOf(BusinessRuleException.class)
                .hasFieldOrPropertyWithValue("code", ExamErrorCodes.MERGE_NOT_ALLOWED);

        ExamPart qdaChoice = new ExamPart("p3", 3, "Phần 3", 60, 50, 50, 50,
                new PartParticipation(ParticipationMode.CHOICE, 1), null, List.of(), List.of(),
                List.of(), new CodeSource("CATALOG", null), List.of());
        ExamStructureDocument qdaFull = new ExamStructureDocument(List.of(fixed, qdaChoice));

        assertThat(ExamNavigationRules.hasAfterStartChoice(qdaFull)).isTrue();
        assertThat(ExamNavigationRules.blocksMerge("QDA", qdaFull)).isTrue();
        assertThatThrownBy(() -> ExamNavigationRules.resolve(
                "QDA", "FULL", qdaFull, "PER_PART", null, "SHARED", "FREE", messages))
                .isInstanceOf(BusinessRuleException.class)
                .hasFieldOrPropertyWithValue("code", ExamErrorCodes.MERGE_NOT_ALLOWED);

        // BCA & SPT multi-part choice exams also block merge into FREE.
        assertThat(ExamNavigationRules.blocksMerge("BCA", qdaFull)).isTrue();
        assertThatThrownBy(() -> ExamNavigationRules.resolve(
                "BCA", "FULL", qdaFull, "SHARED", null, "SHARED", "FREE", messages))
                .isInstanceOf(BusinessRuleException.class)
                .hasFieldOrPropertyWithValue("code", ExamErrorCodes.MERGE_NOT_ALLOWED);
        assertThat(ExamNavigationRules.blocksMerge("SPT", hsaFull)).isTrue();
        assertThatThrownBy(() -> ExamNavigationRules.resolve(
                "SPT", "SUBJECT", hsaFull, "SHARED", null, "SHARED", "FREE", messages))
                .isInstanceOf(BusinessRuleException.class)
                .hasFieldOrPropertyWithValue("code", ExamErrorCodes.MERGE_NOT_ALLOWED);

        // THPTQG (e.g. Tin học: P1 fixed + P2 CS/ICT) defaults to FREE and is NOT blocked from FREE.
        assertThat(ExamNavigationRules.blocksMerge("THPTQG", hsaFull)).isFalse();
        ExamNavigationRules.Resolved thptqgFree = ExamNavigationRules.resolve(
                "THPTQG", "SUBJECT", hsaFull, "SHARED", null, "SHARED", "FREE", messages);
        assertThat(thptqgFree.navigationMode()).isEqualTo("FREE");

        // Single-part choice exam (e.g. BCA/QDA/HSA PART) is never multi-part merge blocked.
        ExamStructureDocument singleChoice = new ExamStructureDocument(List.of(qdaChoice));
        assertThat(ExamNavigationRules.hasAfterStartChoice(singleChoice)).isTrue();
        assertThat(ExamNavigationRules.blocksMerge("BCA", singleChoice)).isFalse();
    }

    @Test
    void normalizesLegacySnapshotWithoutNavigationModeUsingKindDefault() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        var twoParts = mapper.readTree("{\"parts\":[{\"id\":\"p1\"},{\"id\":\"p2\"}]}");
        var onePart = mapper.readTree("{\"parts\":[{\"id\":\"p1\"}]}");

        var legacyHsa = mapper.readTree("{\"timing\":\"PER_PART\",\"kindCode\":\"HSA\"}");
        assertThat(ExamNavigationRules.withEffectiveNavigationMode(legacyHsa, twoParts, null)
                .path("navigationMode").asText()).isEqualTo("SEQUENTIAL");

        var legacyThptShared = mapper.readTree("{\"timing\":\"SHARED\"}");
        assertThat(ExamNavigationRules.withEffectiveNavigationMode(legacyThptShared, twoParts, "THPTQG")
                .path("navigationMode").asText()).isEqualTo("FREE");

        var legacyThptPerPartMulti = mapper.readTree("{\"timing\":\"PER_PART\",\"kindCode\":\"THPTQG\"}");
        assertThat(ExamNavigationRules.withEffectiveNavigationMode(legacyThptPerPartMulti, twoParts, null)
                .path("navigationMode").asText()).isEqualTo("SEQUENTIAL");
        assertThat(ExamNavigationRules.withEffectiveNavigationMode(legacyThptPerPartMulti, onePart, null)
                .path("navigationMode").asText()).isEqualTo("FREE");

        var explicit = mapper.readTree("{\"timing\":\"SHARED\",\"kindCode\":\"THPTQG\",\"navigationMode\":\"SEQUENTIAL\"}");
        assertThat(ExamNavigationRules.withEffectiveNavigationMode(explicit, onePart, "THPTQG"))
                .isSameAs(explicit);
    }

    private static ExamStructureDocument multiPartFixed(Integer... durations) {
        List<ExamPart> parts = new java.util.ArrayList<>();
        for (int i = 0; i < durations.length; i++) {
            parts.add(fixedPart("p" + (i + 1), i + 1, durations[i]));
        }
        return new ExamStructureDocument(parts);
    }

    private static ExamPart fixedPart(String id, int order, Integer durationMinutes) {
        return new ExamPart(id, order, "Phần " + order, durationMinutes, 20, 20, 20,
                new PartParticipation(ParticipationMode.ALL, null), null, List.of(), List.of());
    }
}
