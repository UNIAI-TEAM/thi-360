package vn.unicom.thi360.reporting.export;

import static org.junit.jupiter.api.Assertions.*;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import org.apache.commons.csv.CSVFormat;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.order.domain.*;
import vn.unicom.thi360.commerce.payment.application.PaymentOutcomeApplier;
import vn.unicom.thi360.commerce.payment.domain.PaymentState;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRepository;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures.OrderLineSnapshot;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures.OrderSnapshot;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures.VoucherSnapshot;
import vn.unicom.thi360.reporting.ledger.CashLedgerImporter;

class ReportVoucherDiscountIT extends ExportHttpFixture {
    @Autowired CatalogLookup catalog;
    @Autowired PromotionRepository promotions;
    @Autowired PaymentOutcomeApplier payments;
    @Autowired CashLedgerImporter importer;

    private CommerceTestFixtures commerce;
    private final List<UUID> createdPromotionIds = new ArrayList<>();

    @BeforeEach
    void initCommerce() {
        commerce = new CommerceTestFixtures(db, json, catalog, promotions, testSecuritySupport);
    }

    @AfterEach
    void cleanupCommerce() {
        if (commerce != null) {
            commerce.cleanup();
        }
        for (UUID promoId : createdPromotionIds) {
            db.update("DELETE FROM commerce.promotion_redemption WHERE promotion_id = ?", promoId);
            db.update("DELETE FROM commerce.promotion_scope_item WHERE promotion_id = ?", promoId);
            db.update("DELETE FROM commerce.promotion_audience WHERE promotion_id = ?", promoId);
            db.update("DELETE FROM commerce.promotion_change_log WHERE promotion_id = ?", promoId);
            db.update("DELETE FROM commerce.promotion WHERE id = ?", promoId);
        }
        createdPromotionIds.clear();
    }

