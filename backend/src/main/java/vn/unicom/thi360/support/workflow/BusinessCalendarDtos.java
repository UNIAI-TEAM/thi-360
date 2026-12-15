package vn.unicom.thi360.support.workflow;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

final class BusinessCalendarDtos {

    private BusinessCalendarDtos() {}

    @Schema(name = "SupportHolidayYearSummary")
    record YearSummary(
            int year,
            String source,
            int holidayCount,
            int version,
            Instant updatedAt,
            String updatedByName) {}

    @Schema(name = "SupportHolidayOverviewResponse")
    record OverviewResponse(
            int currentYear,
            int nextYear,
            boolean currentYearConfigured,
            boolean nextYearConfigured,
            List<YearSummary> years) {}

    @Schema(name = "SupportHolidayCalendarResponse")
    record CalendarResponse(
            int year,
            boolean configured,
            String source,
            List<LocalDate> holidays,
            int version,
            Instant updatedAt,
            String updatedByName) {}

    @Schema(name = "SaveSupportHolidayCalendarRequest")
    record SaveRequest(
            String source,
            List<LocalDate> holidays,
            Integer version) {}
}
