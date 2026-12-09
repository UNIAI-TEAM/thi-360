package vn.unicom.thi360.ai.infrastructure;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import vn.unicom.thi360.ai.domain.MediaKind;
import vn.unicom.thi360.ai.domain.MediaTexts;

@Repository
public class AiMediaTextRepository {

    private final JdbcTemplate jdbcTemplate;

    public AiMediaTextRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate);
    }

    public Optional<MediaTexts.Entry> find(UUID assetId, String contentDigest, MediaKind kind) {
        List<MediaTexts.Entry> rows = jdbcTemplate.query(
                """
                SELECT asset_id, content_digest, kind, text, model
                FROM ai.media_text
                WHERE asset_id = ? AND content_digest = ? AND kind = ?
                """,
                (rs, rowNum) -> new MediaTexts.Entry(
                        rs.getObject("asset_id", UUID.class),
                        rs.getString("content_digest"),
                        MediaKind.valueOf(rs.getString("kind")),
                        rs.getString("text"),
                        rs.getString("model")),
                assetId,
                contentDigest,
                kind.name());
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }
}
