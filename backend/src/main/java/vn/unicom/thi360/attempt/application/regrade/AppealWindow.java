package vn.unicom.thi360.attempt.application.regrade;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import vn.unicom.thi360.attempt.domain.grading.RegradeSource;
import vn.unicom.thi360.attempt.domain.grading.RegradeState;

public final class AppealWindow {

    public static final int MAX_APPEALS = 3;
    public static final Duration WINDOW_DURATION = Duration.ofDays(7);

    public record CaseSnapshot(
            RegradeSource source,
            RegradeState state,
            Instant submittedAt,
            Instant decidedAt,
            Instant resolvedAt) {
        public boolean isOpen() {
            return state == RegradeState.PENDING
                    || state == RegradeState.SUBMITTED
                    || state == RegradeState.APPROVED;
        }

        public boolean isCompletedAppeal() {
            return source == RegradeSource.APPEAL
                    && (state == RegradeState.REJECTED || state == RegradeState.RESOLVED);
        }

        public Instant completedAt() {
            return state == RegradeState.REJECTED ? decidedAt : resolvedAt;
        }
    }

    private final boolean hasOpenCase;
    private final int usedAppeals;
    private final int remaining;
    private final Instant windowEndsAt;

    private AppealWindow(boolean hasOpenCase, int usedAppeals, int remaining, Instant windowEndsAt) {
        this.hasOpenCase = hasOpenCase;
        this.usedAppeals = usedAppeals;
        this.remaining = remaining;
        this.windowEndsAt = windowEndsAt;
    }

    public static AppealWindow of(Instant firstOfficialAt, List<CaseSnapshot> cases) {
        List<CaseSnapshot> safeCases = cases == null ? List.of() : cases;

        boolean hasOpenCase = safeCases.stream().anyMatch(CaseSnapshot::isOpen);
        int usedAppeals = (int) safeCases.stream()
                .filter(c -> c.source() == RegradeSource.APPEAL)
                .count();
        int remaining = Math.max(0, MAX_APPEALS - usedAppeals);

        CaseSnapshot latestCompletedAppeal = safeCases.stream()
                .filter(CaseSnapshot::isCompletedAppeal)
                .filter(c -> c.completedAt() != null)
                .max(Comparator.comparing(CaseSnapshot::completedAt)
                        .thenComparing(c -> c.submittedAt() == null ? Instant.EPOCH : c.submittedAt()))
                .orElse(null);

        Instant anchorAt = latestCompletedAppeal != null ? latestCompletedAppeal.completedAt() : firstOfficialAt;
        Instant windowEndsAt = (remaining > 0 && !hasOpenCase && anchorAt != null)
                ? anchorAt.plus(WINDOW_DURATION)
                : null;

        return new AppealWindow(hasOpenCase, usedAppeals, remaining, windowEndsAt);
    }

    public boolean hasOpenCase() {
        return hasOpenCase;
    }

    public int usedAppeals() {
        return usedAppeals;
    }

    public int remaining() {
        return remaining;
    }

    public Instant windowEndsAt() {
        return windowEndsAt;
    }

    public boolean inWindow(Instant now) {
        Objects.requireNonNull(now, "now must not be null");
        return windowEndsAt != null && !now.isAfter(windowEndsAt);
    }

    public boolean canSubmit(
            Instant now, boolean attemptScored, boolean regrading, boolean hasFinalizedEssay) {
        return attemptScored
                && !regrading
                && hasFinalizedEssay
                && !hasOpenCase
                && remaining > 0
                && inWindow(now);
    }
}
