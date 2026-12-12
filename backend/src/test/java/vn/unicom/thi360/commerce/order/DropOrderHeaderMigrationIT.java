package vn.unicom.thi360.commerce.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.postgresql.util.PSQLException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.ApplicationFlyway;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.admin.infrastructure.AdminOrderQueryRepository;
import vn.unicom.thi360.commerce.ledgerfeed.spi.CommerceLedgerFeed;
import vn.unicom.thi360.commerce.order.domain.OrderState;
import vn.unicom.thi360.commerce.order.domain.PaymentMethod;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRepository;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures.OrderLineSnapshot;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.security.TestSecurity.SimulatedPrincipal;

class DropOrderHeaderMigrationIT extends AbstractIntegrationTest {

    private static final String PRE_TC_VERSION = "202612121000";
    private static final String TC_VERSION = "202612122100";

    private static final List<String> DROPPED_HEADER_COLUMNS = List.of(
            "product_type", "exam_id", "exam_version_no", "bundle_id", "bundle_version_no",
            "option_codes", "product_code", "product_name", "list_price_vnd",
            "promotion_id", "promotion_discount_vnd", "attempts_granted", "benefits");

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private CatalogLookup catalogLookup;
    @Autowired private PromotionRepository promotionRepository;
    @Autowired private PlatformTransactionManager txManager;
    @Autowired private AdminOrderQueryRepository adminOrderQueryRepository;
    @Autowired private CommerceLedgerFeed ledgerFeed;

    private CommerceTestFixtures fixtures;

    @BeforeEach
    void setUp() {
        fixtures = new CommerceTestFixtures(
                jdbc, mapper, catalogLookup, promotionRepository, testSecuritySupport, txManager);
    }

    @AfterEach
    void tearDown() {
        fixtures.cleanup();
    }

