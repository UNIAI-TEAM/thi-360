package vn.unicom.thi360.commerce.entitlement.application;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.commerce.classassignment.application.AssignmentStartWindowSource.Window;
import vn.unicom.thi360.commerce.entitlement.domain.Entitlement;
import vn.unicom.thi360.commerce.entitlement.domain.EntitlementGrant;
import vn.unicom.thi360.commerce.entitlement.domain.EntitlementSource;
import vn.unicom.thi360.commerce.entitlement.domain.GrantBenefits;
import vn.unicom.thi360.commerce.entitlement.domain.EntitlementUsage;
import vn.unicom.thi360.commerce.entitlement.domain.UsageState;
import vn.unicom.thi360.commerce.entitlement.infrastructure.EntitlementGrantRepository;
import vn.unicom.thi360.commerce.entitlement.infrastructure.EntitlementRepository;
import vn.unicom.thi360.commerce.entitlement.infrastructure.EntitlementUsageRepository;
import vn.unicom.thi360.commerce.spi.CompensationResult;
import vn.unicom.thi360.commerce.spi.EntitlementBenefits;
import vn.unicom.thi360.commerce.spi.EntitlementDescription;
import vn.unicom.thi360.commerce.spi.EntitlementPort;
import vn.unicom.thi360.shared.api.ConflictException;
import vn.unicom.thi360.shared.api.NotFoundException;
import vn.unicom.thi360.shared.ids.Ids;

/**
 * Commerce side of {@link EntitlementPort} (TM 8.5, LT 5.1, LT 12; AD-8 rules in the port's javadoc).
 *
 * <p>Every write takes the {@code entitlement} row lock first and the {@code entitlement_grant} row second
 * (plan B2), and changes the grant and the entitlement counters in step. Each call joins the transaction of the
 * attempt module, or opens its own when there is none.
 */
@Service
public class EntitlementPortImpl implements EntitlementPort {

    static final String ERROR_NO_ATTEMPTS_LEFT = "NO_ATTEMPTS_LEFT";
    static final String ERROR_GRANT_REFUNDED = "GRANT_REFUNDED";
    static final String ERROR_ALREADY_COMPENSATED = "ALREADY_COMPENSATED";

    private final EntitlementRowLocker locker;
    private final EntitlementRepository entitlementRepository;
    private final EntitlementGrantRepository grantRepository;
    private final EntitlementUsageRepository usageRepository;
    private final EntitlementDescriptionQuery descriptionQuery;
    private final GrantStartWindowResolver startWindowResolver;
    private final Clock clock;

    public EntitlementPortImpl(
            EntitlementRowLocker locker,
            EntitlementRepository entitlementRepository,
            EntitlementGrantRepository grantRepository,
            EntitlementUsageRepository usageRepository,
            EntitlementDescriptionQuery descriptionQuery,
            GrantStartWindowResolver startWindowResolver,
            Clock clock) {
        this.locker = locker;
        this.entitlementRepository = entitlementRepository;
        this.grantRepository = grantRepository;
        this.usageRepository = usageRepository;
        this.descriptionQuery = descriptionQuery;
        this.startWindowResolver = startWindowResolver;
        this.clock = clock;
    }

    @Override
    @Transactional(readOnly = true)
    public EntitlementDescription describe(UUID userId, UUID entitlementId) {
        return descriptionQuery.find(userId, entitlementId)
                .orElseThrow(() -> new NotFoundException("NOT_FOUND", null));
    }

    @Override
    @Transactional
    public EntitlementBenefits reserve(UUID userId, UUID entitlementId, UUID attemptId) {
        return reserveNext(userId, entitlementId, attemptId, null, false);
    }

    @Override
    @Transactional
    public EntitlementBenefits reservePrepared(UUID userId, UUID entitlementId, UUID attemptId, String preparationToken) {
        return reserveNext(userId, entitlementId, attemptId, preparationToken, true);
    }

