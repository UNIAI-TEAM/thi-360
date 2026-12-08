package vn.unicom.thi360.commerce.reconciliation.credit;

import static org.assertj.core.api.Assertions.assertThat;

import static vn.unicom.thi360.commerce.reconciliation.credit.RefundCreditEvidence.Status.*;

import org.junit.jupiter.api.Test;

import java.time.Instant;

class RefundCreditStatusTest {
    private final Instant due = Instant.parse("2026-12-24T10:30:00Z");

    @Test
    void dueAtTheBoundaryEvenWithoutReceipt() {
        assertThat(RefundCreditEvidence.status(false, false, due, due.minusNanos(1)))
                .isEqualTo(AWAITING_CREDIT);
        assertThat(RefundCreditEvidence.status(false, false, due, due)).isEqualTo(DUE_UNCONFIRMED);
        assertThat(RefundCreditEvidence.status(false, false, null, due))
                .isEqualTo(DEADLINE_UNAVAILABLE);
    }

    @Test
    void lateReversalOverridesEvenVerifiedHistory() {
        assertThat(RefundCreditEvidence.status(false, true, due, due)).isEqualTo(VERIFIED);
        assertThat(RefundCreditEvidence.status(true, true, due, due))
                .isEqualTo(RECONCILIATION_REQUIRED);
        assertThat(RefundCreditEvidence.status(true, false, null, due))
                .isEqualTo(RECONCILIATION_REQUIRED);
    }
}
