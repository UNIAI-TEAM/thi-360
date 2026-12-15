package vn.unicom.thi360.identity.application;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.audit.spi.AuditActorType;
import vn.unicom.thi360.audit.spi.AuditEvent;
import vn.unicom.thi360.audit.spi.AuditRecorder;
import vn.unicom.thi360.identity.domain.PlatformAdmin;
import vn.unicom.thi360.identity.domain.UserAccount;
import vn.unicom.thi360.identity.domain.UserAvatar;
import vn.unicom.thi360.identity.domain.UserAvatar.PreviousObjects;
import vn.unicom.thi360.identity.infrastructure.PlatformAdminRepository;
import vn.unicom.thi360.identity.infrastructure.UserAccountRepository;
import vn.unicom.thi360.identity.infrastructure.UserAvatarRepository;
import vn.unicom.thi360.shared.api.BusinessRuleException;
import vn.unicom.thi360.shared.api.ConflictException;
import vn.unicom.thi360.shared.api.FieldError;
import vn.unicom.thi360.shared.api.NotFoundException;
import vn.unicom.thi360.shared.ids.Ids;
import vn.unicom.thi360.shared.security.CurrentUser;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.shared.storage.FocusPoint;
import vn.unicom.thi360.shared.storage.ObjectStorage;
import vn.unicom.thi360.shared.web.AppMessages;

/**
 * Manages user avatar rendered and source objects across {@code APP} and {@code MASTER} realms.
 * Storage I/O stays outside DB transactions so row locks are never held across network calls;
 * any object left behind by a failed upload, DB failure, or lost concurrency race is
 * deleted or queued in {@code identity.avatar_object_cleanup}.
 */
@Service
public class AvatarService {

    private static final Logger log = LoggerFactory.getLogger(AvatarService.class);
    private static final String MODULE = "identity";
    private static final int SWEEP_BATCH = 100;

    private record Owner(UUID id, String username, AuditActorType actorType, String targetType) {
    }

    private final UserAvatarRepository avatarRepository;
    private final UserAccountRepository userAccountRepository;
    private final PlatformAdminRepository platformAdminRepository;
    private final AvatarImageProcessor imageProcessor;
    private final ObjectProvider<ObjectStorage> avatarStorage;
    private final AuditRecorder auditRecorder;
    private final JdbcTemplate jdbcTemplate;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;
    private final AppMessages messages;

