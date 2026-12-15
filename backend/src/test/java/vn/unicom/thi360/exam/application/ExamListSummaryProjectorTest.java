package vn.unicom.thi360.exam.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.catalog.spi.CatalogCombinationView;
import vn.unicom.thi360.catalog.spi.CatalogItemView;
import vn.unicom.thi360.catalog.spi.CatalogStatus;
import vn.unicom.thi360.catalog.spi.CombinationBranch;
import vn.unicom.thi360.exam.api.ExamSummaryResponse;
import vn.unicom.thi360.exam.domain.CodeSource;
import vn.unicom.thi360.exam.domain.ExamPart;
import vn.unicom.thi360.exam.domain.ExamPartOption;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.OptionKind;
import vn.unicom.thi360.exam.domain.PartParticipation;
import vn.unicom.thi360.exam.domain.ParticipationMode;

class ExamListSummaryProjectorTest {

    private final ExamBlockRefProjector projector = new ExamBlockRefProjector();

    private static CatalogItemView subject(String code, String nameVi, String nameEn) {
        return new CatalogItemView(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "SUBJECT",
                code,
                code.toLowerCase(),
                1,
                nameVi,
                nameEn,
                CatalogStatus.ACTIVE,
                CatalogStatus.ACTIVE,
                true,
                null,
                (short) 0,
                "/" + code);
    }

    private static CatalogCombinationView combo(String code, CombinationBranch branch) {
        return new CatalogCombinationView(
                UUID.randomUUID(),
                code,
                code,
                code,
                UUID.randomUUID(),
                "QDA",
                "QDA",
                "QDA",
                branch,
                1,
                List.of());
    }

    private static ExamSection section(String subjectCode) {
        return new ExamSection(UUID.randomUUID().toString(), subjectCode, 50, null, null, null, null, List.of());
    }

    private static ExamPart fixedPart(String id, int order, Integer durationMinutes, String... subjectCodes) {
        List<ExamSection> sections = java.util.Arrays.stream(subjectCodes)
                .map(ExamListSummaryProjectorTest::section)
                .toList();
        return new ExamPart(id, order, "Part " + order, durationMinutes, 50, 50, 50,
                new PartParticipation(ParticipationMode.ALL, null), null, sections, List.of());
    }

    @Test
    void hsaFullIncludesScienceAndEnglishChoicesAndTotalDuration() {
        ExamPart part3 = new ExamPart(
                "p3",
                3,
                "Khoa học hoặc Tiếng Anh",
                60,
                50,
                50,
                50,
                new PartParticipation(ParticipationMode.CHOICE, 1),
                null,
                List.of(),
                List.of(
                        new ExamPartOption("o-sci", OptionKind.SUBJECT_CHOICE, "SCIENCE", "Khoa học", 3,
                                List.of(17, 17, 16), List.of(), List.of(), null),
                        new ExamPartOption("o-anh", OptionKind.SUBJECT, "ANH", "Tiếng Anh", null,
                                null, List.of(section("ANH")), List.of(), null)));

        var summary = projector.summarizeForList(
                "PER_PART",
                null,
                List.of(fixedPart("p1", 1, 75, "TOAN"), fixedPart("p2", 2, 60, "VAN"), part3),
                Map.of("ANH", subject("ANH", "Tiếng Anh", "English")),
                List.of());

        assertThat(summary.totalDurationMinutes()).isEqualTo(195);
        assertThat(summary.choiceParts()).hasSize(1);
        ExamSummaryResponse.ChoicePart choicePart = summary.choiceParts().getFirst();
        assertThat(choicePart.partId()).isEqualTo("p3");
        assertThat(choicePart.partOrder()).isEqualTo(3);
        assertThat(choicePart.options()).containsExactly(
                new ExamSummaryResponse.ChoiceOption("SUBJECT_CHOICE", "SCIENCE", "Khoa học", "Science", 3, null),
                new ExamSummaryResponse.ChoiceOption("SUBJECT", "ANH", "Tiếng Anh", "English", null, null));
    }

