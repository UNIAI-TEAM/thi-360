package vn.unicom.thi360.shared.appearance;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.AbstractIntegrationTest;

/** UNI-2966 · D-58 Q4: {@code V202612011500__appearance_presets_18.sql} chuyển 9 mã cũ về ocean-balanced. */
@Transactional
class AppearancePresetMigrationIT extends AbstractIntegrationTest {

    private static final String MIGRATION = "db/migration/shared/V202612011500__appearance_presets_18.sql";
    private static final UUID EDITOR = UUID.fromString("00000000-0000-7000-8000-000000002966");

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;

    @BeforeEach
    void clearSetting() {
        jdbc.update("DELETE FROM shared.system_setting WHERE key = 'appearance'");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "thi360-green", "emerald-gold", "charcoal-teal", "navy-teal", "blue-silver",
        "sky-orange", "indigo-amber", "indigo-coral", "slate-crimson"
    })
    void oldPresetMovesToDefaultKeepingModeAndCustom(String oldId) throws Exception {
        store("""
            {"palette":{"presetId":"%s","custom":{"primary":"#0F3C6E","accent":"#00B4A6"}},"mode":"dark"}
            """.formatted(oldId), 4);
        long auditBefore = auditCount();

        migrate();

        JsonNode value = value();
        assertThat(value.at("/palette/presetId").asText()).isEqualTo("ocean-balanced");
        assertThat(value.at("/palette/custom/primary").asText()).isEqualTo("#0F3C6E");
        assertThat(value.at("/palette/custom/accent").asText()).isEqualTo("#00B4A6");
        assertThat(value.at("/mode").asText()).isEqualTo("dark");
        assertThat(version()).isEqualTo(5);
        assertThat(jdbc.queryForObject(
                "SELECT updated_by FROM shared.system_setting WHERE key = 'appearance'", UUID.class)).isNull();
        assertThat(auditCount()).isEqualTo(auditBefore);

        migrate();
        assertThat(version()).as("chạy lại không đổi").isEqualTo(5);
    }

    @ParameterizedTest
    @ValueSource(strings = {"custom", "rose-tonal", "ocean-balanced"})
    void newOrCustomPresetIsUntouched(String presetId) throws Exception {
        String stored = """
            {"palette":{"presetId":"%s","custom":{"primary":"#0F3C6E","accent":"#00B4A6"}},"mode":"light"}
            """.formatted(presetId);
        store(stored, 7);

        migrate();

        assertThat(value()).isEqualTo(mapper.readTree(stored));
        assertThat(version()).isEqualTo(7);
        assertThat(jdbc.queryForObject(
                "SELECT updated_by FROM shared.system_setting WHERE key = 'appearance'", UUID.class)).isEqualTo(EDITOR);
    }

    @Test
    void noStoredSettingStaysEmpty() throws Exception {
        migrate();
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM shared.system_setting WHERE key = 'appearance'", Integer.class)).isZero();
    }

    private void store(String json, long version) {
        jdbc.update("""
            INSERT INTO shared.system_setting (key, value, version, updated_by)
            VALUES ('appearance', ?::jsonb, ?, ?)
            """, json, version, EDITOR);
    }

    private void migrate() throws Exception {
        jdbc.execute(new String(new ClassPathResource(MIGRATION).getInputStream().readAllBytes(), StandardCharsets.UTF_8));
    }

    private JsonNode value() throws Exception {
        return mapper.readTree(jdbc.queryForObject(
                "SELECT value::text FROM shared.system_setting WHERE key = 'appearance'", String.class));
    }

    private long version() {
        return jdbc.queryForObject("SELECT version FROM shared.system_setting WHERE key = 'appearance'", Long.class);
    }

    private long auditCount() {
        return jdbc.queryForObject("SELECT count(*) FROM audit.audit_event", Long.class);
    }
}
