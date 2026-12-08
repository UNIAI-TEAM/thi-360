package vn.unicom.thi360.commerce.entitlement.extension;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/** Evaluate a source-owner attestation; an incident ticket alone supplies none of these facts. */
public final class OutageExtensionPolicy {
    public record Interruption(UUID incidentId, UUID affectedScope, Instant lostAt, Instant restoredAt,
                               boolean confirmedPlatformFault) {}

    public sealed interface Window permits Limited, Unbounded, Unverified {}
    public record Unbounded() implements Window {}
    public record Unverified() implements Window {}

    /** Effective expiry at loss and current effective expiry may include prior committed adjustments. */
    public record Limited(UUID originalSourceId, long revision, UUID scope, Instant activeFrom,
                          Instant exclusiveAtLoss, Instant currentExclusive, boolean revoked, int unused)
            implements Window {}

    public enum Reason { INSUFFICIENT_EVIDENCE, OTHER_CAUSE, BELOW_THRESHOLD, UNBOUNDED, OTHER_SCOPE,
                         NOT_ACTIVE_AT_LOSS, REVOKED, NO_UNUSED_ATTEMPTS }
    public sealed interface Decision permits Adjustment, Unchanged {}
    public record Unchanged(Reason reason) implements Decision {}
    public record Adjustment(UUID incidentId, UUID sourceId, long sourceRevision, Instant lostAt,
                             Instant restoredAt, Instant previousExclusive, Instant newExclusive)
            implements Decision {}

    public static Decision assess(Interruption event, Window source, Instant asOf) {
        if (event == null || asOf == null || event.incidentId() == null || event.affectedScope() == null
                || event.lostAt() == null || event.restoredAt() == null || event.restoredAt().isAfter(asOf)
                || event.restoredAt().isBefore(event.lostAt())) return keep(Reason.INSUFFICIENT_EVIDENCE);
        if (!event.confirmedPlatformFault()) return keep(Reason.OTHER_CAUSE);
        Duration lost = Duration.between(event.lostAt(), event.restoredAt());
        if (lost.compareTo(Duration.ofHours(48)) < 0) return keep(Reason.BELOW_THRESHOLD);
        if (source instanceof Unbounded) return keep(Reason.UNBOUNDED);
        if (!(source instanceof Limited s) || s.originalSourceId() == null || s.revision() < 0
                || s.scope() == null || s.activeFrom() == null || s.exclusiveAtLoss() == null
                || s.currentExclusive() == null || s.unused() < 0) return keep(Reason.INSUFFICIENT_EVIDENCE);
        if (!s.scope().equals(event.affectedScope())) return keep(Reason.OTHER_SCOPE);
        if (s.activeFrom().isAfter(event.lostAt()) || !event.lostAt().isBefore(s.exclusiveAtLoss()))
            return keep(Reason.NOT_ACTIVE_AT_LOSS);
        if (s.revoked()) return keep(Reason.REVOKED);
        if (s.unused() == 0) return keep(Reason.NO_UNUSED_ATTEMPTS);
        return new Adjustment(event.incidentId(), s.originalSourceId(), s.revision(), event.lostAt(),
                event.restoredAt(), s.currentExclusive(), s.currentExclusive().plus(lost));
    }

    private static Unchanged keep(Reason reason) { return new Unchanged(reason); }
    private OutageExtensionPolicy() {}
}
