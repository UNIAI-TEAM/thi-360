package vn.unicom.thi360.support.intake.spi;

import java.time.Instant;
import java.util.Map;
import vn.unicom.thi360.support.workflow.spi.BusinessDeadlines.CalendarRef;

/** Safe read model for an order the desk operator can already open. No payment command or credentials. */
public record PurchaseGrantClock(State state, Instant receivedAt, Instant dueAt, Instant grantedAt,
                                String ruleVersion, Map<Integer, CalendarRef> calendars, Integer missingYear) {
    public enum State { UNKNOWN, PENDING_GRANT, DUE_UNGRANTED, GRANTED_ON_TIME, GRANTED_LATE, REFUNDED_WITHOUT_GRANT }
}
