package vn.unicom.thi360.attempt.application;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Browser caching of attempt question assets (spec R-5) and the per-part asset-set cache that
 * keeps authorization from reloading the whole paper (spec R-6).
 *
 * @param maxAge upper bound of {@code max-age} for an in-progress attempt (AC-30)
 * @param setTtlWithoutDeadline lifetime of a part's asset-set key when the attempt has no deadline (AC-40)
 * @param cacheTimeout budget of one cache read or write before falling back to the database (AC-39)
 */
@ConfigurationProperties(prefix = "thi360.attempt.assets")
public record AttemptAssetProperties(Duration maxAge, Duration setTtlWithoutDeadline, Duration cacheTimeout) {

    public AttemptAssetProperties {
        maxAge = positiveOr(maxAge, Duration.ofHours(1));
        setTtlWithoutDeadline = positiveOr(setTtlWithoutDeadline, Duration.ofHours(24));
        cacheTimeout = positiveOr(cacheTimeout, Duration.ofMillis(200));
    }

    private static Duration positiveOr(Duration value, Duration fallback) {
        return value == null || value.isZero() || value.isNegative() ? fallback : value;
    }
}
