package vn.unicom.thi360.commerce.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.ApplicationFlyway;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.order.domain.PurchaseOrderLine;
import vn.unicom.thi360.commerce.order.domain.PurchaseOrderUnit;
import vn.unicom.thi360.commerce.order.infrastructure.PurchaseOrderLineRepository;
import vn.unicom.thi360.commerce.order.infrastructure.PurchaseOrderUnitRepository;
import vn.unicom.thi360.commerce.promotion.domain.DiscountType;
import vn.unicom.thi360.commerce.promotion.domain.PromotionAudienceType;
import vn.unicom.thi360.commerce.promotion.domain.PromotionScope;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRepository;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;

class OrderLinesMigrationIT extends AbstractIntegrationTest {

    private static final String MIGRATION_VERSION = "202612111800";
    private static final String MIGRATION_RESOURCE = "db/migration/commerce/V202612111800__order_lines_and_units.sql";

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private CatalogLookup catalogLookup;
    @Autowired private PromotionRepository promotionRepository;
    @Autowired private PurchaseOrderLineRepository lineRepository;
    @Autowired private PurchaseOrderUnitRepository unitRepository;

    private CommerceTestFixtures fixtures;

    @BeforeEach
    void setUp() {
        fixtures = new CommerceTestFixtures(jdbc, mapper, catalogLookup, promotionRepository, testSecuritySupport);
    }

    @AfterEach
    void tearDown() {
        fixtures.cleanup();
    }

