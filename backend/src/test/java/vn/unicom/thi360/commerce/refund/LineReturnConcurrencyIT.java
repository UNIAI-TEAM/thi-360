package vn.unicom.thi360.commerce.refund;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;
import vn.unicom.thi360.commerce.entitlement.application.EntitlementGrantService;
import vn.unicom.thi360.commerce.entitlement.application.EntitlementRowLocker;
import vn.unicom.thi360.commerce.order.domain.OrderState;
import vn.unicom.thi360.commerce.order.domain.PaymentMethod;
import vn.unicom.thi360.commerce.promotion.domain.DiscountType;
import vn.unicom.thi360.commerce.promotion.domain.Promotion;
import vn.unicom.thi360.commerce.promotion.domain.PromotionAudienceType;
import vn.unicom.thi360.commerce.promotion.domain.PromotionScope;
import vn.unicom.thi360.commerce.spi.EntitlementPort;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures.BundleExamSnapshot;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures.OrderLineSnapshot;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures.OrderUnitSnapshot;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures.StoredTestProduct;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures.VoucherSnapshot;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.api.ConflictException;

/** AC-3 (ĐT 44) và AC-13 (§9): đồng thời trả lại vs bắt đầu thi, trả cùng đơn vị, trả lại vs cấp lượt. */
class LineReturnConcurrencyIT extends LineReturnBaseIT {

    @Autowired private EntitlementPort entitlementPort;

    @MockitoSpyBean
    private EntitlementRowLocker entitlementRowLocker;

    @BeforeEach
    void resetLocker() {
        Mockito.reset(entitlementRowLocker);
        Mockito.reset(AopTestUtils.<EntitlementRowLocker>getUltimateTargetObject(entitlementRowLocker));
    }

    @AfterEach
    void cleanupLocker() {
        Mockito.reset(entitlementRowLocker);
        Mockito.reset(AopTestUtils.<EntitlementRowLocker>getUltimateTargetObject(entitlementRowLocker));
    }

