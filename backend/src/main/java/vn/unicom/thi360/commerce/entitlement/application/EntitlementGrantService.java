package vn.unicom.thi360.commerce.entitlement.application;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.commerce.entitlement.domain.Entitlement;
import vn.unicom.thi360.audit.spi.AuditEvent;
import vn.unicom.thi360.audit.spi.AuditRecorder;
import vn.unicom.thi360.commerce.entitlement.domain.EntitlementGrant;
import vn.unicom.thi360.commerce.entitlement.infrastructure.EntitlementGrantRepository;
import vn.unicom.thi360.commerce.entitlement.infrastructure.EntitlementGrantRepository.LineGrantRef;
import vn.unicom.thi360.shared.api.ConflictException;
import vn.unicom.thi360.shared.api.NotFoundException;
import vn.unicom.thi360.shared.ids.Ids;

/**
 * Writes grants for the other commerce tasks (plan B1: not part of {@code commerce.spi}).
 * {@link #grantForOrder} is called by fulfillment (CM-3a, CM-6), {@link #revokeUnused} by refunds (CM-5).
 * Both join the caller's transaction, or open their own when there is none.
 */
@Service
public class EntitlementGrantService {

    static final String GRANTED_BY_SYSTEM = "SYSTEM";

    /** Matches PostgreSQL {@code uuid} ASC ordering (unsigned 128-bit big-endian) for lock ordering (B3). */
    public static final Comparator<UUID> UNSIGNED_UUID_ORDER = (a, b) -> {
        int msb = Long.compareUnsigned(a.getMostSignificantBits(), b.getMostSignificantBits());
        return msb != 0 ? msb : Long.compareUnsigned(a.getLeastSignificantBits(), b.getLeastSignificantBits());
    };

    private final EntitlementRowLocker locker;
    private final EntitlementGrantRepository grantRepository;
    private final Clock clock;
    private final AuditRecorder auditRecorder;

    public EntitlementGrantService(
            EntitlementRowLocker locker, EntitlementGrantRepository grantRepository, Clock clock,
            AuditRecorder auditRecorder) {
        this.locker = locker;
        this.grantRepository = grantRepository;
        this.clock = clock;
        this.auditRecorder = auditRecorder;
    }

    /**
     * Grants every line of the order (TM 8.5 steps 2 and 3). All involved entitlements are locked first in
     * ascending unsigned {@code exam_id} order, then grants are inserted in arrival order (line position, exam_id)
     * so FIFO {@code seq} is deterministic without lock cycles (B3). A line whose {@code (order_line_id, exam_id)}
     * (or {@code (order_id, exam_id)} when unlinked) already has a grant is skipped as already granted.
     */
    @Transactional
    public GrantOrderResult grantForOrder(GrantOrderCommand command) {
        Set<UUID> distinctExams = new LinkedHashSet<>();
        for (GrantLine line : command.lines()) {
            distinctExams.add(line.examId());
        }
        List<UUID> sortedExamIds = distinctExams.stream()
                .sorted(UNSIGNED_UUID_ORDER)
                .toList();

        Map<UUID, Entitlement> entitlementsByExam = new HashMap<>(sortedExamIds.size() * 2);
        for (UUID examId : sortedExamIds) {
            entitlementsByExam.put(examId, locker.lockOrCreatePurchase(command.userId(), examId));
        }

        List<GrantOrderResult.Line> results = new ArrayList<>(command.lines().size());
        for (GrantLine line : command.lines()) {
            Entitlement entitlement = entitlementsByExam.get(line.examId());
            Optional<EntitlementGrant> existing = line.orderLineId() != null
                    ? grantRepository.findByOrderLineIdAndExamId(line.orderLineId(), line.examId())
                    : grantRepository.findByOrderIdAndExamId(command.orderId(), line.examId());
            if (existing.isPresent()) {
                if (!existing.get().getEntitlementId().equals(entitlement.getId())) {
                    throw new IllegalStateException("Order " + command.orderId() + " already granted exam "
                            + line.examId() + " to another entitlement than the one of user " + command.userId());
                }
                results.add(new GrantOrderResult.Line(
                        line.examId(), entitlement.getId(), existing.get().getId(), false));
                continue;
            }
            Instant now = clock.instant();
            EntitlementGrant grant = EntitlementGrant.purchase(
                    Ids.newId(), entitlement.getId(), command.orderId(), line.orderLineId(), command.orderCode(),
                    line.examId(), line.optionCodes(), line.attempts(), line.benefits(),
                    line.examVersionNo(), now, GRANTED_BY_SYSTEM);
            grantRepository.saveAndFlush(grant);
            entitlement.addAttempts(line.attempts(), now);
            results.add(new GrantOrderResult.Line(line.examId(), entitlement.getId(), grant.getId(), true));
        }
        return new GrantOrderResult(results);
    }

