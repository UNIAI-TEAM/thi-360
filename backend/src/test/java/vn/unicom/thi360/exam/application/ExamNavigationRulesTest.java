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
import vn.unicom.thi360.exam.domain.ExamSection;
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
    void newExamDefaultsMatchPerKindAndEnglishException() {
        ExamStructureDocument threeParts = multiPartFixed(null, null, null);
        ExamStructureDocument onePart = multiPartFixed((Integer) null);

        // THPTQG giữ như cũ
        assertThat(ExamNavigationRules.defaultNewExamNavigationMode("THPTQG", "TOAN", "SHARED", threeParts))
                .isEqualTo("FREE");
        assertThat(ExamNavigationRules.defaultNewExamNavigationMode("THPTQG", "ANH", "PER_PART", onePart))
                .isEqualTo("FREE");
        assertThat(ExamNavigationRules.defaultNewExamNavigationMode("THPTQG", "TOAN", "PER_PART", threeParts))
                .isEqualTo("SEQUENTIAL");

        // SPT, SP2E, HSCA: môn thường -> FREE; môn Tiếng Anh (ANH) -> SEQUENTIAL
        for (String kind : List.of("SPT", "SP2E", "HSCA")) {
            assertThat(ExamNavigationRules.defaultNewExamNavigationMode(kind, "TOAN", "SHARED", threeParts))
                    .isEqualTo("FREE");
            assertThat(ExamNavigationRules.defaultNewExamNavigationMode(kind, "TOAN", "PER_PART", threeParts))
                    .isEqualTo("FREE");
            assertThat(ExamNavigationRules.defaultNewExamNavigationMode(kind, "VAN", "PER_PART", onePart))
                    .isEqualTo("FREE");
            assertThat(ExamNavigationRules.defaultNewExamNavigationMode(kind, "ANH", "SHARED", threeParts))
                    .isEqualTo("SEQUENTIAL");
            assertThat(ExamNavigationRules.defaultNewExamNavigationMode(kind, "anh", "PER_PART", threeParts))
                    .isEqualTo("SEQUENTIAL");
            assertThat(ExamNavigationRules.defaultNewExamNavigationMode(kind, "ANH", "SHARED", onePart))
                    .isEqualTo("SEQUENTIAL");
            assertThat(ExamNavigationRules.defaultNewExamNavigationMode("  " + kind.toLowerCase() + "  ", "  Anh  ",
                    "SHARED", threeParts)).isEqualTo("SEQUENTIAL");
            assertThat(ExamNavigationRules.defaultNewExamNavigationMode("  " + kind.toLowerCase() + "  ", "  toan  ",
                    "SHARED", threeParts)).isEqualTo("FREE");

            // Khi không truyền subjectCode: toàn bộ section là ANH -> SEQUENTIAL; pha môn khác -> FREE
            ExamStructureDocument englishDoc = multiPartFixedWithSubject("ANH", null, null);
            assertThat(ExamNavigationRules.defaultNewExamNavigationMode(kind, null, "SHARED", englishDoc))
                    .isEqualTo("SEQUENTIAL");
            ExamStructureDocument mixedDoc = multiPartFixedWithSubjects(List.of("ANH", "TOAN"));
            assertThat(ExamNavigationRules.defaultNewExamNavigationMode(kind, null, "SHARED", mixedDoc))
                    .isEqualTo("FREE");
        }

        // Các kỳ thi khác giữ SEQUENTIAL
        for (String kind : List.of("HSA", "QDA", "BCA", "VACT", "VSAT", "TSA")) {
            assertThat(ExamNavigationRules.defaultNewExamNavigationMode(kind, "TOAN", "SHARED", threeParts))
                    .isEqualTo("SEQUENTIAL");
            assertThat(ExamNavigationRules.defaultNewExamNavigationMode(kind, "TOAN", "PER_PART", threeParts))
                    .isEqualTo("SEQUENTIAL");
        }
    }

    @Test
    void resolveAlignsTimingForNewSptSp2eHscaExamsAndKeepsExistingExamsUnchanged() {
        ExamStructureDocument threeParts = multiPartFixed(null, null, null);
        ExamStructureDocument onePart = multiPartFixed((Integer) null);

        // SPT Toán nhiều phần (mẫu PER_PART): mặc định FREE kéo theo SHARED
        ExamNavigationRules.Resolved sptToan = ExamNavigationRules.resolve(
                "SPT", "TOAN", threeParts, "PER_PART", null, null, null, messages);
        assertThat(sptToan.navigationMode()).isEqualTo("FREE");
        assertThat(sptToan.timing()).isEqualTo("SHARED");

        // SPT Toán nhiều phần nhưng client chủ động yêu cầu PER_PART (bỏ trống mode) -> SEQUENTIAL hợp lệ
        ExamNavigationRules.Resolved sptToanExplicitPerPart = ExamNavigationRules.resolve(
                "SPT", "TOAN", threeParts, "PER_PART", null, "PER_PART", null, messages);
        assertThat(sptToanExplicitPerPart.navigationMode()).isEqualTo("SEQUENTIAL");
        assertThat(sptToanExplicitPerPart.timing()).isEqualTo("PER_PART");

        // SPT Toán 1 phần (PART P1): mặc định FREE, giữ PER_PART hợp lệ cho 1 phần
        ExamNavigationRules.Resolved sptOnePart = ExamNavigationRules.resolve(
                "SPT", "TOAN", onePart, "PER_PART", null, null, null, messages);
        assertThat(sptOnePart.navigationMode()).isEqualTo("FREE");
        assertThat(sptOnePart.timing()).isEqualTo("PER_PART");

        // SPT/HSCA Tiếng Anh: mặc định SEQUENTIAL, giữ timing gốc của mẫu
        ExamNavigationRules.Resolved sptAnh = ExamNavigationRules.resolve(
                "SPT", "ANH", threeParts, "PER_PART", null, null, null, messages);
        assertThat(sptAnh.navigationMode()).isEqualTo("SEQUENTIAL");
        assertThat(sptAnh.timing()).isEqualTo("PER_PART");

        ExamNavigationRules.Resolved hscaAnh = ExamNavigationRules.resolve(
                "HSCA", "ANH", multiPartFixed(null, null), "SHARED", null, null, null, messages);
        assertThat(hscaAnh.navigationMode()).isEqualTo("SEQUENTIAL");
        assertThat(hscaAnh.timing()).isEqualTo("SHARED");

        // SP2E/HSCA môn thường: mặc định FREE + SHARED
        ExamNavigationRules.Resolved sp2eToan = ExamNavigationRules.resolve(
                "SP2E", "TOAN", threeParts, "SHARED", null, null, null, messages);
        assertThat(sp2eToan.navigationMode()).isEqualTo("FREE");
        assertThat(sp2eToan.timing()).isEqualTo("SHARED");

        // Bài đã tạo (baseNavigationMode != null) giữ nguyên công tắc hiện có khi không gửi navigationMode mới,
        // kể cả khi đổi môn/phạm vi sang môn thường hoặc môn ANH, đồng thời vẫn kiểm tra cặp timing/mode và blocksMerge.
        ExamNavigationRules.Resolved existingSpt = ExamNavigationRules.resolve(
                "SPT", "TOAN", threeParts, "PER_PART", "SEQUENTIAL", "SHARED", null, messages);
        assertThat(existingSpt.navigationMode()).isEqualTo("SEQUENTIAL");
        assertThat(existingSpt.timing()).isEqualTo("SHARED");

        ExamNavigationRules.Resolved existingSp2eSeqToLy = ExamNavigationRules.resolve(
                "SP2E", "LY", threeParts, "SHARED", "SEQUENTIAL", null, null, messages);
        assertThat(existingSp2eSeqToLy.navigationMode()).isEqualTo("SEQUENTIAL");
        assertThat(existingSp2eSeqToLy.timing()).isEqualTo("SHARED");

        ExamNavigationRules.Resolved existingSp2eFreeToAnh = ExamNavigationRules.resolve(
                "SP2E", "ANH", threeParts, "SHARED", "FREE", null, null, messages);
        assertThat(existingSp2eFreeToAnh.navigationMode()).isEqualTo("FREE");
        assertThat(existingSp2eFreeToAnh.timing()).isEqualTo("SHARED");

        assertThatThrownBy(() -> ExamNavigationRules.resolve(
                "SPT", "LY", threeParts, "PER_PART", "FREE", "PER_PART", null, messages))
                .isInstanceOf(BusinessRuleException.class)
                .hasFieldOrPropertyWithValue("code", ExamErrorCodes.NAVIGATION_INVALID);
    }

    @Test
    void mergesTsaMultiPartAndInfersSharedTimingWhenOmitted() {
        ExamStructureDocument doc = multiPartFixed(60, 30, 60);
        ExamNavigationRules.Resolved resolved = ExamNavigationRules.resolve(
                "TSA", null, doc, "PER_PART", null, null, "FREE", messages);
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
                "THPTQG", "TOAN", doc, "SHARED", null, "PER_PART", "SEQUENTIAL", messages);
        assertThat(resolved.timing()).isEqualTo("PER_PART");
        assertThat(resolved.navigationMode()).isEqualTo("SEQUENTIAL");
    }

    @Test
    void rejectsFreeWithPerPartOnMultiPartExam() {
        ExamStructureDocument doc = multiPartFixed(60, 30);
        assertThatThrownBy(() -> ExamNavigationRules.resolve(
                "TSA", null, doc, "PER_PART", null, "PER_PART", "FREE", messages))
                .isInstanceOf(BusinessRuleException.class)
                .hasFieldOrPropertyWithValue("code", ExamErrorCodes.NAVIGATION_INVALID);
    }

    @Test
    void rejectsInvalidValues() {
        ExamStructureDocument doc = multiPartFixed(60, 30);
        assertThatThrownBy(() -> ExamNavigationRules.resolve(
                "TSA", null, doc, "PER_PART", null, "BAD", null, messages))
                .isInstanceOf(BusinessRuleException.class)
                .hasFieldOrPropertyWithValue("code", ExamErrorCodes.NAVIGATION_INVALID);
        assertThatThrownBy(() -> ExamNavigationRules.resolve(
                "TSA", null, doc, "PER_PART", null, null, "RANDOM", messages))
                .isInstanceOf(BusinessRuleException.class)
                .hasFieldOrPropertyWithValue("code", ExamErrorCodes.NAVIGATION_INVALID);
    }

    @Test
    void blocksMergeForMultiPartAfterStartChoiceAndDefaultsNewSptSp2eHscaChoiceExamsToSequential() {
        ExamPart fixed = fixedPart("p1", 1, 75);
        ExamPart hsaChoice = new ExamPart("p3", 3, "Phần 3", 60, 50, 50, 50,
                new PartParticipation(ParticipationMode.CHOICE, 1), null, List.of(),
                List.of(new ExamPartOption("o1", OptionKind.SUBJECT, "ANH", "Tiếng Anh", null, null, List.of(), List.of(), null)));
        ExamStructureDocument hsaFull = new ExamStructureDocument(List.of(fixed, hsaChoice));

        assertThat(ExamNavigationRules.hasAfterStartChoice(hsaFull)).isTrue();
        assertThat(ExamNavigationRules.blocksMerge("HSA", hsaFull)).isTrue();
        assertThatThrownBy(() -> ExamNavigationRules.resolve(
                "HSA", null, hsaFull, "PER_PART", null, "SHARED", "FREE", messages))
                .isInstanceOf(BusinessRuleException.class)
                .hasFieldOrPropertyWithValue("code", ExamErrorCodes.MERGE_NOT_ALLOWED);

        ExamPart qdaChoice = new ExamPart("p3", 3, "Phần 3", 60, 50, 50, 50,
                new PartParticipation(ParticipationMode.CHOICE, 1), null, List.of(), List.of(),
                List.of(), new CodeSource("CATALOG", null), List.of());
        ExamStructureDocument qdaFull = new ExamStructureDocument(List.of(fixed, qdaChoice));

        assertThat(ExamNavigationRules.hasAfterStartChoice(qdaFull)).isTrue();
        assertThat(ExamNavigationRules.blocksMerge("QDA", qdaFull)).isTrue();
        assertThatThrownBy(() -> ExamNavigationRules.resolve(
                "QDA", null, qdaFull, "PER_PART", null, "SHARED", "FREE", messages))
                .isInstanceOf(BusinessRuleException.class)
                .hasFieldOrPropertyWithValue("code", ExamErrorCodes.MERGE_NOT_ALLOWED);

        assertThat(ExamNavigationRules.blocksMerge("BCA", qdaFull)).isTrue();
        assertThatThrownBy(() -> ExamNavigationRules.resolve(
                "BCA", null, qdaFull, "SHARED", null, "SHARED", "FREE", messages))
                .isInstanceOf(BusinessRuleException.class)
                .hasFieldOrPropertyWithValue("code", ExamErrorCodes.MERGE_NOT_ALLOWED);

        // SPT, SP2E, HSCA nhiều phần có phần tự chọn sau khi bắt đầu (như SPT Tin học):
        // blocksMerge vẫn là true -> mặc định bài mới phải là SEQUENTIAL (hợp lệ, không bị 422),
        // còn nếu cố gửi FREE thì vẫn bị chặn 422 MERGE_NOT_ALLOWED.
        for (String kind : List.of("SPT", "SP2E", "HSCA")) {
            assertThat(ExamNavigationRules.blocksMerge(kind, hsaFull)).isTrue();
            assertThat(ExamNavigationRules.defaultNewExamNavigationMode(kind, "INFORMATICS", "PER_PART", hsaFull))
                    .isEqualTo("SEQUENTIAL");
            ExamNavigationRules.Resolved defaultChoice = ExamNavigationRules.resolve(
                    kind, "INFORMATICS", hsaFull, "PER_PART", null, null, null, messages);
            assertThat(defaultChoice.navigationMode()).isEqualTo("SEQUENTIAL");
            assertThat(defaultChoice.timing()).isEqualTo("PER_PART");

            assertThatThrownBy(() -> ExamNavigationRules.resolve(
                    kind, "INFORMATICS", hsaFull, "SHARED", null, "SHARED", "FREE", messages))
                    .isInstanceOf(BusinessRuleException.class)
                    .hasFieldOrPropertyWithValue("code", ExamErrorCodes.MERGE_NOT_ALLOWED);
        }

        // THPTQG (như Tin học: P1 cố định + P2 CS/ICT) vẫn mặc định FREE và không bị khóa gộp.
        assertThat(ExamNavigationRules.blocksMerge("THPTQG", hsaFull)).isFalse();
        ExamNavigationRules.Resolved thptqgFree = ExamNavigationRules.resolve(
                "THPTQG", "INFORMATICS", hsaFull, "SHARED", null, "SHARED", "FREE", messages);
        assertThat(thptqgFree.navigationMode()).isEqualTo("FREE");

        // Bài 1 phần tự chọn không có nhiều phần để gộp.
        ExamStructureDocument singleChoice = new ExamStructureDocument(List.of(qdaChoice));
        assertThat(ExamNavigationRules.hasAfterStartChoice(singleChoice)).isTrue();
        assertThat(ExamNavigationRules.blocksMerge("BCA", singleChoice)).isFalse();
        assertThat(ExamNavigationRules.blocksMerge("SPT", singleChoice)).isFalse();
    }

    @Test
    void legacySnapshotNormalizationStaysUnchangedForAllKindsIncludingSptSp2eHsca() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        var twoParts = mapper.readTree("{\"parts\":[{\"id\":\"p1\"},{\"id\":\"p2\"}]}");
        var onePart = mapper.readTree("{\"parts\":[{\"id\":\"p1\"}]}");

        var legacyHsa = mapper.readTree("{\"timing\":\"PER_PART\",\"kindCode\":\"HSA\"}");
        assertThat(ExamNavigationRules.withEffectiveNavigationMode(legacyHsa, twoParts, null)
                .path("navigationMode").asText()).isEqualTo("SEQUENTIAL");

        // Snapshot cũ của SPT, SP2E, HSCA vẫn chuẩn hóa thành SEQUENTIAL theo hành vi cũ (chỉ THPTQG dùng FREE).
        for (String kind : List.of("SPT", "SP2E", "HSCA")) {
            var legacyShared = mapper.readTree("{\"timing\":\"SHARED\",\"kindCode\":\"" + kind + "\"}");
            assertThat(ExamNavigationRules.withEffectiveNavigationMode(legacyShared, twoParts, null)
                    .path("navigationMode").asText()).isEqualTo("SEQUENTIAL");
            assertThat(ExamNavigationRules.withEffectiveNavigationMode(legacyShared, onePart, null)
                    .path("navigationMode").asText()).isEqualTo("SEQUENTIAL");

            var legacyPerPart = mapper.readTree("{\"timing\":\"PER_PART\"}");
            assertThat(ExamNavigationRules.withEffectiveNavigationMode(legacyPerPart, twoParts, kind)
                    .path("navigationMode").asText()).isEqualTo("SEQUENTIAL");
        }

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

        String sql = ExamNavigationRules.withEffectiveNavigationModeSql("v.config", "v.parts");
        assertThat(sql).contains("'THPTQG'").doesNotContain("SPT").doesNotContain("SP2E").doesNotContain("HSCA");
    }

    private static ExamStructureDocument multiPartFixed(Integer... durations) {
        List<ExamPart> parts = new java.util.ArrayList<>();
        for (int i = 0; i < durations.length; i++) {
            parts.add(fixedPart("p" + (i + 1), i + 1, durations[i]));
        }
        return new ExamStructureDocument(parts);
    }

    private static ExamStructureDocument multiPartFixedWithSubject(String subjectCode, Integer... durations) {
        List<ExamPart> parts = new java.util.ArrayList<>();
        for (int i = 0; i < durations.length; i++) {
            ExamSection section = new ExamSection("s" + (i + 1), subjectCode, 20, null, null, null, null, List.of());
            parts.add(new ExamPart("p" + (i + 1), i + 1, "Phần " + (i + 1), durations[i], 20, 20, 20,
                    new PartParticipation(ParticipationMode.ALL, null), null, List.of(section), List.of()));
        }
        return new ExamStructureDocument(parts);
    }

    private static ExamStructureDocument multiPartFixedWithSubjects(List<String> subjectCodes) {
        List<ExamPart> parts = new java.util.ArrayList<>();
        for (int i = 0; i < subjectCodes.size(); i++) {
            ExamSection section = new ExamSection(
                    "s" + (i + 1), subjectCodes.get(i), 20, null, null, null, null, List.of());
            parts.add(new ExamPart("p" + (i + 1), i + 1, "Phần " + (i + 1), null, 20, 20, 20,
                    new PartParticipation(ParticipationMode.ALL, null), null, List.of(section), List.of()));
        }
        return new ExamStructureDocument(parts);
    }

    private static ExamPart fixedPart(String id, int order, Integer durationMinutes) {
        return new ExamPart(id, order, "Phần " + order, durationMinutes, 20, 20, 20,
                new PartParticipation(ParticipationMode.ALL, null), null, List.of(), List.of());
    }
}
