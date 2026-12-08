package vn.unicom.thi360.attempt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.commerce.classassignment.application.AssignmentStartWindowSource.Window;
import vn.unicom.thi360.commerce.entitlement.application.GrantPreparationToken;
import vn.unicom.thi360.commerce.entitlement.application.GrantStartWindowResolver;
import vn.unicom.thi360.commerce.entitlement.application.GrantStartWindowResolver.Candidate;
import vn.unicom.thi360.commerce.entitlement.application.GrantStartWindowResolver.Selection;
import vn.unicom.thi360.commerce.entitlement.application.EntitlementDescriptionQuery;
import vn.unicom.thi360.commerce.spi.GrantSource;
import vn.unicom.thi360.shared.security.CtxProperties;

/** Khi nào lệnh Bắt đầu cần dấu chuẩn bị, và báo đúng lỗi khi hết lượt. */
class PreparedReservationRuleTest {
    private static final Instant NOW = Instant.parse("2026-12-08T03:00:00Z");
    private final UUID owner = UUID.randomUUID();
    private final UUID entitlement = UUID.randomUUID();
    private final GrantStartWindowResolver resolver = mock(GrantStartWindowResolver.class);
    private final GrantPreparationToken tokens = new GrantPreparationToken(
            new CtxProperties("synthetic-prepare-token-test-key-only", Duration.ofMinutes(5)),
            Clock.fixed(NOW, ZoneOffset.UTC));
    private final EntitlementDescriptionQuery query = new EntitlementDescriptionQuery(resolver, tokens);

    @Test
    void oldClientWithoutTokenStartsWhenAllOpenGrantsTakeTheSamePath() {
        // Lần mua đầu đã dùng hết, lần mua sau và lần cấp bù vô hạn, cùng đường thi.
        select(purchase(0, "CS"), purchase(1, "CS"), grant(GrantSource.COMPENSATION, 1, new Window.Unbounded(), "CS"));
        var reservation = query.reservation(owner, entitlement, null).orElseThrow();
        assertThat(reservation.preparationRequired()).isFalse();
    }

    @Test
    void oldClientWithoutTokenMustPrepareWhenAnotherOpenGrantTakesADifferentPath() {
        select(purchase(1, "CS"), purchase(1, "ICT"));
        assertThat(query.reservation(owner, entitlement, null).orElseThrow().preparationRequired()).isTrue();
    }

    @Test
    void oldClientWithoutTokenMustPrepareWhenAnOpenGrantHasADeadline() {
        select(purchase(1, "CS"), grant(GrantSource.CLASS, 1, new Window.Until(NOW.plusSeconds(600)), "CS"));
        assertThat(query.reservation(owner, entitlement, null).orElseThrow().preparationRequired()).isTrue();
    }

    @Test
    void noAttemptsLeftIsReportedEvenWithAPreparationToken() {
        Candidate used = purchase(1, "CS");
        String token = tokens.issue(owner, entitlement, used);
        select(purchase(0, "CS"));
        assertThat(query.reservation(owner, entitlement, token)).isEmpty();
    }

    private void select(Candidate... candidates) {
        var selection = new Selection(UUID.randomUUID(), new ArrayList<>(List.of(candidates)));
        when(resolver.selections(eq(owner), any())).thenReturn(Map.of(entitlement, selection));
    }

    private Candidate purchase(int eligible, String option) {
        return grant(GrantSource.PURCHASE, eligible, new Window.Unbounded(), option);
    }

    private Candidate grant(GrantSource source, int eligible, Window window, String option) {
        return new Candidate(UUID.randomUUID(), source, List.of(option), null, NOW, eligible, window);
    }
}