    @Test
    void backfillsOneLinePerOrder() {
        String dbName = "t1_mig_orders_" + shortToken().toLowerCase();
        jdbc.execute("CREATE DATABASE " + dbName);
        try {
            String url = jdbcUrlFor(dbName);
            DriverManagerDataSource ds = new DriverManagerDataSource(url, POSTGRES.getUsername(), POSTGRES.getPassword());
            flyway(url, versionBefore(url, MIGRATION_VERSION)).migrate();
            JdbcTemplate isolated = new JdbcTemplate(ds);

            UUID buyer = UUID.randomUUID();
            UUID exam1 = UUID.randomUUID();
            UUID exam2 = UUID.randomUUID();
            UUID exam3 = UUID.randomUUID();
            UUID exam4 = UUID.randomUUID();
            UUID bundleId = UUID.randomUUID();
            UUID voucherId = UUID.randomUUID();
            UUID autoPromoId = UUID.randomUUID();

            insertVoucher(isolated, voucherId, "MIGV1", 50_000L);
            insertAutoPromo(isolated, autoPromoId, 30_000L);
            insertBundle(isolated, bundleId, "BDMIG1");

            UUID singleVoucherOrder = UUID.randomUUID();
            insertLegacyExamOrder(isolated, singleVoucherOrder, "DHM01", buyer, exam1, "EXM01",
                    200_000L, null, 0L, voucherId, "MIGV1", 50_000L, "VOUCHER_ONLY", 150_000L, 2, "VNPAY", "FULFILLED");
            insertLegacyItem(isolated, singleVoucherOrder, exam1, "EXM01", 2, 1);
            insertRedemption(isolated, voucherId, buyer, singleVoucherOrder, "DHM01", 50_000L);
            UUID singleGrant = insertPurchaseGrant(isolated, buyer, exam1, singleVoucherOrder, "DHM01", 2);

            UUID bundleOrder = UUID.randomUUID();
            insertLegacyBundleOrder(isolated, bundleOrder, "DHM02", buyer, bundleId, "BDMIG1",
                    300_000L, autoPromoId, 30_000L, null, null, 0L, "PROMOTION_ONLY", 270_000L, 3, "VNPAY", "FULFILLED");
            insertLegacyItem(isolated, bundleOrder, exam2, "EXM02", 3, 1);
            insertLegacyItem(isolated, bundleOrder, exam3, "EXM03", 3, 2);
            insertLegacyItem(isolated, bundleOrder, exam4, "EXM04", 3, 3);
            insertRedemption(isolated, autoPromoId, buyer, bundleOrder, "DHM02", 30_000L);
            UUID bundleGrant1 = insertPurchaseGrant(isolated, buyer, exam2, bundleOrder, "DHM02", 3);
            UUID bundleGrant2 = insertPurchaseGrant(isolated, buyer, exam3, bundleOrder, "DHM02", 3);
            UUID bundleGrant3 = insertPurchaseGrant(isolated, buyer, exam4, bundleOrder, "DHM02", 3);

            UUID freeOrder = UUID.randomUUID();
            insertLegacyExamOrder(isolated, freeOrder, "DHM03", buyer, exam1, "EXM01",
                    120_000L, null, 0L, voucherId, "MIGV1", 120_000L, "VOUCHER_ONLY", 0L, 1, "FREE", "FULFILLED");
            insertLegacyItem(isolated, freeOrder, exam1, "EXM01", 1, 1);
            UUID freeGrant = insertPurchaseGrant(isolated, buyer, exam1, freeOrder, "DHM03", 1);

            UUID replacedOrder = UUID.randomUUID();
            insertLegacyExamOrder(isolated, replacedOrder, "DHM04", buyer, exam1, "EXM01",
                    100_000L, null, 0L, null, null, 0L, "NONE", 100_000L, 1, "VNPAY", "REPLACED");
            insertLegacyItem(isolated, replacedOrder, exam1, "EXM01", 1, 1);

            UUID refundedOrder = UUID.randomUUID();
            insertLegacyExamOrder(isolated, refundedOrder, "DHM05", buyer, exam1, "EXM01",
                    150_000L, null, 0L, null, null, 0L, "NONE", 150_000L, 2, "VNPAY", "REFUNDED");
            insertLegacyItem(isolated, refundedOrder, exam1, "EXM01", 2, 1);
            UUID refundedGrant = insertPurchaseGrant(isolated, buyer, exam1, refundedOrder, "DHM05", 2);

            UUID classGrant = insertClassGrant(isolated, buyer, exam1);
            UUID compGrant = insertCompensationGrant(isolated, buyer, exam1);

            flyway(url, MIGRATION_VERSION).migrate();

            for (UUID orderId : List.of(singleVoucherOrder, bundleOrder, freeOrder, replacedOrder, refundedOrder)) {
                Map<String, Object> header = isolated.queryForMap(
                        "SELECT * FROM commerce.purchase_order WHERE id = ?", orderId);
                List<Map<String, Object>> lines = isolated.queryForList(
                        "SELECT * FROM commerce.purchase_order_line WHERE order_id = ?", orderId);
                assertThat(lines).hasSize(1);
                Map<String, Object> line = lines.getFirst();
                UUID lineId = (UUID) line.get("id");
                assertThat(((Number) line.get("position")).intValue()).isEqualTo(1);
                assertThat(((Number) line.get("quantity")).intValue()).isEqualTo(1);
                assertThat(line.get("product_type")).isEqualTo(header.get("product_type"));
                assertThat(line.get("product_code")).isEqualTo(header.get("product_code"));
                assertThat(((Number) line.get("attempts_per_unit")).intValue())
                        .isEqualTo(((Number) header.get("attempts_granted")).intValue());

                List<Map<String, Object>> units = isolated.queryForList(
                        "SELECT * FROM commerce.purchase_order_unit WHERE line_id = ?", lineId);
                assertThat(units).hasSize(1);
                Map<String, Object> unit = units.getFirst();
                assertThat(((Number) unit.get("ordinal")).intValue()).isEqualTo(1);
                assertThat(((Number) unit.get("list_price_vnd")).longValue())
                        .isEqualTo(((Number) header.get("list_price_vnd")).longValue());
                assertThat(unit.get("promotion_id")).isEqualTo(header.get("promotion_id"));
                assertThat(((Number) unit.get("promotion_discount_vnd")).longValue())
                        .isEqualTo(((Number) header.get("promotion_discount_vnd")).longValue());
                assertThat(((Number) unit.get("voucher_discount_vnd")).longValue())
                        .isEqualTo(((Number) header.get("voucher_discount_vnd")).longValue());
                assertThat(((Number) unit.get("amount_due_vnd")).longValue())
                        .isEqualTo(((Number) header.get("amount_due_vnd")).longValue());

                List<UUID> itemLineIds = isolated.queryForList(
                        "SELECT order_line_id FROM commerce.purchase_order_item WHERE order_id = ?",
                        UUID.class, orderId);
                assertThat(itemLineIds).isNotEmpty().allMatch(lineId::equals);
            }

            assertThat(isolated.queryForObject(
                    "SELECT order_line_id FROM commerce.entitlement_grant WHERE id = ?", UUID.class, singleGrant))
                    .isEqualTo(lineIdOf(isolated, singleVoucherOrder));
            UUID bundleLineId = lineIdOf(isolated, bundleOrder);
            for (UUID gId : List.of(bundleGrant1, bundleGrant2, bundleGrant3)) {
                assertThat(isolated.queryForObject(
                        "SELECT order_line_id FROM commerce.entitlement_grant WHERE id = ?", UUID.class, gId))
                        .isEqualTo(bundleLineId);
            }
            assertThat(isolated.queryForObject(
                    "SELECT order_line_id FROM commerce.entitlement_grant WHERE id = ?", UUID.class, freeGrant))
                    .isEqualTo(lineIdOf(isolated, freeOrder));
            assertThat(isolated.queryForObject(
                    "SELECT order_line_id FROM commerce.entitlement_grant WHERE id = ?", UUID.class, refundedGrant))
                    .isEqualTo(lineIdOf(isolated, refundedOrder));
            assertThat(isolated.queryForObject(
                    "SELECT order_line_id FROM commerce.entitlement_grant WHERE id = ?", UUID.class, classGrant))
                    .isNull();
            assertThat(isolated.queryForObject(
                    "SELECT order_line_id FROM commerce.entitlement_grant WHERE id = ?", UUID.class, compGrant))
                    .isNull();

            List<Integer> redemptionUnits = isolated.queryForList(
                    "SELECT units FROM commerce.promotion_redemption WHERE order_id IN (?, ?)",
                    Integer.class, singleVoucherOrder, bundleOrder);
            assertThat(redemptionUnits).containsExactly(1, 1);
        } finally {
            jdbc.execute("DROP DATABASE IF EXISTS " + dbName + " WITH (FORCE)");
        }
    }

