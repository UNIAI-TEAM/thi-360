package vn.unicom.thi360.support.workflow;

import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import vn.unicom.thi360.shared.ids.Ids;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.support.workflow.BusinessCalendarDtos.YearSummary;

@Repository
class JdbcBusinessCalendarRepository implements BusinessCalendarReader {

    record StoredCalendar(
            UUID id,
            int year,
            String source,
            int version,
            Instant updatedAt,
            UUID updatedBy,
            String updatedByRealm,
            String updatedByName,
            List<LocalDate> holidays) {}

    private final JdbcClient db;

    JdbcBusinessCalendarRepository(JdbcClient db) {
        this.db = db;
    }

    @Override
    public Optional<CalendarYear> findYear(int year) {
        return findYearDetail(year)
                .map(stored -> new CalendarYear(
                        stored.year(),
                        stored.version(),
                        stored.source(),
                        Set.copyOf(stored.holidays())));
    }

    List<YearSummary> listYearSummaries() {
        return db.sql(
                        """
                        SELECT y.year,
                               y.source,
                               COUNT(h.id)::integer AS holiday_count,
                               y.version,
                               y.updated_at,
                               y.updated_by_name
                        FROM support.business_calendar_year y
                        LEFT JOIN support.business_calendar_holiday h ON h.calendar_year = y.year
                        GROUP BY y.id, y.year, y.source, y.version, y.updated_at, y.updated_by_name
                        ORDER BY y.year DESC
                        """)
                .query(
                        (rs, i) -> new YearSummary(
                                rs.getInt("year"),
                                rs.getString("source"),
                                rs.getInt("holiday_count"),
                                rs.getInt("version"),
                                rs.getObject("updated_at", OffsetDateTime.class).toInstant(),
                                rs.getString("updated_by_name")))
                .list();
    }

    Optional<StoredCalendar> findYearDetail(int year) {
        return db.sql(
                        """
                        SELECT y.id,
                               y.year,
                               y.source,
                               y.version,
                               y.updated_at,
                               y.updated_by,
                               y.updated_by_realm,
                               y.updated_by_name,
                               h.holiday_date
                        FROM support.business_calendar_year y
                        LEFT JOIN support.business_calendar_holiday h ON h.calendar_year = y.year
                        WHERE y.year = ?
                        ORDER BY h.holiday_date ASC
                        """)
                .param(year)
                .query(rs -> {
                    StoredCalendar row = null;
                    List<LocalDate> dates = new ArrayList<>();
                    while (rs.next()) {
                        if (row == null) {
                            row = new StoredCalendar(
                                    rs.getObject("id", UUID.class),
                                    rs.getInt("year"),
                                    rs.getString("source"),
                                    rs.getInt("version"),
                                    rs.getObject("updated_at", OffsetDateTime.class).toInstant(),
                                    rs.getObject("updated_by", UUID.class),
                                    rs.getString("updated_by_realm"),
                                    rs.getString("updated_by_name"),
                                    List.of());
                        }
                        LocalDate holidayDate = rs.getObject("holiday_date", LocalDate.class);
                        if (holidayDate != null) {
                            dates.add(holidayDate);
                        }
                    }
                    if (row == null) {
                        return Optional.empty();
                    }
                    return Optional.of(new StoredCalendar(
                            row.id(),
                            row.year(),
                            row.source(),
                            row.version(),
                            row.updatedAt(),
                            row.updatedBy(),
                            row.updatedByRealm(),
                            row.updatedByName(),
                            List.copyOf(dates)));
                });
    }

    Optional<StoredCalendar> lockYearForUpdate(int year) {
        return lockYearRowForUpdate(year).map(this::attachHolidays);
    }

