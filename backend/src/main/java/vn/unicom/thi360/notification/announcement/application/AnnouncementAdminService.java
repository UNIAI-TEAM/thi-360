package vn.unicom.thi360.notification.announcement.application;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.audit.spi.AuditEvent;
import vn.unicom.thi360.audit.spi.AuditRecorder;
import vn.unicom.thi360.commerce.spi.ProductAudiencePort;
import vn.unicom.thi360.commerce.spi.SaleProduct;
import vn.unicom.thi360.identity.spi.StudentDirectory;
import vn.unicom.thi360.notification.announcement.api.AnnouncementDetail;
import vn.unicom.thi360.notification.announcement.api.AnnouncementProductView;
import vn.unicom.thi360.notification.announcement.api.AnnouncementRequest;
import vn.unicom.thi360.notification.announcement.api.CancelAnnouncementRequest;
import vn.unicom.thi360.notification.announcement.api.EstimateAudienceRequest;
import vn.unicom.thi360.notification.announcement.api.EstimateAudienceResponse;
import vn.unicom.thi360.notification.announcement.api.StudentOptionView;
import vn.unicom.thi360.notification.announcement.api.UpdateAnnouncementRequest;
import vn.unicom.thi360.notification.announcement.domain.Announcement;
import vn.unicom.thi360.notification.announcement.domain.AnnouncementStatus;
import vn.unicom.thi360.notification.announcement.domain.Audience;
import vn.unicom.thi360.notification.announcement.domain.AudienceType;
import vn.unicom.thi360.notification.announcement.domain.Timing;
import vn.unicom.thi360.notification.announcement.domain.TimingMode;
import vn.unicom.thi360.notification.announcement.infrastructure.AnnouncementJdbcRepository;
import vn.unicom.thi360.notification.announcement.infrastructure.AnnouncementJdbcRepository.LockedAnnouncement;
import vn.unicom.thi360.notification.announcement.infrastructure.AnnouncementRepository;
import vn.unicom.thi360.shared.api.ConflictException;
import vn.unicom.thi360.shared.api.FieldError;
import vn.unicom.thi360.shared.api.NotFoundException;
import vn.unicom.thi360.shared.api.ValidationException;
import vn.unicom.thi360.shared.idempotency.IdempotentCommand;
import vn.unicom.thi360.shared.ids.Ids;
import vn.unicom.thi360.shared.security.CurrentUser;
import vn.unicom.thi360.shared.security.CurrentUserProvider;
import vn.unicom.thi360.shared.web.AppMessages;

@Service
public class AnnouncementAdminService {

    public static final String IDEMPOTENCY_OPERATION_CREATE = "announcement.create";
    public static final String ERROR_ALREADY_STARTED = "ANNOUNCEMENT_ALREADY_STARTED";
    public static final String ERROR_STALE = "ANNOUNCEMENT_STALE";

    private static final String AUDIT_MODULE = "notification";
    private static final String AUDIT_TARGET_TYPE = "ANNOUNCEMENT";
    private static final String ACTION_CREATED = "ANNOUNCEMENT_CREATED";
    private static final String ACTION_UPDATED = "ANNOUNCEMENT_UPDATED";
    private static final String ACTION_CANCELLED = "ANNOUNCEMENT_CANCELLED";

    private final AnnouncementRepository repository;
    private final AnnouncementJdbcRepository jdbcRepository;
    private final AnnouncementQueryService queryService;
    private final AnnouncementValidator validator;
    private final AudienceResolver audienceResolver;
    private final StudentDirectory studentDirectory;
    private final ProductAudiencePort productAudiencePort;
    private final IdempotentCommand idempotentCommand;
    private final CurrentUserProvider currentUserProvider;
    private final AuditRecorder auditRecorder;
    private final AppMessages messages;
    private final Clock clock;

    public AnnouncementAdminService(
            AnnouncementRepository repository,
            AnnouncementJdbcRepository jdbcRepository,
            AnnouncementQueryService queryService,
            AnnouncementValidator validator,
            AudienceResolver audienceResolver,
            StudentDirectory studentDirectory,
            ProductAudiencePort productAudiencePort,
            IdempotentCommand idempotentCommand,
            CurrentUserProvider currentUserProvider,
            AuditRecorder auditRecorder,
            AppMessages messages,
            Clock clock) {
        this.repository = Objects.requireNonNull(repository);
        this.jdbcRepository = Objects.requireNonNull(jdbcRepository);
        this.queryService = Objects.requireNonNull(queryService);
        this.validator = Objects.requireNonNull(validator);
        this.audienceResolver = Objects.requireNonNull(audienceResolver);
        this.studentDirectory = Objects.requireNonNull(studentDirectory);
        this.productAudiencePort = Objects.requireNonNull(productAudiencePort);
        this.idempotentCommand = Objects.requireNonNull(idempotentCommand);
        this.currentUserProvider = Objects.requireNonNull(currentUserProvider);
        this.auditRecorder = Objects.requireNonNull(auditRecorder);
        this.messages = Objects.requireNonNull(messages);
        this.clock = Objects.requireNonNull(clock);
    }

