package vn.unicom.thi360.attempt.application.grading;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.attempt.api.GradingSettingsResponse;
import vn.unicom.thi360.attempt.api.UpdateGradingSettingsRequest;
import vn.unicom.thi360.audit.spi.AuditEvent;
import vn.unicom.thi360.audit.spi.AuditRecorder;
import vn.unicom.thi360.shared.api.BusinessRuleException;
import vn.unicom.thi360.shared.api.ConflictException;
import vn.unicom.thi360.shared.api.FieldError;
import vn.unicom.thi360.shared.api.ValidationException;
import vn.unicom.thi360.shared.security.CurrentUser;
import vn.unicom.thi360.shared.security.CurrentUserProvider;

@Service
public class GradingSettingsService {

    public static final String SETTING_KEY = "grading.sla.workingDays";
    public static final int DEFAULT_WORKING_DAYS = 3;
    public static final int MIN_WORKING_DAYS = 1;
    public static final int MAX_WORKING_DAYS = 30;

    private static final String SELECT_SQL =
            "SELECT value::text, version FROM shared.system_setting WHERE key = ?";
    private static final String INSERT_SQL =
            """
            INSERT INTO shared.system_setting (key, value, version, updated_at, updated_by)
            VALUES (?, cast(? as jsonb), 1, ?, ?)
            ON CONFLICT (key) DO NOTHING
            """;
    private static final String UPDATE_SQL =
            """
            UPDATE shared.system_setting
            SET value = cast(? as jsonb), version = version + 1, updated_at = ?, updated_by = ?
            WHERE key = ? AND version = ?
            """;

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final CurrentUserProvider currentUserProvider;
    private final AuditRecorder auditRecorder;
    private final Clock clock;

    public GradingSettingsService(
            JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper,
            CurrentUserProvider currentUserProvider,
            AuditRecorder auditRecorder,
            Clock clock) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate);
        this.objectMapper = Objects.requireNonNull(objectMapper);
        this.currentUserProvider = Objects.requireNonNull(currentUserProvider);
        this.auditRecorder = Objects.requireNonNull(auditRecorder);
        this.clock = Objects.requireNonNull(clock);
    }

    @Transactional(readOnly = true)
    public int getDefaultWorkingDays() {
        SettingRow row = loadRow();
        return row == null ? DEFAULT_WORKING_DAYS : parseDays(row.valueJson());
    }

    @Transactional(readOnly = true)
    public GradingSettingsResponse getSettings() {
        SettingRow row = loadRow();
        if (row == null) {
            return new GradingSettingsResponse(DEFAULT_WORKING_DAYS, 0L);
        }
        return new GradingSettingsResponse(parseDays(row.valueJson()), row.version());
    }

    @Transactional
    public GradingSettingsResponse updateSettings(UpdateGradingSettingsRequest request) {
        if (request == null || request.defaultWorkingDays() == null || request.version() == null) {
            throw new ValidationException(List.of(new FieldError(
                    "defaultWorkingDays", "VALIDATION_FAILED", "defaultWorkingDays and version are required")));
        }
        int nextDays = request.defaultWorkingDays();
        if (nextDays < MIN_WORKING_DAYS || nextDays > MAX_WORKING_DAYS) {
            throw new BusinessRuleException("GRADING_SETTINGS_INVALID", null);
        }

        CurrentUser actor = currentUserProvider.requireCurrentUser();
        SettingRow existing = loadRow();
        long currentVersion = existing == null ? 0L : existing.version();
        if (!Objects.equals(request.version(), currentVersion)) {
            throw new ConflictException("VERSION_CONFLICT", null);
        }

        int previousDays = existing == null ? DEFAULT_WORKING_DAYS : parseDays(existing.valueJson());
        String nextJson = serializeDays(nextDays);
        OffsetDateTime updatedAt = OffsetDateTime.ofInstant(Instant.now(clock), ZoneOffset.UTC);
        long nextVersion;

        if (existing == null) {
            int inserted = jdbcTemplate.update(INSERT_SQL, SETTING_KEY, nextJson, updatedAt, actor.id());
            if (inserted == 0) {
                throw new ConflictException("VERSION_CONFLICT", null);
            }
            nextVersion = 1L;
        } else {
            int updated = jdbcTemplate.update(
                    UPDATE_SQL, nextJson, updatedAt, actor.id(), SETTING_KEY, currentVersion);
            if (updated == 0) {
                throw new ConflictException("VERSION_CONFLICT", null);
            }
            nextVersion = currentVersion + 1L;
        }

        auditRecorder.record(AuditEvent.builder("attempt", "GRADING_SETTINGS_CHANGED")
                .target("SYSTEM_SETTING", SETTING_KEY, SETTING_KEY)
                .before(Map.of("defaultWorkingDays", previousDays, "version", currentVersion))
                .after(Map.of("defaultWorkingDays", nextDays, "version", nextVersion))
                .build());

        return new GradingSettingsResponse(nextDays, nextVersion);
    }

    private SettingRow loadRow() {
        List<SettingRow> rows = jdbcTemplate.query(
                SELECT_SQL,
                (rs, rowNum) -> new SettingRow(rs.getString(1), rs.getLong(2)),
                SETTING_KEY);
        return rows.isEmpty() ? null : rows.getFirst();
    }

    private int parseDays(String json) {
        try {
            JsonNode node = objectMapper.readTree(json);
            JsonNode daysNode = node.path("days");
            if (daysNode.isInt()) {
                int days = daysNode.asInt();
                if (days >= MIN_WORKING_DAYS && days <= MAX_WORKING_DAYS) {
                    return days;
                }
            }
            return DEFAULT_WORKING_DAYS;
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to deserialize grading SLA setting", ex);
        }
    }

    private String serializeDays(int days) {
        try {
            return objectMapper.writeValueAsString(Map.of("days", days));
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize grading SLA setting", ex);
        }
    }

    private record SettingRow(String valueJson, long version) {}
}