    private EntitlementBenefits reserveNext(UUID userId, UUID entitlementId, UUID attemptId, String preparationToken,
            boolean startCommand) {
        // Ownership is checked without loading the row, so the entity read after the lock is fresh.
        if (!entitlementRepository.existsByIdAndUserId(entitlementId, userId)) {
            throw new NotFoundException("NOT_FOUND", null);
        }
        Entitlement entitlement = locker.lockById(entitlementId);

        EntitlementUsage existing = usageRepository.findByAttemptId(attemptId).orElse(null);
        if (existing != null) {
            return replayReservation(existing, entitlement);
        }

        var next = descriptionQuery.reservation(userId, entitlementId, preparationToken)
                .orElseThrow(() -> new ConflictException(ERROR_NO_ATTEMPTS_LEFT));
        if (startCommand && preparationToken == null && next.preparationRequired()) {
            // Client cũ không gửi dấu: từ chối trước khi giữ lượt.
            throw new ConflictException("PREPARATION_STALE");
        }
        EntitlementGrant grant = grantRepository.lockWithAttemptsLeft(entitlementId, next.grantId())
                .orElseThrow(() -> new ConflictException(ERROR_NO_ATTEMPTS_LEFT));
        Instant now = clock.instant();
        grant.reserveOne();
        entitlement.reserveOne(now);
        usageRepository.saveAndFlush(new EntitlementUsage(Ids.newId(), grant.getId(), attemptId, now));
        return benefitsOf(grant);
    }

    @Override
    @Transactional
    public void confirmUse(UUID attemptId) {
        UUID grantId = usageRepository.findGrantIdByAttemptId(attemptId)
                .orElseThrow(() -> new NotFoundException("NOT_FOUND", null));
        Locked locked = lockUsage(grantId, attemptId);
        if (locked.usage().getState() != UsageState.RESERVED) {
            return;
        }
        Instant now = clock.instant();
        locked.grant().confirmOne();
        locked.entitlement().confirmOne(now);
        locked.usage().markUsed(now);
    }

    @Override
    @Transactional
    public void release(UUID attemptId) {
        UUID grantId = usageRepository.findGrantIdByAttemptId(attemptId).orElse(null);
        if (grantId == null) {
            return;
        }
        Locked locked = lockUsage(grantId, attemptId);
        if (locked.usage().getState() != UsageState.RESERVED) {
            return;
        }
        Instant now = clock.instant();
        if (locked.grant().isRefunded()) {
            locked.grant().releaseOneToRevoked();
            locked.entitlement().releaseOneToRevoked(now);
        } else {
            locked.grant().releaseOne();
            locked.entitlement().releaseOne(now);
        }
        locked.usage().markReleased(now);
    }

    @Override
    @Transactional(readOnly = true)
    public EntitlementBenefits benefitsOf(UUID attemptId) {
        UUID grantId = usageRepository.findGrantIdByAttemptId(attemptId)
                .orElseThrow(() -> new NotFoundException("NOT_FOUND", null));
        return benefitsOf(grantRepository.findById(grantId)
                .orElseThrow(() -> new NotFoundException("NOT_FOUND", null)));
    }

