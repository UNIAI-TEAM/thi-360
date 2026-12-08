package vn.unicom.thi360.exam;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.exam.spi.PaperSolverPort.GeneratedPaper;
import vn.unicom.thi360.exam.spi.PaperSolverPort.GeneratedSection;

/** BCA: English matrix template (uniworkos 1729) generates distinct singles and two 5-question reading clusters. */
class PaperGenerationBcaIT extends PaperGenerationBaseIT {

    @Test
    void englishMatrixTemplateGeneratesDistinctSinglesAndTwoReadingClusters() throws Exception {
        Published published = publishTemplate("BCA", "SUBJECT", null, "ANH", null);
        String part = partIds(published).getFirst();

        GeneratedPaper paper = port.generate(published.examId(), published.versionNo(), List.of(part), List.of(), 19L,
                Set.of());

        GeneratedSection english = paper.parts().getFirst().sections().getFirst();
        assertThat(english.subjectCode()).isEqualTo("ANH");
        assertThat(english.questionCount()).isEqualTo(20);
        assertThat(english.groups()).hasSize(5);
        assertThat(english.groups().get(0).questions()).hasSize(1)
                .allSatisfy(question -> assertThat(units(question.questionId())).isEqualTo(1));
        assertThat(english.groups().get(1).questions()).hasSize(1)
                .allSatisfy(question -> assertThat(units(question.questionId())).isEqualTo(1));
        assertThat(english.groups().get(2).questions()).hasSize(8)
                .allSatisfy(question -> assertThat(units(question.questionId())).isEqualTo(1));
        assertThat(english.groups().get(3).questions()).hasSize(1);
        assertThat(units(english.groups().get(3).questions().getFirst().questionId())).isEqualTo(5);
        assertThat(english.groups().get(4).questions()).hasSize(1);
        assertThat(units(english.groups().get(4).questions().getFirst().questionId())).isEqualTo(5);
        assertThat(roots(paper)).doesNotHaveDuplicates();
    }
}