    @Test void aggregatesVoucherDiscountsAcrossPaidFreeAutoPromoVoucherFilterEmptyAndReopen() throws Exception {
        var actor = owner();
        var buyer = commerce.createLearner();
        var product = commerce.insertOnSaleProduct("HSA", 120_000, 2);
        var promoOnlyProduct = commerce.insertOnSaleProduct("HSA", 120_000, 2);

        UUID voucherPaid = insertPromotion("VOUCHER", "VC1", 40_000);
        UUID voucherFree = insertPromotion("VOUCHER", "VCFREE", 120_000);
        UUID autoPromo = insertPromotion("AUTO", null, 30_000);

        // 1. Paid order with voucher (40k voucher discount -> 80k paid)
        var paidWithVoucher = createPaidOrder(commerce, buyer, product, 80_000, null, 0, voucherPaid, "VC1", 40_000, "VOUCHER_ONLY");

        // 2. Paid order with combined auto promotion (20k) + voucher (30k) -> only 30k counts as voucherDiscount
        var combinedOrder = createPaidOrder(commerce, buyer, product, 70_000, autoPromo, 20_000, voucherPaid, "VC1", 30_000, "COMBINED");

        // 3. Free order thanks to 100% voucher (120k voucher discount -> 0 paid, FREE_ORDER_PAID)
        Instant freePaidAt = Instant.now();
        var freeWithVoucher = commerce.insertOrder(buyer, new OrderSnapshot(
                OrderState.PAID,
                PaymentMethod.FREE,
                List.of(OrderLineSnapshot.exam(
                        product, 1, product.attemptsGranted(), null, 0L, 120_000L,
                        List.of("OPT-A"), Map.of("aiExplanation", true))),
                new VoucherSnapshot(voucherFree, "VCFREE", 120_000L),
                null,
                freePaidAt,
                null,
                freePaidAt));
        db.update("""
                INSERT INTO commerce.order_history(id,order_id,from_state,to_state,actor,reason,at)
                VALUES (?, ?, NULL, 'PAID', 'LEARNER', 'FREE_ORDER_PAID', now())
                """, UUID.randomUUID(), freeWithVoucher.id());

        // 4. Paid order with ONLY automatic promotion (30k promotion discount, 0 voucher discount -> not counted)
        var autoPromoOnly = createPaidOrder(commerce, buyer, promoOnlyProduct, 90_000, autoPromo, 30_000, null, null, 0, "PROMOTION_ONLY");

        // 5. Pending order with voucher -> not counted
        Instant pendingNow = Instant.now();
        var pendingVoucher = commerce.insertOrder(buyer, new OrderSnapshot(
                OrderState.PENDING_PAYMENT,
                PaymentMethod.VNPAY,
                List.of(OrderLineSnapshot.exam(
                        product, 1, product.attemptsGranted(), null, 0L, 50_000L,
                        List.of("OPT-A"), Map.of("aiExplanation", true))),
                new VoucherSnapshot(voucherPaid, "VC1", 50_000L),
                pendingNow.plusSeconds(3600),
                null,
                null,
                pendingNow));
        db.update("""
                INSERT INTO commerce.order_history(id,order_id,from_state,to_state,actor,reason,at)
                VALUES (?, ?, NULL, 'PENDING_PAYMENT', 'LEARNER', 'ORDER_CREATED', now())
                """, UUID.randomUUID(), pendingVoucher.id());

        reconcileOrders(paidWithVoucher.id(), combinedOrder.id(), freeWithVoucher.id(), autoPromoOnly.id(), pendingVoucher.id());

        var day = LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh"));
        String from = day.minusDays(1).toString();
        String to = day.plusDays(1).toString();

        // Product with paid+combined+free+pending: 40k + 30k + 120k = 190k (excludes 20k auto promo and 50k pending)
        var productFilter = Map.<String, Object>of("group", "COMMERCE", "fromDate", from, "toDate", to,
                "product", Map.of("type", "EXAM", "id", product.examId()));
        var m1 = snapshot(actor, productFilter);
        var m1Id = UUID.fromString(m1.required("snapshotId").asText());
        assertEquals("v9", m1.required("definitionVersion").asText());
        assertEquals("DATA", m1.at("/totals/voucherDiscount/availability").asText());
        assertEquals(190_000, m1.at("/totals/voucherDiscount/value").longValue());
        assertEquals(150_000, m1.at("/totals/gross/value").longValue());
        assertEquals(2, m1.at("/totals/paidOrders/value").longValue());
        assertEquals(1, m1.at("/totals/freeOrders/value").longValue());
        assertEquals(1, m1.at("/totals/pendingOrders/value").longValue());

        // Auto-promotion-only product: voucherDiscount is 0 (DATA), NOT 30k
        var promoOnlySnap = snapshot(actor, Map.of("group", "COMMERCE", "fromDate", from, "toDate", to,
                "product", Map.of("type", "EXAM", "id", promoOnlyProduct.examId())));
        assertEquals("DATA", promoOnlySnap.at("/totals/voucherDiscount/availability").asText());
        assertEquals(0, promoOnlySnap.at("/totals/voucherDiscount/value").longValue());
        assertEquals(90_000, promoOnlySnap.at("/totals/gross/value").longValue());

        // Filter by voucherPaid -> 40k + 30k = 70k (excludes 120k free voucher and 50k pending)
        var vc1Snap = snapshot(actor, Map.of("group", "COMMERCE", "fromDate", from, "toDate", to,
                "product", Map.of("type", "EXAM", "id", product.examId()),
                "voucherId", voucherPaid));
        assertEquals("DATA", vc1Snap.at("/totals/voucherDiscount/availability").asText());
        assertEquals(70_000, vc1Snap.at("/totals/voucherDiscount/value").longValue());
        assertEquals(150_000, vc1Snap.at("/totals/gross/value").longValue());

        // Filter by voucherFree -> 120k (free order only, 0 gross receipts)
        var vcFreeSnap = snapshot(actor, Map.of("group", "COMMERCE", "fromDate", from, "toDate", to,
                "product", Map.of("type", "EXAM", "id", product.examId()),
                "voucherId", voucherFree));
        assertEquals("DATA", vcFreeSnap.at("/totals/voucherDiscount/availability").asText());
        assertEquals(120_000, vcFreeSnap.at("/totals/voucherDiscount/value").longValue());
        assertEquals(0, vcFreeSnap.at("/totals/gross/value").longValue());
        assertEquals(1, vcFreeSnap.at("/totals/freeOrders/value").longValue());

        // Period with no orders -> NO_MATCH
        var emptySnap = snapshot(actor, Map.of("group", "COMMERCE", "fromDate", "2004-01-01", "toDate", "2004-01-02",
                "product", Map.of("type", "EXAM", "id", product.examId())));
        assertEquals("NO_MATCH", emptySnap.at("/totals/voucherDiscount/availability").asText());
        assertTrue(emptySnap.at("/totals/voucherDiscount/value").isNull());

        // Export CSV for M1 and verify column order + value + description manifest
        var job = queue(actor, m1Id, UUID.randomUUID());
        assertTrue(jobs.runOne());
        var csv = req("GET", path(job) + "/download", actor, null, null);
        assertEquals(200, csv.statusCode());
        try (var parser = CSVFormat.RFC4180.builder().setHeader().setSkipHeaderRecord(true).get()
                .parse(new StringReader(new String(csv.body(), StandardCharsets.UTF_8)))) {
            assertEquals(List.of("people", "paidOrders", "quantity", "primary", "excess", "gross", "voucherDiscount", "refund", "net"),
                    parser.getHeaderNames());
            var rows = parser.getRecords();
            assertEquals(1, rows.size());
            assertEquals("3", rows.getFirst().get("quantity"));
            assertEquals("190000", rows.getFirst().get("voucherDiscount"));
            assertEquals("150000", rows.getFirst().get("gross"));
        }
        var manifest = req("GET", path(job) + "/download?format=description", actor, null, null);
        assertEquals(200, manifest.statusCode());
        var meta = json.readTree(manifest.body());
        assertEquals("VND", meta.at("/measures/voucherDiscount/unit").asText());
        assertEquals("DATA", meta.at("/measures/voucherDiscount/availability").asText());

        // Add another paid order with voucher (+50k), reconcile, apply M2 -> M2 has 240k while reopened M1 stays 190k
        var buyer2 = commerce.createLearner();
        var laterOrder = createPaidOrder(commerce, buyer2, product, 70_000, null, 0, voucherPaid, "VC1", 50_000, "VOUCHER_ONLY");
        reconcileOrders(laterOrder.id());
        var m2 = snapshot(actor, productFilter);
        assertEquals(240_000, m2.at("/totals/voucherDiscount/value").longValue());

        var reopenedM1 = req("GET", ROOT + "/snapshots/" + m1Id, actor, null, null);
        assertEquals(200, reopenedM1.statusCode());
        assertEquals(190_000, json.readTree(reopenedM1.body()).at("/totals/voucherDiscount/value").longValue());
    }

