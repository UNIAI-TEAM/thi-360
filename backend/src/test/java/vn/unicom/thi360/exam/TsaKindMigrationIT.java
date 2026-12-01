package vn.unicom.thi360.exam;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.EncodedResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.AbstractIntegrationTest;

/**
 * T1 (UNI-2941, AC-1): kiểm thử migration danh mục TSA (V202612011600) và hồ sơ TSA kèm structure_rules (V202612011601).
 */
@Transactional
class TsaKindMigrationIT extends AbstractIntegrationTest {

    private static final String EXAM_GROUP = "00000000-0000-7000-8100-000000000001";
    private static final String TSA_ID = "00000000-0000-7000-8400-000000000110";
    private static final String CATALOG_MIGRATION = "db/migration/catalog/V202612011600__tsa_exam_kind.sql";
    private static final String EXAM_MIGRATION = "db/migration/exam/V202612011601__tsa_kind_profile.sql";
    private static final List<String> NINE_KINDS =
            List.of("HSA", "QDA", "BCA", "VACT", "SPT", "SP2E", "THPTQG", "HSCA", "VSAT");

    private static final String EXPECTED_STRUCTURE_RULES = """
            { "maxBlocksPerPart": 60, "topicMatrixMaxRows": 20, "pointsPerQuestion": 1,
              "answerTypes": ["SINGLE_CHOICE", "TRUE_FALSE", "SHORT_ANSWER", "MATCHING"],
              "unitShapes": { "SINGLE_CHOICE": { "options": [4] }, "TRUE_FALSE": { "statements": [3, 4] } },
              "childDifficultyFullCoverage": true, "rowDifficultyGateOnSave": true,
              "positionRowSubjects": ["TOAN"], "rowPercentSubjects": ["TOAN"], "mapidUnresolvedAllowed": true,
              "sections": {
                "LY":   { "sets": [2, 3], "setSize": [3, 5], "numericAnswerMin": 1, "lockedCount": { "FULL": 14, "PART": 14 } },
                "HOA":  { "sets": [2, 3], "setSize": [3, 5], "numericAnswerMin": 1, "lockedCount": { "FULL": 13, "PART": 13 } },
                "SINH": { "sets": [2, 3], "setSize": [3, 5], "numericAnswerMin": 1, "lockedCount": { "FULL": 13, "PART": 13 } } } }
            """;

    @Autowired private JdbcTemplate jdbc;
    @Autowired private DataSource dataSource;
    @Autowired private ObjectMapper mapper;

    @Test
    void freshMigrationSeedsTsaRightAfterVsatWithProfileAndStructureRules() throws Exception {
        List<String> activeExamCodes = jdbc.queryForList("""
                SELECT code FROM catalog.catalog_item
                WHERE group_id = ?::uuid AND status = 1
                ORDER BY display_order ASC, code_normalized ASC, id ASC""",
                String.class, EXAM_GROUP);
        assertThat(activeExamCodes).containsExactly(
                "HSA", "QDA", "BCA", "VACT", "SPT", "SP2E", "THPTQG", "HSCA", "VSAT", "TSA");
        assertThat(activeExamCodes.indexOf("TSA")).isEqualTo(activeExamCodes.indexOf("VSAT") + 1);

        Map<String, Object> item = jdbc.queryForMap("""
                SELECT id::text AS id, code, value, name_vi, name_en, status, is_system
                FROM catalog.catalog_item
                WHERE group_id = ?::uuid AND code_normalized = 'tsa'""", EXAM_GROUP);
        assertThat(item)
                .containsEntry("id", TSA_ID)
                .containsEntry("code", "TSA")
                .containsEntry("value", 10)
                .containsEntry("name_vi", "Đánh giá tư duy ĐH Bách khoa Hà Nội (TSA)")
                .containsEntry("name_en", "HUST Thinking Skills Assessment (TSA)")
                .containsEntry("status", (short) 1)
                .containsEntry("is_system", true);

        Integer lastValue = jdbc.queryForObject(
                "SELECT last_value FROM catalog.catalog_group WHERE id = ?::uuid", Integer.class, EXAM_GROUP);
        assertThat(lastValue).isGreaterThanOrEqualTo(10);

        Map<String, Object> profile = profileByExamId(UUID.fromString(TSA_ID));
        assertThat(profile)
                .containsEntry("scopes", "FULL,PART,SUBJECT")
                .containsEntry("template_by", "KIND")
                .containsEntry("timing", "PER_PART")
                .containsEntry("practice_scoring", "RAW");
        assertThat((BigDecimal) profile.get("max_score")).isEqualByComparingTo("100");
        assertThat(profile.get("reference_max")).isNull();
        assertThat(profile.get("tf_scoring")).isNull();
        assertThat(profile.get("mc_rule")).isNull();
        JsonNode expectedRules = mapper.readTree(EXPECTED_STRUCTURE_RULES);
        assertThat(mapper.readTree((String) profile.get("structure_rules"))).isEqualTo(expectedRules);

        List<Map<String, Object>> nineKindProfiles = jdbc.queryForList("""
                SELECT i.code, p.structure_rules::text AS structure_rules
                FROM catalog.catalog_item i
                LEFT JOIN exam.exam_kind_profile p ON p.exam_item_id = i.id
                WHERE i.group_id = ?::uuid AND i.code_normalized <> 'tsa'""", EXAM_GROUP);
        assertThat(nineKindProfiles).hasSize(9);
        for (Map<String, Object> row : nineKindProfiles) {
            assertThat(row.get("structure_rules")).as("structure_rules of %s", row.get("code")).isNull();
        }
    }

