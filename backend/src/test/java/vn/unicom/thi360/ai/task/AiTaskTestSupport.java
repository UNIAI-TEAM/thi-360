package vn.unicom.thi360.ai.task;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.Predicate;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.ai.application.task.TaskSpec;
import vn.unicom.thi360.ai.domain.ApiStyle;
import vn.unicom.thi360.ai.domain.CallOutcome;
import vn.unicom.thi360.ai.domain.ConnectionMode;
import vn.unicom.thi360.ai.domain.ConnectionRole;
import vn.unicom.thi360.ai.domain.MediaAssetRef;
import vn.unicom.thi360.ai.domain.MediaTexts;
import vn.unicom.thi360.ai.domain.ModelGateway;
import vn.unicom.thi360.ai.domain.ModelListing;
import vn.unicom.thi360.ai.domain.ModelRequest;
import vn.unicom.thi360.ai.domain.ProviderKind;
import vn.unicom.thi360.ai.domain.ResolvedTarget;
import vn.unicom.thi360.ai.domain.SecretKey;
import vn.unicom.thi360.ai.domain.TaskFeature;
import vn.unicom.thi360.ai.domain.TaskRow;
import vn.unicom.thi360.ai.domain.Usage;
import vn.unicom.thi360.ai.domain.UsageFeature;
import vn.unicom.thi360.ai.infrastructure.AiSecretCipher;
import vn.unicom.thi360.audit.spi.AiTask;
import vn.unicom.thi360.questionbank.spi.QuestionAssetContentPort;
import vn.unicom.thi360.shared.storage.ByteRange;
import vn.unicom.thi360.shared.storage.StoredObject;
import vn.unicom.thi360.shared.testapi.MutableClock;

public final class AiTaskTestSupport {

    private AiTaskTestSupport() {}

    @TestConfiguration
    public static class TestRuntimeConfig {

        @Bean
        @Primary
        MutableClock testMutableClock() {
            return new MutableClock();
        }

        @Bean
        @Primary
        StubModelGateway stubModelGateway() {
            return new StubModelGateway();
        }

        @Bean
        @Primary
        StubAssetContentPort stubAssetContentPort() {
            return new StubAssetContentPort();
        }
    }

    public record RecordedCall(ResolvedTarget target, ModelRequest request) {}

    @FunctionalInterface
    public interface CallHandler {
        CallOutcome handle(ResolvedTarget target, ModelRequest request, Duration timeout);
    }

    public static class StubModelGateway implements ModelGateway {

        private static final CallHandler DEFAULT_HANDLER = (target, request, timeout) ->
                new CallOutcome.Ok("{\"answer\":\"ok\"}", target.model(), new Usage(10, 5));

        private volatile CallHandler handler = DEFAULT_HANDLER;
        private final List<RecordedCall> calls = new CopyOnWriteArrayList<>();

        public void setHandler(CallHandler handler) {
            this.handler = handler == null ? DEFAULT_HANDLER : handler;
        }

        public List<RecordedCall> recordedCalls() {
            return List.copyOf(calls);
        }

        public int callCount() {
            return calls.size();
        }

        public void reset() {
            calls.clear();
            handler = DEFAULT_HANDLER;
        }

        @Override
        public CallOutcome call(ResolvedTarget target, ModelRequest request, Duration timeout) {
            calls.add(new RecordedCall(target, request));
            return handler.handle(target, request, timeout);
        }

        @Override
        public ModelListing list(ResolvedTarget target) {
            return new ModelListing(List.of(target.model()), false);
        }
    }

    public static class StubAssetContentPort implements QuestionAssetContentPort {

        private final Map<UUID, AssetContent> assets = new ConcurrentHashMap<>();
        private final Set<UUID> failingAssets = ConcurrentHashMap.newKeySet();

        public void put(UUID id, AssetKind kind, String fileName, String mime, byte[] bytes) {
            failingAssets.remove(id);
            assets.put(id, new AssetContent(id, kind, fileName, mime, bytes));
        }

        public void remove(UUID id) {
            assets.remove(id);
            failingAssets.remove(id);
        }

