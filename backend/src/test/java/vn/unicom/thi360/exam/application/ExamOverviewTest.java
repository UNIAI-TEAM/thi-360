package vn.unicom.thi360.exam.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.exam.api.ExamOverviewRequest;
import vn.unicom.thi360.exam.domain.ChoiceGroup;
import vn.unicom.thi360.exam.domain.CodeSource;
import vn.unicom.thi360.exam.domain.DisplaySegment;
import vn.unicom.thi360.exam.domain.ExamPart;
import vn.unicom.thi360.exam.domain.ExamPartOption;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;
import vn.unicom.thi360.exam.domain.ExamStructureValidator;
import vn.unicom.thi360.exam.domain.OptionKind;
import vn.unicom.thi360.exam.domain.PartParticipation;
import vn.unicom.thi360.exam.domain.ParticipationMode;

class ExamOverviewTest {
    @Test
    void equivalentDecimalScalesDoNotRequireOverviewConfirmation() {
        var baseline = new ExamStructureDocument(List.of(part(new BigDecimal("4"))));
        var current = new ExamStructureDocument(List.of(part(new BigDecimal("4.00"))));
        assertThat(ExamOverview.changes(current, baseline)).isEmpty();
    }

    @Test
    void unresolvedPartIsNotTreatedAsUneditedOrSilentlyKept() {
        var baseline = new ExamStructureDocument(List.of(part(new BigDecimal("4"))));
        var unknown = new ExamPart("regenerated", null, "Part", null, 10, null, null, null,
                new BigDecimal("4"), List.of(), List.of());
        var changes = ExamOverview.changes(new ExamStructureDocument(List.of(unknown)), baseline);
        assertThat(changes).isNotEmpty();
        assertThatThrownBy(() -> ExamOverview.presentIn(baseline, changes))
                .isInstanceOf(vn.unicom.thi360.shared.api.BusinessRuleException.class);
    }

    @Test
    void editingSectionCountInMultiSectionFixedPartRollsUpPartCount() {
        ExamSection viet = new ExamSection("s-viet", "VIETNAMESE", 30, null, null, null, null, List.of());
        ExamSection eng = new ExamSection("s-eng", "ANH", 30, null, null, null, null, List.of());
        ExamPart lang = new ExamPart("p-lang", 1, "Sử dụng ngôn ngữ", null, 60, 60, 60, null,
                new BigDecimal("600"), List.of(viet, eng), List.of(), List.of(), null, List.of());
        var doc = new ExamStructureDocument(List.of(lang));

        var shrunk = ExamOverview.apply(doc, List.of(new ExamOverviewRequest.Row("p-lang", "s-viet", null, "VIETNAMESE", 20, null, null)));
        assertThat(shrunk.parts().getFirst().questionCount()).isEqualTo(50);
        assertThat(shrunk.parts().getFirst().questionCountRequired()).isEqualTo(50);
        assertThat(shrunk.parts().getFirst().sections().get(0).questionCount()).isEqualTo(20);
        assertThat(shrunk.parts().getFirst().sections().get(1).questionCount()).isEqualTo(30);

        var grown = ExamOverview.apply(doc, List.of(new ExamOverviewRequest.Row("p-lang", "s-viet", null, "VIETNAMESE", 35, null, null)));
        assertThat(grown.parts().getFirst().questionCount()).isEqualTo(65);
        assertThat(grown.parts().getFirst().questionCountOnPaper()).isEqualTo(65);
        assertThat(grown.parts().getFirst().questionCountRequired()).isEqualTo(65);
    }

