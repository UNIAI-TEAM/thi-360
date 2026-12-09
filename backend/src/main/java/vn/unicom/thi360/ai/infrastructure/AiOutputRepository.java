package vn.unicom.thi360.ai.infrastructure;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import vn.unicom.thi360.ai.domain.StoredAiOutput;
import vn.unicom.thi360.ai.domain.TaskFeature;

@Repository
public class AiOutputRepository {

    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

    private static final String SELECT_COLUMNS =
            """
            id, task_id, feature, result_key, scope_key, fingerprint, owner_id, locale,
            subject, content, schema_version, prompt_version, cited_items, published_at, created_at
            """;

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    public AiOutputRepository(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate);
        this.objectMapper = Objects.requireNonNull(objectMapper);
    }

    public Optional<StoredAiOutput> findPublishedByKey(TaskFeature feature, String resultKey) {
        List<StoredAiOutput> rows = jdbcTemplate.query(
                "SELECT " + SELECT_COLUMNS
                        + " FROM ai.output WHERE feature = ? AND result_key = ? AND published_at IS NOT NULL",
                this::mapRow,
                feature.name(),
                resultKey);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    public Optional<StoredAiOutput> findPublishedById(UUID outputId) {
        List<StoredAiOutput> rows = jdbcTemplate.query(
                "SELECT " + SELECT_COLUMNS + " FROM ai.output WHERE id = ? AND published_at IS NOT NULL",
                this::mapRow,
                outputId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    public Optional<StoredAiOutput> findPublishedByIdAndOwner(UUID outputId, UUID ownerId) {
        List<StoredAiOutput> rows = jdbcTemplate.query(
                "SELECT " + SELECT_COLUMNS
                        + " FROM ai.output WHERE id = ? AND owner_id = ? AND published_at IS NOT NULL",
                this::mapRow,
                outputId,
                ownerId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    public List<StoredAiOutput> findPublishedByScopeOrderByPublishedDesc(TaskFeature feature, String scopeKey) {
        return jdbcTemplate.query(
                "SELECT " + SELECT_COLUMNS
                        + " FROM ai.output WHERE feature = ? AND scope_key = ? AND published_at IS NOT NULL"
                        + " ORDER BY published_at DESC, id DESC",
                this::mapRow,
                feature.name(),
                scopeKey);
    }

    private StoredAiOutput mapRow(ResultSet rs, int rowNum) throws SQLException {
        Timestamp publishedAtTs = rs.getTimestamp("published_at");
        return new StoredAiOutput(
                rs.getObject("id", UUID.class),
                rs.getObject("task_id", UUID.class),
                TaskFeature.valueOf(rs.getString("feature")),
                rs.getString("result_key"),
                rs.getString("scope_key"),
                rs.getString("fingerprint"),
                rs.getObject("owner_id", UUID.class),
                rs.getString("locale"),
                readJson(rs.getString("subject")),
                readJson(rs.getString("content")),
                rs.getInt("schema_version"),
                rs.getInt("prompt_version"),
                readUuidArray(rs.getArray("cited_items")),
                publishedAtTs == null ? null : publishedAtTs.toInstant(),
                rs.getTimestamp("created_at").toInstant());
    }

    private List<UUID> readUuidArray(Array array) throws SQLException {
        if (array == null) {
            return List.of();
        }
        Object raw = array.getArray();
        if (raw instanceof UUID[] uuids) {
            return Arrays.asList(uuids);
        }
        if (raw instanceof Object[] objects) {
            return Arrays.stream(objects)
                    .map(v -> v instanceof UUID u ? u : UUID.fromString(v.toString()))
                    .toList();
        }
        return List.of();
    }

    private Map<String, Object> readJson(String raw) {
        if (raw == null || raw.isBlank()) {
            return Map.of();
        }
        try {
            Map<String, Object> parsed = objectMapper.readValue(raw, MAP_TYPE);
            return parsed == null ? Map.of() : parsed;
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to deserialize ai.output json", ex);
        }
    }
}
