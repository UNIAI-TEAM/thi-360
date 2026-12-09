package vn.unicom.thi360.ai.infrastructure;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import vn.unicom.thi360.ai.domain.ApiStyle;
import vn.unicom.thi360.ai.domain.ConnectionMode;
import vn.unicom.thi360.ai.domain.ConnectionRole;
import vn.unicom.thi360.ai.domain.ProviderKind;
import vn.unicom.thi360.ai.domain.StoredAiConfig;
import vn.unicom.thi360.ai.domain.StoredConnection;
import vn.unicom.thi360.shared.api.ConflictException;

@Repository
public class AiConfigRepository {

    private static final TypeReference<List<String>> STRING_LIST_TYPE = new TypeReference<>() {};

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    public AiConfigRepository(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    public StoredAiConfig load() {
        return loadInternal(false);
    }

    public StoredAiConfig loadForUpdate() {
        return loadInternal(true);
    }

    public StoredAiConfig save(
            long expectedVersion,
            boolean enabled,
            UUID updatedBy,
            Instant updatedAt,
            Map<ConnectionRole, StoredConnection> connections) {
        int updated = jdbcTemplate.update(
                """
                UPDATE ai.config
                SET enabled = ?,
                    version = version + 1,
                    updated_by = ?,
                    updated_at = ?
                WHERE id = 1 AND version = ?
                """,
                enabled,
                updatedBy,
                Timestamp.from(updatedAt),
                expectedVersion);
        if (updated == 0) {
            throw new ConflictException("VERSION_CONFLICT");
        }

        for (ConnectionRole role : ConnectionRole.values()) {
            StoredConnection conn = connections.get(role);
            if (conn == null) {
                continue;
            }
            String modelsJson = writeModelsJson(conn.models());
            jdbcTemplate.update(
                    """
                    INSERT INTO ai.connection (
                        role, enabled, mode, provider, api_style, base_url,
                        key_enc, key_last4, model, models, models_loaded_at
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?)
                    ON CONFLICT (role) DO UPDATE SET
                        enabled = EXCLUDED.enabled,
                        mode = EXCLUDED.mode,
                        provider = EXCLUDED.provider,
                        api_style = EXCLUDED.api_style,
                        base_url = EXCLUDED.base_url,
                        key_enc = EXCLUDED.key_enc,
                        key_last4 = EXCLUDED.key_last4,
                        model = EXCLUDED.model,
                        models = EXCLUDED.models,
                        models_loaded_at = EXCLUDED.models_loaded_at
                    """,
                    conn.role().name(),
                    conn.enabled(),
                    conn.mode().name(),
                    conn.provider() == null ? null : conn.provider().name(),
                    conn.apiStyle() == null ? null : conn.apiStyle().name(),
                    conn.baseUrl(),
                    conn.keyEnc(),
                    conn.keyLast4(),
                    conn.model(),
                    modelsJson,
                    conn.modelsLoadedAt() == null ? null : Timestamp.from(conn.modelsLoadedAt()));
        }

        return new StoredAiConfig(expectedVersion + 1, enabled, updatedBy, updatedAt, connections);
    }

    private StoredAiConfig loadInternal(boolean forUpdate) {
        String configSql = "SELECT enabled, version, updated_by, updated_at FROM ai.config WHERE id = 1"
                + (forUpdate ? " FOR UPDATE" : "");
        List<ConfigRow> rows = jdbcTemplate.query(
                configSql,
                (rs, rowNum) -> new ConfigRow(
                        rs.getBoolean("enabled"),
                        rs.getLong("version"),
                        rs.getObject("updated_by", UUID.class),
                        rs.getTimestamp("updated_at").toInstant()));
        if (rows.isEmpty()) {
            Instant now = Instant.now();
            jdbcTemplate.update(
                    "INSERT INTO ai.config (id, enabled, version, updated_at) VALUES (1, false, 0, ?) ON CONFLICT DO NOTHING",
                    Timestamp.from(now));
            return StoredAiConfig.empty();
        }
        ConfigRow configRow = rows.getFirst();

        String connSql =
                """
                SELECT role, enabled, mode, provider, api_style, base_url,
                       key_enc, key_last4, model, models, models_loaded_at
                FROM ai.connection
                """
                        + (forUpdate ? " FOR UPDATE" : "");
        Map<ConnectionRole, StoredConnection> byRole = new EnumMap<>(ConnectionRole.class);
        jdbcTemplate.query(connSql, rs -> {
            StoredConnection conn = mapConnection(rs);
            byRole.put(conn.role(), conn);
        });

        return new StoredAiConfig(
                configRow.version(),
                configRow.enabled(),
                configRow.updatedBy(),
                configRow.updatedAt(),
                byRole);
    }

    private StoredConnection mapConnection(ResultSet rs) throws SQLException {
        ConnectionRole role = ConnectionRole.valueOf(rs.getString("role"));
        boolean enabled = rs.getBoolean("enabled");
        ConnectionMode mode = ConnectionMode.valueOf(rs.getString("mode"));
        String rawProvider = rs.getString("provider");
        ProviderKind provider = rawProvider == null ? null : ProviderKind.valueOf(rawProvider);
        String rawApiStyle = rs.getString("api_style");
        ApiStyle apiStyle = rawApiStyle == null ? null : ApiStyle.valueOf(rawApiStyle);
        String baseUrl = rs.getString("base_url");
        String keyEnc = rs.getString("key_enc");
        String keyLast4 = rs.getString("key_last4");
        String model = rs.getString("model");
        List<String> models = readModelsJson(rs.getString("models"));
        Timestamp loadedAtTs = rs.getTimestamp("models_loaded_at");
        Instant modelsLoadedAt = loadedAtTs == null ? null : loadedAtTs.toInstant();
        return new StoredConnection(
                role, enabled, mode, provider, apiStyle, baseUrl, keyEnc, keyLast4, model, models, modelsLoadedAt);
    }

    private List<String> readModelsJson(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        try {
            List<String> parsed = objectMapper.readValue(raw, STRING_LIST_TYPE);
            return parsed == null ? List.of() : List.copyOf(parsed);
        } catch (JsonProcessingException ex) {
            return List.of();
        }
    }

    private String writeModelsJson(List<String> models) {
        try {
            return objectMapper.writeValueAsString(models == null ? List.of() : models);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize AI models list", ex);
        }
    }

    private record ConfigRow(boolean enabled, long version, UUID updatedBy, Instant updatedAt) {
    }
}
