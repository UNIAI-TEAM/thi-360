package vn.unicom.thi360.shared.appversion;

import java.util.Locale;
import java.util.Objects;
import java.util.OptionalLong;

public record AppBuild(Platform platform, OptionalLong build) {

    public enum Platform {
        ANDROID,
        IOS,
        UNKNOWN;

        public String wireValue() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    public AppBuild {
        Objects.requireNonNull(platform, "platform must not be null");
        Objects.requireNonNull(build, "build must not be null");
        if (platform == Platform.UNKNOWN && build.isPresent()) {
            throw new IllegalArgumentException("UNKNOWN platform cannot carry a build number");
        }
        if (build.isPresent() && build.getAsLong() <= 0L) {
            throw new IllegalArgumentException("build must be positive");
        }
    }

    public static AppBuild unknown() {
        return new AppBuild(Platform.UNKNOWN, OptionalLong.empty());
    }

    public static AppBuild unknownBuild(Platform platform) {
        return new AppBuild(platform, OptionalLong.empty());
    }

    public static AppBuild of(Platform platform, long build) {
        return new AppBuild(platform, OptionalLong.of(build));
    }

    public boolean isUnknown() {
        return platform == Platform.UNKNOWN || build.isEmpty();
    }

    public String buildSegment() {
        return build.isPresent() ? Long.toString(build.getAsLong()) : "unknown";
    }
}
