package vn.unicom.thi360.support.workflow;

import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.Year;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.audit.spi.AuditActorType;
import vn.unicom.thi360.audit.spi.AuditEvent;
import vn.unicom.thi360.audit.spi.AuditRecorder;
import vn.unicom.thi360.shared.api.ConflictException;
import vn.unicom.thi360.shared.api.FieldError;
import vn.unicom.thi360.shared.api.ValidationException;
import vn.unicom.thi360.shared.security.CurrentUser;
import vn.unicom.thi360.shared.security.CurrentUserProvider;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.shared.web.AppMessages;
import vn.unicom.thi360.support.workflow.BusinessCalendarDtos.CalendarResponse;
import vn.unicom.thi360.support.workflow.BusinessCalendarDtos.OverviewResponse;
import vn.unicom.thi360.support.workflow.BusinessCalendarDtos.SaveRequest;
import vn.unicom.thi360.support.workflow.BusinessCalendarDtos.YearSummary;
import vn.unicom.thi360.support.workflow.JdbcBusinessCalendarRepository.StoredCalendar;

@Service
class BusinessCalendarService {

    static final int MIN_YEAR = 1970;
    static final int MAX_YEAR = 2100;
    static final int MAX_SOURCE_LENGTH = 200;
    static final String AUDIT_MODULE = "support";
    static final String AUDIT_ACTION = "BUSINESS_CALENDAR_UPDATED";
    static final String AUDIT_TARGET_TYPE = "BUSINESS_CALENDAR";
    private static final String CODE_VERSION_CONFLICT = "VERSION_CONFLICT";
    private static final String UNIQUE_VIOLATION = "23505";

    private final JdbcBusinessCalendarRepository repository;
    private final CurrentUserProvider currentUserProvider;
    private final AuditRecorder audit;
    private final Clock clock;
    private final AppMessages messages;

