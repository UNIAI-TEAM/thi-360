package vn.unicom.thi360.exam.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** Hall's condition of the TSA shortages (plan T11): which rows or topic cells are short together, and of how much. */
class ExamCheckShortfallTests {
    @Test
    void competingDemandsAreShortTogetherInEitherOrder() {
        // A takes X or Y and needs 2, B takes only X and needs 1: together 3 from 2.
        var forward = ExamCheckPathPresenter.shortfall(List.of(2, 1), List.of(List.of(0, 1), List.of(0)), 0);
        var reversed = ExamCheckPathPresenter.shortfall(List.of(1, 2), List.of(List.of(0), List.of(0, 1)), 1);
        assertThat(forward.demands()).containsExactly(0, 1);
        assertThat(forward.units()).isEqualTo(2);
        assertThat(reversed.demands()).containsExactly(0, 1);
        assertThat(reversed.units()).isEqualTo(2);
    }

    @Test
    void demandsThatCanAllBeMetHaveNoShortfall() {
        assertThat(ExamCheckPathPresenter.shortfall(List.of(1, 1), List.of(List.of(0, 1), List.of(0)), -1)).isNull();
    }

    @Test
    void anUnrelatedShortDemandStaysOutOfTheComponent() {
        // C is short on its own unit; A and B share theirs without contention.
        var shortfall = ExamCheckPathPresenter.shortfall(List.of(1, 1, 2),
                List.of(List.of(0, 1), List.of(1), List.of(2)), 2);
        assertThat(shortfall.demands()).containsExactly(2);
        assertThat(shortfall.units()).isEqualTo(1);
    }

    /** Review R2-1: demands far larger than the bank's candidate cap, no recursion and no per-unit search. */
    @Test
    void largeDemandsOnTheWholeCandidateCapFinishQuickly() {
        List<Integer> all = IntStream.range(0, 20_000).boxed().toList();
        long started = System.nanoTime();
        var shortfall = ExamCheckPathPresenter.shortfall(List.of(25_000, 5_000), List.of(all, all), 0);
        long ms = (System.nanoTime() - started) / 1_000_000;
        assertThat(shortfall.demands()).containsExactly(0, 1);
        assertThat(shortfall.units()).isEqualTo(20_000);
        assertThat(ms).isLessThan(2_000L);
    }
}