    @Test
    void backfillsRefundAllocations() {
        String dbName = "t1_mig_refunds_" + shortToken().toLowerCase();
        jdbc.execute("CREATE DATABASE " + dbName);
        try {
            String url = jdbcUrlFor(dbName);
            DriverManagerDataSource ds = new DriverManagerDataSource(url, POSTGRES.getUsername(), POSTGRES.getPassword());
            flyway(url, versionBefore(url, MIGRATION_VERSION)).migrate();
            JdbcTemplate isolated = new JdbcTemplate(ds);

            UUID buyer = UUID.randomUUID();
            UUID exam = UUID.randomUUID();
            UUID orderId = UUID.randomUUID();
            insertLegacyExamOrder(isolated, orderId, "DHMR01", buyer, exam, "EXMR01",
                    200_000L, null, 0L, null, null, 0L, "NONE", 200_000L, 2, "VNPAY", "FULFILLED");

            UUID principalPayment = insertPayment(isolated, orderId, 1, "DHMR0101", 200_000L, false, null);
            UUID excessPayment = insertPayment(isolated, orderId, 2, "DHMR0102", 200_000L, true, "AFTER_COUNTED");

            UUID principalRefund = insertRefund(isolated, orderId, principalPayment, 60_000L, "SUCCEEDED");
            UUID reversedRefund = insertRefund(isolated, orderId, principalPayment, 40_000L, "SUCCEEDED");
            isolated.update("""
                    UPDATE commerce.refund
                    SET state = 'FAILED', vnp_transaction_status = '09', updated_at = now()
                    WHERE id = ?
                    """, reversedRefund);
            UUID excessRefund = insertRefund(isolated, orderId, excessPayment, 200_000L, "SUCCEEDED");
            UUID plainFailedRefund = insertRefund(isolated, orderId, principalPayment, 30_000L, "FAILED");

            flyway(url, MIGRATION_VERSION).migrate();

            UUID unitId = isolated.queryForObject(
                    "SELECT id FROM commerce.purchase_order_unit WHERE order_id = ?", UUID.class, orderId);

            List<Map<String, Object>> principalAllocs = isolated.queryForList(
                    "SELECT id, unit_id, amount_vnd, corrects_id FROM commerce.unit_refund_allocation WHERE refund_id = ?",
                    principalRefund);
            assertThat(principalAllocs).hasSize(1);
            assertThat(principalAllocs.getFirst().get("unit_id")).isEqualTo(unitId);
            assertThat(((Number) principalAllocs.getFirst().get("amount_vnd")).longValue()).isEqualTo(60_000L);
            assertThat(principalAllocs.getFirst().get("corrects_id")).isNull();

            List<Map<String, Object>> reversedAllocs = isolated.queryForList("""
                    SELECT id, unit_id, amount_vnd, corrects_id
                    FROM commerce.unit_refund_allocation
                    WHERE refund_id = ?
                    ORDER BY amount_vnd DESC
                    """, reversedRefund);
            assertThat(reversedAllocs).hasSize(2);
            Map<String, Object> orig = reversedAllocs.get(0);
            Map<String, Object> rev = reversedAllocs.get(1);
            assertThat(((Number) orig.get("amount_vnd")).longValue()).isEqualTo(40_000L);
            assertThat(orig.get("corrects_id")).isNull();
            assertThat(((Number) rev.get("amount_vnd")).longValue()).isEqualTo(-40_000L);
            assertThat(rev.get("corrects_id")).isEqualTo(orig.get("id"));
            assertThat(rev.get("unit_id")).isEqualTo(unitId);

            assertThat(isolated.queryForObject(
                    "SELECT count(*) FROM commerce.unit_refund_allocation WHERE refund_id IN (?, ?)",
                    Integer.class, excessRefund, plainFailedRefund)).isZero();

            Long sumAllocated = isolated.queryForObject(
                    "SELECT COALESCE(SUM(amount_vnd), 0) FROM commerce.unit_refund_allocation WHERE unit_id = ?",
                    Long.class, unitId);
            assertThat(sumAllocated).isEqualTo(60_000L);
        } finally {
            jdbc.execute("DROP DATABASE IF EXISTS " + dbName + " WITH (FORCE)");
        }
    }

