package vn.unicom.thi360.notification.announcement.dispatch;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.attempt.spi.AnnouncementContent;
import vn.unicom.thi360.attempt.spi.AnnouncementNotificationSink;
import vn.unicom.thi360.attempt.spi.ProductLink;
import vn.unicom.thi360.notification.announcement.application.AudienceResolver;
import vn.unicom.thi360.notification.announcement.domain.Announcement;
import vn.unicom.thi360.notification.announcement.domain.AnnouncementStatus;
import vn.unicom.thi360.notification.announcement.domain.Audience;

@Service
@EnableConfigurationProperties(AnnouncementWorkerProperties.class)
public class AnnouncementDispatcher {

    static final int RECIPIENT_SNAPSHOT_BATCH_SIZE = AudienceResolver.DEFAULT_BATCH_SIZE;
    static final int DELIVERY_BATCH_SIZE = 500;

    private static final Logger jobLog = LoggerFactory.getLogger("thi360.job");

    private final AnnouncementDispatchStore store;
    private final AudienceResolver audienceResolver;
    private final AnnouncementNotificationSink notificationSink;
    private final TransactionTemplate repeatableReadTx;
    private final TransactionTemplate requiresNewTx;
    private final Clock clock;

    public AnnouncementDispatcher(
            AnnouncementDispatchStore store,
            AudienceResolver audienceResolver,
            AnnouncementNotificationSink notificationSink,
            PlatformTransactionManager transactionManager,
            Clock clock) {
        this.store = Objects.requireNonNull(store);
        this.audienceResolver = Objects.requireNonNull(audienceResolver);
        this.notificationSink = Objects.requireNonNull(notificationSink);
        Objects.requireNonNull(transactionManager);
        this.repeatableReadTx = new TransactionTemplate(transactionManager);
        this.repeatableReadTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.repeatableReadTx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        this.requiresNewTx = new TransactionTemplate(transactionManager);
        this.requiresNewTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.clock = Objects.requireNonNull(clock);
    }

    public boolean runOnce() {
        boolean progressed = false;
        for (UUID sendingId : store.findSendingIds()) {
            if (deliverBatch(sendingId)) {
                progressed = true;
            }
        }
        if (startDue() > 0) {
            progressed = true;
        }
        return progressed;
    }

    public int startDue() {
        Instant now = clock.instant();
        List<UUID> dueIds = store.findDueScheduledIds(now);
        int started = 0;
        for (UUID id : dueIds) {
            if (startSingleDue(id, now)) {
                started++;
            }
        }
        return started;
    }

    public boolean deliverBatch(UUID announcementId) {
        Objects.requireNonNull(announcementId, "announcementId must not be null");
        AtomicInteger lockedVersion = new AtomicInteger(-1);
        try {
            Boolean progressed = requiresNewTx.execute(status -> {
                Optional<Announcement> locked = store.lockSendingForBatch(announcementId);
                if (locked.isEmpty()) {
                    return Boolean.FALSE;
                }
                Announcement announcement = locked.get();
                lockedVersion.set(announcement.getVersion());

                List<UUID> pendingUsers = store.findPendingRecipientUserIds(announcementId, DELIVERY_BATCH_SIZE);
                if (!pendingUsers.isEmpty()) {
                    AnnouncementContent content = toContent(announcement);
                    Map<UUID, UUID> inserted = notificationSink.insert(announcementId, content, pendingUsers);
                    if (inserted.size() != pendingUsers.size()) {
                        throw new IllegalStateException(
                                "AnnouncementNotificationSink returned " + inserted.size()
                                        + " ids for " + pendingUsers.size() + " recipients");
                    }
                    store.markRecipientsNotified(announcementId, inserted);
                }

                if (store.hasPendingRecipients(announcementId)) {
                    announcement.recordBatchDelivered();
                } else {
                    announcement.markSent(clock.instant());
                }
                store.flushEntityChanges();
                return Boolean.TRUE;
            });
            return Boolean.TRUE.equals(progressed);
        } catch (RuntimeException ex) {
            DispatchFailureClassifier.FailureAnalysis analysis = DispatchFailureClassifier.analyze("DELIVER", ex);
            if (analysis.transientFailure()) {
                jobLog.atWarn()
                        .addKeyValue("job", "announcement-dispatch")
                        .addKeyValue("phase", "deliver")
                        .addKeyValue("announcementId", announcementId)
                        .addKeyValue("failureCode", analysis.failureCode())
                        .log("Transient failure while delivering announcement batch; retrying next cycle");
                return false;
            }
            int expectedVersion = lockedVersion.get();
            if (expectedVersion >= 0) {
                markFailedInNewTx(announcementId, AnnouncementStatus.SENDING, expectedVersion, analysis.failureCode());
            }
            jobLog.atError()
                    .addKeyValue("job", "announcement-dispatch")
                    .addKeyValue("phase", "deliver")
                    .addKeyValue("announcementId", announcementId)
                    .addKeyValue("failureCode", analysis.failureCode())
                    .setCause(ex)
                    .log("Permanent failure while delivering announcement batch");
            return false;
        }
    }