    public AvatarService(
            UserAvatarRepository avatarRepository,
            UserAccountRepository userAccountRepository,
            PlatformAdminRepository platformAdminRepository,
            AvatarImageProcessor imageProcessor,
            @Qualifier("avatarObjectStorage") ObjectProvider<ObjectStorage> avatarStorage,
            AuditRecorder auditRecorder,
            JdbcTemplate jdbcTemplate,
            PlatformTransactionManager transactionManager,
            Clock clock,
            AppMessages messages) {
        this.avatarRepository = Objects.requireNonNull(avatarRepository);
        this.userAccountRepository = Objects.requireNonNull(userAccountRepository);
        this.platformAdminRepository = Objects.requireNonNull(platformAdminRepository);
        this.imageProcessor = Objects.requireNonNull(imageProcessor);
        this.avatarStorage = Objects.requireNonNull(avatarStorage);
        this.auditRecorder = Objects.requireNonNull(auditRecorder);
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate);
        this.transactionTemplate = new TransactionTemplate(Objects.requireNonNull(transactionManager));
        this.clock = Objects.requireNonNull(clock);
        this.messages = Objects.requireNonNull(messages);
    }

    public UUID replace(CurrentUser currentUser, byte[] content) {
        AvatarImageProcessor.SourceImage source = imageProcessor.prepareSource(content);
        byte[] renderedPng = imageProcessor.render(source, null);
        ObjectStorage storage = storage();
        UUID assetId = Ids.newId();
        String renderedKey = objectKey(assetId);
        UUID sourceId = Ids.newId();
        String sourceKey = sourceObjectKey(sourceId);

        List<String> writtenKeys = new ArrayList<>(2);
        PreviousObjects previous;
        try {
            writtenKeys.add(renderedKey);
            storage.put(renderedKey, renderedPng, AvatarImageProcessor.OUTPUT_CONTENT_TYPE);
            writtenKeys.add(sourceKey);
            storage.put(sourceKey, source.png(), AvatarImageProcessor.OUTPUT_CONTENT_TYPE);
            previous = transactionTemplate.execute(
                    status -> swapRow(currentUser, assetId, renderedKey, renderedPng.length, sourceId, sourceKey));
        } catch (RuntimeException ex) {
            for (String key : writtenKeys) {
                deleteOrQueue(storage, key, true);
            }
            throw ex;
        }
        if (previous != null) {
            deleteOrQueue(storage, previous.objectKey(), false);
            if (previous.sourceObjectKey() != null) {
                deleteOrQueue(storage, previous.sourceObjectKey(), false);
            }
        }
        return assetId;
    }

    public UUID updateFocus(CurrentUser currentUser, UUID expectedAssetId, BigDecimal rawX, BigDecimal rawY) {
        validateFocusCoordinates(rawX, rawY);
        FocusPoint focus = new FocusPoint(rawX, rawY).normalized();

        UserAvatar snapshot = avatarRepository.findById(currentUser.id()).orElse(null);
        if (snapshot == null || !snapshot.getAssetId().equals(expectedAssetId)) {
            throw new ConflictException("AVATAR_CHANGED");
        }
        if (!snapshot.hasSource()) {
            throw new ConflictException("AVATAR_SOURCE_MISSING");
        }

        UUID expectedSourceId = snapshot.getSourceId();
        String expectedSourceKey = snapshot.getSourceObjectKey();
        ObjectStorage storage = storage();
        byte[] sourceBytes = storage.get(expectedSourceKey)
                .orElseThrow(() -> classifyMissingSource(
                        currentUser, expectedAssetId, expectedSourceId, expectedSourceKey));
        byte[] renderedPng = imageProcessor.render(sourceBytes, focus);

        UUID newAssetId = Ids.newId();
        String newRenderedKey = objectKey(newAssetId);
        PreviousObjects previous;
        try {
            storage.put(newRenderedKey, renderedPng, AvatarImageProcessor.OUTPUT_CONTENT_TYPE);
            previous = transactionTemplate.execute(status -> swapFocusRow(
                    currentUser, expectedAssetId, expectedSourceId, expectedSourceKey,
                    newAssetId, newRenderedKey, renderedPng.length, focus));
        } catch (RuntimeException ex) {
            deleteOrQueue(storage, newRenderedKey, true);
            throw ex;
        }
        if (previous != null) {
            deleteOrQueue(storage, previous.objectKey(), false);
        }
        return newAssetId;
    }

    public void remove(CurrentUser currentUser) {
        ObjectStorage storage = storage();
        PreviousObjects removed = transactionTemplate.execute(status -> {
            Owner owner = lockOwner(currentUser, false);
            UserAvatar current = avatarRepository.findByUserIdForUpdate(owner.id()).orElse(null);
            if (current == null) {
                return null;
            }
            PreviousObjects keys = new PreviousObjects(
                    current.getAssetId(), current.getObjectKey(), current.getSourceObjectKey());
            avatarRepository.delete(current);
            avatarRepository.flush();
            queueObjectDeletion(keys.objectKey());
            if (keys.sourceObjectKey() != null) {
                queueObjectDeletion(keys.sourceObjectKey());
            }
            recordAudit(owner, "AVATAR_REMOVED", keys.assetId(), null);
            return keys;
        });
        if (removed != null) {
            deleteOrQueue(storage, removed.objectKey(), false);
            if (removed.sourceObjectKey() != null) {
                deleteOrQueue(storage, removed.sourceObjectKey(), false);
            }
        }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void removeInCurrentTransaction(UUID userId) {
        UserAvatar current = avatarRepository.findByUserIdForUpdate(userId).orElse(null);
        if (current == null) {
            return;
        }
        String renderedKey = current.getObjectKey();
        String sourceKey = current.getSourceObjectKey();
        avatarRepository.delete(current);
        avatarRepository.flush();
        queueObjectDeletion(renderedKey);
        if (sourceKey != null) {
            queueObjectDeletion(sourceKey);
        }
    }

    public byte[] read(UUID assetId) {
        UserAvatar avatar = avatarRepository.findByAssetId(assetId)
                .orElseThrow(() -> new NotFoundException("NOT_FOUND", null));
        return storage().get(avatar.getObjectKey())
                .orElseThrow(() -> new NotFoundException("NOT_FOUND", null));
    }

    public byte[] readSource(CurrentUser currentUser, UUID sourceId) {
        UserAvatar avatar = avatarRepository.findByUserIdAndSourceId(currentUser.id(), sourceId)
                .filter(UserAvatar::hasSource)
                .orElseThrow(() -> new NotFoundException("NOT_FOUND", null));
        return storage().get(avatar.getSourceObjectKey())
                .orElseThrow(() -> new NotFoundException("NOT_FOUND", null));
    }

    private PreviousObjects swapRow(
            CurrentUser currentUser,
            UUID assetId,
            String renderedKey,
            long sizeBytes,
            UUID sourceId,
            String sourceKey) {
        Owner owner = lockOwner(currentUser, true);
        Instant now = Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
        UserAvatar current = avatarRepository.findByUserIdForUpdate(owner.id()).orElse(null);
        PreviousObjects previous;
        if (current == null) {
            avatarRepository.saveAndFlush(
                    new UserAvatar(owner.id(), assetId, renderedKey, sizeBytes, sourceId, sourceKey, now));
            previous = null;
        } else {
            previous = current.replace(assetId, renderedKey, sizeBytes, sourceId, sourceKey, now);
            avatarRepository.saveAndFlush(current);
            queueObjectDeletion(previous.objectKey());
            if (previous.sourceObjectKey() != null) {
                queueObjectDeletion(previous.sourceObjectKey());
            }
        }
        recordAudit(owner, "AVATAR_CHANGED", previous == null ? null : previous.assetId(), assetId);
        return previous;
    }

    private ConflictException classifyMissingSource(
            CurrentUser currentUser, UUID expectedAssetId, UUID expectedSourceId, String expectedSourceKey) {
        return Objects.requireNonNull(transactionTemplate.execute(status -> {
            Owner owner = lockOwner(currentUser, false);
            UserAvatar current = avatarRepository.findByUserIdForUpdate(owner.id()).orElse(null);
            ConflictException conflict = checkExpectedAvatar(
                    current, expectedAssetId, expectedSourceId, expectedSourceKey);
            return conflict != null ? conflict : new ConflictException("AVATAR_SOURCE_MISSING");
        }));
    }

    private static ConflictException checkExpectedAvatar(
            UserAvatar current, UUID expectedAssetId, UUID expectedSourceId, String expectedSourceKey) {
        if (current == null || !current.getAssetId().equals(expectedAssetId)) {
            return new ConflictException("AVATAR_CHANGED");
        }
        if (!current.hasSource()) {
            return new ConflictException("AVATAR_SOURCE_MISSING");
        }
        if (!expectedSourceId.equals(current.getSourceId())
                || !expectedSourceKey.equals(current.getSourceObjectKey())) {
            return new ConflictException("AVATAR_CHANGED");
        }
        return null;
    }

    private PreviousObjects swapFocusRow(
            CurrentUser currentUser,
            UUID expectedAssetId,
            UUID expectedSourceId,
            String expectedSourceKey,
            UUID newAssetId,
            String newRenderedKey,
            long sizeBytes,
            FocusPoint focus) {
        Owner owner = lockOwner(currentUser, false);
        UserAvatar current = avatarRepository.findByUserIdForUpdate(owner.id()).orElse(null);
        ConflictException conflict = checkExpectedAvatar(
                current, expectedAssetId, expectedSourceId, expectedSourceKey);
        if (conflict != null) {
            throw conflict;
        }
        BigDecimal beforeFocusX = current.getFocusX();
        BigDecimal beforeFocusY = current.getFocusY();
        Instant now = Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
        PreviousObjects previous =
                current.updateFocus(newAssetId, newRenderedKey, sizeBytes, focus.x(), focus.y(), now);
        avatarRepository.saveAndFlush(current);
        queueObjectDeletion(previous.objectKey());
        recordFocusAudit(owner, previous.assetId(), beforeFocusX, beforeFocusY, newAssetId, focus.x(), focus.y());
        return previous;
    }

    private void validateFocusCoordinates(BigDecimal x, BigDecimal y) {
        List<FieldError> errors = new ArrayList<>(2);
        String msg = messages.get("avatar.focus.outOfRange");
        if (x == null || x.compareTo(BigDecimal.ZERO) < 0 || x.compareTo(BigDecimal.ONE) > 0) {
            errors.add(new FieldError("x", "OUT_OF_RANGE", msg));
        }
        if (y == null || y.compareTo(BigDecimal.ZERO) < 0 || y.compareTo(BigDecimal.ONE) > 0) {
            errors.add(new FieldError("y", "OUT_OF_RANGE", msg));
        }
        if (!errors.isEmpty()) {
            throw new BusinessRuleException("AVATAR_FOCUS_INVALID", null, errors);
        }
    }

    private Owner lockOwner(CurrentUser currentUser, boolean ensurePlatformRow) {
        UUID userId = currentUser.id();
        if (currentUser.realm() == Realm.MASTER) {
            if (ensurePlatformRow) {
                platformAdminRepository.insertIfAbsent(userId, currentUser.username(), Instant.now(clock));
            }
            jdbcTemplate.query("SELECT id FROM identity.platform_admin WHERE id = ? FOR UPDATE", rs -> {}, userId);
            String username = platformAdminRepository.findById(userId)
                    .map(PlatformAdmin::getUsername)
                    .orElse(currentUser.username());
            return new Owner(userId, username, AuditActorType.PLATFORM, "PLATFORM_ADMIN");
        }
        jdbcTemplate.query("SELECT id FROM identity.user_account WHERE id = ? FOR UPDATE", rs -> {}, userId);
        UserAccount user = userAccountRepository.findById(userId)
                .filter(account -> !account.isDeleted())
                .orElseThrow(() -> new NotFoundException("NOT_FOUND", null));
        return new Owner(userId, user.getUsername(), AuditActorType.USER, "USER");
    }

    private void recordAudit(Owner owner, String action, UUID beforeAssetId, UUID afterAssetId) {
        Map<String, Object> before = new LinkedHashMap<>();
        Map<String, Object> after = new LinkedHashMap<>();
        before.put("avatarAssetId", beforeAssetId == null ? null : beforeAssetId.toString());
        after.put("avatarAssetId", afterAssetId == null ? null : afterAssetId.toString());
        auditRecorder.record(AuditEvent.builder(MODULE, action)
                .actor(owner.id(), owner.username(), List.of(), owner.actorType())
                .target(owner.targetType(), owner.id().toString(), owner.username())
                .before(before)
                .after(after)
                .build());
    }

    private void recordFocusAudit(
            Owner owner,
            UUID beforeAssetId,
            BigDecimal beforeFocusX,
            BigDecimal beforeFocusY,
            UUID afterAssetId,
            BigDecimal afterFocusX,
            BigDecimal afterFocusY) {
        Map<String, Object> before = new LinkedHashMap<>();
        Map<String, Object> after = new LinkedHashMap<>();
        before.put("avatarAssetId", beforeAssetId == null ? null : beforeAssetId.toString());
        before.put("focusX", beforeFocusX);
        before.put("focusY", beforeFocusY);
        after.put("avatarAssetId", afterAssetId == null ? null : afterAssetId.toString());
        after.put("focusX", afterFocusX);
        after.put("focusY", afterFocusY);
        auditRecorder.record(AuditEvent.builder(MODULE, "AVATAR_FOCUS_CHANGED")
                .actor(owner.id(), owner.username(), List.of(), owner.actorType())
                .target(owner.targetType(), owner.id().toString(), owner.username())
                .before(before)
                .after(after)
                .build());
    }

    private ObjectStorage storage() {
        ObjectStorage storage = avatarStorage.getIfAvailable();
        if (storage == null) {
            throw new IllegalStateException("Avatar storage is only available when thi360.s3.mode=s3");
        }
        return storage;
    }

    static String objectKey(UUID assetId) {
        return assetId + ".png";
    }

    static String sourceObjectKey(UUID sourceId) {
        return "source/" + sourceId + ".png";
    }

    private void queueObjectDeletion(String objectKey) {
        jdbcTemplate.update(
                "INSERT INTO identity.avatar_object_cleanup (object_key) VALUES (?) ON CONFLICT (object_key) DO NOTHING",
                objectKey);
    }

    private void deleteOrQueue(ObjectStorage storage, String objectKey, boolean needsQueueRow) {
        try {
            storage.delete(objectKey);
        } catch (RuntimeException ex) {
            log.atWarn()
                    .setCause(ex)
                    .addKeyValue("event", "avatar.object_delete_failed")
                    .addKeyValue("objectKey", objectKey)
                    .log("Failed to delete avatar object; queued for retry");
            if (needsQueueRow) {
                try {
                    transactionTemplate.executeWithoutResult(status -> queueObjectDeletion(objectKey));
                } catch (RuntimeException queueFailure) {
                    log.atError()
                            .setCause(queueFailure)
                            .addKeyValue("event", "avatar.object_cleanup_queue_failed")
                            .addKeyValue("objectKey", objectKey)
                            .log("Avatar object could not be queued for deletion and stays orphaned");
                }
            }
            return;
        }
        if (needsQueueRow) {
            return;
        }
        try {
            jdbcTemplate.update("DELETE FROM identity.avatar_object_cleanup WHERE object_key = ?", objectKey);
        } catch (RuntimeException ex) {
            log.atWarn()
                    .setCause(ex)
                    .addKeyValue("event", "avatar.cleanup_row_delete_failed")
                    .addKeyValue("objectKey", objectKey)
                    .log("Avatar object deleted; its cleanup row will be dropped by the sweep");
        }
    }

    public int sweepPendingDeletes() {
        ObjectStorage storage = avatarStorage.getIfAvailable();
        if (storage == null) {
            return 0;
        }
        List<String> keys = jdbcTemplate.queryForList(
                "SELECT object_key FROM identity.avatar_object_cleanup ORDER BY queued_at LIMIT " + SWEEP_BATCH,
                String.class);
        int cleaned = 0;
        for (String key : keys) {
            Boolean referenced = jdbcTemplate.queryForObject(
                    "SELECT EXISTS (SELECT 1 FROM identity.user_avatar WHERE object_key = ? OR source_object_key = ?)",
                    Boolean.class,
                    key,
                    key);
            try {
                if (!Boolean.TRUE.equals(referenced)) {
                    storage.delete(key);
                }
                jdbcTemplate.update("DELETE FROM identity.avatar_object_cleanup WHERE object_key = ?", key);
                cleaned++;
            } catch (RuntimeException ex) {
                jdbcTemplate.update(
                        "UPDATE identity.avatar_object_cleanup SET attempts = attempts + 1, last_attempt_at = now()"
                                + " WHERE object_key = ?",
                        key);
                log.atWarn()
                        .setCause(ex)
                        .addKeyValue("event", "avatar.object_sweep_failed")
                        .addKeyValue("objectKey", key)
                        .log("Avatar object deletion retry failed");
            }
        }
        return cleaned;
    }
}