    StoredCalendar insertYear(
            int year,
            String source,
            List<LocalDate> sortedHolidays,
            Instant now,
            UUID actorId,
            Realm actorRealm,
            String actorName) {
        UUID id = Ids.newId();
        db.sql(
                        """
                        INSERT INTO support.business_calendar_year
                            (id, year, source, version, updated_at, updated_by, updated_by_realm, updated_by_name)
                        VALUES (?, ?, ?, 1, ?, ?, ?, ?)
                        """)
                .param(1, id, Types.OTHER)
                .param(2, year, Types.INTEGER)
                .param(3, source, Types.VARCHAR)
                .param(4, now.atOffset(ZoneOffset.UTC), Types.TIMESTAMP_WITH_TIMEZONE)
                .param(5, actorId, Types.OTHER)
                .param(6, actorRealm == null ? null : actorRealm.name(), Types.VARCHAR)
                .param(7, actorName, Types.VARCHAR)
                .update();
        insertHolidays(year, sortedHolidays);
        return new StoredCalendar(
                id,
                year,
                source,
                1,
                now,
                actorId,
                actorRealm == null ? null : actorRealm.name(),
                actorName,
                List.copyOf(sortedHolidays));
    }

    StoredCalendar updateYear(
            StoredCalendar existing,
            String source,
            List<LocalDate> sortedHolidays,
            Instant now,
            UUID actorId,
            Realm actorRealm,
            String actorName) {
        int nextVersion = existing.version() + 1;
        db.sql(
                        """
                        UPDATE support.business_calendar_year
                        SET source = ?,
                            version = ?,
                            updated_at = ?,
                            updated_by = ?,
                            updated_by_realm = ?,
                            updated_by_name = ?
                        WHERE year = ?
                        """)
                .param(1, source, Types.VARCHAR)
                .param(2, nextVersion, Types.INTEGER)
                .param(3, now.atOffset(ZoneOffset.UTC), Types.TIMESTAMP_WITH_TIMEZONE)
                .param(4, actorId, Types.OTHER)
                .param(5, actorRealm == null ? null : actorRealm.name(), Types.VARCHAR)
                .param(6, actorName, Types.VARCHAR)
                .param(7, existing.year(), Types.INTEGER)
                .update();
        db.sql("DELETE FROM support.business_calendar_holiday WHERE calendar_year = ?")
                .param(existing.year())
                .update();
        insertHolidays(existing.year(), sortedHolidays);
        return new StoredCalendar(
                existing.id(),
                existing.year(),
                source,
                nextVersion,
                now,
                actorId,
                actorRealm == null ? null : actorRealm.name(),
                actorName,
                List.copyOf(sortedHolidays));
    }

    private Optional<StoredCalendar> lockYearRowForUpdate(int year) {
        return db.sql(
                        """
                        SELECT id, year, source, version, updated_at, updated_by, updated_by_realm, updated_by_name
                        FROM support.business_calendar_year
                        WHERE year = ?
                        FOR UPDATE
                        """)
                .param(year)
                .query(
                        (rs, i) -> new StoredCalendar(
                                rs.getObject("id", UUID.class),
                                rs.getInt("year"),
                                rs.getString("source"),
                                rs.getInt("version"),
                                rs.getObject("updated_at", OffsetDateTime.class).toInstant(),
                                rs.getObject("updated_by", UUID.class),
                                rs.getString("updated_by_realm"),
                                rs.getString("updated_by_name"),
                                List.of()))
                .optional();
    }

    private StoredCalendar attachHolidays(StoredCalendar row) {
        List<LocalDate> dates = db.sql(
                        """
                        SELECT holiday_date
                        FROM support.business_calendar_holiday
                        WHERE calendar_year = ?
                        ORDER BY holiday_date ASC
                        """)
                .param(row.year())
                .query((rs, i) -> rs.getObject("holiday_date", LocalDate.class))
                .list();
        return new StoredCalendar(
                row.id(),
                row.year(),
                row.source(),
                row.version(),
                row.updatedAt(),
                row.updatedBy(),
                row.updatedByRealm(),
                row.updatedByName(),
                List.copyOf(dates));
    }

    private void insertHolidays(int year, List<LocalDate> sortedHolidays) {
        for (LocalDate day : sortedHolidays) {
            db.sql(
                            """
                            INSERT INTO support.business_calendar_holiday (id, calendar_year, holiday_date)
                            VALUES (?, ?, ?)
                            """)
                    .param(1, Ids.newId(), Types.OTHER)
                    .param(2, year, Types.INTEGER)
                    .param(3, day, Types.DATE)
                    .update();
        }
    }
}
