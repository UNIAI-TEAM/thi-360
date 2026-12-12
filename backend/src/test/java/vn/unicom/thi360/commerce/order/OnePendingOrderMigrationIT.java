package vn.unicom.thi360.commerce.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import vn.unicom.thi360.AbstractIntegrationTest;

/**
 * T5 AC-13: kiểm chứng migration {@code V202612121000__one_pending_order_per_user.sql} trên DB cô lập:
 * giữ đơn {@code PENDING_PAYMENT} mới nhất mỗi học viên, chuyển đơn cũ sang {@code REPLACED}, ghi
 * {@code order_history} với lý do {@code MIGRATION_ONE_PENDING_PER_USER}, trả lượt {@code RESERVED}
 * và giảm {@code promotion.used_count}, giữ nguyên {@code payment} đã tạo, xóa chỉ mục cũ và tạo
 * {@code uq_purchase_order_pending_user}.
 */
class OnePendingOrderMigrationIT extends AbstractIntegrationTest {

    private static final String TARGET_VERSION = "202612121000";
    private static final List<String> SCHEMAS = List.of(
            "shared", "identity", "catalog", "audit", "classroom", "questionbank", "exam", "commerce", "attempt");

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void consolidatesDuplicatePendingOrdersReleasesHoldsAndCreatesOnePendingIndex() {
        String dbName = "one_pending_mig_" + shortToken().toLowerCase();
        jdbc.execute("CREATE DATABASE " + dbName);
        try {
            String url = jdbcUrlFor(dbName);
            DriverManagerDataSource ds = new DriverManagerDataSource(url, POSTGRES.getUsername(), POSTGRES.getPassword());
            String before = versionBefore(url, TARGET_VERSION);
            flyway(url, before).migrate();

            JdbcTemplate isolated = new JdbcTemplate(ds);
            UUID userId = UUID.randomUUID();
            UUID examOld = UUID.randomUUID();
            UUID examNew = UUID.randomUUID();
            UUID oldOrderId = UUID.randomUUID();
            UUID newOrderId = UUID.randomUUID();
            UUID promoId = UUID.randomUUID();
            UUID redemptionId = UUID.randomUUID();
            UUID paymentId = UUID.randomUUID();
            Instant tOld = Instant.parse("2026-12-12T08:00:00Z");
            Instant tNew = Instant.parse("2026-12-12T08:05:00Z");

            // Khuyến mãi đang có used_count = 1 do đơn cũ giữ chỗ RESERVED.
            isolated.update("""
                    INSERT INTO commerce.promotion
                        (id, kind, name, code, code_normalized, discount_type, discount_value, starts_at, ends_at,
                         combinable, scope, audience, status, used_count, created_at, updated_at)
                    VALUES (?, 'VOUCHER', 'Mig Voucher', 'MIGV1', 'migv1', 'AMOUNT', 20000, now() - interval '1 day',
                            now() + interval '1 day', false, 'ALL', 'ALL', 'ACTIVE', 1, now(), now())
                    """, promoId);

            // Chèn 2 đơn PENDING_PAYMENT khác sản phẩm cho cùng 1 học viên (hợp lệ trước migration).
            insertPendingOrder(isolated, oldOrderId, "DHMIGOLD0001", userId, examOld, "EXAM-OLD", tOld);
            insertPendingOrder(isolated, newOrderId, "DHMIGNEW0002", userId, examNew, "EXAM-NEW", tNew);

            isolated.update("""
                    INSERT INTO commerce.promotion_redemption
                        (id, promotion_id, user_id, order_id, order_code, discount_vnd, units, state, created_at, updated_at)
                    VALUES (?, ?, ?, ?, 'DHMIGOLD0001', 20000, 1, 'RESERVED', ?, ?)
                    """, redemptionId, promoId, userId, oldOrderId, Timestamp.from(tOld), Timestamp.from(tOld));

            isolated.update("""
                    INSERT INTO commerce.payment
                        (id, order_id, attempt_seq, txn_ref, vnp_create_date, vnp_expire_date, amount_vnd,
                         state, is_duplicate, created_at, updated_at, version)
                    VALUES (?, ?, 1, 'DHMIGOLD000101', '20261212150000', '20261212151500', 180000,
                            'CREATED', false, ?, ?, 0)
                    """, paymentId, oldOrderId, Timestamp.from(tOld), Timestamp.from(tOld));

            // Chạy migration V202612121000__one_pending_order_per_user.sql.
            flyway(url, TARGET_VERSION).migrate();

            // 1. Chỉ còn đúng 1 đơn PENDING_PAYMENT là đơn mới nhất; đơn cũ thành REPLACED trỏ tới đơn mới nhất.
            assertThat(isolated.queryForObject(
                    "SELECT state FROM commerce.purchase_order WHERE id = ?", String.class, newOrderId))
                    .isEqualTo("PENDING_PAYMENT");
            Map<String, Object> oldRow = isolated.queryForMap(
                    "SELECT state, replaced_by_order_id FROM commerce.purchase_order WHERE id = ?", oldOrderId);
            assertThat(oldRow.get("state")).isEqualTo("REPLACED");
            assertThat(oldRow.get("replaced_by_order_id")).isEqualTo(newOrderId);

            // 2. order_history ghi nhận MIGRATION_ONE_PENDING_PER_USER.
            assertThat(isolated.queryForObject("""
                    SELECT COUNT(*) FROM commerce.order_history
                    WHERE order_id = ? AND from_state = 'PENDING_PAYMENT' AND to_state = 'REPLACED'
                      AND reason = 'MIGRATION_ONE_PENDING_PER_USER'
                    """, Integer.class, oldOrderId)).isEqualTo(1);

            // 3. Redemption trên đơn cũ thành RELEASED và used_count giảm từ 1 về 0.
            assertThat(isolated.queryForObject(
                    "SELECT state FROM commerce.promotion_redemption WHERE id = ?", String.class, redemptionId))
                    .isEqualTo("RELEASED");
            assertThat(isolated.queryForObject(
                    "SELECT used_count FROM commerce.promotion WHERE id = ?", Integer.class, promoId))
                    .isZero();

            // 4. Payment đang CREATED trên đơn cũ giữ nguyên (IPN muộn vẫn khớp được).
            assertThat(isolated.queryForObject(
                    "SELECT state FROM commerce.payment WHERE id = ?", String.class, paymentId))
                    .isEqualTo("CREATED");

            // 5. Chỉ mục cũ đã xóa, chỉ mục mới uq_purchase_order_pending_user tồn tại và chặn chèn đơn PENDING thứ 2.
            List<String> indexes = isolated.queryForList("""
                    SELECT indexname FROM pg_indexes
                    WHERE schemaname = 'commerce' AND tablename = 'purchase_order'
                    """, String.class);
            assertThat(indexes).contains("uq_purchase_order_pending_user");
            assertThat(indexes).doesNotContain("uq_purchase_order_pending_user_product");

            assertThatThrownBy(() -> insertPendingOrder(
                    isolated, UUID.randomUUID(), "DHMIGDUP0003", userId, UUID.randomUUID(), "EXAM-THIRD", Instant.now()))
                    .isInstanceOf(DataIntegrityViolationException.class);
        } finally {
            jdbc.execute("DROP DATABASE IF EXISTS " + dbName + " WITH (FORCE)");
        }
    }