    @Test
    void changingMaxPointsAwayFromDisplaySegmentsDropsStaleSegmentsAndValidates() {
        List<DisplaySegment> segments = List.of(
                new DisplaySegment("P1", "Phần I", 1, 9, 36, new BigDecimal("54")),
                new DisplaySegment("P2", "Phần II", 10, 25, 31, new BigDecimal("96")));
        ExamSection anh = new ExamSection("s-anh", "ANH", 25, null, null, null, null, List.of());
        ExamPart part = new ExamPart("p-anh", 1, "Tiếng Anh", 60, 25, 25, 25, null,
                new BigDecimal("150"), List.of(anh), List.of(), List.of(), null, segments);
        var doc = new ExamStructureDocument(List.of(part));
        ExamStructureValidator.validate(doc);

        var durationOnly = ExamOverview.apply(doc, List.of(new ExamOverviewRequest.Row("p-anh", null, null, null, null, 45, null)));
        assertThat(durationOnly.parts().getFirst().displaySegments()).isEqualTo(segments);

        var rePointed = ExamOverview.apply(doc, List.of(new ExamOverviewRequest.Row("p-anh", null, null, null, null, null, new BigDecimal("100"))));
        assertThat(rePointed.parts().getFirst().maxPoints()).isEqualByComparingTo("100");
        assertThat(rePointed.parts().getFirst().displaySegments()).isEmpty();
        ExamStructureValidator.validate(rePointed);
    }

    @Test
    void editingChoicePartCountPropagatesToSubjectChoiceAndSubjectOptions() {
        ExamSection ly = new ExamSection("s-ly", "LY", 17, null, null, null, ChoiceGroup.NATURAL, List.of());
        ExamSection hoa = new ExamSection("s-hoa", "HOA", 17, null, null, null, ChoiceGroup.NATURAL, List.of());
        ExamSection su = new ExamSection("s-su", "SU", 17, null, null, null, ChoiceGroup.SOCIAL, List.of());
        ExamSection anh = new ExamSection("s-anh", "ANH", 50, null, null, null, null, List.of());
        ExamPartOption science = new ExamPartOption("opt-sci", OptionKind.SUBJECT_CHOICE, "SCIENCE", "Khoa học",
                3, List.of(17, 17, 16), List.of(ly, hoa, su), List.of(), null);
        ExamPartOption english = new ExamPartOption("opt-anh", OptionKind.SUBJECT, "ANH", "Tiếng Anh",
                null, List.of(), List.of(anh), List.of(), null);
        ExamPart part = new ExamPart("p3", 3, "Phần 3", 60, 50, 50, 50,
                new PartParticipation(ParticipationMode.CHOICE, 1), new BigDecimal("50"),
                List.of(), List.of(science, english));

        var updated = ExamOverview.apply(new ExamStructureDocument(List.of(part)),
                List.of(new ExamOverviewRequest.Row("p3", null, null, null, 45, null, null)));
        ExamPart next = updated.parts().getFirst();
        assertThat(next.questionCount()).isEqualTo(45);
        assertThat(next.questionCountOnPaper()).isEqualTo(45);
        assertThat(next.questionCountRequired()).isEqualTo(45);
        assertThat(next.options().get(0).countsByPick()).containsExactly(15, 15, 15);
        assertThat(next.options().get(0).sections()).extracting(ExamSection::questionCount).containsExactly(15, 15, 15);
        assertThat(next.options().get(1).sections().getFirst().questionCount()).isEqualTo(45);

        var grown = ExamOverview.apply(new ExamStructureDocument(List.of(part)),
                List.of(new ExamOverviewRequest.Row("p3", null, null, null, 55, null, null)));
        ExamPart larger = grown.parts().getFirst();
        assertThat(larger.questionCount()).isEqualTo(55);
        assertThat(larger.questionCountOnPaper()).isEqualTo(55);
        assertThat(larger.questionCountRequired()).isEqualTo(55);
        assertThat(larger.options().get(0).countsByPick()).containsExactly(19, 18, 18);
        assertThat(larger.options().get(1).sections().getFirst().questionCount()).isEqualTo(55);

        // Simultaneously editing part count and option count so option totals disagree keeps user count and max(onPaper, count).
        var shrunkMismatch = ExamOverview.apply(new ExamStructureDocument(List.of(part)),
                List.of(new ExamOverviewRequest.Row("p3", null, null, null, 40, null, null),
                        new ExamOverviewRequest.Row("p3", "s-anh", "opt-anh", "ANH", 45, null, null)));
        assertThat(shrunkMismatch.parts().getFirst().questionCount()).isEqualTo(40);
        assertThat(shrunkMismatch.parts().getFirst().questionCountOnPaper()).isEqualTo(50);
        assertThat(shrunkMismatch.parts().getFirst().questionCountRequired()).isEqualTo(40);

        var grownMismatch = ExamOverview.apply(new ExamStructureDocument(List.of(part)),
                List.of(new ExamOverviewRequest.Row("p3", null, null, null, 60, null, null),
                        new ExamOverviewRequest.Row("p3", "s-anh", "opt-anh", "ANH", 45, null, null)));
        assertThat(grownMismatch.parts().getFirst().questionCount()).isEqualTo(60);
        assertThat(grownMismatch.parts().getFirst().questionCountOnPaper()).isEqualTo(60);
        assertThat(grownMismatch.parts().getFirst().questionCountRequired()).isEqualTo(60);
    }

