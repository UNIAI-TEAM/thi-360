package vn.unicom.thi360.identity.push.application;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.identity.push.domain.PushDevice;
import vn.unicom.thi360.identity.push.domain.PushDeviceInactiveReason;
import vn.unicom.thi360.identity.push.infrastructure.PushDeviceJdbcRepository;
import vn.unicom.thi360.identity.push.infrastructure.PushDeviceJdbcRepository.DeviceOwner;
import vn.unicom.thi360.identity.push.infrastructure.PushDeviceJdbcRepository.DeviceWithAccount;
import vn.unicom.thi360.identity.push.infrastructure.PushDeviceLocks;
import vn.unicom.thi360.identity.spi.Delivery;
import vn.unicom.thi360.identity.spi.Delivery.UndeliverableReason;
import vn.unicom.thi360.identity.spi.PushDeviceDirectory;
import vn.unicom.thi360.identity.spi.PushTarget;
import vn.unicom.thi360.identity.spi.RegistrationRef;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.shared.security.SessionStore;
import vn.unicom.thi360.shared.security.SessionStore.SessionRef;

@Service
public class PushDeviceDirectoryAdapter implements PushDeviceDirectory {

    private final PushDeviceJdbcRepository repository;
    private final PushDeviceLocks locks;
    private final PushDeviceService pushDeviceService;
    private final SessionStore sessionStore;
    private final TransactionTemplate requiresNewTx;
    private final Clock clock;

    public PushDeviceDirectoryAdapter(
            PushDeviceJdbcRepository repository,
            PushDeviceLocks locks,
            PushDeviceService pushDeviceService,
            SessionStore sessionStore,
            PlatformTransactionManager transactionManager,
            Clock clock) {
        this.repository = Objects.requireNonNull(repository);
        this.locks = Objects.requireNonNull(locks);
        this.pushDeviceService = Objects.requireNonNull(pushDeviceService);
        this.sessionStore = Objects.requireNonNull(sessionStore);
        this.requiresNewTx = new TransactionTemplate(Objects.requireNonNull(transactionManager));
        this.requiresNewTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.clock = Objects.requireNonNull(clock);
    }

