package vn.unicom.thi360.attempt.application;

import java.util.Locale;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.attempt.domain.AttemptTiming;
import vn.unicom.thi360.attempt.domain.NavigationMode;

/**
 * Policy governing attempt navigation rules (BS §4, LT L7/F7/F19, AT-8, UNI-3146).
 *
 * <p>{@link NavigationMode#FREE}: all non-after-start parts open on start with a shared deadline,
 * manual part finishing is rejected ({@code 409 PART_FINISH_NOT_ALLOWED}), and submission is
 * permitted from any part. {@link NavigationMode#SEQUENTIAL}: parts run sequentially.
 *
 * <p>Prefers the exam-level {@code navigationMode} snapshotted into {@code exam_version.config}
 * (UNI-3146), falling back to the legacy exam-kind default ({@code THPTQG} = {@code FREE}, others =
 * {@code SEQUENTIAL}) only for versions published before {@code navigationMode} existed.
 */
@Component
public class AttemptNavigationPolicy {

    public static final String FREE_NAVIGATION_EXAM_KIND = "THPTQG";

    private static final AttemptNavigationPolicy DEFAULT = new AttemptNavigationPolicy();

    public static AttemptNavigationPolicy defaultPolicy() {
        return DEFAULT;
    }

    /** Legacy fallback resolving the default navigation mode from an exam kind code. */
    public static NavigationMode resolveModeForExamKind(String examKindCode) {
        if (examKindCode == null) {
            return NavigationMode.SEQUENTIAL;
        }
        String normalized = examKindCode.trim().toUpperCase(Locale.ROOT);
        return FREE_NAVIGATION_EXAM_KIND.equals(normalized)
                ? NavigationMode.FREE
                : NavigationMode.SEQUENTIAL;
    }

    /** Legacy fallback resolving the default navigation mode from an exam kind code. */
    public NavigationMode resolveForExamKind(String examKindCode) {
        return resolveModeForExamKind(examKindCode);
    }

    /**
     * Resolves the snapshotted {@link NavigationMode} from the published version's configured
     * {@code examNavigationMode} (falling back to {@code examKindCode} when absent), combined with
     * timing mode and part count (BS §4, R1-4, UNI-3146). Multi-part {@link AttemptTiming#PER_PART}
     * attempts always stay {@link NavigationMode#SEQUENTIAL} so independent per-part timers never
     * run concurrently.
     */
    public NavigationMode resolve(
            String examNavigationMode,
            String examKindCode,
            AttemptTiming timing,
            int partCount) {
        NavigationMode configured = parseConfiguredMode(examNavigationMode);
        NavigationMode preferred =
                configured != null ? configured : resolveForExamKind(examKindCode);
        if (preferred == NavigationMode.FREE
                && (timing == AttemptTiming.SHARED || partCount <= 1)) {
            return NavigationMode.FREE;
        }
        return NavigationMode.SEQUENTIAL;
    }

    /** Legacy 3-arg overload for callers/versions without an exam-level {@code navigationMode}. */
    public NavigationMode resolve(String examKindCode, AttemptTiming timing, int partCount) {
        return resolve(null, examKindCode, timing, partCount);
    }

    private static NavigationMode parseConfiguredMode(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        if ("FREE".equals(normalized)) {
            return NavigationMode.FREE;
        }
        if ("SEQUENTIAL".equals(normalized)) {
            return NavigationMode.SEQUENTIAL;
        }
        return null;
    }

    /** Returns {@code true} when all non-after-start parts should open immediately on start. */
    public boolean opensAllPartsOnStart(NavigationMode mode) {
        return mode == NavigationMode.FREE;
    }

    /** Returns {@code true} when manual per-part finishing is allowed for the attempt mode. */
    public boolean allowsPartFinish(NavigationMode mode) {
        return mode == NavigationMode.SEQUENTIAL;
    }

    /** Returns {@code true} when submission requires all prior parts finished and last part open. */
    public boolean requiresLastPartForSubmit(NavigationMode mode) {
        return mode == NavigationMode.SEQUENTIAL;
    }
}
