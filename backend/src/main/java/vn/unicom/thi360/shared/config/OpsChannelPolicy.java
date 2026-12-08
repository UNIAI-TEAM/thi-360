package vn.unicom.thi360.shared.config;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;

@Component
public final class OpsChannelPolicy {
    private static final Pattern REFERENCE = Pattern.compile("[a-zA-Z0-9][a-zA-Z0-9._:/-]{0,127}");
    private static final Pattern SHA256 = Pattern.compile("[a-f0-9]{64}");

    private record Publication(String version, Instant effectiveAt) {}

    private final Map<VerifiedIntakeChannel, Publication> publications;
    private final Environment env;
    private final Clock clock;

    public OpsChannelPolicy(Environment env, Clock clock,
            @Value("classpath:shared/config/ops-publications.json") Resource publications) {
        this.env = env;
        this.clock = clock;
        this.publications = readCatalog(publications);
    }

    public boolean permits(VerifiedIntakeChannel channel) {
        if (channel == null || channel == VerifiedIntakeChannel.UNKNOWN) return false;
        Publication published = publications.get(channel);
        if (published == null || clock.instant().isBefore(published.effectiveAt())) return false;
        String key = "thi360.operations.intake." + channel.name().toLowerCase(Locale.ROOT);
        try {
            return "true".equals(env.getProperty(key + ".enabled"))
                    && published.version().equals(env.getProperty(key + ".version"));
        } catch (IllegalArgumentException ex) {
            // An unresolved Spring placeholder must not interrupt existing login or account reads.
            return false;
        }
    }

    private static Map<VerifiedIntakeChannel, Publication> readCatalog(Resource resource) {
        ObjectMapper reader = new ObjectMapper().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
        Map<VerifiedIntakeChannel, Publication> results = new EnumMap<>(VerifiedIntakeChannel.class);
        try (InputStream stream = resource.getInputStream()) {
            JsonNode root = reader.readTree(stream);
            if (root == null || !root.isObject()) return Map.of();
            for (var channel : VerifiedIntakeChannel.values()) {
                if (channel == VerifiedIntakeChannel.UNKNOWN) continue;
                JsonNode receipt = root.path(channel.name());
                String version = receipt.path("version").asText("");
                if (!channel.name().equals(receipt.path("channel").textValue())
                        || !matches(REFERENCE, receipt, "version")
                        || !matches(REFERENCE, receipt, "operationsApproval")
                        || !matches(REFERENCE, receipt, "privacyApproval")
                        || !matches(REFERENCE, receipt, "publicationRef")
                        || !matches(SHA256, receipt, "viSha256")
                        || !matches(SHA256, receipt, "enSha256")) continue;
                try {
                    results.put(channel, new Publication(version, Instant.parse(receipt.path("effectiveAt").asText(""))));
                } catch (DateTimeParseException ex) {
                    // Invalid evidence closes this channel without withdrawing a different publication.
                }
            }
        } catch (IOException ex) {
            return Map.of();
        }
        return Map.copyOf(results);
    }

    private static boolean matches(Pattern pattern, JsonNode entry, String field) {
        String value = entry.path(field).textValue();
        return value != null && pattern.matcher(value).matches();
    }
}
