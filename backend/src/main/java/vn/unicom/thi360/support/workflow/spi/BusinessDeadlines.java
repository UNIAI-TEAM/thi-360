package vn.unicom.thi360.support.workflow.spi;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Calculate from an attested source milestone; calculation never pays, grants, or confirms a
 * receipt.
 */
public interface BusinessDeadlines {
    enum Rule {
        VERIFIED_PAYMENT_48H_V1,
        VALID_EMAIL_3D_V1,
        REFUND_APPROVED_7D_V1
    }

    record Milestone(UUID sourceId, Instant effectiveAt) {
        public Milestone {
            java.util.Objects.requireNonNull(sourceId);
            java.util.Objects.requireNonNull(effectiveAt);
        }
    }

    record CalendarRef(String version, String source) {}

    sealed interface Result permits Known, MissingYear {}

    record Known(Rule rule, Milestone origin, Instant dueAt, Map<Integer, CalendarRef> calendars)
            implements Result {
        public Known {
            calendars = Map.copyOf(calendars);
        }
    }

    record MissingYear(Rule rule, Milestone origin, int year) implements Result {}

    Result calculate(Rule rule, Milestone origin);
}
