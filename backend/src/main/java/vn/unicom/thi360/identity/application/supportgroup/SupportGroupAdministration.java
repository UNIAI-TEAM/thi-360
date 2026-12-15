package vn.unicom.thi360.identity.application.supportgroup;

import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.audit.spi.AuditActorType;
import vn.unicom.thi360.audit.spi.AuditEvent;
import vn.unicom.thi360.audit.spi.AuditRecorder;
import vn.unicom.thi360.identity.infrastructure.JdbcSupportGroupRepository;
import vn.unicom.thi360.shared.api.ConflictException;
import vn.unicom.thi360.shared.api.FieldError;
import vn.unicom.thi360.shared.api.NotFoundException;
import vn.unicom.thi360.shared.api.ValidationException;
import vn.unicom.thi360.shared.ids.Ids;
import vn.unicom.thi360.shared.security.CurrentUser;
import vn.unicom.thi360.shared.security.CurrentUserProvider;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.shared.web.AppMessages;

@Service
@Transactional
public class SupportGroupAdministration {

    public static final String CODE_NAME_TAKEN = "SUPPORT_GROUP_NAME_TAKEN";
    public static final String CODE_INTAKE_CONFLICT = "SUPPORT_GROUP_INTAKE_CONFLICT";
    public static final String CODE_VERSION_CONFLICT = "VERSION_CONFLICT";

    private static final String MODULE = "identity";
    private static final String TARGET_TYPE = "SUPPORT_GROUP";
    private static final int MAX_NAME_LENGTH = 80;
    private static final int MAX_REASON_LENGTH = 500;
    private static final String UNIQUE_VIOLATION = "23505";

    private final JdbcSupportGroupRepository repository;
    private final CurrentUserProvider currentUserProvider;
    private final AuditRecorder audit;
    private final Clock clock;
    private final AppMessages messages;

    public SupportGroupAdministration(
            JdbcSupportGroupRepository repository,
            CurrentUserProvider currentUserProvider,
            AuditRecorder audit,
            Clock clock,
            AppMessages messages) {
        this.repository = repository;
        this.currentUserProvider = currentUserProvider;
        this.audit = audit;
        this.clock = clock;
        this.messages = messages;
    }

    public SupportGroupRecord create(String rawNameVi, String rawNameEn) {
        ValidatedNames names = validateNames(rawNameVi, rawNameEn);
        assertNamesAvailable(null, names);

        ActorSnapshot actor = resolveActor();
        Instant now = clock.instant();
        SupportGroupRecord draft = new SupportGroupRecord(
                Ids.newId(),
                names.vi(),
                names.en(),
                SupportGroupStatus.ACTIVE,
                false,
                0,
                now,
                actor.id(),
                now,
                actor.id());
        SupportGroupRecord saved;
        try {
            saved = repository.insert(draft, names.viNorm(), names.enNorm());
        } catch (DataIntegrityViolationException ex) {
            throw translateUniqueViolation(ex);
        }
        recordAudit(actor, "SUPPORT_GROUP_CREATE", saved, null, auditState(saved), null);
        return saved;
    }

    public SupportGroupRecord rename(UUID id, String rawNameVi, String rawNameEn, int expectedVersion) {
        ValidatedNames names = validateNames(rawNameVi, rawNameEn);
        SupportGroupRecord current = requireLocked(id);
        requireVersion(current, expectedVersion);
        assertNamesAvailable(id, names);

        ActorSnapshot actor = resolveActor();
        SupportGroupRecord updated;
        try {
            updated = repository.updateNames(
                    id, names.vi(), names.en(), names.viNorm(), names.enNorm(), clock.instant(), actor.id());
        } catch (DataIntegrityViolationException ex) {
            throw translateUniqueViolation(ex);
        }
        recordAudit(actor, "SUPPORT_GROUP_RENAME", updated, auditState(current), auditState(updated), null);
        return updated;
    }

