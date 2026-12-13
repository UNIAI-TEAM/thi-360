package vn.unicom.thi360.identity.push.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.audit.spi.AuditEvent;
import vn.unicom.thi360.audit.spi.AuditRecorder;
import vn.unicom.thi360.identity.push.domain.PushDevice;
import vn.unicom.thi360.identity.push.domain.PushDeviceInactiveReason;
import vn.unicom.thi360.identity.push.domain.PushDeviceTokens;
import vn.unicom.thi360.identity.push.infrastructure.PushDeviceJdbcRepository;
import vn.unicom.thi360.identity.push.infrastructure.PushDeviceLocks;
import vn.unicom.thi360.identity.spi.Delivery;
import vn.unicom.thi360.shared.api.ConflictException;
import vn.unicom.thi360.shared.api.UnauthenticatedException;
import vn.unicom.thi360.shared.ids.Ids;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.shared.security.SessionStore;
import vn.unicom.thi360.shared.security.SessionStore.SessionRef;
import vn.unicom.thi360.shared.web.AppMessages;

@Service
public class PushDeviceService {

    static final String AUDIT_MODULE = "IDENTITY";
    static final String AUDIT_TARGET_TYPE = "PUSH_DEVICE";
    static final String ACTION_REGISTERED = "PUSH_DEVICE_REGISTERED";
    static final String ACTION_UNREGISTERED = "PUSH_DEVICE_UNREGISTERED";
    static final String ACTION_INVALIDATED = "PUSH_DEVICE_INVALIDATED";

    private static final Duration MAX_PUT_AGE = Duration.ofSeconds(10);

    private final PushDeviceLocks locks;
    private final PushDeviceJdbcRepository repository;
    private final SessionStore sessionStore;
    private final AuditRecorder auditRecorder;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;
    private final AppMessages messages;

    public PushDeviceService(
            PushDeviceLocks locks,
            PushDeviceJdbcRepository repository,
            SessionStore sessionStore,
            AuditRecorder auditRecorder,
            PlatformTransactionManager transactionManager,
            Clock clock,
            AppMessages messages) {
        this.locks = Objects.requireNonNull(locks);
        this.repository = Objects.requireNonNull(repository);
        this.sessionStore = Objects.requireNonNull(sessionStore);
        this.auditRecorder = Objects.requireNonNull(auditRecorder);
        this.transactionTemplate = new TransactionTemplate(Objects.requireNonNull(transactionManager));
        this.clock = Objects.requireNonNull(clock);
        this.messages = Objects.requireNonNull(messages);
    }

    public record RegisterCommand(
            UUID userId,
            String sessionId,
            UUID installationId,
            long sequence,
            Delivery.Platform platform,
            String token,
            String apnsEnvironment,
            String appVersion,
            String appLocale,
            Instant receivedAt
    ) {
        public RegisterCommand {
            Objects.requireNonNull(userId, "userId must not be null");
            Objects.requireNonNull(sessionId, "sessionId must not be null");
            Objects.requireNonNull(installationId, "installationId must not be null");
            Objects.requireNonNull(platform, "platform must not be null");
            Objects.requireNonNull(token, "token must not be null");
            Objects.requireNonNull(receivedAt, "receivedAt must not be null");
        }

        @Override
        public String toString() {
            return "RegisterCommand[userId=" + userId
                    + ", installationId=" + installationId
                    + ", sequence=" + sequence
                    + ", platform=" + platform
                    + ", token=[REDACTED]"
                    + ", apnsEnvironment=" + apnsEnvironment
                    + ", appVersion=" + appVersion
                    + ", appLocale=" + appLocale + "]";
        }
    }

