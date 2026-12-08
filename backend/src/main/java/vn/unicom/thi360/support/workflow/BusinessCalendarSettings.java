package vn.unicom.thi360.support.workflow;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.LocalDate;
import java.util.Map;
import java.util.Set;

@ConfigurationProperties("thi360.operations.business-calendar")
record BusinessCalendarSettings(Map<Integer, Year> years) {
    BusinessCalendarSettings {
        years = years == null ? Map.of() : Map.copyOf(years);
        years.forEach(
                (number, year) -> {
                    if (number < 1
                            || number > 9999
                            || year.holidays().stream().anyMatch(day -> day.getYear() != number))
                        throw new IllegalArgumentException("Holiday outside its calendar year");
                });
    }

    record Year(String version, String source, Set<LocalDate> holidays) {
        Year {
            if (version == null
                    || version.isBlank()
                    || source == null
                    || source.isBlank()
                    || holidays == null)
                throw new IllegalArgumentException(
                        "An annual calendar needs version, source and an explicit holiday set");
            holidays = Set.copyOf(holidays);
        }
    }
}
