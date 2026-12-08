package vn.unicom.thi360.audit.trace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.audit.spi.AuditActorType;
import vn.unicom.thi360.audit.spi.AuditOutcome;
import vn.unicom.thi360.commerce.tracefeed.spi.CommittedUsageFeed;
import vn.unicom.thi360.commerce.tracefeed.spi.MoneyTraceFeed;

class TraceEvidenceTimeTests {
    final DirectAuditReader audit = mock(DirectAuditReader.class);
    final DirectAuditStore store = mock(DirectAuditStore.class);
    final MoneyTraceFeed money = mock(MoneyTraceFeed.class);
    final CommittedUsageFeed grants = mock(CommittedUsageFeed.class);
    final AuditChainReader reader = new AuditChainReader(audit, store, money, grants, mock(), mock(),
            mock(), mock(), mock(), Clock.systemUTC(), mock(), mock());
    final ObjectMapper json = new ObjectMapper().findAndRegisterModules().disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    final UUID root = UUID.randomUUID(), order = UUID.randomUUID();
    final Instant orderTime = Instant.parse("2026-12-01T01:10:00Z");

    JsonNode read(TraceChain.Direction direction, TraceChain.Kind kind) {
        when(audit.detail(root)).thenReturn(new AuditEventSummary(root, orderTime, null, AuditActorType.SYSTEM,
                "commerce", "ORDER_CREATED", "PURCHASE_ORDER", order.toString(), AuditOutcome.SUCCESS, null));
        return json.valueToTree(reader.read(root,direction,kind,List.of(),null,10));
    }

    @Test void recordedPurchaseUsesTheGrantReceiptTimeInsteadOfTheOrderOrigin() {
        UUID grant = UUID.randomUUID(), receipt = UUID.randomUUID();
        Instant issued = orderTime.plusSeconds(7500);
        when(money.orderById(order)).thenReturn(Optional.of(new MoneyTraceFeed.OrderKey(order,"fixture-order")));
        when(store.paths(DirectAuditStore.PathSource.PURCHASE,false,order,null,100)).thenReturn(List.of(
                new DirectAuditStore.PathRow(receipt,grant,order,null,null,null,null,null,null)));
        when(grants.purchaseOrder(grant)).thenReturn(Optional.of(order));
        when(audit.detail(receipt)).thenReturn(new AuditEventSummary(receipt,issued,null,AuditActorType.SYSTEM,
                "commerce","GRANT_CREATED","GRANT",grant.toString(),AuditOutcome.SUCCESS,null));
        var edge = read(TraceChain.Direction.FORWARD,TraceChain.Kind.GRANT).required("edges").required(0);
        assertThat(edge.required("evidenceId").asText()).isEqualTo(receipt.toString());
        assertThat(edge.path("evidenceOccurredAt").asText()).isEqualTo(issued.toString());
    }

    @Test void structuralPaymentAttemptHasNoBorrowedTimestamp() {
        UUID attempt = UUID.randomUUID();
        when(money.freeOrder(order)).thenReturn(Optional.of(false));
        when(money.paymentsForOrder(order,null,11)).thenReturn(List.of(attempt));
        var edge = read(TraceChain.Direction.REVERSE,TraceChain.Kind.PAYMENT_ATTEMPT).required("edges").required(0);
        assertThat(edge.required("evidenceId").asText()).isEqualTo(attempt.toString());
        assertThat(edge.has("evidenceOccurredAt")).isFalse();
    }
}