    @Transactional
    public int register(RegisterCommand command) {
        // Lock order prevents deadlocks with account lock/delete (FOR UPDATE -> push-user) and worker FOR SHARE.
        locks.lockPutGlobal();
        boolean accountActive = repository.lockAccountForShare(command.userId())
                .map(PushDeviceJdbcRepository.AccountState::active)
                .orElse(false);
        locks.lockUser(command.userId());

        if (!accountActive) {
            throw new UnauthenticatedException("SESSION_REVOKED", null);
        }
        SessionRef sessionRef = new SessionRef(command.sessionId(), command.userId(), Realm.APP);
        Set<SessionRef> live = sessionStore.liveSessions(List.of(sessionRef));
        if (!live.contains(sessionRef)) {
            throw new UnauthenticatedException("SESSION_REVOKED", null);
        }

        byte[] tokenDigest = PushDeviceTokens.sha256(command.token());
        List<PushDevice> lockedRows = repository.lockForPutOrderedById(command.installationId(), tokenDigest);

        PushDevice existingForInstallation = null;
        List<PushDevice> otherRowsWithDigest = new ArrayList<>();
        for (PushDevice row : lockedRows) {
            if (row.getInstallationId().equals(command.installationId())) {
                existingForInstallation = row;
            } else if (Arrays.equals(row.getTokenDigest(), tokenDigest)) {
                otherRowsWithDigest.add(row);
            }
        }

        // Exact replays are checked before the 10s P-16 age limit so clients recovering an unknown PUT still get its version.
        if (existingForInstallation != null) {
            if (existingForInstallation.getClientSequence() > command.sequence()) {
                throw staleException();
            }
            if (existingForInstallation.getClientSequence() == command.sequence()) {
                if (isExactReplay(existingForInstallation, command)) {
                    return existingForInstallation.getRegistrationVersion();
                }
                throw staleException();
            }
        }

        // P-16 age is measured after acquiring the global PUT lock so lock wait time counts toward the 10s bound.
        Instant now = Instant.now(clock);
        if (Duration.between(command.receivedAt(), now).compareTo(MAX_PUT_AGE) > 0) {
            throw staleException();
        }

        // Token-moved invariant (P-9 2c): an installation that lost digest X to another installation never reclaims X.
        if (existingForInstallation != null
                && !existingForInstallation.isActive()
                && existingForInstallation.getInactiveReason() == PushDeviceInactiveReason.TOKEN_MOVED
                && Arrays.equals(existingForInstallation.getTokenDigest(), tokenDigest)) {
            throw staleException();
        }

        for (PushDevice other : otherRowsWithDigest) {
            if (other.isActive() || other.getInactiveReason() != PushDeviceInactiveReason.TOKEN_MOVED) {
                repository.markInactive(other.getId(), PushDeviceInactiveReason.TOKEN_MOVED, now);
                if (other.isActive()) {
                    recordDeviceAudit(
                            ACTION_INVALIDATED,
                            other.getId(),
                            other.getInstallationId(),
                            other.getPlatform(),
                            other.getRegistrationVersion(),
                            PushDeviceInactiveReason.TOKEN_MOVED);
                }
            }
        }

        if (existingForInstallation == null) {
            UUID registrationId = Ids.newId();
            PushDevice created = new PushDevice(
                    registrationId,
                    command.installationId(),
                    command.userId(),
                    command.sessionId(),
                    command.platform(),
                    command.token(),
                    tokenDigest,
                    command.apnsEnvironment(),
                    command.appLocale(),
                    command.appVersion(),
                    1,
                    command.sequence(),
                    true,
                    null,
                    now,
                    now,
                    now);
            repository.insert(created);
            recordDeviceAudit(
                    ACTION_REGISTERED,
                    registrationId,
                    command.installationId(),
                    command.platform(),
                    1,
                    null);
            return 1;
        }

        if (isSameActiveRegistration(existingForInstallation, command)) {
            repository.refreshSameRegistration(
                    existingForInstallation.getId(),
                    command.sequence(),
                    command.appVersion(),
                    command.appLocale(),
                    now);
            return existingForInstallation.getRegistrationVersion();
        }

        int nextVersion = existingForInstallation.getRegistrationVersion() + 1;
        repository.updateWithNewVersion(
                existingForInstallation.getId(),
                command.userId(),
                command.sessionId(),
                command.platform(),
                command.token(),
                tokenDigest,
                command.apnsEnvironment(),
                command.appVersion(),
                command.appLocale(),
                nextVersion,
                command.sequence(),
                now);
        recordDeviceAudit(
                ACTION_REGISTERED,
                existingForInstallation.getId(),
                command.installationId(),
                command.platform(),
                nextVersion,
                null);
        return nextVersion;
    }

    @Transactional
    public void unregister(UUID userId, UUID installationId, int registrationVersion, long sequence) {
        locks.lockUser(userId);
        Optional<PushDevice> locked = repository.lockForUnregister(
                installationId, userId, registrationVersion, sequence);
        if (locked.isEmpty()) {
            return;
        }
        PushDevice row = locked.get();
        Instant now = Instant.now(clock);
        repository.markUnregistered(row.getId(), sequence, now);
        recordDeviceAudit(
                ACTION_UNREGISTERED,
                row.getId(),
                row.getInstallationId(),
                row.getPlatform(),
                row.getRegistrationVersion(),
                PushDeviceInactiveReason.UNREGISTERED);
    }