    @Test void perLineVoucher() throws Exception {
        var actor = owner();
        var buyer = commerce.createLearner();
        var productA = commerce.insertOnSaleProduct("HSA", 80_000, 2);
        var productB = commerce.insertOnSaleProduct("HSA", 300_000, 1);
        UUID voucherId = insertPromotion("VOUCHER", "CART40", 40_000);

        Instant now = Instant.now();
        var order = commerce.insertOrder(buyer, new OrderSnapshot(
                OrderState.PENDING_PAYMENT,
                PaymentMethod.VNPAY,
                List.of(
                        OrderLineSnapshot.examUnits(
                                productA, productA.attemptsGranted(),
                                List.of(
                                        new CommerceTestFixtures.OrderUnitSnapshot(80_000L, null, 0L, 8_000L),
                                        new CommerceTestFixtures.OrderUnitSnapshot(80_000L, null, 0L, 7_000L)),
                                List.of("OPT-A"), Map.of("aiExplanation", true)),
                        OrderLineSnapshot.exam(
                                productB, 1, productB.attemptsGranted(), null, 0L, 25_000L,
                                List.of("OPT-A"), Map.of("aiExplanation", true))),
                new VoucherSnapshot(voucherId, "CART40", 40_000L),
                now.plusSeconds(3600),
                null,
                null,
                now));
        var pay = commerce.insertStubPayment(order, 1, 420_000L, PaymentState.CREATED);
        assertEquals("00", payments.applyIpnOutcome(pay.id(), order.id(),
                Map.of("vnp_ResponseCode", "00", "vnp_TransactionStatus", "00"), Map.of()).rspCode());
        reconcileOrders(order.id());

        var day = LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh"));
        String from = day.minusDays(1).toString();
        String to = day.plusDays(1).toString();

        var snapA = snapshot(actor, Map.of("group", "COMMERCE", "fromDate", from, "toDate", to,
                "product", Map.of("type", "EXAM", "id", productA.examId())));
        assertEquals(15_000L, snapA.at("/totals/voucherDiscount/value").longValue());
        assertEquals(145_000L, snapA.at("/totals/primary/value").longValue());
        assertEquals(2L, snapA.at("/totals/quantity/value").longValue());

        var snapB = snapshot(actor, Map.of("group", "COMMERCE", "fromDate", from, "toDate", to,
                "product", Map.of("type", "EXAM", "id", productB.examId())));
        assertEquals(25_000L, snapB.at("/totals/voucherDiscount/value").longValue());
        assertEquals(275_000L, snapB.at("/totals/primary/value").longValue());
        assertEquals(1L, snapB.at("/totals/quantity/value").longValue());

        var snapVoucher = snapshot(actor, Map.of("group", "COMMERCE", "fromDate", from, "toDate", to,
                "voucherId", voucherId));
        assertEquals(40_000L, snapVoucher.at("/totals/voucherDiscount/value").longValue());
        assertEquals(420_000L, snapVoucher.at("/totals/primary/value").longValue());
        assertEquals(3L, snapVoucher.at("/totals/quantity/value").longValue());

        var job = queue(actor, UUID.fromString(snapA.required("snapshotId").asText()), UUID.randomUUID());
        assertTrue(jobs.runOne());
        var csv = req("GET", path(job) + "/download", actor, null, null);
        assertEquals(200, csv.statusCode());
        try (var parser = CSVFormat.RFC4180.builder().setHeader().setSkipHeaderRecord(true).get()
                .parse(new StringReader(new String(csv.body(), StandardCharsets.UTF_8)))) {
            var row = parser.getRecords().getFirst();
            assertEquals("2", row.get("quantity"));
            assertEquals("15000", row.get("voucherDiscount"));
            assertEquals("145000", row.get("primary"));
        }
    }