    private boolean startSingleDue(UUID id, Instant dueCutoff) {
        AtomicInteger lockedVersion = new AtomicInteger(-1);
        try {
            Boolean started = repeatableReadTx.execute(status -> {
                // Establish the REPEATABLE READ snapshot before FOR UPDATE SKIP LOCKED so a concurrent committed edit
                // raises PostgreSQL 40001 instead of silently reading a mixed snapshot.
                Optional<Integer> snapshotVersion = store.readScheduledVersion(id, dueCutoff);
                if (snapshotVersion.isEmpty()) {
                    return Boolean.FALSE;
                }
                Optional<Announcement> locked = store.lockScheduledForStart(id, dueCutoff);
                if (locked.isEmpty()) {
                    return Boolean.FALSE;
                }
                Announcement announcement = locked.get();
                lockedVersion.set(announcement.getVersion());

                Audience audience = buildAudience(announcement);
                int[] totalRecipients = {0};
                audienceResolver.resolveInBatches(audience, RECIPIENT_SNAPSHOT_BATCH_SIZE, batch -> {
                    if (!batch.isEmpty()) {
                        totalRecipients[0] += store.insertRecipientsBatch(announcement.getId(), batch);
                    }
                });

                Instant startedAt = clock.instant();
                if (totalRecipients[0] == 0) {
                    announcement.markSentEmpty(startedAt);
                } else {
                    announcement.markSending(totalRecipients[0], startedAt);
                }
                store.flushEntityChanges();
                return Boolean.TRUE;
            });
            return Boolean.TRUE.equals(started);
        } catch (RuntimeException ex) {
            DispatchFailureClassifier.FailureAnalysis analysis = DispatchFailureClassifier.analyze("START", ex);
            if (analysis.transientFailure()) {
                jobLog.atWarn()
                        .addKeyValue("job", "announcement-dispatch")
                        .addKeyValue("phase", "start")
                        .addKeyValue("announcementId", id)
                        .addKeyValue("failureCode", analysis.failureCode())
                        .log("Transient failure while starting due announcement; retrying next cycle");
                return false;
            }
            int expectedVersion = lockedVersion.get();
            if (expectedVersion >= 0) {
                markFailedInNewTx(id, AnnouncementStatus.SCHEDULED, expectedVersion, analysis.failureCode());
            }
            jobLog.atError()
                    .addKeyValue("job", "announcement-dispatch")
                    .addKeyValue("phase", "start")
                    .addKeyValue("announcementId", id)
                    .addKeyValue("failureCode", analysis.failureCode())
                    .setCause(ex)
                    .log("Permanent failure while starting due announcement");
            return false;
        }
    }

    private void markFailedInNewTx(
            UUID id, AnnouncementStatus expectedStatus, int expectedVersion, String failureCode) {
        try {
            requiresNewTx.executeWithoutResult(status -> store.markFailedIfStatusAndVersion(
                    id, expectedStatus, expectedVersion, failureCode, clock.instant()));
        } catch (RuntimeException ex) {
            jobLog.atWarn()
                    .addKeyValue("job", "announcement-dispatch")
                    .addKeyValue("phase", "mark-failed")
                    .addKeyValue("announcementId", id)
                    .addKeyValue("expectedStatus", expectedStatus.name())
                    .addKeyValue("expectedVersion", expectedVersion)
                    .setCause(ex)
                    .log("Failed to persist FAILED status for announcement");
        }
    }

    private Audience buildAudience(Announcement announcement) {
        return switch (announcement.getAudienceType()) {
            case ALL_STUDENTS -> new Audience.AllStudents();
            case BUYERS -> new Audience.Buyers(
                    announcement.getAudienceProductType(), announcement.getAudienceProductId());
            case SELECTED -> new Audience.Selected(store.findSelectedUserIds(announcement.getId()));
        };
    }

    private static AnnouncementContent toContent(Announcement announcement) {
        ProductLink link = announcement.getLinkProductType() == null
                ? null
                : new ProductLink(announcement.getLinkProductType().name(), announcement.getLinkProductCode());
        return new AnnouncementContent(announcement.getTitle(), announcement.getBody(), link);
    }
}