    BusinessCalendarService(
            JdbcBusinessCalendarRepository repository,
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

    @Transactional(readOnly = true)
    OverviewResponse overview() {
        int currentYear = Year.now(clock.withZone(SupportSlaCalendar.ZONE)).getValue();
        int nextYear = currentYear + 1;
        List<YearSummary> years = repository.listYearSummaries();
        boolean currentConfigured = years.stream().anyMatch(y -> y.year() == currentYear);
        boolean nextConfigured = years.stream().anyMatch(y -> y.year() == nextYear);
        return new OverviewResponse(currentYear, nextYear, currentConfigured, nextConfigured, years);
    }

    @Transactional(readOnly = true)
    CalendarResponse getYear(int year) {
        validateYear(year);
        return repository.findYearDetail(year)
                .map(BusinessCalendarService::toResponse)
                .orElseGet(() -> new CalendarResponse(year, false, null, List.of(), 0, null, null));
    }

    @Transactional
    CalendarResponse saveYear(int year, SaveRequest request) {
        ValidatedSave validated = validateSave(year, request);
        ActorSnapshot actor = resolveActor();
        Instant now = clock.instant();

        StoredCalendar existing = repository.lockYearForUpdate(year).orElse(null);
        StoredCalendar saved;
        if (existing == null) {
            if (validated.expectedVersion() != 0) {
                throw new ConflictException(CODE_VERSION_CONFLICT);
            }
            try {
                saved = repository.insertYear(
                        year,
                        validated.source(),
                        validated.holidays(),
                        now,
                        actor.id(),
                        actor.realm(),
                        actor.username());
            } catch (DataIntegrityViolationException ex) {
                if (isUniqueViolation(ex)) {
                    throw new ConflictException(CODE_VERSION_CONFLICT);
                }
                throw ex;
            }
        } else {
            if (existing.version() != validated.expectedVersion()) {
                throw new ConflictException(CODE_VERSION_CONFLICT);
            }
            saved = repository.updateYear(
                    existing,
                    validated.source(),
                    validated.holidays(),
                    now,
                    actor.id(),
                    actor.realm(),
                    actor.username());
        }

        recordAudit(actor, existing, saved);
        return toResponse(saved);
    }

    private void validateYear(int year) {
        if (year < MIN_YEAR || year > MAX_YEAR) {
            throw new ValidationException(List.of(
                    new FieldError("year", "RANGE", messages.get("support.holiday.year.invalid"))));
        }
    }

    private ValidatedSave validateSave(int year, SaveRequest request) {
        List<FieldError> errors = new ArrayList<>();
        if (year < MIN_YEAR || year > MAX_YEAR) {
            errors.add(new FieldError("year", "RANGE", messages.get("support.holiday.year.invalid")));
        }

        Integer expectedVersion = request == null ? null : request.version();
        if (expectedVersion == null || expectedVersion < 0) {
            errors.add(new FieldError("version", "REQUIRED", messages.get("support.holiday.version.required")));
        }

        String source = request == null || request.source() == null ? "" : request.source().strip();
        if (source.isEmpty()) {
            errors.add(new FieldError("source", "NOT_BLANK", messages.get("support.holiday.source.required")));
        } else if (source.length() > MAX_SOURCE_LENGTH) {
            errors.add(new FieldError("source", "SIZE", messages.get("support.holiday.source.size")));
        }

        List<LocalDate> rawHolidays = request == null ? null : request.holidays();
        List<LocalDate> sortedHolidays = List.of();
        if (rawHolidays == null) {
            errors.add(new FieldError("holidays", "REQUIRED", messages.get("support.holiday.holidays.required")));
        } else {
            Set<LocalDate> seen = new LinkedHashSet<>();
            boolean outOfYearFound = false;
            boolean duplicateFound = false;
            for (LocalDate day : rawHolidays) {
                if (day == null || day.getYear() != year) {
                    outOfYearFound = true;
                } else if (!seen.add(day)) {
                    duplicateFound = true;
                }
            }
            if (outOfYearFound) {
                errors.add(new FieldError("holidays", "OUT_OF_YEAR", messages.get("support.holiday.date.outOfYear")));
            }
            if (duplicateFound) {
                errors.add(new FieldError("holidays", "DUPLICATE_DATE", messages.get("support.holiday.date.duplicate")));
            }
            if (!outOfYearFound && !duplicateFound) {
                sortedHolidays = List.copyOf(new TreeSet<>(seen));
            }
        }

        if (!errors.isEmpty()) {
            throw new ValidationException(errors);
        }
        return new ValidatedSave(source, sortedHolidays, expectedVersion);
    }

    private void recordAudit(ActorSnapshot actor, StoredCalendar before, StoredCalendar after) {
        Set<LocalDate> beforeSet = before == null ? Set.of() : Set.copyOf(before.holidays());
        Set<LocalDate> afterSet = Set.copyOf(after.holidays());

        List<String> addedDates = after.holidays().stream()
                .filter(day -> !beforeSet.contains(day))
                .map(LocalDate::toString)
                .toList();
        List<String> removedDates = (before == null ? List.<LocalDate>of() : before.holidays()).stream()
                .filter(day -> !afterSet.contains(day))
                .map(LocalDate::toString)
                .toList();

        Map<String, Object> beforeMap = before == null ? null : auditState(before);
        Map<String, Object> afterMap = new LinkedHashMap<>(auditState(after));
        afterMap.put("addedDates", addedDates);
        afterMap.put("removedDates", removedDates);

        String yearText = String.valueOf(after.year());
        audit.record(AuditEvent.builder(AUDIT_MODULE, AUDIT_ACTION)
                .target(AUDIT_TARGET_TYPE, yearText, yearText)
                .before(beforeMap)
                .after(afterMap)
                .actor(actor.id(), actor.username(), null, actor.type())
                .build());
    }

    private static Map<String, Object> auditState(StoredCalendar calendar) {
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("year", calendar.year());
        state.put("source", calendar.source());
        state.put("version", calendar.version());
        state.put("holidays", calendar.holidays().stream().map(LocalDate::toString).toList());
        return state;
    }

    private ActorSnapshot resolveActor() {
        return currentUserProvider.getCurrentUser()
                .map(BusinessCalendarService::toActorSnapshot)
                .orElse(new ActorSnapshot(null, null, null, AuditActorType.SYSTEM));
    }

    private static ActorSnapshot toActorSnapshot(CurrentUser user) {
        AuditActorType type = user.realm() == Realm.MASTER ? AuditActorType.PLATFORM : AuditActorType.USER;
        return new ActorSnapshot(user.id(), user.realm(), user.username(), type);
    }

    private static CalendarResponse toResponse(StoredCalendar stored) {
        return new CalendarResponse(
                stored.year(),
                true,
                stored.source(),
                stored.holidays(),
                stored.version(),
                stored.updatedAt(),
                stored.updatedByName());
    }

    private static boolean isUniqueViolation(DataIntegrityViolationException ex) {
        for (Throwable cur = ex; cur != null; cur = cur.getCause()) {
            if (cur instanceof SQLException sqlEx && UNIQUE_VIOLATION.equals(sqlEx.getSQLState())) {
                return true;
            }
        }
        return false;
    }

    private record ValidatedSave(String source, List<LocalDate> holidays, int expectedVersion) {}

    private record ActorSnapshot(UUID id, Realm realm, String username, AuditActorType type) {}
}
