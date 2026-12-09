package vn.unicom.thi360.ai.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.regex.Pattern;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import vn.unicom.thi360.ai.domain.CallOutcome;
import vn.unicom.thi360.ai.domain.SecretKey;

public final class ProviderHttpSupport {

    private static final int MAX_BODY_BYTES = 4 * 1024 * 1024;
    private static final int MAX_PROVIDER_CODE_LEN = 128;
    private static final int MAX_DETAIL_LEN = 300;
    private static final Duration MAX_CONNECT_TIMEOUT = Duration.ofSeconds(10);
    private static final HttpClient SHARED_HTTP_CLIENT = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(MAX_CONNECT_TIMEOUT)
            .build();

    private static final Pattern BEARER_PATTERN =
            Pattern.compile("(?i)Bearer\\s+[A-Za-z0-9._~+/-]+=*");
    private static final Pattern HEADER_KEY_PATTERN =
            Pattern.compile("(?i)(x-api-key|xi-api-key)\\s*[:=]\\s*[^\\s,;\"']+");
    private static final Pattern SK_KEY_PATTERN =
            Pattern.compile("sk-[A-Za-z0-9._-]{6,}");

    private ProviderHttpSupport() {
    }

    public record RawHttpResponse(int status, String body) {
    }

    public static RestClient buildClient(RestClient.Builder builder, Duration timeout) {
        Duration readTimeout = (timeout == null || timeout.isZero() || timeout.isNegative())
                ? AiProviderProperties.DEFAULT_CALL_TIMEOUT
                : timeout;
        // JdkClientHttpRequestFactory preserves HTTP 401 error bodies that HttpURLConnection drops.
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(SHARED_HTTP_CLIENT);
        factory.setReadTimeout(readTimeout);
        return builder.clone().requestFactory(factory).build();
    }

    public static URI resolvePath(URI baseUrl, String relativePath) {
        String base = stripTrailingSlash(baseUrl.toString());
        String path = relativePath.startsWith("/") ? relativePath : "/" + relativePath;
        return URI.create(base + path);
    }

    public static URI resolveVersionedPath(URI baseUrl, String v1RelativePath) {
        String base = stripTrailingSlash(baseUrl.toString());
        String path = v1RelativePath.startsWith("/") ? v1RelativePath : "/" + v1RelativePath;
        if (base.endsWith("/v1")) {
            return URI.create(base + path);
        }
        return URI.create(base + "/v1" + path);
    }

    public static RawHttpResponse exchange(RestClient.RequestHeadersSpec<?> spec) {
        return spec.exchange((req, res) -> {
            int status = res.getStatusCode().value();
            String body = readBoundedUtf8(res.getBody());
            return new RawHttpResponse(status, body);
        });
    }

    public static CallOutcome classifyHttpError(
            int status, String body, ObjectMapper objectMapper, SecretKey secretKey) {
        String providerCode = extractProviderCode(objectMapper, body, secretKey);
        String detail = extractErrorMessage(objectMapper, body, secretKey);
        if (status == 429) {
            return new CallOutcome.Retryable("HTTP_429", status, providerCode, detail);
        }
        if (status >= 500 && status <= 599) {
            return new CallOutcome.Retryable("HTTP_5XX", status, providerCode, detail);
        }
        return new CallOutcome.Fatal("HTTP_4XX", status, providerCode, detail);
    }

    public static CallOutcome classifyException(Throwable ex, SecretKey secretKey) {
        if (isTimeout(ex)) {
            return new CallOutcome.Retryable("TIMEOUT", null, "TIMEOUT", "Request timed out");
        }
        String msg = sanitize(ex == null ? "No response from provider" : ex.getMessage(), secretKey);
        if (msg == null || msg.isBlank()) {
            msg = "No response from provider";
        }
        return new CallOutcome.Retryable("NO_RESPONSE", null, "NO_RESPONSE", truncate(msg, MAX_DETAIL_LEN));
    }

    public static String extractProviderCode(ObjectMapper objectMapper, String body, SecretKey secretKey) {
        if (body == null || body.isBlank()) {
            return null;
        }
        try {
            JsonNode root = objectMapper.readTree(body);
            String candidate = firstText(
                    root.path("error").path("code"),
                    root.path("error").path("type"),
                    root.path("detail").path("status"),
                    root.path("code"),
                    root.path("error"));
            if (candidate == null) {
                return null;
            }
            return truncate(sanitize(candidate, secretKey), MAX_PROVIDER_CODE_LEN);
        } catch (Exception ignored) {
            return null;
        }
    }

    public static String extractErrorMessage(ObjectMapper objectMapper, String body, SecretKey secretKey) {
        if (body == null || body.isBlank()) {
            return null;
        }
        try {
            JsonNode root = objectMapper.readTree(body);
            String candidate = firstText(
                    root.path("error").path("message"),
                    root.path("detail").path("message"),
                    root.path("message"),
                    root.path("detail"));
            if (candidate != null) {
                return truncate(sanitize(candidate, secretKey), MAX_DETAIL_LEN);
            }
        } catch (Exception ignored) {
        }
        return truncate(sanitize(body.trim(), secretKey), MAX_DETAIL_LEN);
    }

    public static String sanitize(String text, SecretKey secretKey) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String result = text;
        if (secretKey != null) {
            String raw = secretKey.expose();
            if (!raw.isEmpty()) {
                result = result.replace(raw, "[REDACTED]");
                String encoded = URLEncoder.encode(raw, StandardCharsets.UTF_8);
                if (!encoded.equals(raw)) {
                    result = result.replace(encoded, "[REDACTED]");
                }
            }
        }
        result = BEARER_PATTERN.matcher(result).replaceAll("Bearer [REDACTED]");
        result = HEADER_KEY_PATTERN.matcher(result).replaceAll("$1: [REDACTED]");
        result = SK_KEY_PATTERN.matcher(result).replaceAll("[REDACTED]");
        return result;
    }

    public static MediaType parseMediaTypeOrDefault(String mimeType, MediaType fallback) {
        if (mimeType == null || mimeType.isBlank()) {
            return fallback;
        }
        try {
            return MediaType.parseMediaType(mimeType);
        } catch (IllegalArgumentException ex) {
            return fallback;
        }
    }

    public static ByteArrayResource namedResource(byte[] bytes, String fileName) {
        return new ByteArrayResource(bytes) {
            @Override
            public String getFilename() {
                return fileName;
            }
        };
    }

    private static boolean isTimeout(Throwable ex) {
        Throwable cursor = ex;
        while (cursor != null) {
            if (cursor instanceof SocketTimeoutException || cursor instanceof HttpTimeoutException) {
                return true;
            }
            String msg = cursor.getMessage();
            if (msg != null && msg.toLowerCase().contains("timed out")) {
                return true;
            }
            cursor = cursor.getCause();
        }
        return false;
    }

    private static String readBoundedUtf8(InputStream input) throws IOException {
        if (input == null) {
            return "";
        }
        byte[] bytes = input.readNBytes(MAX_BODY_BYTES);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static String stripTrailingSlash(String url) {
        int end = url.length();
        while (end > 0 && url.charAt(end - 1) == '/') {
            end--;
        }
        return url.substring(0, end);
    }

    private static String firstText(JsonNode... nodes) {
        for (JsonNode node : nodes) {
            if (node != null && node.isTextual()) {
                String trimmed = node.asText().trim();
                if (!trimmed.isEmpty()) {
                    return trimmed;
                }
            }
        }
        return null;
    }

    private static String truncate(String value, int maxLen) {
        if (value == null || value.length() <= maxLen) {
            return value;
        }
        return value.substring(0, maxLen);
    }
}