    /**
     * Refunds the grant (TM 9.4 step 6, C15): revokes the attempts neither used nor reserved and marks the grant
     * refunded, so a reserved attempt that is handed back later is revoked too and a compensation is refused.
     * Safe to repeat. Returns how many attempts this call revoked.
     */
    @Transactional
    public int revokeUnused(UUID grantId) {
        UUID entitlementId = grantRepository.findEntitlementIdById(grantId)
                .orElseThrow(() -> new NotFoundException("NOT_FOUND", null));
        Entitlement entitlement = locker.lockById(entitlementId);
        EntitlementGrant grant = grantRepository.lockById(grantId)
                .orElseThrow(() -> new NotFoundException("NOT_FOUND", null));
        Instant now = clock.instant();
        boolean firstClassRevocation = grant.getClassAssignmentId() != null && !grant.isRefunded();
        int revoked = grant.revokeUnused(now);
        if (revoked > 0) {
            entitlement.revoke(revoked, now);
        }
        if (firstClassRevocation) {
            auditRecorder.record(AuditEvent.builder("commerce", "CLASS_GRANT_REVOKED")
                    .target("GRANT", grantId.toString(), null)
                    .transition(grantId)
                    .reason("CLASS_ASSIGNMENT_REVOKED")
                    .after(Map.of("assignmentId", grant.getClassAssignmentId(), "entitlementId", entitlementId,
                            "examId", grant.getExamId(), "attempts", revoked))
                    .build());
        }
        return revoked;
    }

    public record LineGrantChange(UUID grantId, UUID entitlementId, UUID examId, int attempts) {
    }

    /**
     * Revokes {@code attemptsPerExam} unused attempts on every grant belonging to {@code orderLineId}
     * using B3 lock order: entitlements by unsigned {@code exam_id} ASC, then grants by {@code (exam_id, id)}.
     */
    @Transactional
    public List<LineGrantChange> revokeForLine(UUID orderLineId, int attemptsPerExam) {
        if (orderLineId == null || attemptsPerExam <= 0) {
            throw new IllegalArgumentException("orderLineId must be non-null and attemptsPerExam must be positive");
        }
        LockedLineGrants locked = lockLineGrants(orderLineId);
        if (locked.grants().isEmpty()) {
            throw new ConflictException("REFUND_UNITS_EXCEED_UNUSED");
        }
        for (EntitlementGrant grant : locked.grants()) {
            if (grant.isRefunded() || grant.attemptsLeft() < attemptsPerExam) {
                throw new ConflictException("REFUND_UNITS_EXCEED_UNUSED");
            }
        }
        Instant now = clock.instant();
        List<LineGrantChange> changes = new ArrayList<>(locked.grants().size());
        for (EntitlementGrant grant : locked.grants()) {
            grant.revoke(attemptsPerExam);
            locked.entitlementsById().get(grant.getEntitlementId()).revoke(attemptsPerExam, now);
            changes.add(new LineGrantChange(grant.getId(), grant.getEntitlementId(), grant.getExamId(), attemptsPerExam));
        }
        return List.copyOf(changes);
    }

    /**
     * Restores {@code attemptsPerExam} previously revoked attempts on every grant of {@code orderLineId}
     * using B3 lock order: entitlements by unsigned {@code exam_id} ASC, then grants by {@code (exam_id, id)}.
     */
    @Transactional
    public List<LineGrantChange> restoreForLine(UUID orderLineId, int attemptsPerExam) {
        if (orderLineId == null || attemptsPerExam <= 0) {
            throw new IllegalArgumentException("orderLineId must be non-null and attemptsPerExam must be positive");
        }
        LockedLineGrants locked = lockLineGrants(orderLineId);
        if (locked.grants().isEmpty()) {
            throw new IllegalStateException("No entitlement grants found for order line " + orderLineId);
        }
        for (EntitlementGrant grant : locked.grants()) {
            if (grant.isRefunded() || grant.getAttemptsRevoked() < attemptsPerExam) {
                throw new IllegalStateException("Grant " + grant.getId() + " cannot restore " + attemptsPerExam + " attempts");
            }
        }
        Instant now = clock.instant();
        List<LineGrantChange> changes = new ArrayList<>(locked.grants().size());
        for (EntitlementGrant grant : locked.grants()) {
            grant.restore(attemptsPerExam);
            locked.entitlementsById().get(grant.getEntitlementId()).restore(attemptsPerExam, now);
            changes.add(new LineGrantChange(grant.getId(), grant.getEntitlementId(), grant.getExamId(), attemptsPerExam));
        }
        return List.copyOf(changes);
    }

    private LockedLineGrants lockLineGrants(UUID orderLineId) {
        List<LineGrantRef> refs = grantRepository.findLineGrantRefs(orderLineId);
        if (refs.isEmpty()) {
            return new LockedLineGrants(Map.of(), List.of());
        }
        List<LineGrantRef> sortedRefs = refs.stream()
                .sorted(Comparator.comparing(LineGrantRef::examId, UNSIGNED_UUID_ORDER)
                        .thenComparing(LineGrantRef::entitlementId, UNSIGNED_UUID_ORDER))
                .toList();
        Map<UUID, Entitlement> entitlementsById = new HashMap<>(sortedRefs.size() * 2);
        for (LineGrantRef ref : sortedRefs) {
            if (!entitlementsById.containsKey(ref.entitlementId())) {
                entitlementsById.put(ref.entitlementId(), locker.lockById(ref.entitlementId()));
            }
        }
        List<EntitlementGrant> grants = grantRepository.lockByOrderLineIdOrderByExamIdAscIdAsc(orderLineId);
        return new LockedLineGrants(entitlementsById, grants);
    }

    private record LockedLineGrants(Map<UUID, Entitlement> entitlementsById, List<EntitlementGrant> grants) {
    }
}