    @Test
    void dropsHeaderColumnsEnforcesConstraintsAndServesSingleAndMultiLineOrdersAcrossApis() throws Exception {
        List<String> remainingColumns = jdbc.queryForList("""
                SELECT column_name
                FROM information_schema.columns
                WHERE table_schema = 'commerce' AND table_name = 'purchase_order'
                """, String.class);
        assertThat(remainingColumns).doesNotContainAnyElementsOf(DROPPED_HEADER_COLUMNS);
        assertThat(remainingColumns).contains("voucher_id", "voucher_code", "voucher_discount_vnd",
                "discount_applied", "amount_due_vnd");

        List<String> droppedIndexes = jdbc.queryForList("""
                SELECT indexname
                FROM pg_indexes
                WHERE schemaname = 'commerce'
                  AND indexname IN ('uq_purchase_order_item_order_exam', 'uq_entitlement_grant_order_exam')
                """, String.class);
        assertThat(droppedIndexes).isEmpty();

        var buyer = fixtures.createLearner();
        var examA = fixtures.insertOnSaleProduct("HSA", 100_000L, 2);
        var examB = fixtures.insertOnSaleProduct("QDA", 150_000L, 3);

        Instant now = Instant.now();
        var singleOrder = fixtures.insertStubOrder(
                buyer, examA, OrderState.FULFILLED, PaymentMethod.VNPAY, 100_000L, null, now);
        var multiOrder = fixtures.insertCartOrder(
                buyer, OrderState.FULFILLED, PaymentMethod.VNPAY, now,
                List.of(
                        OrderLineSnapshot.exam(examA, 2, 2, null, 0L, 0L, List.of(), Map.of("aiExplanation", true)),
                        OrderLineSnapshot.exam(examB, 1, 3, null, 0L, 0L, List.of(), Map.of("aiExplanation", true))));

        jdbc.update("""
                INSERT INTO commerce.order_history (id, order_id, from_state, to_state, actor, reason, at)
                VALUES (?, ?, 'PENDING_PAYMENT', 'PAID', 'SYSTEM', 'PAID', ?),
                       (?, ?, 'PENDING_PAYMENT', 'PAID', 'SYSTEM', 'PAID', ?)
                """,
                UUID.randomUUID(), singleOrder.id(), Timestamp.from(now),
                UUID.randomUUID(), multiOrder.id(), Timestamp.from(now));

        // AC-1: purchase_order_item without order_line_id rejected with SQLSTATE 23502
        UUID itemId = UUID.randomUUID();
        boolean itemInserted = false;
        try {
            jdbc.update("""
                    INSERT INTO commerce.purchase_order_item
                        (id, order_id, order_line_id, exam_id, exam_version_no, exam_code, exam_name,
                         attempts_granted, position)
                    VALUES (?, ?, NULL, ?, 1, 'NO-LINE-EX', 'No Line Exam', 1, 2)
                    """, itemId, singleOrder.id(), UUID.randomUUID());
            itemInserted = true;
        } catch (Throwable ex) {
            PSQLException psql = findPsqlException(ex);
            assertThat((Object) psql).as("Expected PSQLException with SQLSTATE 23502").isNotNull();
            assertThat(psql.getSQLState()).isEqualTo("23502");
        } finally {
            if (itemInserted) {
                jdbc.update("DELETE FROM commerce.purchase_order_item WHERE id = ?", itemId);
            }
        }
        if (itemInserted) {
            throw new AssertionError("expected SQLSTATE 23502 but insert succeeded");
        }

        // AC-1: PURCHASE entitlement_grant without order_line_id rejected with SQLSTATE 23514
        UUID entId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO commerce.entitlement (id, user_id, exam_id, source, attempts_total)
                VALUES (?, ?, ?, 'PURCHASE', 2)
                """, entId, buyer.id(), examA.examId());
        UUID grantId = UUID.randomUUID();
        boolean grantInserted = false;
        try {
            jdbc.update("""
                    INSERT INTO commerce.entitlement_grant
                        (id, entitlement_id, kind, order_id, order_line_id, order_code, exam_id, attempts,
                         exam_version_no, granted_at, granted_by)
                    VALUES (?, ?, 'PURCHASE', ?, NULL, ?, ?, 2, 1, now(), 'SYSTEM')
                    """, grantId, entId, singleOrder.id(), singleOrder.code(), examA.examId());
            grantInserted = true;
        } catch (Throwable ex) {
            PSQLException psql = findPsqlException(ex);
            assertThat((Object) psql).as("Expected PSQLException 23514").isNotNull();
            assertThat(psql.getSQLState()).isEqualTo("23514");
            assertThat(psql.getServerErrorMessage().getConstraint())
                    .isEqualTo("ck_entitlement_grant_order_line_kind");
        } finally {
            if (grantInserted) {
                jdbc.update("DELETE FROM commerce.entitlement_grant WHERE id = ?", grantId);
            }
        }
        if (grantInserted) {
            throw new AssertionError("expected SQLSTATE 23514 but insert succeeded");
        }

        // Student API reads both single-line and multi-line orders accurately
        mockMvc.perform(get("/api/v1/me/orders/" + singleOrder.code()).with(fixtures.asLearner(buyer)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(singleOrder.code()))
                .andExpect(jsonPath("$.amountDueVnd").value(100_000))
                .andExpect(jsonPath("$.lines.length()").value(1));

        mockMvc.perform(get("/api/v1/me/orders/" + multiOrder.code()).with(fixtures.asLearner(buyer)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(multiOrder.code()))
                .andExpect(jsonPath("$.amountDueVnd").value(350_000))
                .andExpect(jsonPath("$.lines.length()").value(2))
                .andExpect(jsonPath("$.lines[0].quantity").value(2))
                .andExpect(jsonPath("$.lines[1].quantity").value(1));

        // Admin API reads both single-line and multi-line orders accurately
        var admin = new SimulatedPrincipal(
                UUID.randomUUID(), "admin.tc", "MASTER", true, List.of(Permissions.ORDER_VIEW));
        mockMvc.perform(get("/api/v1/admin/orders/" + singleOrder.code()).with(testSecuritySupport.apply(admin)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.amountDueVnd").value(100_000))
                .andExpect(jsonPath("$.lines.length()").value(1));
        mockMvc.perform(get("/api/v1/admin/orders/" + multiOrder.code()).with(testSecuritySupport.apply(admin)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.amountDueVnd").value(350_000))
                .andExpect(jsonPath("$.lines.length()").value(2));

        // Reporting / receipts queries work without header product columns
        var receipts = adminOrderQueryRepository.receipts(
                new vn.unicom.thi360.shared.api.ReportWindow(now.minusSeconds(60), now.plusSeconds(60)));
        assertThat(receipts).anyMatch(r -> r.productId().equals(examA.examId()) && r.amountVnd() >= 300_000L);
        assertThat(receipts).anyMatch(r -> r.productId().equals(examB.examId()) && r.amountVnd() >= 150_000L);

        var historyRows = ledgerFeed.historyAfter(null, 1000);
        assertThat(historyRows).anyMatch(r -> r.cursor().orderId().equals(multiOrder.id()) && r.lines().size() == 2);
        assertThat(historyRows).anyMatch(r -> r.cursor().orderId().equals(singleOrder.id()) && r.lines().size() == 1);
    }

    @Test
    void finalHeaderInvariant() {
        List<String> triggerNames = jdbc.queryForList("""
                SELECT t.tgname
                FROM pg_trigger t
                JOIN pg_class c ON c.oid = t.tgrelid
                JOIN pg_namespace n ON n.oid = c.relnamespace
                WHERE n.nspname = 'commerce'
                  AND NOT t.tgisinternal
                  AND t.tgname IN (
                      'trg_purchase_order_amount_due_matches_units',
                      'trg_purchase_order_unit_order_total',
                      'trg_purchase_order_line_order_total')
                ORDER BY t.tgname
                """, String.class);
        assertThat(triggerNames).containsExactly(
                "trg_purchase_order_amount_due_matches_units",
                "trg_purchase_order_line_order_total",
                "trg_purchase_order_unit_order_total");

        var buyer = fixtures.createLearner();
        var examA = fixtures.insertOnSaleProduct("HSA", 100_000L, 2);
        var examB = fixtures.insertOnSaleProduct("QDA", 150_000L, 2);

        // 1. Commit header with amount_due_vnd > 0 and no lines -> rejected
        UUID orphanOrderId = UUID.randomUUID();
        String orphanCode = "DHORPH" + CommerceTestFixtures.shortToken();
        boolean committed = false;
        try {
            newTx().executeWithoutResult(status -> jdbc.update("""
                    INSERT INTO commerce.purchase_order
                        (id, code, user_id, buyer_username, buyer_full_name, discount_applied,
                         amount_due_vnd, payment_method, state, paid_at, created_at, updated_at, version)
                    VALUES (?, ?, ?, 'orphan.user', 'Orphan User', 'NONE',
                            100000, 'VNPAY', 'PAID', now(), now(), now(), 0)
                    """, orphanOrderId, orphanCode, buyer.id()));
            committed = true;
        } catch (Throwable ex) {
            PSQLException psql = findPsqlException(ex);
            assertThat((Object) psql).as("Expected PSQLException from trigger").isNotNull();
            assertThat(psql.getSQLState()).isEqualTo("23514");
            assertThat(psql.getServerErrorMessage().getConstraint())
                    .isEqualTo("trg_purchase_order_amount_due_matches_units");
        } finally {
            if (committed) {
                jdbc.update("DELETE FROM commerce.purchase_order WHERE id = ?", orphanOrderId);
            }
        }
        if (committed) {
            throw new AssertionError(
                    "expected exception from trigger trg_purchase_order_amount_due_matches_units but commit succeeded");
        }

        // 2. Delete last line while keeping header -> rejected by trigger
        var singleOrder = fixtures.insertStubOrder(
                buyer, examA, OrderState.PAID, PaymentMethod.VNPAY, 100_000L, null, Instant.now());
        UUID onlyLineId = fixtures.lineIdsOf(singleOrder.id()).getFirst();
        assertTriggerRejects(() -> newTx().executeWithoutResult(status ->
                jdbc.update("DELETE FROM commerce.purchase_order_line WHERE id = ?", onlyLineId)),
                "trg_purchase_order_amount_due_matches_units");

        // 3a. Delete one unit so sum mismatches header total (and line quantity) -> rejected
        var multiUnitOrder = fixtures.insertCartOrder(
                buyer, OrderState.PAID, PaymentMethod.VNPAY, Instant.now(),
                List.of(OrderLineSnapshot.exam(examA, 2, 2, null, 0L, 0L, List.of(), Map.of())));
        UUID lineWith2Units = fixtures.lineIdsOf(multiUnitOrder.id()).getFirst();
        assertTriggerRejects(() -> newTx().executeWithoutResult(status ->
                jdbc.update("DELETE FROM commerce.purchase_order_unit WHERE line_id = ? AND ordinal = 2",
                        lineWith2Units)),
                "trg_purchase_order_line_units_complete");

        // 3b. Delete unit ordinal 2 and re-insert with a different amount_due_vnd in the same tx
        // so line unit completeness passes and trg_purchase_order_amount_due_matches_units rejects Σ mismatch
        assertTriggerRejects(() -> newTx().executeWithoutResult(status -> {
            jdbc.update("DELETE FROM commerce.purchase_order_unit WHERE line_id = ? AND ordinal = 2",
                    lineWith2Units);
            jdbc.update("""
                    INSERT INTO commerce.purchase_order_unit
                        (id, line_id, order_id, ordinal, list_price_vnd, promotion_discount_vnd,
                         voucher_discount_vnd, amount_due_vnd)
                    VALUES (?, ?, ?, 2, 90000, 0, 0, 90000)
                    """, UUID.randomUUID(), lineWith2Units, multiUnitOrder.id());
        }), "trg_purchase_order_amount_due_matches_units");

        // 3c. Delete one of two lines so unit sum mismatches header total -> rejected by total trigger
        var twoLineOrder = fixtures.insertCartOrder(
                buyer, OrderState.PAID, PaymentMethod.VNPAY, Instant.now(),
                List.of(
                        OrderLineSnapshot.exam(examA),
                        OrderLineSnapshot.exam(examB)));
        UUID secondLineId = fixtures.lineIdsOf(twoLineOrder.id()).get(1);
        assertTriggerRejects(() -> newTx().executeWithoutResult(status ->
                jdbc.update("DELETE FROM commerce.purchase_order_line WHERE id = ?", secondLineId)),
                "trg_purchase_order_amount_due_matches_units");

        // 4. Delete whole orders via deleteStubOrder and cleanup() -> succeeds
        UUID directOrderId = UUID.randomUUID();
        CommerceTestFixtures.insertMinimalStubOrder(jdbc, directOrderId, buyer.id(), examA.examId(), null);
        CommerceTestFixtures.deleteStubOrder(jdbc, directOrderId);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM commerce.purchase_order WHERE id = ?", Integer.class, directOrderId)).isZero();

        fixtures.cleanup();
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM commerce.purchase_order WHERE id IN (?, ?, ?)",
                Integer.class, singleOrder.id(), multiUnitOrder.id(), twoLineOrder.id())).isZero();
    }

    @Test
    void realisticMigrationOnPreTcDatabaseWithLegacyMultiLineAndRefundedOrdersSucceeds() {
        String dbName = "tc_drop_header_" + CommerceTestFixtures.shortToken().toLowerCase();
        jdbc.execute("CREATE DATABASE " + dbName);
        try {
            String url = POSTGRES.getJdbcUrl().replace("/" + POSTGRES.getDatabaseName(), "/" + dbName);
            var ds = new DriverManagerDataSource(url, POSTGRES.getUsername(), POSTGRES.getPassword());
            flyway(url, PRE_TC_VERSION).migrate();
            JdbcTemplate iso = new JdbcTemplate(ds);
            var isoTx = new TransactionTemplate(new org.springframework.jdbc.datasource.DataSourceTransactionManager(ds));

            UUID buyerId = UUID.randomUUID();
            UUID exam1 = UUID.randomUUID();
            UUID exam2 = UUID.randomUUID();
            UUID singleOrderId = UUID.randomUUID();
            UUID multiOrderId = UUID.randomUUID();
            UUID refundedOrderId = UUID.randomUUID();
            UUID singleLineId = UUID.randomUUID();
            UUID multiLine1 = UUID.randomUUID();
            UUID multiLine2 = UUID.randomUUID();
            UUID refundedLineId = UUID.randomUUID();

            isoTx.executeWithoutResult(s -> {
                // Single-line legacy-shape order (post-T1/T5/T9)
                iso.update("""
                        INSERT INTO commerce.purchase_order
                            (id, code, user_id, buyer_username, buyer_full_name, product_type, exam_id, exam_version_no,
                             option_codes, product_code, product_name, list_price_vnd, discount_applied, amount_due_vnd,
                             attempts_granted, benefits, payment_method, state, paid_at, fulfilled_at,
                             created_at, updated_at, version)
                        VALUES (?, 'DH-MIG-SINGLE', ?, 'u1', 'User 1', 'EXAM', ?, 1, '{}'::text[], 'EX-1', 'Exam 1',
                                100000, 'NONE', 100000, 2, '{}'::jsonb, 'VNPAY', 'FULFILLED', now(), now(), now(), now(), 0)
                        """, singleOrderId, buyerId, exam1);
                iso.update("""
                        INSERT INTO commerce.purchase_order_line
                            (id, order_id, position, product_type, exam_id, exam_version_no, product_code, product_name,
                             option_codes, benefits, quantity, attempts_per_unit, created_at)
                        VALUES (?, ?, 1, 'EXAM', ?, 1, 'EX-1', 'Exam 1', '{}'::text[], '{}'::jsonb, 1, 2, now())
                        """, singleLineId, singleOrderId, exam1);
                iso.update("""
                        INSERT INTO commerce.purchase_order_unit
                            (id, line_id, order_id, ordinal, list_price_vnd, promotion_discount_vnd,
                             voucher_discount_vnd, amount_due_vnd)
                        VALUES (?, ?, ?, 1, 100000, 0, 0, 100000)
                        """, UUID.randomUUID(), singleLineId, singleOrderId);
                iso.update("""
                        INSERT INTO commerce.purchase_order_item
                            (id, order_id, order_line_id, exam_id, exam_version_no, exam_code, exam_name, attempts_granted, position)
                        VALUES (?, ?, ?, ?, 1, 'EX-1', 'Exam 1', 2, 1)
                        """, UUID.randomUUID(), singleOrderId, singleLineId, exam1);

                // Multi-line order (2 lines, 3 units)
                iso.update("""
                        INSERT INTO commerce.purchase_order
                            (id, code, user_id, buyer_username, buyer_full_name, product_type, exam_id, exam_version_no,
                             option_codes, product_code, product_name, list_price_vnd, discount_applied, amount_due_vnd,
                             attempts_granted, benefits, payment_method, state, paid_at, fulfilled_at,
                             created_at, updated_at, version)
                        VALUES (?, 'DH-MIG-MULTI', ?, 'u1', 'User 1', 'EXAM', ?, 1, '{}'::text[], 'EX-1', 'Exam 1',
                                350000, 'NONE', 350000, 2, '{}'::jsonb, 'VNPAY', 'FULFILLED', now(), now(), now(), now(), 0)
                        """, multiOrderId, buyerId, exam1);
                iso.update("""
                        INSERT INTO commerce.purchase_order_line
                            (id, order_id, position, product_type, exam_id, exam_version_no, product_code, product_name,
                             option_codes, benefits, quantity, attempts_per_unit, created_at)
                        VALUES (?, ?, 1, 'EXAM', ?, 1, 'EX-1', 'Exam 1', '{}'::text[], '{}'::jsonb, 2, 2, now()),
                               (?, ?, 2, 'EXAM', ?, 1, 'EX-2', 'Exam 2', '{}'::text[], '{}'::jsonb, 1, 3, now())
                        """, multiLine1, multiOrderId, exam1, multiLine2, multiOrderId, exam2);
                iso.update("""
                        INSERT INTO commerce.purchase_order_unit
                            (id, line_id, order_id, ordinal, list_price_vnd, promotion_discount_vnd,
                             voucher_discount_vnd, amount_due_vnd)
                        VALUES (?, ?, ?, 1, 100000, 0, 0, 100000),
                               (?, ?, ?, 2, 100000, 0, 0, 100000),
                               (?, ?, ?, 1, 150000, 0, 0, 150000)
                        """,
                        UUID.randomUUID(), multiLine1, multiOrderId,
                        UUID.randomUUID(), multiLine1, multiOrderId,
                        UUID.randomUUID(), multiLine2, multiOrderId);
                iso.update("""
                        INSERT INTO commerce.purchase_order_item
                            (id, order_id, order_line_id, exam_id, exam_version_no, exam_code, exam_name, attempts_granted, position)
                        VALUES (?, ?, ?, ?, 1, 'EX-1', 'Exam 1', 2, 1),
                               (?, ?, ?, ?, 1, 'EX-2', 'Exam 2', 3, 2)
                        """,
                        UUID.randomUUID(), multiOrderId, multiLine1, exam1,
                        UUID.randomUUID(), multiOrderId, multiLine2, exam2);

                // REFUNDED order
                iso.update("""
                        INSERT INTO commerce.purchase_order
                            (id, code, user_id, buyer_username, buyer_full_name, product_type, exam_id, exam_version_no,
                             option_codes, product_code, product_name, list_price_vnd, discount_applied, amount_due_vnd,
                             attempts_granted, benefits, payment_method, state, paid_at, fulfilled_at,
                             created_at, updated_at, version)
                        VALUES (?, 'DH-MIG-REFUND', ?, 'u1', 'User 1', 'EXAM', ?, 1, '{}'::text[], 'EX-2', 'Exam 2',
                                150000, 'NONE', 150000, 1, '{}'::jsonb, 'VNPAY', 'REFUNDED', now(), now(), now(), now(), 0)
                        """, refundedOrderId, buyerId, exam2);
                iso.update("""
                        INSERT INTO commerce.purchase_order_line
                            (id, order_id, position, product_type, exam_id, exam_version_no, product_code, product_name,
                             option_codes, benefits, quantity, attempts_per_unit, created_at)
                        VALUES (?, ?, 1, 'EXAM', ?, 1, 'EX-2', 'Exam 2', '{}'::text[], '{}'::jsonb, 1, 1, now())
                        """, refundedLineId, refundedOrderId, exam2);
                iso.update("""
                        INSERT INTO commerce.purchase_order_unit
                            (id, line_id, order_id, ordinal, list_price_vnd, promotion_discount_vnd,
                             voucher_discount_vnd, amount_due_vnd)
                        VALUES (?, ?, ?, 1, 150000, 0, 0, 150000)
                        """, UUID.randomUUID(), refundedLineId, refundedOrderId);
                iso.update("""
                        INSERT INTO commerce.purchase_order_item
                            (id, order_id, order_line_id, exam_id, exam_version_no, exam_code, exam_name, attempts_granted, position)
                        VALUES (?, ?, ?, ?, 1, 'EX-2', 'Exam 2', 1, 1)
                        """, UUID.randomUUID(), refundedOrderId, refundedLineId, exam2);
            });

            flyway(url, TC_VERSION).migrate();

            List<String> colsAfter = iso.queryForList("""
                    SELECT column_name
                    FROM information_schema.columns
                    WHERE table_schema = 'commerce' AND table_name = 'purchase_order'
                    """, String.class);
            assertThat(colsAfter).doesNotContainAnyElementsOf(DROPPED_HEADER_COLUMNS);

            assertThat(iso.queryForObject("SELECT count(*) FROM commerce.purchase_order", Integer.class))
                    .isEqualTo(3);
            assertThat(iso.queryForObject("SELECT count(*) FROM commerce.purchase_order_line", Integer.class))
                    .isEqualTo(4);
            assertThat(iso.queryForObject("SELECT count(*) FROM commerce.purchase_order_unit", Integer.class))
                    .isEqualTo(5);
            assertThat(iso.queryForObject(
                    "SELECT state FROM commerce.purchase_order WHERE id = ?", String.class, refundedOrderId))
                    .isEqualTo("REFUNDED");
        } finally {
            jdbc.execute("DROP DATABASE IF EXISTS " + dbName + " WITH (FORCE)");
        }
    }

    private void assertTriggerRejects(Runnable action, String expectedConstraint) {
        boolean succeeded = false;
        try {
            action.run();
            succeeded = true;
        } catch (Throwable ex) {
            PSQLException psql = findPsqlException(ex);
            assertThat((Object) psql).as("Expected PSQLException with constraint " + expectedConstraint).isNotNull();
            assertThat(psql.getSQLState()).isEqualTo("23514");
            assertThat(psql.getServerErrorMessage().getConstraint()).isEqualTo(expectedConstraint);
        }
        if (succeeded) {
            throw new AssertionError("expected exception from trigger " + expectedConstraint + " but commit succeeded");
        }
    }

    private TransactionTemplate newTx() {
        TransactionTemplate template = new TransactionTemplate(txManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return template;
    }

    private static Flyway flyway(String url, String target) {
        return Flyway.configure()
                .dataSource(url, POSTGRES.getUsername(), POSTGRES.getPassword())
                .defaultSchema("shared")
                .schemas(ApplicationFlyway.schemas())
                .table("flyway_schema_history")
                .locations("classpath:db/migration")
                .placeholders(Map.of("auditAppRole", POSTGRES.getUsername()))
                .target(target)
                .load();
    }

    private static PSQLException findPsqlException(Throwable ex) {
        Throwable cur = ex;
        while (cur != null) {
            if (cur instanceof PSQLException psql) {
                return psql;
            }
            cur = cur.getCause();
        }
        return null;
    }
}
