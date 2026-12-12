package vn.unicom.thi360.attempt.stats;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.attempt.application.stats.StatsFilter;
import vn.unicom.thi360.shared.api.BusinessRuleException;

class StatsFilterTest {

    @Test
    void parsesVietnamLocalDateBounds() {
        StatsFilter filter = StatsFilter.parse("2026-11-01", "2026-11-30", " BCA ", null, null);

        assertThat(filter.from()).isNotNull();
        assertThat(filter.from().instant()).isEqualTo(Instant.parse("2026-10-31T17:00:00Z"));
        assertThat(filter.from().exclusive()).isFalse();

        assertThat(filter.to()).isNotNull();
        assertThat(filter.to().instant()).isEqualTo(Instant.parse("2026-11-30T17:00:00Z"));
        assertThat(filter.to().exclusive()).isTrue();

        assertThat(filter.examKind()).isEqualTo("BCA");
        assertThat(filter.hasAttemptFilter()).isTrue();
    }

    @Test
    void parsesIsoOffsetDateTimeInclusively() {
        UUID examId = UUID.randomUUID();
        UUID graderId = UUID.randomUUID();

        StatsFilter filter = StatsFilter.parse(
                "2026-11-01T00:00:00+07:00",
                "2026-11-30T23:59:59+07:00",
                "   ",
                examId,
                graderId);

        assertThat(filter.from().instant()).isEqualTo(Instant.parse("2026-10-31T17:00:00Z"));
        assertThat(filter.from().exclusive()).isFalse();
        assertThat(filter.to().instant()).isEqualTo(Instant.parse("2026-11-30T16:59:59Z"));
        assertThat(filter.to().exclusive()).isFalse();
        assertThat(filter.examKind()).isNull();
        assertThat(filter.examId()).isEqualTo(examId);
        assertThat(filter.graderId()).isEqualTo(graderId);
        assertThat(filter.hasAttemptFilter()).isTrue();
    }

    @Test
    void handlesEmptyFilterWithoutAttemptJoin() {
        StatsFilter filter = StatsFilter.parse(null, "", "  ", null, null);

        assertThat(filter.from()).isNull();
        assertThat(filter.to()).isNull();
        assertThat(filter.examKind()).isNull();
        assertThat(filter.examId()).isNull();
        assertThat(filter.graderId()).isNull();
        assertThat(filter.hasAttemptFilter()).isFalse();
    }

    @Test
    void rejectsMalformedDateFilter() {
        assertThatThrownBy(() -> StatsFilter.parse("2026/11/01", null, null, null, null))
                .isInstanceOf(BusinessRuleException.class)
                .extracting(ex -> ((BusinessRuleException) ex).getCode())
                .isEqualTo("INVALID_DATE_FILTER");

        assertThatThrownBy(() -> StatsFilter.parse(null, "not-a-date", null, null, null))
                .isInstanceOf(BusinessRuleException.class)
                .extracting(ex -> ((BusinessRuleException) ex).getCode())
                .isEqualTo("INVALID_DATE_FILTER");
    }
}
