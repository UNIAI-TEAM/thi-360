package vn.unicom.thi360.attempt.application;

/** How long the learner's browser may keep a served attempt asset (spec R-5). */
public sealed interface AttemptAssetCachePolicy {

    String headerValue();

    record NoStore() implements AttemptAssetCachePolicy {
        @Override
        public String headerValue() {
            return "private, no-store";
        }
    }

    record PrivateMaxAge(long seconds) implements AttemptAssetCachePolicy {
        public PrivateMaxAge {
            if (seconds < 1) {
                throw new IllegalArgumentException("max-age must be at least one second");
            }
        }

        @Override
        public String headerValue() {
            return "private, max-age=" + seconds;
        }
    }
}