        public void failOnLoad(UUID id) {
            failingAssets.add(id);
        }

        public void clear() {
            assets.clear();
            failingAssets.clear();
        }

        @Override
        public Optional<AssetContent> loadContent(UUID assetId) {
            if (failingAssets.contains(assetId)) {
                throw new RuntimeException("Simulated storage read failure for " + assetId);
            }
            return Optional.ofNullable(assets.get(assetId));
        }

        @Override
        public Optional<AssetMeta> findMeta(UUID assetId) {
            AssetContent content = assets.get(assetId);
            if (content == null) {
                return Optional.empty();
            }
            return Optional.of(new AssetMeta(
                    content.id(), content.kind(), content.fileName(), content.mime(), content.content().length));
        }

        @Override
        public Optional<StoredObject> open(UUID assetId, ByteRange range) {
            return Optional.empty();
        }
    }

    public record StubContext(
            String resultKey,
            String fingerprint,
            UUID ownerId,
            String locale,
            String prompt,
            List<MediaAssetRef> requiredMedia) {

        public StubContext(String resultKey, UUID ownerId, String locale, String prompt) {
            this(resultKey, "fp-" + resultKey, ownerId, locale, prompt, List.of());
        }
    }

    public static class StubExplanationSpec implements TaskSpec<StubContext, Map<String, Object>> {

        private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};
        private final ObjectMapper mapper = new ObjectMapper();
        private final Map<String, StubContext> contexts = new ConcurrentHashMap<>();
        private volatile Predicate<TaskRow> stillCurrentPredicate = row -> true;
        private volatile Consumer<UUID> onPublishedListener = outputId -> {};

        public void putContext(StubContext ctx) {
            contexts.put(ctx.resultKey(), ctx);
        }

        public void setStillCurrent(Predicate<TaskRow> predicate) {
            this.stillCurrentPredicate = predicate == null ? row -> true : predicate;
        }

        public void setOnPublishedListener(Consumer<UUID> listener) {
            this.onPublishedListener = listener == null ? outputId -> {} : listener;
        }

        public void reset() {
            contexts.clear();
            stillCurrentPredicate = row -> true;
            onPublishedListener = outputId -> {};
        }

        @Override
        public TaskFeature feature() {
            return TaskFeature.EXPLANATION;
        }

        @Override
        public AiTask.Feature aiTaskFeature() {
            return AiTask.Feature.EXPLANATION;
        }

        @Override
        public UsageFeature usageFeature() {
            return UsageFeature.EXPLANATION;
        }

        @Override
        public String resultKey(StubContext context) {
            return context.resultKey();
        }

        @Override
        public String fingerprint(StubContext context) {
            return context.fingerprint();
        }

        @Override
        public UUID ownerId(StubContext context) {
            return context.ownerId();
        }

        @Override
        public String locale(StubContext context) {
            return context.locale();
        }

        @Override
        public Map<String, Object> subject(StubContext context) {
            return Map.of("resultKey", context.resultKey(), "prompt", context.prompt());
        }

        @Override
        public int schemaVersion() {
            return 1;
        }

        @Override
        public int promptVersion() {
            return 1;
        }

        @Override
        public List<MediaAssetRef> requiredMedia(StubContext context) {
            return context.requiredMedia();
        }

        @Override
        public Optional<StubContext> loadContext(TaskRow row) {
            return Optional.ofNullable(contexts.get(row.resultKey()));
        }

        @Override
        public ModelRequest buildRequest(StubContext context, MediaTexts mediaTexts) {
            StringBuilder user = new StringBuilder(context.prompt());
            mediaTexts.entries().forEach((ref, entry) ->
                    user.append("\n[").append(ref.kind().name()).append(":").append(ref.assetId())
                            .append("]=").append(entry.text()));
            return new ModelRequest.TextPrompt("Explain strictly in JSON.", user.toString());
        }