    public boolean rotateSession(UUID userId, String oldSid, String newSid, BooleanSupplier luaRotation) {
        if (Objects.equals(oldSid, newSid)) {
            return luaRotation.getAsBoolean();
        }
        Boolean rotated = transactionTemplate.execute(status -> {
            locks.lockUser(userId);
            List<PushDevice> activeRows = repository.lockActiveByUserAndSessionOrderedById(userId, oldSid);
            if (!activeRows.isEmpty()) {
                Instant now = Instant.now(clock);
                for (PushDevice row : activeRows) {
                    repository.updateSessionId(row.getId(), newSid, now);
                }
            }
            boolean ok = luaRotation.getAsBoolean();
            if (!ok) {
                status.setRollbackOnly();
            }
            return ok;
        });
        return Boolean.TRUE.equals(rotated);
    }

    @Transactional
    public void invalidateBySession(UUID userId, String sessionId) {
        if (userId == null || sessionId == null || sessionId.isBlank()) {
            return;
        }
        doInvalidateBySessions(userId, List.of(sessionId));
    }

    @Transactional
    public void invalidateBySessions(UUID userId, Collection<String> sessionIds) {
        if (userId == null || sessionIds == null || sessionIds.isEmpty()) {
            return;
        }
        List<String> validSids = sessionIds.stream()
                .filter(s -> s != null && !s.isBlank())
                .distinct()
                .toList();
        if (validSids.isEmpty()) {
            return;
        }
        doInvalidateBySessions(userId, validSids);
    }

    private void doInvalidateBySessions(UUID userId, List<String> validSids) {
        locks.lockUser(userId);
        List<PushDevice> activeRows = repository.lockActiveByUserAndSessionsOrderedById(userId, validSids);
        if (activeRows.isEmpty()) {
            return;
        }
        Instant now = Instant.now(clock);
        for (PushDevice row : activeRows) {
            repository.markInactive(row.getId(), PushDeviceInactiveReason.LOGOUT, now);
            recordDeviceAudit(
                    ACTION_INVALIDATED,
                    row.getId(),
                    row.getInstallationId(),
                    row.getPlatform(),
                    row.getRegistrationVersion(),
                    PushDeviceInactiveReason.LOGOUT);
        }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void invalidateAllForUser(UUID userId, PushDeviceInactiveReason reason) {
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(reason, "reason must not be null");
        locks.lockUser(userId);
        List<PushDevice> activeRows = repository.lockActiveByUserOrderedById(userId);
        if (activeRows.isEmpty()) {
            return;
        }
        Instant now = Instant.now(clock);
        for (PushDevice row : activeRows) {
            repository.markInactive(row.getId(), reason, now);
            recordDeviceAudit(
                    ACTION_INVALIDATED,
                    row.getId(),
                    row.getInstallationId(),
                    row.getPlatform(),
                    row.getRegistrationVersion(),
                    reason);
        }
    }

    void recordDeviceAudit(
            String action,
            UUID registrationId,
            UUID installationId,
            Delivery.Platform platform,
            int registrationVersion,
            PushDeviceInactiveReason reason) {
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("registrationId", registrationId.toString());
        after.put("installationId", installationId.toString());
        after.put("platform", platform.name());
        after.put("registrationVersion", registrationVersion);
        if (reason != null) {
            after.put("reason", reason.name());
        }
        auditRecorder.record(AuditEvent.builder(AUDIT_MODULE, action)
                .target(AUDIT_TARGET_TYPE, registrationId.toString(), platform.name())
                .after(after)
                .reason(reason == null ? null : reason.name())
                .build());
    }

    private ConflictException staleException() {
        return new ConflictException("PUSH_DEVICE_STALE", messages.get("push.device.stale"));
    }

    private static boolean isExactReplay(PushDevice existing, RegisterCommand command) {
        return existing.isActive()
                && existing.getUserId().equals(command.userId())
                && existing.getSessionId().equals(command.sessionId())
                && existing.getPlatform() == command.platform()
                && existing.getToken().equals(command.token())
                && Objects.equals(existing.getApnsEnvironment(), command.apnsEnvironment())
                && Objects.equals(existing.getAppVersion(), command.appVersion())
                && Objects.equals(existing.getAppLocale(), command.appLocale());
    }

    private static boolean isSameActiveRegistration(PushDevice existing, RegisterCommand command) {
        return existing.isActive()
                && existing.getUserId().equals(command.userId())
                && existing.getSessionId().equals(command.sessionId())
                && existing.getPlatform() == command.platform()
                && existing.getToken().equals(command.token())
                && Objects.equals(existing.getApnsEnvironment(), command.apnsEnvironment());
    }
}
