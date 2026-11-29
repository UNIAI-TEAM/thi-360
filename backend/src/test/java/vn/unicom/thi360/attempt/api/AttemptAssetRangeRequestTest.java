package vn.unicom.thi360.attempt.api;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import vn.unicom.thi360.attempt.api.AttemptAssetController.RangeRequest;
import vn.unicom.thi360.shared.storage.ByteRange;

class AttemptAssetRangeRequestTest {

    private static final long SIZE = 1000;

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"bytes=0-9,20-29", "bytes=0-9, 500-, -10", "bytes=0-9,5000-6000", "bytes=0-9,,20-29"})
    void noRangeOrSeveralRangesServeTheWholeObject(String header) {
        assertThat(RangeRequest.parse(header, SIZE)).isInstanceOf(RangeRequest.Whole.class);
    }

    @ParameterizedTest
    @CsvSource({
        "bytes=0-0, 0, 0",
        "bytes=0-, 0, 999",
        "bytes=100-199, 100, 199",
        "bytes=900-5000, 900, 999",
        "bytes=-10, 990, 999",
        "bytes=-5000, 0, 999",
        "bytes= 5-6 , 5, 6",
        "'bytes=0-9,', 0, 9",
        "'bytes=,0-9', 0, 9"
    })
    void singleSatisfiableRangeIsPartial(String header, long start, long end) {
        assertThat(RangeRequest.parse(header, SIZE)).isEqualTo(new RangeRequest.Partial(new ByteRange(start, end)));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "bytes=1000-", "bytes=5-4", "bytes=-0", "bytes=abc-def", "invalid-range", "bytes=", "bytes=,", "bytes=-",
        "bytes=1-2,x", "items=0-1", "bytes=+1-2", "bytes=99999999999999999999-"
    })
    void unsatisfiableOrMalformedRangeIsRefused(String header) {
        assertThat(RangeRequest.parse(header, SIZE)).isInstanceOf(RangeRequest.Unsatisfiable.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"bytes=0-", "bytes=-1"})
    void emptyObjectHasNoSatisfiableRange(String header) {
        assertThat(RangeRequest.parse(header, 0)).isInstanceOf(RangeRequest.Unsatisfiable.class);
    }
}
