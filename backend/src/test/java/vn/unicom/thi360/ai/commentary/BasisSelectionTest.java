package vn.unicom.thi360.ai.commentary;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.ai.application.commentary.BasisSelection;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.BasisItem;

class BasisSelectionTest {

    private static final Instant T0 = Instant.parse("2026-12-09T08:00:00Z");

    @Test
    void ac59_selectsUpToTenAcrossFourTiersWithNewestAndUuidTieBreakAndSkipsMissingMedia() {
        BasisItem w1 = item("00000000-0000-0000-0000-000000000101", "WRONG", T0.plusSeconds(30));
        BasisItem w2 = item("00000000-0000-0000-0000-000000000102", "WRONG", T0.plusSeconds(20));
        BasisItem w3 = item("00000000-0000-0000-0000-000000000103", "WRONG", T0.plusSeconds(10));

        BasisItem p1 = item("00000000-0000-0000-0000-000000000201", "PARTIAL", T0.plusSeconds(200));
        BasisItem p2 = item("00000000-0000-0000-0000-000000000202", "PARTIAL", T0.plusSeconds(100));

        BasisItem b1 = item("00000000-0000-0000-0000-000000000301", "BLANK", T0.plusSeconds(400));
        BasisItem b2 = item("00000000-0000-0000-0000-000000000302", "BLANK", T0.plusSeconds(300));
        BasisItem b3 = item("00000000-0000-0000-0000-000000000303", "BLANK", T0.plusSeconds(200));
        BasisItem b4 = item("00000000-0000-0000-0000-000000000304", "BLANK", T0.plusSeconds(100));

        BasisItem c1 = item("00000000-0000-0000-0000-000000000401", "CORRECT", T0.plusSeconds(10));
        BasisItem c2 = item("00000000-0000-0000-0000-000000000402", "CORRECT", T0.plusSeconds(20));
        BasisItem c3 = item("00000000-0000-0000-0000-000000000403", "CORRECT", T0.plusSeconds(30));
        BasisItem c4 = item("00000000-0000-0000-0000-000000000404", "CORRECT", T0.plusSeconds(500));
        BasisItem c5 = item("00000000-0000-0000-0000-000000000405", "CORRECT", T0.plusSeconds(500));

        List<BasisItem> fourteen = List.of(w1, w2, w3, p1, p2, b1, b2, b3, b4, c1, c2, c3, c4, c5);
        List<BasisItem> expected = List.of(w1, w2, w3, p1, p2, b1, b2, b3, b4, c4);

        assertThat(BasisSelection.select(fourteen, ignored -> true)).containsExactlyElementsOf(expected);

        List<BasisItem> shuffled = new ArrayList<>(fourteen);
        Collections.shuffle(shuffled, new Random(42L));
        assertThat(BasisSelection.select(shuffled, ignored -> true)).containsExactlyElementsOf(expected);

        BasisItem w4 = item("00000000-0000-0000-0000-000000000100", "WRONG", T0.plusSeconds(999));
        List<BasisItem> fifteen = new ArrayList<>(fourteen);
        fifteen.add(w4);
        Set<UUID> missingMedia = Set.of(w4.itemId());

        assertThat(BasisSelection.select(fifteen, i -> !missingMedia.contains(i.itemId())))
                .containsExactlyElementsOf(expected);

        assertThat(BasisSelection.select(fifteen, ignored -> true))
                .containsExactly(w4, w1, w2, w3, p1, p2, b1, b2, b3, b4);
    }

    @Test
    void ac59c_wrongTierAlwaysPrecedesNewerPartialTier() {
        List<BasisItem> items = new ArrayList<>();
        List<BasisItem> wrongs = new ArrayList<>();
        for (int i = 1; i <= 7; i++) {
            BasisItem w = item(
                    String.format("00000000-0000-0000-0000-0000000010%02d", i),
                    "WRONG",
                    T0.plusSeconds(100 - i));
            wrongs.add(w);
            items.add(w);
        }
        List<BasisItem> partials = new ArrayList<>();
        for (int i = 1; i <= 5; i++) {
            BasisItem p = item(
                    String.format("00000000-0000-0000-0000-0000000020%02d", i),
                    "PARTIAL",
                    T0.plusSeconds(1000 - i));
            partials.add(p);
            items.add(p);
        }

        Collections.shuffle(items, new Random(7L));
        List<BasisItem> selected = BasisSelection.select(items, ignored -> true);

        assertThat(selected).containsExactly(
                wrongs.get(0), wrongs.get(1), wrongs.get(2), wrongs.get(3),
                wrongs.get(4), wrongs.get(5), wrongs.get(6),
                partials.get(0), partials.get(1), partials.get(2));
        assertThat(selected).doesNotContain(partials.get(3), partials.get(4));
    }

    private static BasisItem item(String uuid, String outcome, Instant answeredAt) {
        return new BasisItem(
                UUID.fromString(uuid),
                UUID.randomUUID(),
                UUID.randomUUID(),
                1,
                UUID.randomUUID(),
                List.of(UUID.randomUUID()),
                List.of("Dáº¡ng 1"),
                List.of("Form 1"),
                outcome,
                answeredAt,
                answeredAt.plusSeconds(60));
    }
}