    public record CreateResult(AnnouncementDetail detail, boolean created) {
    }

    public CreateResult create(String idempotencyKey, AnnouncementRequest request) {
        String normalizedKey = idempotentCommand.requireKey(idempotencyKey);
        AnnouncementValidator.CanonicalAnnouncementDigest canonical = validator.canonicalizeForDigest(request);
        AtomicBoolean created = new AtomicBoolean(false);
        UUID id = idempotentCommand.execute(
                normalizedKey,
                IDEMPOTENCY_OPERATION_CREATE,
                canonical,
                UUID.class,
                () -> {
                    UUID createdId = createInsideTx(normalizedKey, request);
                    created.set(true);
                    return createdId;
                });
        return new CreateResult(queryService.getDetail(id), created.get());
    }

    @Transactional
    public AnnouncementDetail update(UUID id, UpdateAnnouncementRequest request) {
        if (request == null || request.version() == null) {
            throw missingVersion();
        }
        LockedAnnouncement current = lockAndAssertEditable(id, request.version());
        List<UUID> beforeUserIds = current.audienceType() == AudienceType.SELECTED
                ? jdbcRepository.findSelectedUserIds(id)
                : null;

        Instant now = Instant.now(clock);
        AnnouncementValidator.ValidatedAnnouncement validated =
                validator.validateForWrite(request.toAnnouncementRequest(), now);
        int estimatedCount = audienceResolver.estimate(validated.audience());
        CurrentUser actor = currentUserProvider.requireCurrentUser();

        int updated = jdbcRepository.updateScheduled(
                id,
                request.version(),
                validated.title(),
                validated.body(),
                validated.link(),
                validated.audience(),
                validated.timing(),
                estimatedCount,
                actor.id(),
                now);
        if (updated == 0) {
            lockAndAssertEditable(id, request.version());
            throw staleConflict();
        }

        List<UUID> afterUserIds = validated.audience() instanceof Audience.Selected s ? s.userIds() : null;
        jdbcRepository.replaceSelectedUsers(id, afterUserIds == null ? List.of() : afterUserIds);

        Map<String, Object> beforeSnapshot = snapshotFromLocked(current, beforeUserIds);
        Map<String, Object> afterSnapshot = snapshotFromValidated(
                validated, AnnouncementStatus.SCHEDULED, current.version() + 1, now);
        auditRecorder.record(AuditEvent.builder(AUDIT_MODULE, ACTION_UPDATED)
                .target(AUDIT_TARGET_TYPE, id.toString(), validated.title())
                .before(beforeSnapshot)
                .after(afterSnapshot)
                .build());

        return queryService.getDetail(id);
    }

    @Transactional
    public AnnouncementDetail cancel(UUID id, CancelAnnouncementRequest request) {
        if (request == null || request.version() == null) {
            throw missingVersion();
        }
        LockedAnnouncement current = lockAndAssertEditable(id, request.version());
        List<UUID> selectedUserIds = current.audienceType() == AudienceType.SELECTED
                ? jdbcRepository.findSelectedUserIds(id)
                : null;

        Instant now = Instant.now(clock);
        CurrentUser actor = currentUserProvider.requireCurrentUser();
        int updated = jdbcRepository.cancelScheduled(id, request.version(), actor.id(), now);
        if (updated == 0) {
            lockAndAssertEditable(id, request.version());
            throw staleConflict();
        }

        Map<String, Object> beforeSnapshot = snapshotFromLocked(current, selectedUserIds);
        Map<String, Object> afterSnapshot = new LinkedHashMap<>(beforeSnapshot);
        afterSnapshot.put("status", AnnouncementStatus.CANCELLED.name());
        afterSnapshot.put("version", current.version() + 1);

        auditRecorder.record(AuditEvent.builder(AUDIT_MODULE, ACTION_CANCELLED)
                .target(AUDIT_TARGET_TYPE, id.toString(), current.title())
                .before(beforeSnapshot)
                .after(afterSnapshot)
                .build());

        return queryService.getDetail(id);
    }

    @Transactional(readOnly = true)
    public EstimateAudienceResponse estimate(EstimateAudienceRequest request) {
        Audience audience = validator.validateForEstimate(request == null ? null : request.audience());
        return new EstimateAudienceResponse(audienceResolver.estimate(audience));
    }

