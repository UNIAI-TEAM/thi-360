package vn.unicom.thi360.audit.trace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.audit.spi.AuditActorType;
import vn.unicom.thi360.audit.spi.AuditOutcome;
import vn.unicom.thi360.commerce.tracefeed.spi.CommittedUsageFeed;
import vn.unicom.thi360.commerce.tracefeed.spi.MoneyTraceFeed;

class GrantIssuanceEvidenceTests {
    final DirectAuditReader audit = mock(DirectAuditReader.class);
    final DirectAuditStore store = mock(DirectAuditStore.class);
    final CommittedUsageFeed grants = mock(CommittedUsageFeed.class);
    final MoneyTraceFeed money = mock(MoneyTraceFeed.class);
    final GrantIssuanceEvidenceReader reader = new GrantIssuanceEvidenceReader(audit, store, grants, money);
    final UUID event = UUID.randomUUID(), grant = UUID.randomUUID(), payment = UUID.randomUUID(), order = UUID.randomUUID();
    final Instant at = Instant.parse("2026-12-01T12:00:00Z");

    void origin(String action) {
        when(audit.detail(event)).thenReturn(new AuditEventSummary(event, at, null, AuditActorType.SYSTEM, "commerce",
                action, "GRANT", grant.toString(), AuditOutcome.SUCCESS, null));
    }

    @Test
    void anOldGrantDoesNotDiscoverACandidateThroughItsCurrentOrder() {
        origin("GRANT_CREATED");
        when(store.recordedIssuance(event, grant, at)).thenReturn(Optional.empty());
        assertThat(reader.forEvent(event)).isEqualTo(new GrantIssuanceEvidenceReader.Result.MissingSource());
        verifyNoInteractions(grants, money);
    }

    @Test
    void restoreIsNotIssuanceEvidence() {
        origin("GRANT_RESTORED");
        assertThat(reader.forEvent(event)).isEqualTo(new GrantIssuanceEvidenceReader.Result.NotApplicable());
        verifyNoInteractions(store, grants, money);
    }

    @Test
    void anInvisibleGrantOrderStopsBeforeReadingThePayment() {
        origin("GRANT_CREATED");
        when(store.recordedIssuance(event, grant, at)).thenReturn(Optional.of(new DirectAuditStore.IssuanceKeys(payment, order)));
        assertThat(reader.forEvent(event)).isEqualTo(new GrantIssuanceEvidenceReader.Result.Restricted());
        verifyNoInteractions(money);
    }

    @Test
    void bothAuthorizedBindingsMustMatchTheRecordedIssuance() {
        origin("GRANT_CREATED");
        when(store.recordedIssuance(event, grant, at)).thenReturn(Optional.of(new DirectAuditStore.IssuanceKeys(payment, order)));
        when(grants.purchaseOrder(grant)).thenReturn(Optional.of(order));
        when(money.orderOfPayment(payment)).thenReturn(Optional.empty()).thenReturn(Optional.of(UUID.randomUUID()))
                .thenReturn(Optional.of(order));
        assertThat(reader.forEvent(event)).isEqualTo(new GrantIssuanceEvidenceReader.Result.Restricted());
        assertThat(reader.forEvent(event)).isEqualTo(new GrantIssuanceEvidenceReader.Result.MissingSource());
        assertThat(reader.forEvent(event)).isEqualTo(new GrantIssuanceEvidenceReader.Result.Present(event, grant, payment, order, at));
    }
}