    public SupportGroupRecord suspend(UUID id, int expectedVersion, String rawReason) {
        String reason = normalizeOptionalReason(rawReason);
        repository.lockIntakeMutex();
        SupportGroupRecord current = requireLocked(id);
        if (current.intake()) {
            throw new ConflictException(CODE_INTAKE_CONFLICT);
        }
        requireVersion(current, expectedVersion);
        if (!current.isActive()) {
            return current;
        }
        ActorSnapshot actor = resolveActor();
        SupportGroupRecord updated = repository.updateStatus(
                id, SupportGroupStatus.INACTIVE, clock.instant(), actor.id());
        recordAudit(actor, "SUPPORT_GROUP_SUSPEND", updated, auditState(current), auditState(updated), reason);
        return updated;
    }

    public SupportGroupRecord reopen(UUID id, int expectedVersion, String rawReason) {
        String reason = normalizeOptionalReason(rawReason);
        SupportGroupRecord current = requireLocked(id);
        requireVersion(current, expectedVersion);
        if (current.isActive()) {
            return current;
        }
        ActorSnapshot actor = resolveActor();
        SupportGroupRecord updated = repository.updateStatus(
                id, SupportGroupStatus.ACTIVE, clock.instant(), actor.id());
        recordAudit(actor, "SUPPORT_GROUP_REOPEN", updated, auditState(current), auditState(updated), reason);
        return updated;
    }

    public SupportGroupRecord makeIntake(UUID id, int expectedVersion, String rawReason) {
        String reason = normalizeOptionalReason(rawReason);
        repository.lockIntakeMutex();
        SupportGroupRecord target = requireLocked(id);
        // Check active invariant before version so a concurrent suspend committing first yields INTAKE_CONFLICT.
        if (!target.isActive()) {
            throw new ConflictException(CODE_INTAKE_CONFLICT);
        }
        requireVersion(target, expectedVersion);
        if (target.intake()) {
            return target;
        }
        ActorSnapshot actor = resolveActor();
        Instant now = clock.instant();
        SupportGroupRecord previousIntake = repository.lockCurrentIntakeForUpdate().orElse(null);
        if (previousIntake != null && !previousIntake.id().equals(target.id())) {
            repository.updateIntake(previousIntake.id(), false, now, actor.id());
        }
        SupportGroupRecord updated = repository.updateIntake(target.id(), true, now, actor.id());

        Map<String, Object> before = new LinkedHashMap<>(auditState(target));
        if (previousIntake != null) {
            before.put("previousIntakeGroupId", previousIntake.id().toString());
            before.put("previousIntakeNameVi", previousIntake.nameVi());
            before.put("previousIntakeNameEn", previousIntake.nameEn());
        }
        recordAudit(actor, "SUPPORT_GROUP_SET_INTAKE", updated, before, auditState(updated), reason);
        return updated;
    }

    private SupportGroupRecord requireLocked(UUID id) {
        return repository.lockByIdForUpdate(id)
                .orElseThrow(() -> new NotFoundException("SUPPORT_GROUP_NOT_FOUND", messages.get("support.group.notFound")));
    }

    private static void requireVersion(SupportGroupRecord current, int expectedVersion) {
        if (current.version() != expectedVersion) {
            throw new ConflictException(CODE_VERSION_CONFLICT);
        }
    }

