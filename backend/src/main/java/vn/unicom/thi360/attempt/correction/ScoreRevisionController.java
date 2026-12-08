package vn.unicom.thi360.attempt.correction;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import vn.unicom.thi360.attempt.application.AttemptResultService;

@RestController
@ConditionalOnProperty(name = "thi360.attempt.score-corrections.enabled", havingValue = "true")
public class ScoreRevisionController {
    @Schema(name = "PublishedScoreHistoryItem")
    public record Revision(UUID publicationId, long previousVersion, BigDecimal previousScore,
                           long publishedVersion, BigDecimal publishedScore, Instant publishedAt) {}
    private final AttemptResultService results;
    private final JdbcTemplate db;

    public ScoreRevisionController(AttemptResultService results, JdbcTemplate db) {
        this.results = results;
        this.db = db;
    }

    @GetMapping("/api/v1/me/attempts/{attemptId}/result/revisions")
    @Operation(operationId = "listMyPublishedScoreRevisions")
    @Transactional(readOnly = true)
    public List<Revision> history(@PathVariable UUID attemptId) {
        results.getResult(attemptId);
        return db.query("""
                SELECT id, base_version, (before_result->>'displayScore')::numeric, result_version,
                       (after_result->>'displayScore')::numeric, published_at
                FROM attempt.score_publication WHERE attempt_id = ? ORDER BY result_version
                """, (rs, n) -> new Revision(rs.getObject(1, UUID.class), rs.getLong(2), rs.getBigDecimal(3),
                rs.getLong(4), rs.getBigDecimal(5), rs.getObject(6, OffsetDateTime.class).toInstant()), attemptId);
    }
}