    @Override
    @Transactional
    public CompensationResult compensate(UUID attemptId, UUID adminId, String reason) {
        UUID grantId = usageRepository.findGrantIdByAttemptId(attemptId)
                .orElseThrow(() -> new NotFoundException("NOT_FOUND", null));
        UUID entitlementId = grantRepository.findEntitlementIdById(grantId)
                .orElseThrow(() -> new NotFoundException("NOT_FOUND", null));
        Entitlement entitlement = locker.lockById(entitlementId);
        if (grantRepository.findByCompensationAttemptId(attemptId).isPresent()) {
            throw new ConflictException(ERROR_ALREADY_COMPENSATED);
        }
        EntitlementGrant source = grantRepository.lockById(grantId)
                .orElseThrow(() -> new NotFoundException("NOT_FOUND", null));
        if (source.isRefunded()) {
            throw new ConflictException(ERROR_GRANT_REFUNDED);
        }
        Instant now = clock.instant();
        EntitlementGrant compensation = EntitlementGrant.compensation(
                Ids.newId(), source, attemptId, now, String.valueOf(adminId), reason);
        grantRepository.saveAndFlush(compensation);
        entitlement.addAttempts(compensation.getAttempts(), now);
        return new CompensationResult(entitlement.getId(), compensation.getId());
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<PreparableGrant> preparableGrant(UUID owner, UUID examId) {
        if (owner == null || examId == null) {
            return Optional.empty();
        }
        List<Entitlement> matching = entitlementRepository.findByUserIdOrderByCreatedAtAscIdAsc(owner).stream()
                .filter(e -> examId.equals(e.getExamId()))
                .toList();
        if (matching.isEmpty()) {
            return Optional.empty();
        }
        Map<UUID, GrantStartWindowResolver.Selection> selections = startWindowResolver.selections(
                owner, matching.stream().map(Entitlement::getId).toList());
        return pickPreparable(matching, selections);
    }

    @Override
    @Transactional(readOnly = true)
    public List<PreparableGrant> preparableGrants(UUID owner) {
        if (owner == null) {
            return List.of();
        }
        List<Entitlement> entitlements = entitlementRepository.findByUserIdOrderByCreatedAtAscIdAsc(owner);
        if (entitlements.isEmpty()) {
            return List.of();
        }
        Map<UUID, GrantStartWindowResolver.Selection> selections = startWindowResolver.selections(
                owner, entitlements.stream().map(Entitlement::getId).toList());
        Map<UUID, List<Entitlement>> byExam = new LinkedHashMap<>();
        for (Entitlement entitlement : entitlements) {
            byExam.computeIfAbsent(entitlement.getExamId(), ignored -> new ArrayList<>()).add(entitlement);
        }
        List<PreparableGrant> result = new ArrayList<>();
        for (List<Entitlement> group : byExam.values()) {
            pickPreparable(group, selections).ifPresent(result::add);
        }
        return List.copyOf(result);
    }

    private static Optional<PreparableGrant> pickPreparable(
            List<Entitlement> group, Map<UUID, GrantStartWindowResolver.Selection> selections) {
        record CandidateEntry(
                Entitlement entitlement,
                GrantStartWindowResolver.Selection selection,
                GrantStartWindowResolver.Candidate next) {}

        Comparator<CandidateEntry> order = Comparator
                .comparingInt((CandidateEntry e) -> e.entitlement().getSource() == EntitlementSource.CLASS ? 0 : 1)
                .thenComparing(e -> deadlineOf(e.next()), Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(e -> e.next().grantedAt(), Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(e -> e.entitlement().getId());

        return group.stream()
                .map(entitlement -> {
                    GrantStartWindowResolver.Selection selection = selections.get(entitlement.getId());
                    GrantStartWindowResolver.Candidate next = selection == null ? null : selection.first();
                    return next == null || selection.attemptsLeft() <= 0
                            ? null
                            : new CandidateEntry(entitlement, selection, next);
                })
                .filter(entry -> entry != null)
                .min(order)
                .map(entry -> new PreparableGrant(
                        entry.entitlement().getId(),
                        entry.next().id(),
                        entry.entitlement().getExamId(),
                        entry.next().options(),
                        entry.selection().attemptsLeft(),
                        deadlineOf(entry.next())));
    }

    private static Instant deadlineOf(GrantStartWindowResolver.Candidate candidate) {
        if (candidate != null && candidate.window() instanceof Window.Until until) {
            return until.exclusive();
        }
        return null;
    }

    /**
     * A repeated {@code reserve} returns the reservation it already made, whatever state that reservation is in
     * now: it changes no count (AD-8). An attempt id that belongs to another entitlement is a caller error and a
     * plain conflict. AT-1 uses a fresh attempt id to reserve the slot of a released attempt again.
     */
    private EntitlementBenefits replayReservation(EntitlementUsage usage, Entitlement entitlement) {
        EntitlementGrant grant = grantRepository.findById(usage.getGrantId())
                .orElseThrow(() -> new NotFoundException("NOT_FOUND", null));
        if (!grant.getEntitlementId().equals(entitlement.getId())) {
            throw new ConflictException("CONFLICT");
        }
        return benefitsOf(grant);
    }

    /** Locks entitlement, grant and usage of an attempt in the plan B2 order. */
    private Locked lockUsage(UUID grantId, UUID attemptId) {
        UUID entitlementId = grantRepository.findEntitlementIdById(grantId)
                .orElseThrow(() -> new NotFoundException("NOT_FOUND", null));
        Entitlement entitlement = locker.lockById(entitlementId);
        EntitlementGrant grant = grantRepository.lockById(grantId)
                .orElseThrow(() -> new NotFoundException("NOT_FOUND", null));
        EntitlementUsage usage = usageRepository.lockByAttemptId(attemptId)
                .orElseThrow(() -> new NotFoundException("NOT_FOUND", null));
        return new Locked(entitlement, grant, usage);
    }

    private static EntitlementBenefits benefitsOf(EntitlementGrant grant) {
        return new EntitlementBenefits(
                grant.getId(),
                grant.getExamId(),
                GrantBenefits.fromSource(grant.getBenefits()).toMap(),
                grant.getOptionCodes(),
                grant.getExamVersionNo());
    }

    private record Locked(Entitlement entitlement, EntitlementGrant grant, EntitlementUsage usage) {
    }
}