    @Override
    @Transactional(readOnly = true)
    public List<PushTarget> activeTargets(Collection<UUID> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return List.of();
        }
        Set<UUID> distinct = new LinkedHashSet<>();
        for (UUID id : userIds) {
            if (id != null) {
                distinct.add(id);
            }
        }
        if (distinct.isEmpty()) {
            return List.of();
        }
        return repository.findActiveTargetsByUserIds(distinct);
    }

    @Override
    @Transactional
    public Map<RegistrationRef, Delivery> resolveForSend(Collection<RegistrationRef> refs) {
        if (refs == null || refs.isEmpty()) {
            return Map.of();
        }
        List<RegistrationRef> distinctRefs = new ArrayList<>();
        Set<RegistrationRef> seenRefs = new LinkedHashSet<>();
        Set<UUID> registrationIds = new LinkedHashSet<>();
        for (RegistrationRef ref : refs) {
            if (ref != null && seenRefs.add(ref)) {
                distinctRefs.add(ref);
                registrationIds.add(ref.registrationId());
            }
        }
        if (distinctRefs.isEmpty()) {
            return Map.of();
        }

        Map<UUID, DeviceWithAccount> byId = new HashMap<>();
        for (DeviceWithAccount row : repository.resolveWithAccountForShare(registrationIds)) {
            byId.put(row.device().getId(), row);
        }

        Map<RegistrationRef, Delivery> result = new LinkedHashMap<>();
        List<RegistrationRef> sessionCandidates = new ArrayList<>();
        List<SessionRef> sessionRefsToCheck = new ArrayList<>();

        for (RegistrationRef ref : distinctRefs) {
            DeviceWithAccount entry = byId.get(ref.registrationId());
            if (entry == null || entry.device().getRegistrationVersion() != ref.registrationVersion()) {
                result.put(ref, new Delivery.Undeliverable(UndeliverableReason.REGISTRATION_CHANGED));
                continue;
            }
            PushDevice device = entry.device();
            if (!device.isActive()) {
                result.put(ref, new Delivery.Undeliverable(mapInactiveReason(device.getInactiveReason())));
                continue;
            }
            if (!entry.accountActive()) {
                result.put(ref, new Delivery.Undeliverable(UndeliverableReason.ACCOUNT_INACTIVE));
                continue;
            }
            sessionCandidates.add(ref);
            sessionRefsToCheck.add(new SessionRef(device.getSessionId(), device.getUserId(), Realm.APP));
        }

        if (!sessionCandidates.isEmpty()) {
            Set<SessionRef> live = sessionStore.liveSessions(sessionRefsToCheck);
            for (int i = 0; i < sessionCandidates.size(); i++) {
                RegistrationRef ref = sessionCandidates.get(i);
                SessionRef sessionRef = sessionRefsToCheck.get(i);
                DeviceWithAccount entry = byId.get(ref.registrationId());
                if (!live.contains(sessionRef)) {
                    result.put(ref, new Delivery.Undeliverable(UndeliverableReason.SESSION_ENDED));
                } else {
                    PushDevice d = entry.device();
                    result.put(ref, new Delivery.Deliverable(
                            d.getToken(),
                            d.getPlatform(),
                            d.getApnsEnvironment(),
                            entry.preferredLocale()));
                }
            }
        }
        return Map.copyOf(result);
    }

    @Override
    @Transactional
    public void invalidateRejectedToken(RegistrationRef ref) {
        Objects.requireNonNull(ref, "ref must not be null");
        Optional<PushDevice> locked = repository.lockActiveMatchingVersionForUpdate(
                ref.registrationId(), ref.registrationVersion());
        if (locked.isEmpty()) {
            return;
        }
        PushDevice row = locked.get();
        repository.markInactive(row.getId(), PushDeviceInactiveReason.TOKEN_INVALID, Instant.now(clock));
        pushDeviceService.recordDeviceAudit(
                PushDeviceService.ACTION_INVALIDATED,
                row.getId(),
                row.getInstallationId(),
                row.getPlatform(),
                row.getRegistrationVersion(),
                PushDeviceInactiveReason.TOKEN_INVALID);
    }

    @Override
    public void invalidateIfSessionEnded(Collection<RegistrationRef> refs) {
        if (refs == null || refs.isEmpty()) {
            return;
        }
        Map<UUID, Set<Integer>> requestedVersionsById = new LinkedHashMap<>();
        for (RegistrationRef ref : refs) {
            if (ref != null) {
                requestedVersionsById
                        .computeIfAbsent(ref.registrationId(), ignored -> new LinkedHashSet<>())
                        .add(ref.registrationVersion());
            }
        }
        if (requestedVersionsById.isEmpty()) {
            return;
        }

        requiresNewTx.executeWithoutResult(status -> {
            List<DeviceOwner> owners = repository.findOwnersByIds(requestedVersionsById.keySet());
            if (owners.isEmpty()) {
                return;
            }
            TreeSet<UUID> sortedUserIds = new TreeSet<>(Comparator.naturalOrder());
            for (DeviceOwner owner : owners) {
                sortedUserIds.add(owner.userId());
            }
            for (UUID userId : sortedUserIds) {
                locks.lockUser(userId);
            }

            List<PushDevice> lockedRows = repository.lockByIdsOrderedById(requestedVersionsById.keySet());
            List<PushDevice> candidates = new ArrayList<>();
            List<SessionRef> sessionRefs = new ArrayList<>();
            for (PushDevice row : lockedRows) {
                Set<Integer> expectedVersions = requestedVersionsById.get(row.getId());
                if (row.isActive()
                        && expectedVersions != null
                        && expectedVersions.contains(row.getRegistrationVersion())
                        && sortedUserIds.contains(row.getUserId())) {
                    candidates.add(row);
                    sessionRefs.add(new SessionRef(row.getSessionId(), row.getUserId(), Realm.APP));
                }
            }
            if (candidates.isEmpty()) {
                return;
            }

            Set<SessionRef> live = sessionStore.liveSessions(sessionRefs);
            Instant now = Instant.now(clock);
            for (int i = 0; i < candidates.size(); i++) {
                PushDevice row = candidates.get(i);
                if (!live.contains(sessionRefs.get(i))) {
                    repository.markInactive(row.getId(), PushDeviceInactiveReason.SESSION_ENDED, now);
                    pushDeviceService.recordDeviceAudit(
                            PushDeviceService.ACTION_INVALIDATED,
                            row.getId(),
                            row.getInstallationId(),
                            row.getPlatform(),
                            row.getRegistrationVersion(),
                            PushDeviceInactiveReason.SESSION_ENDED);
                }
            }
        });
    }

    private static UndeliverableReason mapInactiveReason(PushDeviceInactiveReason reason) {
        if (reason == null) {
            return UndeliverableReason.REGISTRATION_INACTIVE;
        }
        return switch (reason) {
            case ACCOUNT_LOCKED, ACCOUNT_DELETED -> UndeliverableReason.ACCOUNT_INACTIVE;
            case LOGOUT, SESSION_ENDED -> UndeliverableReason.SESSION_ENDED;
            case UNREGISTERED, TOKEN_INVALID, TOKEN_MOVED -> UndeliverableReason.REGISTRATION_INACTIVE;
        };
    }
}
