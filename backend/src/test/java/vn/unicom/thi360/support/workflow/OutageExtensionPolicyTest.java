package vn.unicom.thi360.support.workflow;

import static java.time.Duration.ofHours;
import static org.assertj.core.api.Assertions.assertThat;
import static vn.unicom.thi360.commerce.entitlement.extension.OutageExtensionPolicy.*;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class OutageExtensionPolicyTest {
    final UUID incident = UUID.randomUUID(), source = UUID.randomUUID(), scope = UUID.randomUUID();
    final Instant lost = Instant.parse("2026-12-10T09:30:00Z"), restored = lost.plus(ofHours(48));
    final Instant deadline = restored.plus(ofHours(12));
    final Interruption event = new Interruption(incident, scope, lost, restored, true);

    Limited grant(UUID team, Instant start, Instant expiry, boolean revoked, int unused) {
        return new Limited(source, 3, team, start, expiry, expiry, revoked, unused);
    }
    @Test void creditsActualElapsedTimeOnlyAtOrAboveTheThreshold() {
        var grant = grant(scope, lost, deadline, false, 1);
        var shorter = new Interruption(incident, scope, lost, restored.minusSeconds(60), true);
        assertThat(assess(shorter, grant, restored)).isEqualTo(new Unchanged(Reason.BELOW_THRESHOLD));
        assertThat(assess(event, grant, restored)).isEqualTo(new Adjustment(incident,source,3,lost,
                restored,deadline,deadline.plus(ofHours(48))));
        var longer = new Interruption(incident,scope,lost,restored.plusSeconds(65),true);
        assertThat(((Adjustment) assess(longer,grant,longer.restoredAt())).newExclusive())
                .isEqualTo(deadline.plus(ofHours(48)).plusSeconds(65));
    }
    @Test void requiresTheAffectedActiveOriginalSourceWithUnusedAttempts() {
        assertThat(assess(event,grant(scope,lost.minusSeconds(1),lost,false,1),restored))
                .isEqualTo(new Unchanged(Reason.NOT_ACTIVE_AT_LOSS));
        assertThat(assess(event,grant(scope,lost.plusSeconds(1),deadline,false,1),restored))
                .isEqualTo(new Unchanged(Reason.NOT_ACTIVE_AT_LOSS));
        assertThat(assess(event,grant(UUID.randomUUID(),lost,deadline,false,1),restored))
                .isEqualTo(new Unchanged(Reason.OTHER_SCOPE));
        assertThat(assess(event,grant(scope,lost,deadline,true,1),restored))
                .isEqualTo(new Unchanged(Reason.REVOKED));
        assertThat(assess(event,grant(scope,lost,deadline,false,0),restored))
                .isEqualTo(new Unchanged(Reason.NO_UNUSED_ATTEMPTS));
        assertThat(assess(event,new Unbounded(),restored)).isEqualTo(new Unchanged(Reason.UNBOUNDED));
        assertThat(assess(event,new Unverified(),restored)).isEqualTo(new Unchanged(Reason.INSUFFICIENT_EVIDENCE));
    }
}