    @Test
    void mandatoryEnglishIsExcludedWhileCombinationPartIsIncluded() {
        ExamPart comboPart = new ExamPart(
                "p3",
                3,
                "Trắc nghiệm tự chọn",
                null,
                15,
                15,
                15,
                new PartParticipation(ParticipationMode.ALL, null),
                null,
                List.of(),
                List.of(),
                List.of(section("LY")),
                new CodeSource("GLOBAL_LIST", null));

        var bcaSummary = projector.summarizeForList(
                "SHARED",
                180,
                List.of(fixedPart("p1", 1, null, "VAN"), fixedPart("p2", 2, null, "TOAN", "SU", "ANH"), comboPart),
                Map.of("ANH", subject("ANH", "Tiếng Anh", "English")),
                List.of(combo("CA1", null), combo("CA2", null), combo("CA3", null), combo("CA4", null)));

        assertThat(bcaSummary.totalDurationMinutes()).isEqualTo(180);
        assertThat(bcaSummary.choiceParts()).containsExactly(
                new ExamSummaryResponse.ChoicePart("p3", 3, List.of(
                        new ExamSummaryResponse.ChoiceOption("COMBINATION", null, null, null, null, 4))));

        var vactSummary = projector.summarizeForList(
                "SHARED",
                150,
                List.of(fixedPart("p1", 1, null, "VAN", "ANH"), fixedPart("p2", 2, null, "TOAN")),
                Map.of("ANH", subject("ANH", "Tiếng Anh", "English")),
                List.of());

        assertThat(vactSummary.totalDurationMinutes()).isEqualTo(150);
        assertThat(vactSummary.choiceParts()).isEmpty();
    }

    @Test
    void perPartReturnsNullTotalDurationWhenAnyPartMissingDuration() {
        var missing = projector.summarizeForList(
                "PER_PART",
                null,
                List.of(fixedPart("p1", 1, 75, "TOAN"), fixedPart("p2", 2, null, "VAN"), fixedPart("p3", 3, 60, "LY")),
                Map.of(),
                List.of());
        assertThat(missing.totalDurationMinutes()).isNull();

        var zero = projector.summarizeForList(
                "PER_PART",
                null,
                List.of(fixedPart("p1", 1, 75, "TOAN"), fixedPart("p2", 2, 0, "VAN")),
                Map.of(),
                List.of());
        assertThat(zero.totalDurationMinutes()).isNull();

        var complete = projector.summarizeForList(
                "PER_PART",
                null,
                List.of(fixedPart("p1", 1, 75, "TOAN"), fixedPart("p2", 2, 60, "VAN")),
                Map.of(),
                List.of());
        assertThat(complete.totalDurationMinutes()).isEqualTo(135);
    }

    @Test
    void branchesAndMultipleChoicePartsAndBranchFilteredCombinationsArePreserved() {
        ExamPart branchPart = new ExamPart(
                "p2",
                2,
                "Phần II · Đúng/Sai",
                45,
                4,
                6,
                4,
                new PartParticipation(ParticipationMode.CHOICE, 1),
                null,
                List.of(section("INFORMATICS")),
                List.of(
                        new ExamPartOption("o-cs", OptionKind.BRANCH, "CS", "Khoa học máy tính", null, null,
                                List.of(), List.of(), null),
                        new ExamPartOption("o-ict", OptionKind.BRANCH, "ICT", "Tin học ứng dụng", null, null,
                                List.of(), List.of(), null)));
        ExamPart scienceComboPart = new ExamPart(
                "p3",
                3,
                "Khoa học",
                60,
                50,
                50,
                50,
                new PartParticipation(ParticipationMode.ALL, null),
                null,
                List.of(),
                List.of(),
                List.of(section("LY")),
                new CodeSource("GLOBAL_LIST", "SCIENCE"));

        var summary = projector.summarizeForList(
                "PER_PART",
                null,
                List.of(fixedPart("p1", 1, 50, "TOAN"), branchPart, scienceComboPart),
                Map.of(),
                List.of(
                        combo("QD01", CombinationBranch.SCIENCE),
                        combo("QD02", CombinationBranch.SCIENCE),
                        combo("QD05", CombinationBranch.ENGLISH)));

        assertThat(summary.totalDurationMinutes()).isEqualTo(155);
        assertThat(summary.choiceParts()).containsExactly(
                new ExamSummaryResponse.ChoicePart("p2", 2, List.of(
                        new ExamSummaryResponse.ChoiceOption("BRANCH", "CS", "Khoa học máy tính", "Computer science", null, null),
                        new ExamSummaryResponse.ChoiceOption("BRANCH", "ICT", "Tin học ứng dụng", "Applied informatics", null, null))),
                new ExamSummaryResponse.ChoicePart("p3", 3, List.of(
                        new ExamSummaryResponse.ChoiceOption("COMBINATION", "SCIENCE", "Khoa học", "Science", null, 2))));
    }
}