    @Test
    void editingChoicePartWithCodeSourceDoesNotSplitOptions() {
        ExamSection sub = new ExamSection("s-sub", "TOAN", 50, null, null, null, null, List.of());
        ExamPartOption opt = new ExamPartOption("opt-a00", OptionKind.BRANCH, "A00", "A00",
                null, List.of(), List.of(sub), List.of(), null);
        ExamPart part = new ExamPart("p-choice", 1, "Tổ hợp", 60, 50, 50, 50,
                new PartParticipation(ParticipationMode.CHOICE, 1), new BigDecimal("50"),
                List.of(), List.of(opt), List.of(), new CodeSource("GLOBAL_LIST", null), List.of());

        var updated = ExamOverview.apply(new ExamStructureDocument(List.of(part)),
                List.of(new ExamOverviewRequest.Row("p-choice", null, null, null, 40, null, null)));
        ExamPart next = updated.parts().getFirst();
        assertThat(next.questionCount()).isEqualTo(40);
        assertThat(next.questionCountOnPaper()).isEqualTo(50);
        assertThat(next.questionCountRequired()).isEqualTo(40);
        assertThat(next.options().getFirst().sections().getFirst().questionCount()).isEqualTo(50);
    }

    @Test
    void editingChoicePartWithNullCountsByPickDoesNotThrow() {
        ExamSection ly = new ExamSection("s-ly", "LY", 17, null, null, null, ChoiceGroup.NATURAL, List.of());
        ExamSection anh = new ExamSection("s-anh", "ANH", 50, null, null, null, null, List.of());
        ExamPartOption science = new ExamPartOption("opt-sci", OptionKind.SUBJECT_CHOICE, "SCIENCE", "Khoa học",
                3, null, List.of(ly), List.of(), null);
        ExamPartOption english = new ExamPartOption("opt-anh", OptionKind.SUBJECT, "ANH", "Tiếng Anh",
                null, null, List.of(anh), List.of(), null);
        ExamPart part = new ExamPart("p3", 3, "Phần 3", 60, 50, 50, 50,
                new PartParticipation(ParticipationMode.CHOICE, 1), new BigDecimal("50"),
                List.of(), List.of(science, english));

        var updated = ExamOverview.apply(new ExamStructureDocument(List.of(part)),
                List.of(new ExamOverviewRequest.Row("p3", null, null, null, 40, null, null),
                        new ExamOverviewRequest.Row("p3", "s-anh", "opt-anh", "ANH", 45, null, null)));
        ExamPart next = updated.parts().getFirst();
        assertThat(next.questionCount()).isEqualTo(40);
        assertThat(next.questionCountOnPaper()).isEqualTo(50);
        assertThat(next.questionCountRequired()).isEqualTo(40);
    }

    private ExamPart part(BigDecimal points) {
        return new ExamPart("part", 1, "Part", null, 10, null, null, null, points, List.of(), List.of());
    }
}
