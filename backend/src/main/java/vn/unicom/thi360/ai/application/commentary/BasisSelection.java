package vn.unicom.thi360.ai.application.commentary;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.BasisItem;

public final class BasisSelection {

    public static final int MAX_ITEMS_PER_TARGET = 10;
    public static final int MAX_ITEMS_PER_PRELIMINARY_TARGET = 5;

    private static final Comparator<BasisItem> SELECTION_ORDER = Comparator
            .comparingInt((BasisItem item) -> outcomeRank(item.outcome()))
            .thenComparing(
                    Comparator.comparing(
                            BasisSelection::effectiveAnsweredAt,
                            Comparator.nullsLast(Comparator.reverseOrder())))
            .thenComparing(BasisItem::itemId);

    private BasisSelection() {}

    public static List<BasisItem> select(
            List<BasisItem> candidates, Predicate<BasisItem> eligibleForText) {
        return select(candidates, eligibleForText, MAX_ITEMS_PER_TARGET);
    }

    public static List<BasisItem> select(
            List<BasisItem> candidates, Predicate<BasisItem> eligibleForText, int limit) {
        Objects.requireNonNull(eligibleForText, "eligibleForText must not be null");
        if (candidates == null || candidates.isEmpty() || limit <= 0) {
            return List.of();
        }
        List<BasisItem> sorted = new ArrayList<>();
        Set<UUID> seen = new HashSet<>();
        for (BasisItem item : candidates) {
            if (item == null || item.itemId() == null || outcomeRank(item.outcome()) >= 4) {
                continue;
            }
            if (seen.add(item.itemId())) {
                sorted.add(item);
            }
        }
        sorted.sort(SELECTION_ORDER);

        List<BasisItem> selected = new ArrayList<>(Math.min(limit, sorted.size()));
        for (BasisItem item : sorted) {
            if (selected.size() >= limit) {
                break;
            }
            if (eligibleForText.test(item)) {
                selected.add(item);
            }
        }
        return List.copyOf(selected);
    }

    static int outcomeRank(String outcome) {
        if (outcome == null) {
            return 4;
        }
        return switch (outcome) {
            case "WRONG" -> 0;
            case "PARTIAL" -> 1;
            case "BLANK" -> 2;
            case "CORRECT" -> 3;
            default -> 4;
        };
    }

    private static Instant effectiveAnsweredAt(BasisItem item) {
        return item.answeredAt() != null ? item.answeredAt() : item.attemptFinishedAt();
    }
}
