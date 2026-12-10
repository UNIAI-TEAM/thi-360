package vn.unicom.thi360.questionbank;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.attempt.analysis.AnalysisFixtures;
import vn.unicom.thi360.questionbank.spi.QuestionLevelLookup;
import vn.unicom.thi360.questionbank.spi.QuestionLevelLookup.LevelRef;
import vn.unicom.thi360.questionbank.spi.QuestionType;

class QuestionLevelLookupIT extends AbstractIntegrationTest {

    @Autowired private JdbcTemplate jdbc;
    @Autowired private QuestionLevelLookup questionLevelLookup;

    private AnalysisFixtures fixtures;

    @BeforeEach
    void setUp() {
        fixtures = new AnalysisFixtures(jdbc);
    }

    @AfterEach
    void tearDown() {
        fixtures.cleanup();
    }

    @Test
    void loadsCurrentLevelsInSingleBatchSupportingChildInheritanceUnassignedAndUpdates() {
        assertThat(questionLevelLookup.levels(Set.of())).isEmpty();

        UUID nbId = fixtures.levelIdByCode("NB");
        UUID thId = fixtures.levelIdByCode("TH");
        UUID vdId = fixtures.levelIdByCode("VD");

        UUID qStandalone = fixtures.insertQuestion(AnalysisFixtures.TOAN_ID, QuestionType.SINGLE_CHOICE, thId);
        UUID qUnassigned = fixtures.insertQuestion(AnalysisFixtures.TOAN_ID, QuestionType.SHORT_ANSWER, null);
        UUID parentSet = fixtures.insertQuestion(AnalysisFixtures.TOAN_ID, QuestionType.QUESTION_SET, nbId);
        UUID childInherited = fixtures.insertQuestion(parentSet, 0, AnalysisFixtures.TOAN_ID, QuestionType.TRUE_FALSE, null);
        UUID childOverride = fixtures.insertQuestion(parentSet, 1, AnalysisFixtures.TOAN_ID, QuestionType.SINGLE_CHOICE, vdId);
        UUID unknownId = UUID.randomUUID();

        Map<UUID, LevelRef> found = questionLevelLookup.levels(
                Set.of(qStandalone, qUnassigned, childInherited, childOverride, unknownId));

        assertThat(found).containsOnlyKeys(qStandalone, childInherited, childOverride);
        assertThat(found.get(qStandalone).itemId()).isEqualTo(thId);
        assertThat(found.get(qStandalone).code()).isEqualTo("TH");
        assertThat(found.get(qStandalone).nameVi()).isNotBlank();
        assertThat(found.get(qStandalone).nameEn()).isNotBlank();

        assertThat(found.get(childInherited).itemId()).isEqualTo(nbId);
        assertThat(found.get(childInherited).code()).isEqualTo("NB");

        assertThat(found.get(childOverride).itemId()).isEqualTo(vdId);
        assertThat(found.get(childOverride).code()).isEqualTo("VD");

        // Admin updates standalone question level from TH -> VD -> next lookup reflects current level
        fixtures.updateQuestionLevel(qStandalone, vdId);
        Map<UUID, LevelRef> updated = questionLevelLookup.levels(Set.of(qStandalone));
        assertThat(updated.get(qStandalone).code()).isEqualTo("VD");
        assertThat(updated.get(qStandalone).itemId()).isEqualTo(vdId);
    }
}