    @Test
    void adminCreatedTsaProfileKeepsExistingColumnsAndOnlyBackfillsNullStructureRules() throws Exception {
        UUID tsaId = UUID.fromString(TSA_ID);
        jdbc.update("DELETE FROM exam.exam_kind_profile WHERE exam_item_id = ?", tsaId);
        jdbc.update("""
                INSERT INTO exam.exam_kind_profile
                    (exam_item_id, scopes, template_by, timing, max_score, reference_max,
                     practice_scoring, tf_scoring, mc_rule, structure_rules, revision)
                VALUES (?, '{FULL}'::text[], 'SUBJECT', 'SHARED', 120, 150, 'LINEAR',
                        '{"method":"PER_STATEMENT","table":[],"statementPoints":null}'::jsonb,
                        'ALL_OR_NOTHING', NULL, 3)""", tsaId);

        runProfileMigration();

        Map<String, Object> afterFirst = profileByExamId(tsaId);
        assertThat(afterFirst)
                .containsEntry("scopes", "FULL")
                .containsEntry("template_by", "SUBJECT")
                .containsEntry("timing", "SHARED")
                .containsEntry("practice_scoring", "LINEAR")
                .containsEntry("mc_rule", "ALL_OR_NOTHING")
                .containsEntry("revision", 3L);
        assertThat((BigDecimal) afterFirst.get("max_score")).isEqualByComparingTo("120");
        assertThat((BigDecimal) afterFirst.get("reference_max")).isEqualByComparingTo("150");
        assertThat((String) afterFirst.get("tf_scoring")).contains("PER_STATEMENT");
        assertThat(mapper.readTree((String) afterFirst.get("structure_rules")))
                .isEqualTo(mapper.readTree(EXPECTED_STRUCTURE_RULES));

        String customRules = "{\"maxBlocksPerPart\":42}";
        jdbc.update("UPDATE exam.exam_kind_profile SET structure_rules = ?::jsonb WHERE exam_item_id = ?",
                customRules, tsaId);

        runProfileMigration();

        Map<String, Object> afterCustom = profileByExamId(tsaId);
        assertThat(mapper.readTree((String) afterCustom.get("structure_rules")))
                .isEqualTo(mapper.readTree(customRules));
    }

