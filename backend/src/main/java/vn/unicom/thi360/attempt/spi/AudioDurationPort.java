package vn.unicom.thi360.attempt.spi;

import java.math.BigDecimal;
import java.util.Objects;

public interface AudioDurationPort {

    Duration read(byte[] content, String mime);

    record Duration(BigDecimal seconds, boolean readable) {
        public static final Duration UNREADABLE = new Duration(BigDecimal.ZERO, false);

        public Duration {
            Objects.requireNonNull(seconds, "seconds must not be null");
            if (!readable && seconds.signum() != 0) {
                throw new IllegalArgumentException("Unreadable duration must have zero seconds");
            }
            if (readable && seconds.signum() <= 0) {
                throw new IllegalArgumentException("Readable duration must have positive seconds");
            }
        }
    }
}
