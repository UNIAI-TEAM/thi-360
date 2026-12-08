package vn.unicom.thi360.attempt;

import static org.assertj.core.api.Assertions.assertThat;

import io.swagger.v3.core.converter.ModelConverters;
import io.swagger.v3.oas.models.media.Schema;
import java.util.Set;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.attempt.correction.PublishedScoreCorrectionController;
import vn.unicom.thi360.attempt.correction.ScoreRevisionController;

class PublishedScoreRevisionSchemaTest {
    @Test
    void officialHistoryItemAndMutationVersionHaveDistinctOpenApiSchemas() {
        var models = ModelConverters.getInstance();
        var command = models.read(PublishedScoreCorrectionController.Revision.class);
        var history = models.read(ScoreRevisionController.Revision.class);
        assertThat(command).hasSize(1);
        assertThat(history).hasSize(1);
        assertThat(command.keySet()).doesNotContainAnyElementsOf(history.keySet());
        Schema<?> commandSchema = command.values().iterator().next();
        Schema<?> historySchema = history.values().iterator().next();
        assertThat(commandSchema.getProperties().keySet()).isEqualTo(Set.of("version"));
        assertThat(historySchema.getProperties().keySet()).isEqualTo(Set.of(
                "publicationId", "previousVersion", "previousScore", "publishedVersion", "publishedScore", "publishedAt"));
    }
}
