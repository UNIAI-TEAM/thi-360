package vn.unicom.thi360.shared.appversion;

import java.util.regex.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

@ConfigurationProperties(prefix = "thi360.app-version")
public class AppVersionProperties {

    private static final Pattern DIGITS_ONLY = Pattern.compile("^[0-9]+$");

    private final AppVersionPolicy androidPolicy;
    private final AppVersionPolicy iosPolicy;

    @ConstructorBinding
    public AppVersionProperties(PlatformPolicyConfig android, PlatformPolicyConfig ios) {
        this.androidPolicy = parseAndValidate(
                android,
                "THI360_APP_ANDROID_MINIMUM_BUILD",
                "thi360.app-version.android.minimum-build",
                "THI360_APP_ANDROID_RECOMMENDED_BUILD",
                "thi360.app-version.android.recommended-build");
        this.iosPolicy = parseAndValidate(
                ios,
                "THI360_APP_IOS_MINIMUM_BUILD",
                "thi360.app-version.ios.minimum-build",
                "THI360_APP_IOS_RECOMMENDED_BUILD",
                "thi360.app-version.ios.recommended-build");
    }

    public AppVersionPolicy policyFor(AppPlatform platform) {
        return switch (platform) {
            case ANDROID -> androidPolicy;
            case IOS -> iosPolicy;
        };
    }

    public record PlatformPolicyConfig(String minimumBuild, String recommendedBuild) {}

    private static AppVersionPolicy parseAndValidate(
            PlatformPolicyConfig config,
            String minEnvVar,
            String minPropKey,
            String recEnvVar,
            String recPropKey) {
        String rawMin = config == null ? null : config.minimumBuild();
        String rawRec = config == null ? null : config.recommendedBuild();

        Long min = parsePositiveBuild(rawMin, minEnvVar, minPropKey);
        Long rec = parsePositiveBuild(rawRec, recEnvVar, recPropKey);

        if (min == null && rec == null) {
            return AppVersionPolicy.empty();
        }
        if (min == null) {
            throw new IllegalStateException(
                    minEnvVar + " (" + minPropKey + ") must be set when " + recEnvVar + " is configured");
        }
        if (rec == null) {
            throw new IllegalStateException(
                    recEnvVar + " (" + recPropKey + ") must be set when " + minEnvVar + " is configured");
        }
        if (min > rec) {
            throw new IllegalStateException(
                    minEnvVar + " (" + min + ") must not exceed " + recEnvVar + " (" + rec + ")");
        }
        return new AppVersionPolicy(min, rec);
    }

    private static Long parsePositiveBuild(String raw, String envVar, String propKey) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        if (!DIGITS_ONLY.matcher(trimmed).matches()) {
            throw new IllegalStateException(
                    envVar + " (" + propKey + ") must be a positive 64-bit integer, got '" + raw + "'");
        }
        long parsed;
        try {
            parsed = Long.parseLong(trimmed);
        } catch (NumberFormatException ex) {
            throw new IllegalStateException(
                    envVar + " (" + propKey + ") exceeds 64-bit signed integer maximum, got '" + raw + "'", ex);
        }
        if (parsed <= 0L) {
            throw new IllegalStateException(
                    envVar + " (" + propKey + ") must be greater than 0, got '" + raw + "'");
        }
        return parsed;
    }
}
