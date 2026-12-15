package vn.unicom.thi360.support.workflow;

import java.time.Clock;
import java.time.Year;
import java.util.List;
import org.springframework.stereotype.Service;
import vn.unicom.thi360.support.workflow.BusinessCalendarDtos.CalendarResponse;
import vn.unicom.thi360.support.workflow.BusinessCalendarDtos.OverviewResponse;
import vn.unicom.thi360.support.workflow.BusinessCalendarDtos.SaveRequest;

@Service
class BusinessCalendarService {

    private final Clock clock;

    BusinessCalendarService(Clock clock) {
        this.clock = clock;
    }

    OverviewResponse overview() {
        int currentYear = Year.now(clock.withZone(SupportSlaCalendar.ZONE)).getValue();
        return new OverviewResponse(currentYear, currentYear + 1, false, false, List.of());
    }

    CalendarResponse getYear(int year) {
        return new CalendarResponse(year, false, null, List.of(), 0, null, null);
    }

    CalendarResponse saveYear(int year, SaveRequest request) {
        return new CalendarResponse(
                year,
                false,
                request == null ? null : request.source(),
                request == null || request.holidays() == null ? List.of() : List.copyOf(request.holidays()),
                0,
                null,
                null);
    }
}
