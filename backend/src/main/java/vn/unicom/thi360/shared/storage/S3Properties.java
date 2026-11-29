package vn.unicom.thi360.shared.storage;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties(prefix = "thi360.s3")
public record S3Properties(
        @DefaultValue("s3") String mode,
        String endpoint,
        String bucket,
        String accessKey,
        String secretKey,
        @DefaultValue("us-east-1") String region,
        @DefaultValue("false") boolean autoCreateBucket,
        @DefaultValue("200") int poolMax,
        @DefaultValue("10s") Duration poolAcquireTimeout
) {

    /**
     * Waiting for a pooled connection counts against each S3 call attempt, so an acquire timeout
     * at or above {@link #CALL_ATTEMPT_TIMEOUT} would time the attempt out first and surface as a
     * gateway error after retries instead of a prompt 503.
     */
    public static final Duration CALL_ATTEMPT_TIMEOUT = Duration.ofSeconds(15);

    public S3Properties {
        if (poolMax < 1) {
            throw new IllegalArgumentException("thi360.s3.pool-max must be at least 1");
        }
        if (poolAcquireTimeout == null
                || poolAcquireTimeout.isNegative()
                || poolAcquireTimeout.isZero()
                || poolAcquireTimeout.compareTo(CALL_ATTEMPT_TIMEOUT) >= 0) {
            throw new IllegalArgumentException(
                    "thi360.s3.pool-acquire-timeout must be greater than 0 and less than " + CALL_ATTEMPT_TIMEOUT);
        }
    }
}
