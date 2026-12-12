package vn.unicom.thi360.attempt.regrade;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.attempt.application.regrade.AppealWindow;
import vn.unicom.thi360.attempt.application.regrade.AppealWindow.CaseSnapshot;
import vn.unicom.thi360.attempt.domain.grading.RegradeSource;
import vn.unicom.thi360.attempt.domain.grading.RegradeState;

class AppealWindowTest {

    private static final Instant DAY_1 = Instant.parse("2026-12-01T10:00:00Z");

    @Test
    void specAc71AndAc87WindowProgression() {
        // Day 1: initial official issuance -> window ends day 8 (day 1 + 7 days)
        AppealWindow w1 = AppealWindow.of(DAY_1, List.of());
        assertThat(w1.remaining()).isEqualTo(3);
        assertThat(w1.windowEndsAt()).isEqualTo(day(8));
        assertThat(w1.inWindow(day(7))).isTrue();
        assertThat(w1.inWindow(day(8))).isTrue();
        assertThat(w1.inWindow(day(8).plusSeconds(1))).isFalse();
        assertThat(w1.canSubmit(day(7), true, false, true)).isTrue();

        // AC-87: staff regrade resolved on day 5 does NOT extend round-1 appeal window
        CaseSnapshot staffResolvedDay5 = new CaseSnapshot(
                RegradeSource.STAFF, RegradeState.RESOLVED, day(4), day(4), day(5));
        AppealWindow afterStaff = AppealWindow.of(DAY_1, List.of(staffResolvedDay5));
        assertThat(afterStaff.remaining()).isEqualTo(3);
        assertThat(afterStaff.windowEndsAt()).isEqualTo(day(8));
        assertThat(afterStaff.inWindow(day(9))).isFalse();

        // Appeal 1 submitted day 7, still APPROVED -> blocked while open
        CaseSnapshot appeal1Approved = new CaseSnapshot(
                RegradeSource.APPEAL, RegradeState.APPROVED, day(7), day(8), null);
        AppealWindow duringAppeal1 = AppealWindow.of(DAY_1, List.of(appeal1Approved));
        assertThat(duringAppeal1.hasOpenCase()).isTrue();
        assertThat(duringAppeal1.remaining()).isEqualTo(2);
        assertThat(duringAppeal1.windowEndsAt()).isNull();
        assertThat(duringAppeal1.canSubmit(day(9), true, false, true)).isFalse();

        // Appeal 1 resolved day 12 -> round 2 window ends day 19; day 18 is valid
        CaseSnapshot appeal1Resolved = new CaseSnapshot(
                RegradeSource.APPEAL, RegradeState.RESOLVED, day(7), day(8), day(12));
        AppealWindow w2 = AppealWindow.of(DAY_1, List.of(appeal1Resolved));
        assertThat(w2.remaining()).isEqualTo(2);
        assertThat(w2.windowEndsAt()).isEqualTo(day(19));
        assertThat(w2.inWindow(day(18))).isTrue();
        assertThat(w2.canSubmit(day(18), true, false, true)).isTrue();

        // Appeal 2 rejected day 19 -> round 3 window ends day 26; day 25 valid, day 27 closed
        CaseSnapshot appeal2Rejected = new CaseSnapshot(
                RegradeSource.APPEAL, RegradeState.REJECTED, day(18), day(19), null);
        AppealWindow w3 = AppealWindow.of(DAY_1, List.of(appeal1Resolved, appeal2Rejected));
        assertThat(w3.remaining()).isEqualTo(1);
        assertThat(w3.windowEndsAt()).isEqualTo(day(26));
        assertThat(w3.inWindow(day(25))).isTrue();
        assertThat(w3.inWindow(day(27))).isFalse();
        assertThat(w3.canSubmit(day(25), true, false, true)).isTrue();
        assertThat(w3.canSubmit(day(27), true, false, true)).isFalse();

        // Appeal 3 resolved day 26 -> remaining 0, cannot submit 4th
        CaseSnapshot appeal3Resolved = new CaseSnapshot(
                RegradeSource.APPEAL, RegradeState.RESOLVED, day(25), day(25), day(26));
        AppealWindow exhausted = AppealWindow.of(
                DAY_1, List.of(appeal1Resolved, appeal2Rejected, appeal3Resolved));
        assertThat(exhausted.remaining()).isEqualTo(0);
        assertThat(exhausted.windowEndsAt()).isNull();
        assertThat(exhausted.canSubmit(day(26), true, false, true)).isFalse();
    }

    @Test
    void openStaffRequestBlocksAppealSubmission() {
        CaseSnapshot openStaff = new CaseSnapshot(
                RegradeSource.STAFF, RegradeState.PENDING, day(2), null, null);
        AppealWindow w = AppealWindow.of(DAY_1, List.of(openStaff));
        assertThat(w.hasOpenCase()).isTrue();
        assertThat(w.remaining()).isEqualTo(3);
        assertThat(w.canSubmit(day(3), true, false, true)).isFalse();
    }

    @Test
    void noFirstOfficialAtMeansNoWindow() {
        AppealWindow w = AppealWindow.of(null, List.of());
        assertThat(w.windowEndsAt()).isNull();
        assertThat(w.inWindow(DAY_1)).isFalse();
        assertThat(w.canSubmit(DAY_1, true, false, true)).isFalse();
    }

    private static Instant day(int dayNumber) {
        return DAY_1.plus(Duration.ofDays(dayNumber - 1L));
    }
}
