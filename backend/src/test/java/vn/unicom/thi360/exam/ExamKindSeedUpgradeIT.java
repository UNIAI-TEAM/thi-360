package vn.unicom.thi360.exam;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.AbstractIntegrationTest;

/**
 * BE-16 R1-1, R1-2: the HSCA / VSAT catalog dev seed and the profile migration (UNI-3371) on a database that already holds
 * admin-created EXAM items. The repeatable seeds run again when they change, so a clash here would stop the application
 * from booting.
 */
@Transactional
class ExamKindSeedUpgradeIT extends AbstractIntegrationTest {
    private static final String EXAM_GROUP = "00000000-0000-7000-8100-000000000001";
    private static final String SEED_HSCA = "00000000-0000-7000-8400-000000000108";
    private static final String SEED_VSAT = "00000000-0000-7000-8400-000000000109";
    private static final String SEED_TSA = "00000000-0000-7000-8400-000000000110";

    @Autowired private JdbcTemplate jdbc;
    @Autowired private DataSource dataSource;

    @Test
    void adminItemAtValue8AndHscaOnItsOwnIdKeepTheirIdsValuesAndConfiguredProfile() {
        removeSeededHscaAndVsat();
        insertExamItem(UUID.randomUUID(), "ADMIN_EXTRA", 8);
        UUID ownHsca = UUID.randomUUID();
        insertExamItem(ownHsca, "HSCA", 9);
        jdbc.update("""
                INSERT INTO exam.exam_kind_profile (exam_item_id, scopes, template_by, timing, practice_scoring, mc_rule)
                VALUES (?, '{FULL}', 'KIND', 'PER_PART', 'LINEAR', 'ALL_OR_NOTHING')""", ownHsca);

        runSeeds();
        Map<String, Integer> afterFirst = examValues();
        runSeeds();

        assertThat(examValues()).as("rerun does not reassign a value").isEqualTo(afterFirst);
        assertThat(afterFirst).containsEntry("ADMIN_EXTRA", 8).containsEntry("HSCA", 9);
        assertThat(afterFirst.get("VSAT")).as("allocated above the group's high-water mark").isGreaterThan(9);
        assertThat(afterFirst.values()).as("no duplicate value").doesNotHaveDuplicates();
        assertThat(count("SELECT count(*) FROM catalog.catalog_item WHERE group_id = ?::uuid AND code_normalized = 'hsca'"))
                .isEqualTo(1);
        assertThat(count("SELECT count(*) FROM catalog.catalog_item WHERE group_id = ?::uuid AND code_normalized = 'vsat'"))
                .isEqualTo(1);

        Map<String, Object> hsca = profile("HSCA");
        assertThat(hsca.get("exam_item_id")).isEqualTo(ownHsca);
        assertThat(hsca).as("configured profile kept").containsEntry("scopes", "FULL")
                .containsEntry("template_by", "KIND").containsEntry("practice_scoring", "LINEAR")
                .containsEntry("mc_rule", "ALL_OR_NOTHING");
        Map<String, Object> vsat = profile("VSAT");
        assertThat(vsat).containsEntry("scopes", "SUBJECT,PART").containsEntry("mc_rule", "ALL_OR_NOTHING");
        assertThat((String) vsat.get("tf_scoring")).contains("COUNT_TABLE");
        assertThat(vsat.get("exam_item_id")).as("a missing VSAT is created on the seed id").isEqualTo(UUID.fromString(SEED_VSAT));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM exam.exam_kind_profile WHERE exam_item_id = ?::uuid",
                Integer.class, SEED_HSCA)).as("no orphan profile on the unused HSCA seed id").isZero();
    }


    /**
     * R2-1: đổi mã mục seed qua PATCH là hợp lệ; chạy lại repeatable không được đụng khóa chính trên id seed,
     * mà giữ nguyên mục đã đổi tên và không tạo mục mới.
     */
    @Test
    void renamedSeedItemKeepsItsIdValueAndCodeWhenTheRepeatablesRerun() throws Exception {
        // PATCH đổi mã giá trị hệ thống nay bị từ chối (409, xem CatalogSystemValuesIT); dựng trạng thái cũ bằng SQL (test rollback).
        jdbc.update("UPDATE catalog.catalog_item SET code = 'HSCA_RENAMED', code_normalized = 'hsca_renamed' WHERE id = ?::uuid",
                SEED_HSCA);

        runSeeds();
        runSeeds();

        Map<String, Object> renamed = jdbc.queryForMap(
                "SELECT code, value FROM catalog.catalog_item WHERE id = ?::uuid", SEED_HSCA);
        assertThat(renamed.get("code")).as("đổi mã được giữ").isEqualTo("HSCA_RENAMED");
        assertThat(((Number) renamed.get("value")).intValue()).isEqualTo(8);
        assertThat(count("SELECT count(*) FROM catalog.catalog_item WHERE group_id = ?::uuid"))
                .as("không chèn lại HSCA").isEqualTo(10);
        assertThat(count("SELECT count(*) FROM catalog.catalog_item WHERE group_id = ?::uuid"
                + " AND code_normalized IN ('hsca', 'vsat')")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM exam.exam_kind_profile WHERE exam_item_id = ?::uuid",
                Integer.class, SEED_HSCA))
                .as("hồ sơ của mục đã đổi tên được giữ").isEqualTo(1);
    }

    @Test
    void hscaOnItsOwnIdWithoutAProfileGetsTheSeedProfileOnThatItem() {
        removeSeededHscaAndVsat();
        UUID ownHsca = UUID.randomUUID();
        insertExamItem(ownHsca, "HSCA", 8);

        runSeeds();

        Map<String, Object> hsca = profile("HSCA");
        assertThat(hsca.get("exam_item_id")).isEqualTo(ownHsca);
        assertThat(hsca).containsEntry("scopes", "SUBJECT,PART").containsEntry("mc_rule", "PARTIAL");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM exam.exam_kind_profile WHERE exam_item_id = ?::uuid",
                Integer.class, SEED_HSCA)).isZero();
        assertThat(examValues().get("VSAT")).as("above the group high-water mark").isGreaterThan(8);
    }

    /** UNI-3371: the migration alone gives the nine kinds their default profiles and leaves a configured one as it is. */
    @Test
    void profileMigrationFillsTheNineKindsAndKeepsAConfiguredProfile() {
        jdbc.update("DELETE FROM exam.exam_kind_profile WHERE exam_item_id <> ?::uuid", SEED_TSA);

        runProfileMigration();

        assertThat(nineKindProfiles()).containsExactlyInAnyOrder(
                "HSA|FULL,PART,SUBJECT|KIND|PER_PART|150|-|RAW|PER_STATEMENT|[]|ALL_OR_NOTHING|0",
                "QDA|FULL,PART,SUBJECT|KIND|PER_PART|150|-|RAW|PER_STATEMENT|[]|ALL_OR_NOTHING|0",
                "BCA|FULL,PART,SUBJECT|KIND|SHARED|100|-|RAW|PER_STATEMENT|[]|ALL_OR_NOTHING|0",
                "VACT|FULL,PART,SUBJECT|KIND|SHARED|-|1200|LINEAR|PER_STATEMENT|[]|ALL_OR_NOTHING|0",
                "SPT|SUBJECT,PART|SUBJECT|PER_PART|10|-|RAW|COUNT_TABLE|[0.1, 0.25, 0.5, 1]|ALL_OR_NOTHING|0",
                "SP2E|SUBJECT,PART|SUBJECT|PER_PART|10|-|RAW|COUNT_TABLE|[0.1, 0.25, 0.5, 1]|ALL_OR_NOTHING|0",
                "THPTQG|SUBJECT,PART|SUBJECT|PER_PART|10|-|RAW|COUNT_TABLE|[0.1, 0.25, 0.5, 1]|ALL_OR_NOTHING|0",
                "HSCA|SUBJECT,PART|SUBJECT|SHARED|-|-|RAW|PER_STATEMENT|[]|PARTIAL|0",
                "VSAT|SUBJECT,PART|SUBJECT|SHARED|-|-|RAW|COUNT_TABLE|[1, 2, 3, 6]|ALL_OR_NOTHING|0");

        jdbc.update("UPDATE exam.exam_kind_profile SET scopes = '{FULL}', max_score = 120, revision = 4"
                + " WHERE exam_item_id = '00000000-0000-7000-8200-000000000101'");
        List<String> configured = nineKindProfiles();

        runProfileMigration();

        assertThat(nineKindProfiles()).isEqualTo(configured)
                .contains("HSA|FULL|KIND|PER_PART|120|-|RAW|PER_STATEMENT|[]|ALL_OR_NOTHING|4");
    }

    private void removeSeededHscaAndVsat() {
        jdbc.update("DELETE FROM exam.exam_kind_profile WHERE exam_item_id IN (?::uuid, ?::uuid)", SEED_HSCA, SEED_VSAT);
        jdbc.update("DELETE FROM catalog.catalog_item WHERE id IN (?::uuid, ?::uuid)", SEED_HSCA, SEED_VSAT);
    }

    private void insertExamItem(UUID id, String code, int value) {
        jdbc.update("""
                INSERT INTO catalog.catalog_item (id, group_id, code, code_normalized, value, name_vi, name_en,
                    display_order, status, is_system, depth, path)
                VALUES (?, ?::uuid, ?, lower(?), ?, ?, ?, 9, 1, false, 1, '/' || ?::text || '/')""",
                id, EXAM_GROUP, code, code, value, code, code, id);
        jdbc.update("UPDATE catalog.catalog_group SET last_value = GREATEST(last_value, ?) WHERE id = ?::uuid",
                value, EXAM_GROUP);
    }

    /** UNI-2925: H-SCA mang tên chính thức sau migration; chạy lại seed dev không đưa tên cũ về. */
    @Test
    void hscaCarriesItsOfficialNameAndSeedRerunsKeepIt() {
        runSeeds();

        assertThat(hscaNames())
                .containsEntry("name_vi", "Đánh giá năng lực chuyên biệt ĐHSP TP.HCM (H-SCA)")
                .containsEntry("name_en", "HCMUE Specialized Competency Assessment (H-SCA)");
    }

    /** UNI-2925: mỗi cột chỉ đổi khi còn tên mặc định cũ; tên quản trị viên đã sửa được giữ. */
    @Test
    void hscaRenameUpgradesOnlyTheColumnStillHoldingTheOldDefault() {
        jdbc.update("UPDATE catalog.catalog_item SET name_vi = 'Tên riêng của trường', name_en = 'H-SCA assessment'"
                + " WHERE id = ?::uuid", SEED_HSCA);

        ScriptUtils.executeSqlScript(DataSourceUtils.getConnection(dataSource),
                new ClassPathResource("db/migration/catalog/V202611301900__hsca_official_name.sql"));

        assertThat(hscaNames())
                .containsEntry("name_vi", "Tên riêng của trường")
                .containsEntry("name_en", "HCMUE Specialized Competency Assessment (H-SCA)");
    }

    /** T1 (UNI-2941): TSA và hồ sơ TSA giữ nguyên sau khi chạy lại seed dev. */
    @Test
    void tsaProfileAndNamesSurviveDevSeedReruns() {
        runSeeds();
        runSeeds();

        Map<String, Object> tsaItem = jdbc.queryForMap("""
                SELECT id::text AS id, is_system, name_vi, name_en
                FROM catalog.catalog_item
                WHERE group_id = ?::uuid AND code_normalized = 'tsa'""", EXAM_GROUP);
        assertThat(tsaItem)
                .containsEntry("id", SEED_TSA)
                .containsEntry("is_system", true)
                .containsEntry("name_vi", "Đánh giá tư duy ĐH Bách khoa Hà Nội (TSA)")
                .containsEntry("name_en", "HUST Thinking Skills Assessment (TSA)");

        Map<String, Object> tsaProfile = profile("TSA");
        assertThat(tsaProfile)
                .containsEntry("exam_item_id", UUID.fromString(SEED_TSA))
                .containsEntry("scopes", "FULL,PART,SUBJECT")
                .containsEntry("template_by", "KIND")
                .containsEntry("practice_scoring", "RAW");
        assertThat(tsaProfile.get("mc_rule")).isNull();
        assertThat(tsaProfile.get("tf_scoring")).isNull();

        String maxBlocksPerPart = jdbc.queryForObject(
                "SELECT structure_rules->>'maxBlocksPerPart' FROM exam.exam_kind_profile WHERE exam_item_id = ?::uuid",
                String.class, SEED_TSA);
        assertThat(maxBlocksPerPart).isEqualTo("60");
    }

    private Map<String, Object> hscaNames() {
        return jdbc.queryForMap("SELECT name_vi, name_en FROM catalog.catalog_item WHERE id = ?::uuid", SEED_HSCA);
    }

    private void runSeeds() {
        var connection = DataSourceUtils.getConnection(dataSource);
        ScriptUtils.executeSqlScript(connection, new ClassPathResource("db/devdata/R__seed_catalog_dev_data.sql"));
        ScriptUtils.executeSqlScript(connection, new ClassPathResource("db/devdata/R__seed_exam_dev_data.sql"));
        runProfileMigration();
    }

    private void runProfileMigration() {
        ScriptUtils.executeSqlScript(DataSourceUtils.getConnection(dataSource),
                new ClassPathResource("db/migration/exam/V202612150330__exam_kind_profiles.sql"));
    }

    private List<String> nineKindProfiles() {
        return jdbc.queryForList("""
                SELECT concat_ws('|', i.code, array_to_string(p.scopes, ','), p.template_by, p.timing,
                       coalesce(trim_scale(p.max_score)::text, '-'), coalesce(trim_scale(p.reference_max)::text, '-'),
                       p.practice_scoring, p.tf_scoring->>'method', p.tf_scoring->>'table', p.mc_rule, p.revision)
                FROM exam.exam_kind_profile p JOIN catalog.catalog_item i ON i.id = p.exam_item_id
                WHERE i.group_id = ?::uuid AND i.code <> 'TSA' ORDER BY i.value""", String.class, EXAM_GROUP);
    }

    private Map<String, Integer> examValues() {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT code, value FROM catalog.catalog_item WHERE group_id = ?::uuid", EXAM_GROUP);
        Map<String, Integer> values = new java.util.LinkedHashMap<>();
        rows.forEach(row -> values.put((String) row.get("code"), ((Number) row.get("value")).intValue()));
        return values;
    }

    private Map<String, Object> profile(String code) {
        return jdbc.queryForMap("""
                SELECT p.exam_item_id, array_to_string(p.scopes, ',') AS scopes, p.template_by, p.practice_scoring,
                       p.mc_rule, p.tf_scoring::text AS tf_scoring
                FROM exam.exam_kind_profile p JOIN catalog.catalog_item i ON i.id = p.exam_item_id
                WHERE i.group_id = ?::uuid AND i.code = ?""", EXAM_GROUP, code);
    }

    private int count(String sql) {
        return jdbc.queryForObject(sql, Integer.class, EXAM_GROUP);
    }
}
