package vn.unicom.thi360.attempt;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort;
import vn.unicom.thi360.questionbank.spi.QuestionType;

class AttemptFixtureHistoryIT extends AbstractAttemptAssetCacheIT {
    @Test
    void cleanupRetiresOnlyTheOwnedQuestionAndKeepsReferencedBytes() throws Exception {
        UUID keptImage = storeImage("history");
        UUID orphan = storeImage("orphan");
        UUID retired = imageQuestion(keptImage);
        UUID control = imageQuestion(keptImage);
        var pair = List.of(retired, control);
        var filter = new QuestionSourcePort.Filter(questionSourcePort.describe(pair).get(control).subjectId(), List.of(),
                List.of(QuestionType.SINGLE_CHOICE), null, null, null, List.of(), List.of(), null, null, null, null);
        assertThat(questionSourcePort.matching(filter, pair)).containsExactlyInAnyOrder(retired, control);

        String history = """
                SELECT r.id, r.snapshot::text AS snapshot, a.object_key
                FROM questionbank.question_content_revision r
                JOIN questionbank.question_content_revision_asset ra ON ra.revision_id = r.id
                JOIN questionbank.question_asset a ON a.id = ra.asset_id
                WHERE r.question_id = ? AND a.id = ? ORDER BY r.id
                """;
        var before = jdbc.queryForList(history, retired, keptImage);
        assertThat(before).isNotEmpty();
        String orphanKey = jdbc.queryForObject(
                "SELECT object_key FROM questionbank.question_asset WHERE id = ?", String.class, orphan);
        assertThat(objectStorage.exists(orphanKey)).isTrue();

        AttemptTestFixtures.cleanupSyntheticQuestions(jdbc, List.of(retired));
        AttemptTestFixtures.cleanupSyntheticAsset(jdbc, objectStorage, keptImage);
        AttemptTestFixtures.cleanupSyntheticAsset(jdbc, objectStorage, orphan);

        assertThat(questionSourcePort.matching(filter, pair)).containsExactly(control);
        assertThat(jdbc.queryForList(history, retired, keptImage)).isEqualTo(before);
        assertThat(objectStorage.get((String) before.getFirst().get("object_key")).orElseThrow())
                .isEqualTo("PNG-history".getBytes(StandardCharsets.UTF_8));
        assertThat(jdbc.queryForList("SELECT id FROM questionbank.question_asset WHERE id = ?", UUID.class, orphan)).isEmpty();
        assertThat(objectStorage.exists(orphanKey)).isFalse();
    }
}
