package vn.unicom.thi360.support.workflow;

import java.time.LocalDate;
import java.util.Optional;
import java.util.Set;

@FunctionalInterface
interface BusinessCalendarReader {

    record CalendarYear(int year, int version, String source, Set<LocalDate> holidays) {
        public CalendarYear {
            if (year < 1970 || year > 2100) {
                throw new IllegalArgumentException("Calendar year out of range");
            }
            if (version < 1 || source == null || source.isBlank() || holidays == null) {
                throw new IllegalArgumentException("Invalid annual calendar record");
            }
            if (holidays.stream().anyMatch(day -> day == null || day.getYear() != year)) {
                throw new IllegalArgumentException("Holiday outside its calendar year");
            }
            holidays = Set.copyOf(holidays);
        }

        String versionRef() {
            return "v" + version;
        }
    }

    Optional<CalendarYear> findYear(int year);
}