    @Test
    void occupiedValue10MovesTsaToMaxPlusOneAndSeedsProfile() throws Exception {
        UUID tsaId = UUID.fromString(TSA_ID);
        jdbc.update("DELETE FROM exam.exam_kind_profile WHERE exam_item_id = ?", tsaId);
        jdbc.update("DELETE FROM catalog.catalog_item WHERE id = ?", tsaId);

        UUID customId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO catalog.catalog_item
                    (id, group_id, code, code_normalized, value, name_vi, name_en,
                     display_order, status, is_system, depth, path)
                VALUES (?, ?::uuid, 'ZZKIND', 'zzkind', 10, 'Kỳ tự thêm', 'Custom kind',
                        9, 1, false, 1, '/' || ?::text || '/')""",
                customId, EXAM_GROUP, customId);

        runCatalogMigration();
        runProfileMigration();

        Map<String, Object> tsa = jdbc.queryForMap("""
                SELECT id::text AS id, value, is_system
                FROM catalog.catalog_item
                WHERE group_id = ?::uuid AND code_normalized = 'tsa'""", EXAM_GROUP);
        assertThat(tsa).containsEntry("id", TSA_ID).containsEntry("is_system", true);
        assertThat((Integer) tsa.get("value")).isGreaterThan(10);
        assertThat(jdbc.queryForObject(
                "SELECT last_value FROM catalog.catalog_group WHERE id = ?::uuid", Integer.class, EXAM_GROUP))
                .isGreaterThanOrEqualTo((Integer) tsa.get("value"));
        assertThat(mapper.readTree((String) profileByExamId(tsaId).get("structure_rules")))
                .isEqualTo(mapper.readTree(EXPECTED_STRUCTURE_RULES));
    }

    @Test
    void adminCreatedTsaCatalogItemKeepsItsIdNamesAndValueAndReceivesSystemFlagAndRules() throws Exception {
        UUID canonicalTsaId = UUID.fromString(TSA_ID);
        jdbc.update("DELETE FROM exam.exam_kind_profile WHERE exam_item_id = ?", canonicalTsaId);
        jdbc.update("DELETE FROM catalog.catalog_item WHERE id = ?", canonicalTsaId);

        UUID ownTsaId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO catalog.catalog_item
                    (id, group_id, code, code_normalized, value, name_vi, name_en,
                     display_order, status, is_system, depth, path)
                VALUES (?, ?::uuid, 'TSA', 'tsa', 12, 'TSA quản trị tạo', 'Admin TSA',
                        3, 1, false, 1, '/' || ?::text || '/')""",
                ownTsaId, EXAM_GROUP, ownTsaId);
        jdbc.update("""
                INSERT INTO exam.exam_kind_profile
                    (exam_item_id, scopes, template_by, timing, max_score, practice_scoring, revision)
                VALUES (?, '{PART}'::text[], 'SUBJECT', 'SHARED', 80, 'LINEAR', 2)""", ownTsaId);

        runCatalogMigration();
        runProfileMigration();

        Map<String, Object> tsaItem = jdbc.queryForMap("""
                SELECT id::text AS id, code, value, name_vi, name_en, display_order, is_system, version
                FROM catalog.catalog_item
                WHERE group_id = ?::uuid AND code_normalized = 'tsa'""", EXAM_GROUP);
        assertThat(tsaItem)
                .containsEntry("id", ownTsaId.toString())
                .containsEntry("code", "TSA")
                .containsEntry("value", 12)
                .containsEntry("name_vi", "TSA quản trị tạo")
                .containsEntry("name_en", "Admin TSA")
                .containsEntry("display_order", 3)
                .containsEntry("is_system", true)
                .containsEntry("version", 1L);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM catalog.catalog_item WHERE id = ?", Integer.class, canonicalTsaId)).isZero();

        Map<String, Object> tsaProfile = profileByExamId(ownTsaId);
        assertThat(tsaProfile)
                .containsEntry("scopes", "PART")
                .containsEntry("template_by", "SUBJECT")
                .containsEntry("timing", "SHARED")
                .containsEntry("practice_scoring", "LINEAR")
                .containsEntry("revision", 2L);
        assertThat((BigDecimal) tsaProfile.get("max_score")).isEqualByComparingTo("80");
        assertThat(mapper.readTree((String) tsaProfile.get("structure_rules")))
                .isEqualTo(mapper.readTree(EXPECTED_STRUCTURE_RULES));

        runCatalogMigration();
        runProfileMigration();