        @Override
        public ParseResult<Map<String, Object>> parse(StubContext context, String rawText) {
            try {
                Map<String, Object> parsed = mapper.readValue(rawText, MAP_TYPE);
                if (parsed == null || !parsed.containsKey("answer") || !(parsed.get("answer") instanceof String)) {
                    return new ParseResult.Invalid<>("missing required string field 'answer'");
                }
                return new ParseResult.Valid<>(parsed);
            } catch (Exception ex) {
                return new ParseResult.Invalid<>("invalid json");
            }
        }

        @Override
        public Map<String, Object> toContentMap(Map<String, Object> output) {
            return output;
        }

        @Override
        public boolean stillCurrent(TaskRow row) {
            return stillCurrentPredicate.test(row);
        }

        @Override
        public void onPublished(TaskRow row, UUID outputId, Map<String, Object> output) {
            onPublishedListener.accept(outputId);
        }
    }

    public static void cleanAiRuntimeTables(JdbcTemplate jdbc) {
        jdbc.update("DELETE FROM ai.output_view");
        jdbc.update("DELETE FROM ai.task_wait");
        jdbc.update("DELETE FROM ai.output");
        jdbc.update("DELETE FROM ai.model_call");
        jdbc.update("DELETE FROM ai.task");
        jdbc.update("DELETE FROM ai.media_text");
        resetAiConfig(jdbc);
    }

    public static void resetAiConfig(JdbcTemplate jdbc) {
        jdbc.update("UPDATE ai.config SET enabled = false, version = 0, updated_by = NULL WHERE id = 1");
        jdbc.update(
                """
                UPDATE ai.connection
                SET enabled = false,
                    mode = CASE WHEN role = 'MAIN' THEN 'OWN' ELSE 'SHARED' END,
                    provider = NULL,
                    api_style = NULL,
                    base_url = NULL,
                    key_enc = NULL,
                    key_last4 = NULL,
                    model = NULL,
                    models = '[]'::jsonb,
                    models_loaded_at = NULL
                """);
    }

    public static void configureMain(
            JdbcTemplate jdbc,
            AiSecretCipher cipher,
            boolean enabled,
            long version,
            ProviderKind provider,
            ApiStyle apiStyle,
            String baseUrl,
            String model,
            String rawKey) {
        jdbc.update("UPDATE ai.config SET enabled = ?, version = ? WHERE id = 1", enabled, version);
        SecretKey key = new SecretKey(rawKey);
        jdbc.update(
                """
                UPDATE ai.connection
                SET enabled = ?,
                    mode = 'OWN',
                    provider = ?,
                    api_style = ?,
                    base_url = ?,
                    key_enc = ?,
                    key_last4 = ?,
                    model = ?
                WHERE role = 'MAIN'
                """,
                enabled,
                provider.name(),
                apiStyle == null ? null : apiStyle.name(),
                baseUrl,
                cipher.encrypt(key),
                key.last4(),
                model);
    }

    public static void configureSubConnection(
            JdbcTemplate jdbc,
            AiSecretCipher cipher,
            ConnectionRole role,
            boolean enabled,
            ConnectionMode mode,
            ProviderKind provider,
            ApiStyle apiStyle,
            String baseUrl,
            String model,
            String rawKey) {
        String keyEnc = rawKey == null ? null : cipher.encrypt(new SecretKey(rawKey));
        String keyLast4 = rawKey == null ? null : new SecretKey(rawKey).last4();
        jdbc.update(
                """
                UPDATE ai.connection
                SET enabled = ?,
                    mode = ?,
                    provider = ?,
                    api_style = ?,
                    base_url = ?,
                    key_enc = ?,
                    key_last4 = ?,
                    model = ?
                WHERE role = ?
                """,
                enabled,
                mode.name(),
                provider == null ? null : provider.name(),
                apiStyle == null ? null : apiStyle.name(),
                baseUrl,
                keyEnc,
                keyLast4,
                model,
                role.name());
    }

    public static byte[] readTestResource(String classpathLocation) {
        ClassPathResource res = new ClassPathResource(classpathLocation);
        try (InputStream in = res.getInputStream()) {
            return in.readAllBytes();
        } catch (IOException ex) {
            throw new IllegalStateException("Cannot read test resource: " + classpathLocation, ex);
        }
    }
}