    private static void insertPendingOrder(
            JdbcTemplate target, UUID id, String code, UUID userId, UUID examId, String productCode, Instant createdAt) {
        Timestamp ts = Timestamp.from(createdAt);
        target.update("""
                INSERT INTO commerce.purchase_order
                    (id, code, user_id, buyer_username, buyer_full_name, product_type, exam_id, exam_version_no,
                     product_code, product_name, list_price_vnd, discount_applied, amount_due_vnd, attempts_granted,
                     payment_method, state, created_at, updated_at, version)
                VALUES (?, ?, ?, 'mig.user', 'Migration User', 'EXAM', ?, 1, ?, 'Exam', 200000, 'NONE', 200000, 2,
                        'VNPAY', 'PENDING_PAYMENT', ?, ?, 0)
                """, id, code, userId, examId, productCode, ts, ts);
    }

    private static String jdbcUrlFor(String dbName) {
        return POSTGRES.getJdbcUrl().replace("/" + POSTGRES.getDatabaseName(), "/" + dbName);
    }

    private static String versionBefore(String url, String targetVersion) {
        MigrationVersion target = MigrationVersion.fromVersion(targetVersion);
        MigrationInfo[] all = flyway(url, null).info().all();
        return Arrays.stream(all)
                .map(MigrationInfo::getVersion)
                .filter(v -> v.compareTo(target) < 0)
                .max(MigrationVersion::compareTo)
                .orElseThrow()
                .getVersion();
    }

    private static Flyway flyway(String url, String target) {
        var config = Flyway.configure()
                .dataSource(url, POSTGRES.getUsername(), POSTGRES.getPassword())
                .defaultSchema("shared")
                .schemas(SCHEMAS.toArray(String[]::new))
                .table("flyway_schema_history")
                .locations("classpath:db/migration")
                .placeholders(Map.of("auditAppRole", POSTGRES.getUsername()));
        if (target != null) {
            config.target(target);
        }
        return config.load();
    }

    private static String shortToken() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase();
    }
}