        assertThat(jdbc.queryForObject(
                "SELECT version FROM catalog.catalog_item WHERE id = ?", Long.class, ownTsaId)).isEqualTo(1L);
    }

    @Test
    void rerunningBothMigrationsTwicePreservesNineKindExamsAndIsIdempotent() throws Exception {
        for (String kindCode : NINE_KINDS) {
            UUID kindId = jdbc.queryForObject(
                    "SELECT id FROM catalog.catalog_item WHERE group_id = ?::uuid AND code_normalized = ?",
                    UUID.class, EXAM_GROUP, kindCode.toLowerCase(Locale.ROOT));
            Integer existing = jdbc.queryForObject(
                    "SELECT count(*) FROM exam.exam WHERE kind_item_id = ?", Integer.class, kindId);
            if (existing == 0) {
                UUID examId = UUID.randomUUID();
                String code = "MIG-" + kindCode + "-" + examId.toString().substring(0, 8).toUpperCase(Locale.ROOT);
                jdbc.update("""
                        INSERT INTO exam.exam (id, code, code_normalized, name, kind_item_id, scope, timing)
                        VALUES (?, ?, lower(?), ?, ?, 'FULL', 'SHARED')""",
                        examId, code, code, "Migration check " + kindCode, kindId);
                jdbc.update("""
                        INSERT INTO exam.exam_structure (exam_id, parts, structure_hash)
                        VALUES (?, '{"parts":[]}'::jsonb, ?)""",
                        examId, "hash-" + kindCode.toLowerCase(Locale.ROOT));
            }
        }
        Set<String> coveredKinds = new HashSet<>(jdbc.queryForList("""
                SELECT DISTINCT i.code
                FROM exam.exam e
                JOIN catalog.catalog_item i ON i.id = e.kind_item_id
                WHERE i.group_id = ?::uuid""", String.class, EXAM_GROUP));
        assertThat(coveredKinds).containsAll(NINE_KINDS);

        List<String> examsBefore = examSnapshot();
        List<String> catalogBefore = catalogExamSnapshot();
        List<String> profilesBefore = profileSnapshot();

        runCatalogMigration();
        runProfileMigration();

        assertThat(examSnapshot()).isEqualTo(examsBefore);
        assertThat(catalogExamSnapshot()).isEqualTo(catalogBefore);
        assertThat(profileSnapshot()).isEqualTo(profilesBefore);

        runCatalogMigration();
        runProfileMigration();

        assertThat(examSnapshot()).isEqualTo(examsBefore);
        assertThat(catalogExamSnapshot()).isEqualTo(catalogBefore);
        assertThat(profileSnapshot()).isEqualTo(profilesBefore);
    }

    private void runCatalogMigration() throws IOException {
        try (var in = new ClassPathResource(CATALOG_MIGRATION).getInputStream()) {
            jdbc.execute(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    private void runProfileMigration() {
        var connection = DataSourceUtils.getConnection(dataSource);
        try {
            ScriptUtils.executeSqlScript(connection,
                    new EncodedResource(new ClassPathResource(EXAM_MIGRATION), StandardCharsets.UTF_8));
        } finally {
            DataSourceUtils.releaseConnection(connection, dataSource);
        }
    }

    private Map<String, Object> profileByExamId(UUID examItemId) {
        return jdbc.queryForMap("""
                SELECT exam_item_id, array_to_string(scopes, ',') AS scopes, template_by, timing,
                       max_score, reference_max, practice_scoring, tf_scoring::text AS tf_scoring,
                       mc_rule, structure_rules::text AS structure_rules, revision
                FROM exam.exam_kind_profile
                WHERE exam_item_id = ?""", examItemId);
    }

    private List<String> examSnapshot() {
        return jdbc.queryForList("""
                SELECT e.id || '|' || coalesce(e.kind_item_id::text, '') || '|' || e.revision
                       || '|' || coalesce(s.parts::text, '') || '|' || coalesce(s.structure_hash, '')
                FROM exam.exam e
                LEFT JOIN exam.exam_structure s ON s.exam_id = e.id
                ORDER BY e.id""", String.class);
    }

    private List<String> catalogExamSnapshot() {
        return jdbc.queryForList("""
                SELECT id || '|' || code || '|' || name_vi || '|' || coalesce(name_en, '')
                       || '|' || value || '|' || display_order || '|' || is_system || '|' || version
                FROM catalog.catalog_item
                WHERE group_id = ?::uuid
                ORDER BY id""", String.class, EXAM_GROUP);
    }

    private List<String> profileSnapshot() {
        return jdbc.queryForList("""
                SELECT exam_item_id || '|' || array_to_string(scopes, ',') || '|' || template_by || '|' || timing
                       || '|' || coalesce(max_score::text, '') || '|' || coalesce(reference_max::text, '')
                       || '|' || practice_scoring || '|' || coalesce(tf_scoring::text, '')
                       || '|' || coalesce(mc_rule, '') || '|' || coalesce(structure_rules::text, '')
                       || '|' || revision
                FROM exam.exam_kind_profile
                ORDER BY exam_item_id""", String.class);
    }
}