    private UUID insertPromotion(String kind, String code, long discountValue) {
        UUID id = UUID.randomUUID();
        createdPromotionIds.add(id);
        boolean voucher = "VOUCHER".equals(kind);
        String norm = voucher ? code.toLowerCase(Locale.ROOT) + "-" + id.toString().substring(0, 8) : null;
        String actualCode = voucher ? norm.toUpperCase(Locale.ROOT) : null;
        db.update("""
                INSERT INTO commerce.promotion(id,kind,name,code,code_normalized,discount_type,discount_value,
                    starts_at,ends_at,combinable,scope,audience,status,created_at,updated_at)
                VALUES (?,?,?,?,?,'AMOUNT',?,now()-interval '1 hour',now()+interval '1 day',?,
                    'ALL',?,'ACTIVE',now(),now())
                """, id, kind, "Fixture " + kind, actualCode, norm, discountValue,
                voucher ? Boolean.TRUE : null, voucher ? "ALL" : null);
        return id;
    }

    private CommerceTestFixtures.StubOrder createPaidOrder(CommerceTestFixtures commerce,
            CommerceTestFixtures.LearnerAccount buyer, CommerceTestFixtures.StoredTestProduct product,
            long amountDue, UUID promotionId, long promoDiscount, UUID voucherId, String voucherCode,
            long voucherDiscount, String discountApplied) {
        Instant now = Instant.now();
        var voucher = voucherId == null ? null : new VoucherSnapshot(voucherId, voucherCode, voucherDiscount);
        var order = commerce.insertOrder(buyer, new OrderSnapshot(
                OrderState.PENDING_PAYMENT,
                PaymentMethod.VNPAY,
                List.of(OrderLineSnapshot.exam(
                        product, 1, product.attemptsGranted(), promotionId, promoDiscount, voucherDiscount,
                        List.of("OPT-A"), Map.of("aiExplanation", true))),
                voucher,
                now.plusSeconds(3600),
                null,
                null,
                now));
        var pay = commerce.insertStubPayment(order, 1, amountDue, PaymentState.CREATED);
        assertEquals("00", payments.applyIpnOutcome(pay.id(), order.id(),
                Map.of("vnp_ResponseCode", "00", "vnp_TransactionStatus", "00"), Map.of()).rspCode());
        return order;
    }

    private void reconcileOrders(UUID... orderIds) {
        org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            importer.reconcile();
            for (UUID orderId : orderIds) {
                Integer expectedHistory = db.queryForObject(
                        "SELECT count(*) FROM commerce.order_history WHERE order_id=?", Integer.class, orderId);
                Integer importedHistory = db.queryForObject(
                        "SELECT count(*) FROM reporting.cash_order_history WHERE order_id=? AND effective_at<=statement_timestamp()",
                        Integer.class, orderId);
                assertTrue(expectedHistory != null && expectedHistory > 0);
                assertEquals(expectedHistory, importedHistory);
            }
        });
    }
}