    @Test
    void bridgeWritesLine() throws Exception {
        var buyer = fixtures.createLearner();
        var product = fixtures.insertOnSaleProduct("HSA", 120_000L, 2);
        var freeVoucher = fixtures.createVoucher(
                "BRG", DiscountType.PERCENT, 100L, null, 10, 2, false,
                PromotionScope.ALL, PromotionAudienceType.ALL);

        String body = mapper.writeValueAsString(Map.of(
                "code", product.code(),
                "voucherCode", freeVoucher.getCode(),
                "expectedVersionNo", product.versionNo(),
                "expectedAmountDue", 0L,
                "expectedAccountId", buyer.id()));

        String raw = mockMvc.perform(post("/api/v1/me/orders")
                        .with(fixtures.asLearner(buyer))
                        .header("Idempotency-Key", "bridge-" + shortToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        JsonNode json = mapper.readTree(raw);
        UUID orderId = UUID.fromString(json.path("order").path("id").asText());
        fixtures.trackOrderId(orderId);

        List<PurchaseOrderLine> lines = lineRepository.findByOrderIdOrderByPositionAsc(orderId);
        assertThat(lines).hasSize(1);
        PurchaseOrderLine line = lines.getFirst();
        assertThat(line.getPosition()).isEqualTo(1);
        assertThat(line.getQuantity()).isEqualTo(1);
        assertThat(line.getProductCode()).isEqualTo(product.code());
        assertThat(line.getAttemptsPerUnit()).isEqualTo(2);

        List<PurchaseOrderUnit> units = unitRepository.findByOrderIdOrdered(orderId);
        assertThat(units).hasSize(1);
        PurchaseOrderUnit unit = units.getFirst();
        assertThat(unit.getLineId()).isEqualTo(line.getId());
        assertThat(unit.getOrdinal()).isEqualTo(1);
        assertThat(unit.getListPriceVnd()).isEqualTo(120_000L);
        assertThat(unit.getVoucherDiscountVnd()).isEqualTo(120_000L);
        assertThat(unit.getAmountDueVnd()).isZero();

        UUID itemLineId = jdbc.queryForObject(
                "SELECT order_line_id FROM commerce.purchase_order_item WHERE order_id = ?", UUID.class, orderId);
        assertThat(itemLineId).isEqualTo(line.getId());

        UUID grantLineId = jdbc.queryForObject(
                "SELECT order_line_id FROM commerce.entitlement_grant WHERE order_id = ?", UUID.class, orderId);
        assertThat(grantLineId).isEqualTo(line.getId());
    }

    @Test
    void idempotentBackfill() throws Exception {
        String dbName = "t1_mig_idem_" + shortToken().toLowerCase();
        jdbc.execute("CREATE DATABASE " + dbName);
        try {
            String url = jdbcUrlFor(dbName);
            DriverManagerDataSource ds = new DriverManagerDataSource(url, POSTGRES.getUsername(), POSTGRES.getPassword());
            flyway(url, versionBefore(url, MIGRATION_VERSION)).migrate();
            JdbcTemplate isolated = new JdbcTemplate(ds);

            UUID buyer = UUID.randomUUID();
            UUID exam = UUID.randomUUID();
            UUID orderId = UUID.randomUUID();
            insertLegacyExamOrder(isolated, orderId, "DHMI01", buyer, exam, "EXMI01",
                    150_000L, null, 0L, null, null, 0L, "NONE", 150_000L, 2, "VNPAY", "FULFILLED");
            insertLegacyItem(isolated, orderId, exam, "EXMI01", 2, 1);
            insertPurchaseGrant(isolated, buyer, exam, orderId, "DHMI01", 2);
            UUID paymentId = insertPayment(isolated, orderId, 1, "DHMI0101", 150_000L, false, null);
            UUID refundId = insertRefund(isolated, orderId, paymentId, 50_000L, "SUCCEEDED");
            isolated.update("""
                    UPDATE commerce.refund
                    SET state = 'FAILED', vnp_transaction_status = '09', updated_at = now()
                    WHERE id = ?
                    """, refundId);

            flyway(url, MIGRATION_VERSION).migrate();

            UUID originalLineId = lineIdOf(isolated, orderId);
            UUID originalUnitId = isolated.queryForObject(
                    "SELECT id FROM commerce.purchase_order_unit WHERE order_id = ?", UUID.class, orderId);
            int allocCountBefore = isolated.queryForObject(
                    "SELECT count(*) FROM commerce.unit_refund_allocation WHERE unit_id = ?",
                    Integer.class, originalUnitId);
            assertThat(allocCountBefore).isEqualTo(2);

            String fullSql = new ClassPathResource(MIGRATION_RESOURCE).getContentAsString(StandardCharsets.UTF_8);
            int backfillStart = fullSql.indexOf("-- Backfill idempotent");
            assertThat(backfillStart).isGreaterThan(0);
            String backfillSql = fullSql.substring(backfillStart);
            isolated.execute(backfillSql);

            assertThat(isolated.queryForList(
                    "SELECT id FROM commerce.purchase_order_line WHERE order_id = ?", UUID.class, orderId))
                    .containsExactly(originalLineId);
            assertThat(isolated.queryForList(
                    "SELECT id FROM commerce.purchase_order_unit WHERE order_id = ?", UUID.class, orderId))
                    .containsExactly(originalUnitId);
            assertThat(isolated.queryForObject(
                    "SELECT count(*) FROM commerce.unit_refund_allocation WHERE unit_id = ?",
                    Integer.class, originalUnitId))
                    .isEqualTo(allocCountBefore);
        } finally {
            jdbc.execute("DROP DATABASE IF EXISTS " + dbName + " WITH (FORCE)");
        }
    }

    private static UUID lineIdOf(JdbcTemplate isolated, UUID orderId) {
        return isolated.queryForObject(
                "SELECT id FROM commerce.purchase_order_line WHERE order_id = ?", UUID.class, orderId);
    }

    private static void insertVoucher(JdbcTemplate isolated, UUID id, String code, long amount) {
        isolated.update("""
                INSERT INTO commerce.promotion
                    (id, kind, name, code, code_normalized, discount_type, discount_value,
                     starts_at, ends_at, combinable, scope, audience, status, created_at, updated_at)
                VALUES (?, 'VOUCHER', ?, ?, ?, 'AMOUNT', ?, now() - interval '1 day', now() + interval '1 day',
                        false, 'ALL', 'ALL', 'ACTIVE', now(), now())
                """, id, "Voucher " + code, code, code.toLowerCase(), amount);
    }

    private static void insertAutoPromo(JdbcTemplate isolated, UUID id, long amount) {
        isolated.update("""
                INSERT INTO commerce.promotion
                    (id, kind, name, discount_type, discount_value, starts_at, ends_at,
                     scope, status, created_at, updated_at)
                VALUES (?, 'AUTO', 'Auto Mig', 'AMOUNT', ?, now() - interval '1 day', now() + interval '1 day',
                        'ALL', 'ACTIVE', now(), now())
                """, id, amount);
    }

    private static void insertBundle(JdbcTemplate isolated, UUID id, String code) {
        isolated.update("""
                INSERT INTO commerce.bundle
                    (id, code, code_normalized, name, exam_kind_item_id, created_at, updated_at)
                VALUES (?, ?, ?, 'Bundle Mig', ?, now(), now())
                """, id, code, code.toLowerCase(), UUID.randomUUID());
    }

    private static void insertLegacyExamOrder(
            JdbcTemplate isolated, UUID id, String code, UUID buyer, UUID examId, String productCode,
            long list, UUID promoId, long promoDiscount, UUID voucherId, String voucherCode, long voucherDiscount,
            String discountApplied, long amountDue, int attempts, String paymentMethod, String state) {
        Timestamp now = Timestamp.from(Instant.now());
        isolated.update("""
                INSERT INTO commerce.purchase_order
                    (id, code, user_id, buyer_username, buyer_full_name, product_type, exam_id, exam_version_no,
                     option_codes, product_code, product_name, list_price_vnd, promotion_id, promotion_discount_vnd,
                     voucher_id, voucher_code, voucher_discount_vnd, discount_applied, amount_due_vnd,
                     attempts_granted, benefits, payment_method, state, paid_at, created_at, updated_at, version)
                VALUES (?, ?, ?, 'mig.user', 'Mig User', 'EXAM', ?, 1,
                        ARRAY['OPT-A']::text[], ?, 'Exam Mig', ?, ?, ?, ?, ?, ?, ?, ?,
                        ?, '{"aiExplanation":true}'::jsonb, ?, ?, ?, ?, ?, 0)
                """, id, code, buyer, examId, productCode, list, promoId, promoDiscount,
                voucherId, voucherCode, voucherDiscount, discountApplied, amountDue,
                attempts, paymentMethod, state, now, now, now);
    }

    private static void insertLegacyBundleOrder(
            JdbcTemplate isolated, UUID id, String code, UUID buyer, UUID bundleId, String productCode,
            long list, UUID promoId, long promoDiscount, UUID voucherId, String voucherCode, long voucherDiscount,
            String discountApplied, long amountDue, int attempts, String paymentMethod, String state) {
        Timestamp now = Timestamp.from(Instant.now());
        isolated.update("""
                INSERT INTO commerce.purchase_order
                    (id, code, user_id, buyer_username, buyer_full_name, product_type, bundle_id, bundle_version_no,
                     option_codes, product_code, product_name, list_price_vnd, promotion_id, promotion_discount_vnd,
                     voucher_id, voucher_code, voucher_discount_vnd, discount_applied, amount_due_vnd,
                     attempts_granted, benefits, payment_method, state, paid_at, created_at, updated_at, version)
                VALUES (?, ?, ?, 'mig.user', 'Mig User', 'BUNDLE', ?, 1,
                        '{}'::text[], ?, 'Bundle Mig', ?, ?, ?, ?, ?, ?, ?, ?,
                        ?, '{"aiExplanation":true}'::jsonb, ?, ?, ?, ?, ?, 0)
                """, id, code, buyer, bundleId, productCode, list, promoId, promoDiscount,
                voucherId, voucherCode, voucherDiscount, discountApplied, amountDue,
                attempts, paymentMethod, state, now, now, now);
    }

    private static void insertLegacyItem(
            JdbcTemplate isolated, UUID orderId, UUID examId, String code, int attempts, int position) {
        isolated.update("""
                INSERT INTO commerce.purchase_order_item
                    (id, order_id, exam_id, exam_version_no, exam_code, exam_name, option_codes,
                     attempts_granted, benefits, position)
                VALUES (?, ?, ?, 1, ?, 'Exam Mig', ARRAY['OPT-A']::text[], ?, '{"aiExplanation":true}'::jsonb, ?)
                """, UUID.randomUUID(), orderId, examId, code, attempts, position);
    }

    private static void insertRedemption(
            JdbcTemplate isolated, UUID promoId, UUID userId, UUID orderId, String orderCode, long discount) {
        isolated.update("""
                INSERT INTO commerce.promotion_redemption
                    (id, promotion_id, user_id, order_id, order_code, discount_vnd, state, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, 'CONFIRMED', now(), now())
                """, UUID.randomUUID(), promoId, userId, orderId, orderCode, discount);
    }

    private static UUID insertPurchaseGrant(
            JdbcTemplate isolated, UUID userId, UUID examId, UUID orderId, String orderCode, int attempts) {
        UUID entId = findOrCreateEntitlement(isolated, userId, examId, "PURCHASE", null, attempts);
        UUID grantId = UUID.randomUUID();
        isolated.update("""
                INSERT INTO commerce.entitlement_grant
                    (id, entitlement_id, kind, order_id, order_code, exam_id, attempts, exam_version_no,
                     granted_at, granted_by)
                VALUES (?, ?, 'PURCHASE', ?, ?, ?, ?, 1, now(), 'SYSTEM')
                """, grantId, entId, orderId, orderCode, examId, attempts);
        return grantId;
    }

    private static UUID insertClassGrant(JdbcTemplate isolated, UUID userId, UUID examId) {
        UUID classId = UUID.randomUUID();
        UUID assignmentId = UUID.randomUUID();
        isolated.update("""
                INSERT INTO commerce.class_exam_assignment
                    (id, class_id, exam_id, exam_version_no, exam_code, exam_name, attempts_granted, assigned_by)
                VALUES (?, ?, ?, 1, 'CLS1', 'Class Exam', 1, ?)
                """, assignmentId, classId, examId, userId);
        UUID entId = findOrCreateEntitlement(isolated, userId, examId, "CLASS", classId, 1);
        UUID grantId = UUID.randomUUID();
        isolated.update("""
                INSERT INTO commerce.entitlement_grant
                    (id, entitlement_id, kind, exam_id, class_assignment_id, attempts, exam_version_no,
                     granted_at, granted_by)
                VALUES (?, ?, 'CLASS', ?, ?, 1, 1, now(), 'SYSTEM')
                """, grantId, entId, examId, assignmentId);
        return grantId;
    }

    private static UUID insertCompensationGrant(JdbcTemplate isolated, UUID userId, UUID examId) {
        UUID entId = findOrCreateEntitlement(isolated, userId, examId, "PURCHASE", null, 1);
        UUID grantId = UUID.randomUUID();
        isolated.update("""
                INSERT INTO commerce.entitlement_grant
                    (id, entitlement_id, kind, exam_id, compensation_attempt_id, attempts, exam_version_no,
                     granted_at, granted_by, reason)
                VALUES (?, ?, 'COMPENSATION', ?, ?, 1, 1, now(), 'SYSTEM', 'mig')
                """, grantId, entId, examId, UUID.randomUUID());
        return grantId;
    }

    private static UUID findOrCreateEntitlement(
            JdbcTemplate isolated, UUID userId, UUID examId, String source, UUID sourceRef, int addAttempts) {
        List<UUID> existing = sourceRef == null
                ? isolated.queryForList("""
                        SELECT id FROM commerce.entitlement
                        WHERE user_id = ? AND exam_id = ? AND source = ? AND source_ref IS NULL
                        """, UUID.class, userId, examId, source)
                : isolated.queryForList("""
                        SELECT id FROM commerce.entitlement
                        WHERE user_id = ? AND exam_id = ? AND source = ? AND source_ref = ?
                        """, UUID.class, userId, examId, source, sourceRef);
        if (!existing.isEmpty()) {
            isolated.update("UPDATE commerce.entitlement SET attempts_total = attempts_total + ? WHERE id = ?",
                    addAttempts, existing.getFirst());
            return existing.getFirst();
        }
        UUID id = UUID.randomUUID();
        isolated.update("""
                INSERT INTO commerce.entitlement (id, user_id, exam_id, source, source_ref, attempts_total)
                VALUES (?, ?, ?, ?, ?, ?)
                """, id, userId, examId, source, sourceRef, addAttempts);
        return id;
    }

    private static UUID insertPayment(
            JdbcTemplate isolated, UUID orderId, int seq, String txnRef, long amount, boolean duplicate,
            String excessReason) {
        UUID id = UUID.randomUUID();
        isolated.update("""
                INSERT INTO commerce.payment
                    (id, order_id, attempt_seq, txn_ref, vnp_create_date, vnp_expire_date,
                     amount_vnd, state, is_duplicate, excess_reason, created_at, updated_at)
                VALUES (?, ?, ?, ?, '20261201100000', '20261201101500', ?, 'SUCCEEDED', ?, ?, now(), now())
                """, id, orderId, seq, txnRef, amount, duplicate, excessReason);
        return id;
    }

    private static UUID insertRefund(
            JdbcTemplate isolated, UUID orderId, UUID paymentId, long amount, String state) {
        UUID id = UUID.randomUUID();
        String reqId = id.toString().replace("-", "");
        Timestamp now = Timestamp.from(Instant.now());
        isolated.update("""
                INSERT INTO commerce.refund
                    (id, vnp_request_id, payment_id, order_id, amount_vnd, kind, state, reason,
                     requested_by, requested_at, finished_at, idempotency_key, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, 'API', ?, 'Migration refund', 'admin', ?, ?, ?, ?, ?)
                """, id, reqId, paymentId, orderId, amount, state, now, now, "idem-" + id, now, now);
        return id;
    }

    private static Flyway flyway(String url, String target) {
        var cfg = Flyway.configure()
                .dataSource(url, POSTGRES.getUsername(), POSTGRES.getPassword())
                .defaultSchema("shared")
                .schemas(ApplicationFlyway.schemas())
                .placeholders(Map.of("auditAppRole", POSTGRES.getUsername()))
                .locations("classpath:db/migration");
        if (target != null) {
            cfg.target(target);
        }
        return cfg.load();
    }

    private static String versionBefore(String url, String targetVersion) {
        MigrationVersion target = MigrationVersion.fromVersion(targetVersion);
        return Arrays.stream(flyway(url, null).info().all())
                .map(MigrationInfo::getVersion)
                .filter(v -> v != null && v.compareTo(target) < 0)
                .max(MigrationVersion::compareTo)
                .map(MigrationVersion::getVersion)
                .orElseThrow();
    }

    private static String jdbcUrlFor(String dbName) {
        String base = POSTGRES.getJdbcUrl();
        int slash = base.lastIndexOf('/');
        int query = base.indexOf('?', slash);
        return query < 0
                ? base.substring(0, slash + 1) + dbName
                : base.substring(0, slash + 1) + dbName + base.substring(query);
    }

    private static String shortToken() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase();
    }
}