    /** AC-3 (ĐT 44): bắt đầu thi đề A và trả 2 đơn vị A song song qua barrier EntitlementRowLocker ở cả hai thứ tự. */
    @Test
    void returnVersusAttemptStart() throws Exception {
        var admin = asUser(UUID.randomUUID(), "ops-admin", Permissions.ORDER_REFUND, Permissions.ORDER_VIEW);
        EntitlementRowLocker lockerTarget = AopTestUtils.getUltimateTargetObject(entitlementRowLocker);
        ThreadLocal<String> threadRole = new ThreadLocal<>();

        for (boolean returnWins : List.of(true, false)) {
            Dt11Order dt11 = createFulfilledDt11Order();
            UUID entA = jdbc.queryForObject(
                    "SELECT id FROM commerce.entitlement WHERE user_id = ? AND exam_id = ?",
                    UUID.class, dt11.buyer().id(), dt11.examA().examId());

            String winnerRole = returnWins ? "return" : "attempt";
            String loserRole = returnWins ? "attempt" : "return";
            CountDownLatch winnerLocked = new CountDownLatch(1);
            CountDownLatch loserEntering = new CountDownLatch(1);
            AtomicBoolean winnerTriggered = new AtomicBoolean(false);
            AtomicBoolean loserTriggered = new AtomicBoolean(false);

            doAnswer(inv -> {
                UUID lockedId = inv.getArgument(0);
                String role = threadRole.get();
                if (entA.equals(lockedId)) {
                    if (winnerRole.equals(role) && winnerTriggered.compareAndSet(false, true)) {
                        Object res = inv.callRealMethod();
                        winnerLocked.countDown();
                        assertThat(loserEntering.await(15, TimeUnit.SECONDS)).isTrue();
                        return res;
                    }
                    if (loserRole.equals(role) && loserTriggered.compareAndSet(false, true)) {
                        assertThat(winnerLocked.await(15, TimeUnit.SECONDS)).isTrue();
                        loserEntering.countDown();
                        return inv.callRealMethod();
                    }
                }
                return inv.callRealMethod();
            }).when(lockerTarget).lockById(any());

            try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
                Future<String> attemptFuture = pool.submit(() -> {
                    threadRole.set("attempt");
                    try {
                        entitlementPort.reserve(dt11.buyer().id(), entA, UUID.randomUUID());
                        return "OK";
                    } catch (ConflictException ex) {
                        return ex.getCode();
                    } finally {
                        threadRole.remove();
                    }
                });
                Future<String> returnFuture = pool.submit(() -> {
                    threadRole.set("return");
                    try {
                        var resp = mockMvc.perform(post("/api/v1/admin/orders/{code}/lines/{lineId}/returns",
                                        dt11.order().code(), dt11.lineAId())
                                        .with(admin).header(HttpHeaders.ORIGIN, adminOrigin())
                                        .header("Idempotency-Key", "conc-start-" + UUID.randomUUID())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(mapper.writeValueAsBytes(Map.of("units", 2, "reason", "Tra 2 don vi A"))))
                                .andReturn().getResponse();
                        if (resp.getStatus() == 201) {
                            return "OK";
                        }
                        return resp.getStatus() + ":" + mapper.readTree(resp.getContentAsByteArray()).path("code").asText();
                    } finally {
                        threadRole.remove();
                    }
                });

                String attemptOutcome = attemptFuture.get(30, TimeUnit.SECONDS);
                String returnOutcome = returnFuture.get(30, TimeUnit.SECONDS);

                assertThat(winnerTriggered.get()).isTrue();
                assertThat(loserTriggered.get()).isTrue();
                if (returnWins) {
                    assertThat(returnOutcome).isEqualTo("OK");
                    assertThat(attemptOutcome).isEqualTo("NO_ATTEMPTS_LEFT");
                } else {
                    assertThat(attemptOutcome).isEqualTo("OK");
                    assertThat(returnOutcome).isEqualTo("409:REFUND_UNITS_EXCEED_UNUSED");
                }
                assertEntitlementMatchesGrantSums(entA);
            } finally {
                Mockito.reset(lockerTarget);
            }
        }
    }

    /** AC-13 (§9): hai yêu cầu trả lại song song trên cùng dòng: không đơn vị nào thuộc hai yêu cầu đang giữ. */
    @Test
    void twoReturnsSameUnit() throws Exception {
        var admin = asUser(UUID.randomUUID(), "ops-admin", Permissions.ORDER_REFUND, Permissions.ORDER_VIEW);

        // Trường hợp 1: đơn VNPAY với barrier ở cổng hoàn để hai yêu cầu giao nhau thật.
        Dt11Order dt11 = createFulfilledDt11Order();
        CountDownLatch secondFinished = new CountDownLatch(1);
        doAnswer(inv -> {
            assertThat(secondFinished.await(15, TimeUnit.SECONDS)).isTrue();
            return inv.callRealMethod();
        }).when(vnpayGateway).refund(any());

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            List<Future<String>> futures = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                final int idx = i;
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    assertThat(start.await(10, TimeUnit.SECONDS)).isTrue();
                    try {
                        var resp = mockMvc.perform(post("/api/v1/admin/orders/{code}/lines/{lineId}/returns",
                                        dt11.order().code(), dt11.lineAId())
                                        .with(admin).header(HttpHeaders.ORIGIN, adminOrigin())
                                        .header("Idempotency-Key", "conc-two-" + idx + "-" + UUID.randomUUID())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(mapper.writeValueAsBytes(Map.of("units", 1, "reason", "Tra dong thoi " + idx))))
                                .andReturn().getResponse();
                        if (resp.getStatus() == 201) {
                            return "201";
                        }
                        return resp.getStatus() + ":" + mapper.readTree(resp.getContentAsByteArray()).path("code").asText();
                    } finally {
                        secondFinished.countDown();
                    }
                }));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            List<String> outcomes = List.of(
                    futures.get(0).get(30, TimeUnit.SECONDS),
                    futures.get(1).get(30, TimeUnit.SECONDS));
            assertThat(outcomes).containsExactlyInAnyOrder("201", "409:REFUND_PREVIOUS_DECISION_UNSETTLED");
        } finally {
            Mockito.reset(vnpayGateway);
        }

        assertThat(heldReturnedUnits(dt11.lineAId())).isEqualTo(1);
        Integer dupHeld = jdbc.queryForObject("""
                SELECT COUNT(*) FROM (
                    SELECT line_id, ordinal FROM commerce.order_line_return_unit
                    WHERE line_id = ? AND holds = true
                    GROUP BY line_id, ordinal HAVING COUNT(*) > 1
                ) dup
                """, Integer.class, dt11.lineAId());
        assertThat(dupHeld).isZero();

        // Trường hợp 2: đơn FREE 3 đơn vị, 2 luồng cùng đòi 2 đơn vị -> đúng 1 thành công, 1 bị 409 REFUND_UNITS_EXCEED_UNUSED.
        var buyer = fixtures.createLearner(true, "vi");
        var exam = fixtures.insertOnSaleProduct("HSA", 100_000L, 2);
        Promotion voucher100 = fixtures.createVoucher(
                "CFREE", DiscountType.PERCENT, 100L, null, null, null, true,
                PromotionScope.ALL, PromotionAudienceType.ALL);
        OrderLineSnapshot line = OrderLineSnapshot.exam(
                exam, 3, 2, null, 0L, 100_000L, List.of("OPT-A"), Map.of("aiExplanation", true));
        var freeOrder = fixtures.insertCartOrder(
                buyer, OrderState.PAID, PaymentMethod.FREE, Instant.now(), List.of(line),
                new VoucherSnapshot(voucher100.getId(), voucher100.getCode(), 300_000L));
        assertThat(fulfillmentService.fulfill(freeOrder.id())).isTrue();
        UUID freeLineId = fixtures.lineIdsOf(freeOrder.id()).get(0);

        CountDownLatch freeReady = new CountDownLatch(2);
        CountDownLatch freeStart = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<String> f1 = pool.submit(() -> {
                freeReady.countDown();
                assertThat(freeStart.await(10, TimeUnit.SECONDS)).isTrue();
                var resp = mockMvc.perform(post("/api/v1/admin/orders/{code}/lines/{lineId}/returns",
                                freeOrder.code(), freeLineId)
                                .with(admin).header(HttpHeaders.ORIGIN, adminOrigin())
                                .header("Idempotency-Key", "conc-free-1-" + UUID.randomUUID())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(mapper.writeValueAsBytes(Map.of("units", 2, "reason", "FREE 1"))))
                        .andReturn().getResponse();
                return resp.getStatus() == 201
                        ? "201"
                        : resp.getStatus() + ":" + mapper.readTree(resp.getContentAsByteArray()).path("code").asText();
            });
            Future<String> f2 = pool.submit(() -> {
                freeReady.countDown();
                assertThat(freeStart.await(10, TimeUnit.SECONDS)).isTrue();
                var resp = mockMvc.perform(post("/api/v1/admin/orders/{code}/lines/{lineId}/returns",
                                freeOrder.code(), freeLineId)
                                .with(admin).header(HttpHeaders.ORIGIN, adminOrigin())
                                .header("Idempotency-Key", "conc-free-2-" + UUID.randomUUID())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(mapper.writeValueAsBytes(Map.of("units", 2, "reason", "FREE 2"))))
                        .andReturn().getResponse();
                return resp.getStatus() == 201
                        ? "201"
                        : resp.getStatus() + ":" + mapper.readTree(resp.getContentAsByteArray()).path("code").asText();
            });
            assertThat(freeReady.await(10, TimeUnit.SECONDS)).isTrue();
            freeStart.countDown();
            assertThat(List.of(f1.get(30, TimeUnit.SECONDS), f2.get(30, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder("201", "409:REFUND_UNITS_EXCEED_UNUSED");
        }
        assertThat(heldReturnedUnits(freeLineId)).isEqualTo(2);
        Integer freeDupHeld = jdbc.queryForObject("""
                SELECT COUNT(*) FROM (
                    SELECT line_id, ordinal FROM commerce.order_line_return_unit
                    WHERE line_id = ? AND holds = true
                    GROUP BY line_id, ordinal HAVING COUNT(*) > 1
                ) dup
                """, Integer.class, freeLineId);
        assertThat(freeDupHeld).isZero();
    }

    /**
     * AC-13 (§9): trả lại đơn vị ở đơn X giao với cấp lượt đơn Y của cùng học viên trên cùng hai đề
     * (chèn barrier sau khi khóa entitlement đầu tiên qua {@code @MockitoSpyBean EntitlementRowLocker}):
     * cùng thứ tự khóa UNSIGNED_UUID_ORDER nên không deadlock.
     */
    @Test
    void returnVersusFulfillmentSameExam() throws Exception {
        var buyer = fixtures.createLearner(true, "vi");
        StoredTestProduct p1 = fixtures.insertOnSaleProduct("HSA", 100_000L, 2);
        StoredTestProduct p2 = fixtures.insertOnSaleProduct("QDA", 100_000L, 2);

        List<StoredTestProduct> sortedByUnsigned = List.of(p1, p2).stream()
                .sorted((a, b) -> EntitlementGrantService.UNSIGNED_UUID_ORDER.compare(a.examId(), b.examId()))
                .toList();
        StoredTestProduct firstExam = sortedByUnsigned.get(0);
        StoredTestProduct secondExam = sortedByUnsigned.get(1);

        // Đơn X (FULFILLED): bộ đề gồm (secondExam, firstExam), 2 đơn vị -> trả 1 đơn vị (thu hồi 2 lượt mỗi đề).
        UUID bundleX = insertPublishedBundle(firstExam.examKindItemId(), 200_000L, 2);
        String bundleXCode = jdbc.queryForObject("SELECT code FROM commerce.bundle WHERE id = ?", String.class, bundleX);
        OrderLineSnapshot lineX = OrderLineSnapshot.bundle(
                bundleX, 1, bundleXCode, "Bundle X", 2, 2,
                List.of(OrderUnitSnapshot.fullPrice(200_000L), OrderUnitSnapshot.fullPrice(200_000L)),
                List.of(BundleExamSnapshot.from(secondExam), BundleExamSnapshot.from(firstExam)),
                Map.of("aiExplanation", true));
        var orderX = fixtures.insertCartOrder(
                buyer, OrderState.PAID, PaymentMethod.VNPAY, Instant.now(), List.of(lineX));
        insertSucceededPayment(orderX, 1, 400_000L, "90081301");
        assertThat(fulfillmentService.fulfill(orderX.id())).isTrue();
        UUID lineXId = fixtures.lineIdsOf(orderX.id()).get(0);

        // Đơn Y (PAID, chưa cấp): 2 dòng theo thứ tự ngược (secondExam trước, firstExam sau) để kiểm thứ tự khóa.
        OrderLineSnapshot lineY1 = OrderLineSnapshot.exam(
                secondExam, 1, 3, null, 0L, 0L, List.of("OPT-A"), Map.of("aiExplanation", true));
        OrderLineSnapshot lineY2 = OrderLineSnapshot.exam(
                firstExam, 1, 3, null, 0L, 0L, List.of("OPT-A"), Map.of("aiExplanation", true));
        var orderY = fixtures.insertCartOrder(
                buyer, OrderState.PAID, PaymentMethod.VNPAY, Instant.now(), List.of(lineY1, lineY2));
        insertSucceededPayment(orderY, 1, 200_000L, "90081302");

        UUID firstEntId = jdbc.queryForObject(
                "SELECT id FROM commerce.entitlement WHERE user_id = ? AND exam_id = ?",
                UUID.class, buyer.id(), firstExam.examId());
        UUID secondEntId = jdbc.queryForObject(
                "SELECT id FROM commerce.entitlement WHERE user_id = ? AND exam_id = ?",
                UUID.class, buyer.id(), secondExam.examId());

        // Barrier: luồng trả lại khóa xong entitlement đầu tiên (firstExam) -> chờ luồng cấp lượt chạm lockOrCreatePurchase(firstExam).
        CountDownLatch returnLockedFirst = new CountDownLatch(1);
        CountDownLatch fulfillEnteringFirst = new CountDownLatch(1);
        AtomicBoolean returnBarrierTriggered = new AtomicBoolean(false);
        AtomicBoolean fulfillBarrierTriggered = new AtomicBoolean(false);

        EntitlementRowLocker lockerTarget = AopTestUtils.getUltimateTargetObject(entitlementRowLocker);
        doAnswer(inv -> {
            Object res = inv.callRealMethod();
            UUID lockedId = inv.getArgument(0);
            if (firstEntId.equals(lockedId) && returnBarrierTriggered.compareAndSet(false, true)) {
                returnLockedFirst.countDown();
                assertThat(fulfillEnteringFirst.await(15, TimeUnit.SECONDS)).isTrue();
            }
            return res;
        }).when(lockerTarget).lockById(any());

        doAnswer(inv -> {
            UUID examId = inv.getArgument(1);
            if (firstExam.examId().equals(examId) && fulfillBarrierTriggered.compareAndSet(false, true)) {
                assertThat(returnLockedFirst.await(15, TimeUnit.SECONDS)).isTrue();
                fulfillEnteringFirst.countDown();
            }
            return inv.callRealMethod();
        }).when(lockerTarget).lockOrCreatePurchase(any(), any());

        var admin = asUser(UUID.randomUUID(), "ops-admin", Permissions.ORDER_REFUND, Permissions.ORDER_VIEW);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<Integer> returnFuture = pool.submit(() -> mockMvc.perform(
                            post("/api/v1/admin/orders/{code}/lines/{lineId}/returns", orderX.code(), lineXId)
                                    .with(admin).header(HttpHeaders.ORIGIN, adminOrigin())
                                    .header("Idempotency-Key", "conc-x-y-" + UUID.randomUUID())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(mapper.writeValueAsBytes(Map.of("units", 1, "reason", "Tra X dong thoi cap Y"))))
                    .andExpect(status().isCreated())
                    .andReturn().getResponse().getStatus());
            Future<Boolean> fulfillFuture = pool.submit(() -> fulfillmentService.fulfill(orderY.id()));

            assertThat(returnFuture.get(30, TimeUnit.SECONDS)).isEqualTo(201);
            assertThat(fulfillFuture.get(30, TimeUnit.SECONDS)).isTrue();
        }

        assertThat(returnBarrierTriggered.get()).isTrue();
        assertThat(fulfillBarrierTriggered.get()).isTrue();

        // Mỗi đề: X cấp 4 lượt, trả 1 đơn vị thu hồi 2 lượt; Y cấp thêm 3 lượt -> total=7, revoked=2, left=5.
        for (UUID entId : List.of(firstEntId, secondEntId)) {
            Map<String, Object> row = jdbc.queryForMap(
                    "SELECT attempts_total, attempts_revoked FROM commerce.entitlement WHERE id = ?", entId);
            assertThat(((Number) row.get("attempts_total")).intValue()).isEqualTo(7);
            assertThat(((Number) row.get("attempts_revoked")).intValue()).isEqualTo(2);
            assertEntitlementMatchesGrantSums(entId);
        }
    }

    private void assertEntitlementMatchesGrantSums(UUID entitlementId) {
        Map<String, Object> ent = jdbc.queryForMap(
                "SELECT attempts_total, attempts_used, attempts_reserved, attempts_revoked FROM commerce.entitlement WHERE id = ?",
                entitlementId);
        Map<String, Object> sums = jdbc.queryForMap("""
                SELECT COALESCE(SUM(attempts), 0) AS total,
                       COALESCE(SUM(attempts_used), 0) AS used,
                       COALESCE(SUM(attempts_reserved), 0) AS reserved,
                       COALESCE(SUM(attempts_revoked), 0) AS revoked
                FROM commerce.entitlement_grant WHERE entitlement_id = ?
                """, entitlementId);
        assertThat(((Number) ent.get("attempts_total")).intValue()).isEqualTo(((Number) sums.get("total")).intValue());
        assertThat(((Number) ent.get("attempts_used")).intValue()).isEqualTo(((Number) sums.get("used")).intValue());
        assertThat(((Number) ent.get("attempts_reserved")).intValue()).isEqualTo(((Number) sums.get("reserved")).intValue());
        assertThat(((Number) ent.get("attempts_revoked")).intValue()).isEqualTo(((Number) sums.get("revoked")).intValue());
    }
}