    @Transactional(readOnly = true)
    public List<StudentOptionView> searchStudentOptions(String query, int limit) {
        return studentDirectory.searchActiveStudents(query, limit).stream()
                .map(s -> new StudentOptionView(s.userId(), s.fullName(), s.email()))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<AnnouncementProductView> searchProductOptions(String query, int limit) {
        return productAudiencePort.searchOnSale(query, limit).stream()
                .map(p -> new AnnouncementProductView(p.type(), p.productId(), p.code(), p.name()))
                .toList();
    }

    private UUID createInsideTx(String normalizedKey, AnnouncementRequest request) {
        Instant now = Instant.now(clock);
        AnnouncementValidator.ValidatedAnnouncement validated = validator.validateForWrite(request, now);
        int estimatedCount = audienceResolver.estimate(validated.audience());
        CurrentUser actor = currentUserProvider.requireCurrentUser();

        UUID id = Ids.newId();
        Announcement announcement = new Announcement(
                id,
                validated.title(),
                validated.body(),
                validated.link(),
                validated.audience(),
                validated.timing(),
                now,
                estimatedCount,
                normalizedKey,
                actor.id());
        repository.saveAndFlush(announcement);

        if (validated.audience() instanceof Audience.Selected s) {
            jdbcRepository.replaceSelectedUsers(id, s.userIds());
        }

        Map<String, Object> afterSnapshot = snapshotFromValidated(
                validated, AnnouncementStatus.SCHEDULED, 0, now);
        auditRecorder.record(AuditEvent.builder(AUDIT_MODULE, ACTION_CREATED)
                .target(AUDIT_TARGET_TYPE, id.toString(), validated.title())
                .after(afterSnapshot)
                .build());

        return id;
    }

    private LockedAnnouncement lockAndAssertEditable(UUID id, int expectedVersion) {
        LockedAnnouncement current = jdbcRepository.lockForUpdate(id)
                .orElseThrow(() -> new NotFoundException("NOT_FOUND"));
        if (current.status() == AnnouncementStatus.SENDING
                || current.status() == AnnouncementStatus.SENT
                || (current.status() == AnnouncementStatus.FAILED && current.startedAt() != null)) {
            throw new ConflictException(ERROR_ALREADY_STARTED, messages.get("announcement.error.alreadyStarted"));
        }
        if (current.status() != AnnouncementStatus.SCHEDULED || current.version() != expectedVersion) {
            throw staleConflict();
        }
        return current;
    }

    private ConflictException staleConflict() {
        return new ConflictException(ERROR_STALE, messages.get("announcement.error.stale"));
    }

    private ValidationException missingVersion() {
        String msg = messages.get("announcement.version.required");
        return new ValidationException(List.of(new FieldError("version", "ANNOUNCEMENT_VERSION_REQUIRED", msg)));
    }

    private static Map<String, Object> snapshotFromLocked(LockedAnnouncement a, List<UUID> selectedUserIds) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("title", a.title());
        map.put("body", a.body());
        map.put("link", a.linkProductId() == null ? null : linkMap(
                a.linkProductType(), a.linkProductId(), a.linkProductCode(), a.linkProductName()));
        map.put("audienceType", a.audienceType().name());
        map.put("audienceProduct", a.audienceProductId() == null ? null : productRefMap(
                a.audienceProductType(), a.audienceProductId()));
        map.put("selectedUserIds", selectedUserIds == null ? null : selectedUserIds.stream().map(UUID::toString).toList());
        map.put("timingMode", a.timingMode().name());
        map.put("scheduledAt", a.scheduledAt().toString());
        map.put("status", a.status().name());
        map.put("version", a.version());
        return map;
    }

    private static Map<String, Object> snapshotFromValidated(
            AnnouncementValidator.ValidatedAnnouncement v,
            AnnouncementStatus status,
            int version,
            Instant now) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("title", v.title());
        map.put("body", v.body());
        map.put("link", v.link() == null ? null : linkMap(
                v.link().type(), v.link().productId(), v.link().code(), v.link().name()));
        switch (v.audience()) {
            case Audience.AllStudents ignored -> {
                map.put("audienceType", AudienceType.ALL_STUDENTS.name());
                map.put("audienceProduct", null);
                map.put("selectedUserIds", null);
            }
            case Audience.Buyers b -> {
                map.put("audienceType", AudienceType.BUYERS.name());
                map.put("audienceProduct", productRefMap(b.productType(), b.productId()));
                map.put("selectedUserIds", null);
            }
            case Audience.Selected s -> {
                map.put("audienceType", AudienceType.SELECTED.name());
                map.put("audienceProduct", null);
                map.put("selectedUserIds", s.userIds().stream().map(UUID::toString).toList());
            }
        }
        switch (v.timing()) {
            case Timing.Now ignored -> {
                map.put("timingMode", TimingMode.NOW.name());
                map.put("scheduledAt", now.toString());
            }
            case Timing.Scheduled s -> {
                map.put("timingMode", TimingMode.SCHEDULED.name());
                map.put("scheduledAt", s.scheduledAt().toString());
            }
        }
        map.put("status", status.name());
        map.put("version", version);
        return map;
    }

    private static Map<String, Object> linkMap(SaleProduct.Type type, UUID id, String code, String name) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("type", type.name());
        map.put("productId", id.toString());
        map.put("code", code);
        map.put("name", name);
        return map;
    }

    private static Map<String, Object> productRefMap(SaleProduct.Type type, UUID id) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("type", type.name());
        map.put("productId", id.toString());
        return map;
    }
}
