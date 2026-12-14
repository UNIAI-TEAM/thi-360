package vn.unicom.thi360.shared.push;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("thi360.push")
public record PushProperties(
        @DefaultValue("PT5S") Duration connectTimeout,
        @DefaultValue("PT10S") Duration requestTimeout,
        @DefaultValue Apns apns,
        @DefaultValue Fcm fcm) {

    public static final String DEFAULT_APNS_TOPIC = "vn.unicom.thi360";
    public static final String DEFAULT_APNS_SANDBOX_URL = "https://api.sandbox.push.apple.com";
    public static final String DEFAULT_APNS_PRODUCTION_URL = "https://api.push.apple.com";
    public static final String DEFAULT_FCM_BASE_URL = "https://fcm.googleapis.com";
    public static final String DEFAULT_FCM_TOKEN_URI = "https://oauth2.googleapis.com/token";
    public static final Duration DEFAULT_CONNECT_TIMEOUT = Duration.ofSeconds(5);
    public static final Duration DEFAULT_REQUEST_TIMEOUT = Duration.ofSeconds(10);

    public PushProperties {
        connectTimeout = requirePositive(
                "thi360.push.connect-timeout", connectTimeout == null ? DEFAULT_CONNECT_TIMEOUT : connectTimeout);
        requestTimeout = requirePositive(
                "thi360.push.request-timeout", requestTimeout == null ? DEFAULT_REQUEST_TIMEOUT : requestTimeout);
        apns = apns == null ? Apns.empty() : apns;
        fcm = fcm == null ? Fcm.empty() : fcm;
    }

    public record Apns(
            String keyId,
            String teamId,
            String keyPath,
            @DefaultValue(DEFAULT_APNS_TOPIC) String topic,
            @DefaultValue(DEFAULT_APNS_SANDBOX_URL) String sandboxBaseUrl,
            @DefaultValue(DEFAULT_APNS_PRODUCTION_URL) String productionBaseUrl) {

        public Apns {
            keyId = trimToNull(keyId);
            teamId = trimToNull(teamId);
            keyPath = trimToNull(keyPath);
            topic = defaultIfBlank(topic, DEFAULT_APNS_TOPIC);
            sandboxBaseUrl = stripTrailingSlash(defaultIfBlank(sandboxBaseUrl, DEFAULT_APNS_SANDBOX_URL));
            productionBaseUrl = stripTrailingSlash(defaultIfBlank(productionBaseUrl, DEFAULT_APNS_PRODUCTION_URL));
        }

        public static Apns empty() {
            return new Apns(
                    null,
                    null,
                    null,
                    DEFAULT_APNS_TOPIC,
                    DEFAULT_APNS_SANDBOX_URL,
                    DEFAULT_APNS_PRODUCTION_URL);
        }

        @Override
        public String toString() {
            return "Apns[configured=" + (keyId != null && teamId != null && keyPath != null)
                    + ", topic=" + topic + "]";
        }
    }

    public record Fcm(
            String serviceAccountPath,
            @DefaultValue(DEFAULT_FCM_BASE_URL) String baseUrl,
            String tokenUriOverride) {

        public Fcm {
            serviceAccountPath = trimToNull(serviceAccountPath);
            baseUrl = stripTrailingSlash(defaultIfBlank(baseUrl, DEFAULT_FCM_BASE_URL));
            tokenUriOverride = trimToNull(tokenUriOverride);
        }

        public static Fcm empty() {
            return new Fcm(null, DEFAULT_FCM_BASE_URL, null);
        }

        @Override
        public String toString() {
            return "Fcm[configured=" + (serviceAccountPath != null) + "]";
        }
    }

    private static Duration requirePositive(String name, Duration value) {
        if (value.isNegative() || value.isZero()) {
            throw new IllegalArgumentException(name + " must be a positive duration (was " + value + ")");
        }
        return value;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.strip();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String defaultIfBlank(String value, String fallback) {
        String trimmed = trimToNull(value);
        return trimmed == null ? fallback : trimmed;
    }

    private static String stripTrailingSlash(String url) {
        int end = url.length();
        while (end > 0 && url.charAt(end - 1) == '/') {
            end--;
        }
        return url.substring(0, end);
    }
}
