package vn.unicom.thi360.attempt.analysis.suggestion;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

public record PracticeSuggestion(
        UUID entitlementId,
        UUID examId,
        String title,
        Scope scope,
        int remainingAttempts,
        Instant expiresAt,
        int attemptsTaken) {

    public PracticeSuggestion {
        Objects.requireNonNull(entitlementId, "entitlementId must not be null");
        Objects.requireNonNull(examId, "examId must not be null");
        title = title == null ? "" : title;
        Objects.requireNonNull(scope, "scope must not be null");
    }

    public enum Scope {
        SUBJECT,
        PART,
        FULL;

        public static Scope parse(String raw) {
            if (raw == null || raw.isBlank()) {
                return FULL;
            }
            return switch (raw.trim().toUpperCase(Locale.ROOT)) {
                case "SUBJECT" -> SUBJECT;
                case "PART" -> PART;
                default -> FULL;
            };
        }
    }

    public sealed interface Suggestions permits Suggestions.Exams, Suggestions.Storefront {

        record Exams(List<PracticeSuggestion> items) implements Suggestions {
            public Exams {
                items = List.copyOf(items);
                if (items.isEmpty() || items.size() > PracticeSuggestionRanker.MAX_SUGGESTIONS) {
                    throw new IllegalArgumentException("Exams suggestions must contain 1 to 3 items");
                }
            }
        }

        record Storefront(String storefrontKind) implements Suggestions {
            public Storefront {
                Objects.requireNonNull(storefrontKind, "storefrontKind must not be null");
            }
        }
    }
}
