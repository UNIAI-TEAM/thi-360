package vn.unicom.thi360.ai.domain;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import vn.unicom.thi360.identity.spi.MaskIdentity;

public final class IdentityMask {

    public static final String REPLACEMENT = "[đã ẩn]";

    private IdentityMask() {}

    public static String mask(String text, MaskIdentity id) {
        if (text == null || text.isEmpty() || id == null) {
            return text;
        }

        List<Target> targets = collectTargets(id);
        if (targets.isEmpty()) {
            return text;
        }

        String normalized = Normalizer.normalize(text, Normalizer.Form.NFC);
        boolean[] masked = new boolean[normalized.length()];
        markExistingPlaceholders(normalized, masked);
        List<Span> spans = new ArrayList<>();

        for (Target target : targets) {
            Pattern pattern = Pattern.compile(
                    Pattern.quote(target.value()),
                    Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
            Matcher matcher = pattern.matcher(normalized);
            int searchFrom = 0;
            while (searchFrom < normalized.length() && matcher.find(searchFrom)) {
                int start = matcher.start();
                int end = matcher.end();
                if (target.wholeWord() && !hasWordBoundaries(normalized, start, end)) {
                    searchFrom = nextCodePointIndex(normalized, start);
                    continue;
                }
                if (overlaps(masked, start, end)) {
                    searchFrom = nextCodePointIndex(normalized, start);
                    continue;
                }
                Arrays.fill(masked, start, end, true);
                spans.add(new Span(start, end));
                searchFrom = end;
            }
        }

        if (spans.isEmpty()) {
            return normalized;
        }

        spans.sort(Comparator.comparingInt(Span::start));
        StringBuilder out = new StringBuilder(normalized.length());
        int cursor = 0;
        for (Span span : spans) {
            out.append(normalized, cursor, span.start());
            out.append(REPLACEMENT);
            cursor = span.end();
        }
        out.append(normalized, cursor, normalized.length());
        return out.toString();
    }

    private static void markExistingPlaceholders(String normalized, boolean[] masked) {
        int index = normalized.indexOf(REPLACEMENT);
        while (index >= 0) {
            int end = index + REPLACEMENT.length();
            Arrays.fill(masked, index, end, true);
            index = normalized.indexOf(REPLACEMENT, end);
        }
    }

    private static List<Target> collectTargets(MaskIdentity id) {
        List<Target> targets = new ArrayList<>(3);
        addTarget(targets, id.email(), false);
        addTarget(targets, id.fullName(), true);
        addTarget(targets, id.username(), true);
        // Replace longer values first so overlapping spans (e.g. email containing username) collapse into one placeholder.
        targets.sort(Comparator.comparingInt((Target t) -> t.value().length())
                .reversed()
                .thenComparing(Target::wholeWord));
        return targets;
    }

    private static void addTarget(List<Target> targets, String raw, boolean wholeWord) {
        if (raw == null) {
            return;
        }
        String normalized = Normalizer.normalize(raw.strip(), Normalizer.Form.NFC);
        if (!normalized.isEmpty()) {
            targets.add(new Target(normalized, wholeWord));
        }
    }

    private static boolean hasWordBoundaries(String text, int start, int end) {
        boolean leftOk = start == 0 || !Character.isLetterOrDigit(text.codePointBefore(start));
        boolean rightOk = end == text.length() || !Character.isLetterOrDigit(text.codePointAt(end));
        return leftOk && rightOk;
    }

    private static boolean overlaps(boolean[] masked, int start, int end) {
        for (int i = start; i < end; i++) {
            if (masked[i]) {
                return true;
            }
        }
        return false;
    }

    private static int nextCodePointIndex(String text, int index) {
        return index + Character.charCount(text.codePointAt(index));
    }

    private record Target(String value, boolean wholeWord) {}

    private record Span(int start, int end) {}
}
