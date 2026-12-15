package vn.unicom.thi360.shared.appversion;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Enumeration;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.regex.Pattern;

public final class AppBuildHeaderParser {

    public static final String PLATFORM_HEADER = "Thi360-Platform";
    public static final String BUILD_HEADER = "Thi360-App-Build";
    public static final String VERSION_HEADER = "Thi360-App-Version";

    private static final Pattern POSITIVE_BUILD_PATTERN = Pattern.compile("^[1-9][0-9]{0,18}$");
    private static final Pattern VERSION_PATTERN = Pattern.compile("^[0-9A-Za-z.+-]{1,32}$");

    private AppBuildHeaderParser() {}

    public static AppBuild parse(HttpServletRequest request) {
        if (request == null) {
            return AppBuild.unknown();
        }
        AppBuild.Platform platform = parsePlatform(singleHeader(request, PLATFORM_HEADER));
        if (platform == AppBuild.Platform.UNKNOWN) {
            return AppBuild.unknown();
        }
        OptionalLong build = parseBuild(singleHeader(request, BUILD_HEADER));
        Optional<String> version = singleHeader(request, VERSION_HEADER);
        if (build.isEmpty() || version.isEmpty() || !VERSION_PATTERN.matcher(version.get()).matches()) {
            return AppBuild.unknownBuild(platform);
        }
        return AppBuild.of(platform, build.getAsLong());
    }

    private static AppBuild.Platform parsePlatform(Optional<String> raw) {
        if (raw.isEmpty()) {
            return AppBuild.Platform.UNKNOWN;
        }
        return switch (raw.get().toUpperCase(Locale.ROOT)) {
            case "ANDROID" -> AppBuild.Platform.ANDROID;
            case "IOS" -> AppBuild.Platform.IOS;
            default -> AppBuild.Platform.UNKNOWN;
        };
    }

    private static OptionalLong parseBuild(Optional<String> raw) {
        if (raw.isEmpty() || !POSITIVE_BUILD_PATTERN.matcher(raw.get()).matches()) {
            return OptionalLong.empty();
        }
        try {
            long value = Long.parseLong(raw.get());
            return value > 0L ? OptionalLong.of(value) : OptionalLong.empty();
        } catch (NumberFormatException ex) {
            return OptionalLong.empty();
        }
    }

    private static Optional<String> singleHeader(HttpServletRequest request, String name) {
        Enumeration<String> headers = request.getHeaders(name);
        if (headers == null || !headers.hasMoreElements()) {
            return Optional.empty();
        }
        String first = headers.nextElement();
        if (headers.hasMoreElements() || first == null) {
            return Optional.empty();
        }
        String trimmed = first.trim();
        return trimmed.isEmpty() ? Optional.empty() : Optional.of(trimmed);
    }
}
