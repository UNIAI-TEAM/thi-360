package vn.unicom.thi360.commerce.entitlement.access.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.commerce.classassignment.application.AssignmentStartWindowSource.Window;
import vn.unicom.thi360.commerce.entitlement.access.application.EntitlementConsumptionOrder.Entry;
import vn.unicom.thi360.commerce.entitlement.access.infrastructure.ExamAccessReadRepository.EntitlementRow;
import vn.unicom.thi360.commerce.entitlement.application.GrantStartWindowResolver.Candidate;
import vn.unicom.thi360.commerce.entitlement.application.GrantStartWindowResolver.Selection;
import vn.unicom.thi360.commerce.spi.GrantSource;

class EntitlementConsumptionOrderTest {

    private static final Instant T0 = Instant.parse("2026-12-08T00:00:00Z");

    @Test
    void classIsConsumedBeforePurchaseEvenWhenPurchaseWasGrantedEarlier() {
        UUID examId = UUID.randomUUID();
        Entry purchase = entry(examId, "PURCHASE", null, 2, GrantSource.PURCHASE, T0, new Window.Unbounded());
        Entry cls = entry(examId, "CLASS", UUID.randomUUID(), 1, GrantSource.CLASS, T0.plusSeconds(3600),
                new Window.Unbounded());

        Entry chosen = EntitlementConsumptionOrder.pickNextConsumable(List.of(purchase, cls)).orElseThrow();

        assertThat(chosen.entitlement().id()).isEqualTo(cls.entitlement().id());
    }

    @Test
    void expiringClassComesBeforeUnboundedClassAndEarlierDeadlineWins() {
        UUID examId = UUID.randomUUID();
        Entry unbounded = entry(examId, "CLASS", UUID.randomUUID(), 2, GrantSource.CLASS, T0, new Window.Unbounded());
        Entry laterDeadline = entry(examId, "CLASS", UUID.randomUUID(), 2, GrantSource.CLASS, T0.plusSeconds(60),
                new Window.Until(T0.plusSeconds(7200)));
        Entry soonerDeadline = entry(examId, "CLASS", UUID.randomUUID(), 1, GrantSource.CLASS, T0.plusSeconds(120),
                new Window.Until(T0.plusSeconds(3600)));

        Entry chosen = EntitlementConsumptionOrder
                .pickNextConsumable(List.of(unbounded, laterDeadline, soonerDeadline))
                .orElseThrow();

        assertThat(chosen.entitlement().id()).isEqualTo(soonerDeadline.entitlement().id());
    }

    @Test
    void fallsBackToPurchaseWhenClassHasNoEligibleAttemptsLeft() {
        UUID examId = UUID.randomUUID();
        Entry exhaustedClass = entry(examId, "CLASS", UUID.randomUUID(), 0, GrantSource.CLASS, T0,
                new Window.Until(T0.minusSeconds(60)));
        Entry purchase = entry(examId, "PURCHASE", null, 2, GrantSource.PURCHASE, T0.plusSeconds(60),
                new Window.Unbounded());

        Entry chosen = EntitlementConsumptionOrder.pickNextConsumable(List.of(exhaustedClass, purchase)).orElseThrow();

        assertThat(chosen.entitlement().id()).isEqualTo(purchase.entitlement().id());
    }

    @Test
    void unboundedClassesTieBreakByOldestGrantFifo() {
        UUID examId = UUID.randomUUID();
        Entry newer = entry(examId, "CLASS", UUID.randomUUID(), 2, GrantSource.CLASS, T0.plusSeconds(600),
                new Window.Unbounded());
        Entry older = entry(examId, "CLASS", UUID.randomUUID(), 2, GrantSource.CLASS, T0, new Window.Unbounded());

        Entry chosen = EntitlementConsumptionOrder.pickNextConsumable(List.of(newer, older)).orElseThrow();

        assertThat(chosen.entitlement().id()).isEqualTo(older.entitlement().id());
    }

    @Test
    void returnsEmptyWhenNoEntryHasEligibleAttempts() {
        UUID examId = UUID.randomUUID();
        Entry purchase = entry(examId, "PURCHASE", null, 0, GrantSource.PURCHASE, T0, new Window.Unbounded());
        Entry cls = entry(examId, "CLASS", UUID.randomUUID(), 0, GrantSource.CLASS, T0, new Window.Unbounded());

        assertThat(EntitlementConsumptionOrder.pickNextConsumable(List.of(purchase, cls))).isEmpty();
    }

    private static Entry entry(
            UUID examId,
            String source,
            UUID sourceRef,
            int eligible,
            GrantSource grantSource,
            Instant grantedAt,
            Window window) {
        EntitlementRow row = new EntitlementRow(
                UUID.randomUUID(), examId, source, sourceRef, Math.max(eligible, 1), 0, 0, 0);
        Candidate candidate = new Candidate(
                UUID.randomUUID(), grantSource, List.of(), null, grantedAt, eligible, window);
        return new Entry(row, new Selection(examId, List.of(candidate)));
    }
}