    private String normalizeOptionalReason(String rawReason) {
        if (rawReason == null) {
            return null;
        }
        String trimmed = rawReason.strip();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.length() > MAX_REASON_LENGTH) {
            throw new ValidationException(List.of(
                    new FieldError("reason", "SIZE", messages.get("ops.scope.reason.size"))));
        }
        return trimmed;
    }

    private ValidatedNames validateNames(String rawVi, String rawEn) {
        List<FieldError> errors = new ArrayList<>();
        String vi = rawVi == null ? "" : rawVi.strip();
        String en = rawEn == null ? "" : rawEn.strip();

        if (vi.isEmpty()) {
            errors.add(new FieldError("nameVi", "NOT_BLANK", messages.get("support.group.nameVi.required")));
        } else if (vi.length() > MAX_NAME_LENGTH) {
            errors.add(new FieldError("nameVi", "SIZE", messages.get("support.group.nameVi.size")));
        }

        if (en.isEmpty()) {
            errors.add(new FieldError("nameEn", "NOT_BLANK", messages.get("support.group.nameEn.required")));
        } else if (en.length() > MAX_NAME_LENGTH) {
            errors.add(new FieldError("nameEn", "SIZE", messages.get("support.group.nameEn.size")));
        }

        if (!errors.isEmpty()) {
            throw new ValidationException(errors);
        }
        return new ValidatedNames(vi, en, vi.toLowerCase(Locale.ROOT), en.toLowerCase(Locale.ROOT));
    }

    private void assertNamesAvailable(UUID excludeId, ValidatedNames names) {
        var conflict = repository.findConflictingNames(excludeId, names.viNorm(), names.enNorm());
        if (!conflict.hasConflict()) {
            return;
        }
        List<FieldError> fieldErrors = new ArrayList<>(2);
        if (conflict.nameViTaken()) {
            fieldErrors.add(new FieldError("nameVi", CODE_NAME_TAKEN, messages.get("support.group.nameVi.taken")));
        }
        if (conflict.nameEnTaken()) {
            fieldErrors.add(new FieldError("nameEn", CODE_NAME_TAKEN, messages.get("support.group.nameEn.taken")));
        }
        throw new ConflictException(CODE_NAME_TAKEN, null, fieldErrors);
    }

    private RuntimeException translateUniqueViolation(DataIntegrityViolationException ex) {
        for (Throwable cur = ex; cur != null; cur = cur.getCause()) {
            if (cur instanceof SQLException sqlEx && UNIQUE_VIOLATION.equals(sqlEx.getSQLState())) {
                String msg = sqlEx.getMessage() == null ? "" : sqlEx.getMessage().toLowerCase(Locale.ROOT);
                if (msg.contains("uq_support_group_name_vi_norm")) {
                    return new ConflictException(
                            CODE_NAME_TAKEN,
                            null,
                            List.of(new FieldError("nameVi", CODE_NAME_TAKEN, messages.get("support.group.nameVi.taken"))));
                }
                if (msg.contains("uq_support_group_name_en_norm")) {
                    return new ConflictException(
                            CODE_NAME_TAKEN,
                            null,
                            List.of(new FieldError("nameEn", CODE_NAME_TAKEN, messages.get("support.group.nameEn.taken"))));
                }
                if (msg.contains("uq_support_group_intake")) {
                    return new ConflictException(CODE_INTAKE_CONFLICT);
                }
                return new ConflictException(CODE_NAME_TAKEN);
            }
        }
        return ex;
    }

    private ActorSnapshot resolveActor() {
        return currentUserProvider.getCurrentUser()
                .map(SupportGroupAdministration::toActorSnapshot)
                .orElse(new ActorSnapshot(null, null, AuditActorType.SYSTEM));
    }

    private static ActorSnapshot toActorSnapshot(CurrentUser user) {
        AuditActorType type = user.realm() == Realm.MASTER ? AuditActorType.PLATFORM : AuditActorType.USER;
        return new ActorSnapshot(user.id(), user.username(), type);
    }

    private void recordAudit(
            ActorSnapshot actor,
            String action,
            SupportGroupRecord group,
            Map<String, Object> before,
            Map<String, Object> after,
            String reason) {
        audit.record(AuditEvent.builder(MODULE, action)
                .target(TARGET_TYPE, group.id().toString(), group.nameVi())
                .before(before)
                .after(after)
                .reason(reason)
                .actor(actor.id(), actor.username(), null, actor.type())
                .build());
    }

    private static Map<String, Object> auditState(SupportGroupRecord group) {
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("nameVi", group.nameVi());
        state.put("nameEn", group.nameEn());
        state.put("status", group.status().name());
        state.put("intake", group.intake());
        return state;
    }

    private record ValidatedNames(String vi, String en, String viNorm, String enNorm) {}

    private record ActorSnapshot(UUID id, String username, AuditActorType type) {}
}
