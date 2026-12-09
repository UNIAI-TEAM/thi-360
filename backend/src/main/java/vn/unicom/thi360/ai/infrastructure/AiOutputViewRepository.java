package vn.unicom.thi360.ai.infrastructure;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class AiOutputViewRepository {

    private final JdbcTemplate jdbcTemplate;

    public AiOutputViewRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate);
    }

    public void upsertView(UUID ownerId, UUID outputId, Instant viewedAt) {
        jdbcTemplate.update(
                """
                INSERT INTO ai.output_view (owner_id, output_id, viewed_at)
                VALUES (?, ?, ?)
                ON CONFLICT (owner_id, output_id) DO UPDATE
                SET viewed_at = EXCLUDED.viewed_at
                """,
                ownerId,
                outputId,
                Timestamp.from(viewedAt));
    }

    public List<UUID> findRecentlyViewedPublishedOutputIds(UUID ownerId, int limit) {
        if (ownerId == null || limit <= 0) {
            return List.of();
        }
        return jdbcTemplate.query(
                """
                SELECT v.output_id
                FROM ai.output_view v
                JOIN ai.output o ON o.id = v.output_id
                WHERE v.owner_id = ?
                  AND o.owner_id = ?
                  AND o.published_at IS NOT NULL
                ORDER BY v.viewed_at DESC, v.output_id DESC
                LIMIT ?
                """,
                (rs, rowNum) -> rs.getObject("output_id", UUID.class),
                ownerId,
                ownerId,
                limit);
    }
}
