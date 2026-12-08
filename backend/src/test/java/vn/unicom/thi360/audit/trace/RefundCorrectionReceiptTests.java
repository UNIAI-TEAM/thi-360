package vn.unicom.thi360.audit.trace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.commerce.tracefeed.spi.MoneyTraceFeed;
import vn.unicom.thi360.shared.api.NotFoundException;

class RefundCorrectionReceiptTests {
    private final UUID refund = UUID.randomUUID(), order = UUID.randomUUID(), payment = UUID.randomUUID();
    private final UUID confirm = UUID.randomUUID(), reverse = UUID.randomUUID();
    private final DirectAuditReader audit = mock(DirectAuditReader.class);
    private final DirectAuditStore store = mock(DirectAuditStore.class);
    private final MoneyTraceFeed money = mock(MoneyTraceFeed.class);
    private final AuditChainReader reader = new AuditChainReader(audit, store, money, null, null,
            null, null, null, null, null, null, null);

    private void link(UUID corrected) {
        when(audit.detail(reverse)).thenReturn(new AuditEventSummary(reverse, null, null, null, "commerce",
                "REFUND_REVERSED", "REFUND", refund.toString(), null, null));
        when(money.refund(refund)).thenReturn(Optional.of(new MoneyTraceFeed.Refund(refund, payment, order, null)));
        when(store.paths(DirectAuditStore.PathSource.CONFIRM, true, refund, null, 2)).thenReturn(List.of(
                new DirectAuditStore.PathRow(confirm, refund, refund, null, order, payment, null, null, null)));
        when(store.paths(DirectAuditStore.PathSource.REVERSE, true, refund, null, 2)).thenReturn(List.of(
                new DirectAuditStore.PathRow(reverse, refund, UUID.randomUUID(), null, order, payment,
                        UUID.randomUUID(), corrected, null)));
    }

    private TraceChain.View read() {
        return reader.read(reverse, TraceChain.Direction.REVERSE, TraceChain.Kind.AUDIT_EVENT, List.of(), null, 1);
    }

    @Test void hiddenConfirmedReceiptReturnsOnlyRestricted() {
        link(confirm);
        when(audit.detail(confirm)).thenThrow(new NotFoundException(null));
        assertThat(read()).isEqualTo(new TraceChain.Unavailable(TraceChain.State.RESTRICTED));
        verify(money, never()).transition(any());
    }

    @Test void differentConfirmedReceiptIsNotReconstructedFromSameRefundAndAmounts() {
        link(UUID.randomUUID());
        assertThat(read()).isEqualTo(new TraceChain.Unavailable(TraceChain.State.MISSING_SOURCE));
        verify(money, never()).transition(any());
    }
}
