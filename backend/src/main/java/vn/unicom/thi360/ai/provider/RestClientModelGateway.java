package vn.unicom.thi360.ai.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import vn.unicom.thi360.ai.domain.CallOutcome;
import vn.unicom.thi360.ai.domain.ModelGateway;
import vn.unicom.thi360.ai.domain.ModelListing;
import vn.unicom.thi360.ai.domain.ModelRequest;
import vn.unicom.thi360.ai.domain.ProviderKind;
import vn.unicom.thi360.ai.domain.ResolvedTarget;
import vn.unicom.thi360.shared.api.ExternalServiceException;

@Component
public class RestClientModelGateway implements ModelGateway {

    public static final String ERROR_AI_PROVIDER_ERROR = "AI_PROVIDER_ERROR";
    public static final List<String> ELEVENLABS_SUGGESTED_MODELS = List.of("scribe_v2", "scribe_v1");

    private final RestClient.Builder restClientBuilder;
    private final ObjectMapper objectMapper;
    private final AiProviderProperties properties;

    public RestClientModelGateway(
            RestClient.Builder restClientBuilder,
            ObjectMapper objectMapper,
            AiProviderProperties properties) {
        this.restClientBuilder = Objects.requireNonNull(restClientBuilder);
        this.objectMapper = Objects.requireNonNull(objectMapper);
        this.properties = Objects.requireNonNull(properties);
    }

    @Override
    public CallOutcome call(ResolvedTarget target, ModelRequest request, Duration timeout) {
        Objects.requireNonNull(target, "target must not be null");
        Objects.requireNonNull(request, "request must not be null");
        ProviderAdapter adapter = AdapterRegistry.of(target, request);
        Duration effectiveTimeout = (timeout != null && !timeout.isZero() && !timeout.isNegative())
                ? timeout
                : properties.effectiveCallTimeout();
        RestClient client = ProviderHttpSupport.buildClient(restClientBuilder, effectiveTimeout);
        try {
            return adapter.execute(client, objectMapper, target, request);
        } catch (RuntimeException ex) {
            return ProviderHttpSupport.classifyException(ex, target.key());
        }
    }

    @Override
    public ModelListing list(ResolvedTarget target) {
        Objects.requireNonNull(target, "target must not be null");
        if (target.kind() == ProviderKind.ELEVENLABS) {
            return new ModelListing(ELEVENLABS_SUGGESTED_MODELS, true);
        }
        RestClient client = ProviderHttpSupport.buildClient(
                restClientBuilder, properties.effectiveCallTimeout());
        ProviderHttpSupport.RawHttpResponse response;
        try {
            if (target.kind() == ProviderKind.ANTHROPIC) {
                URI endpoint = ProviderHttpSupport.resolveVersionedPath(target.baseUrl(), "/models");
                response = ProviderHttpSupport.exchange(
                        client.get()
                                .uri(endpoint)
                                .header("x-api-key", target.key().expose())
                                .header("anthropic-version", AnthropicAdapter.ANTHROPIC_VERSION)
                                .accept(MediaType.APPLICATION_JSON));
            } else {
                URI endpoint = ProviderHttpSupport.resolvePath(target.baseUrl(), "/models");
                response = ProviderHttpSupport.exchange(
                        client.get()
                                .uri(endpoint)
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + target.key().expose())
                                .accept(MediaType.APPLICATION_JSON));
            }
        } catch (RuntimeException ex) {
            CallOutcome classified = ProviderHttpSupport.classifyException(ex, target.key());
            String detail = classified instanceof CallOutcome.Retryable r ? r.detail() : "Provider unreachable";
            throw new ExternalServiceException(ERROR_AI_PROVIDER_ERROR, detail, null);
        }

        if (response.status() < 200 || response.status() >= 300) {
            String providerCode = ProviderHttpSupport.extractProviderCode(
                    objectMapper, response.body(), target.key());
            StringBuilder summary = new StringBuilder("HTTP ").append(response.status());
            if (providerCode != null && !providerCode.isBlank()) {
                summary.append(" · ").append(providerCode);
            }
            throw new ExternalServiceException(ERROR_AI_PROVIDER_ERROR, summary.toString(), null);
        }

        return new ModelListing(parseModelIds(response.body()), false);
    }

    private List<String> parseModelIds(String body) {
        try {
            JsonNode root = objectMapper.readTree(body);
            JsonNode data = root.path("data");
            Set<String> ids = new LinkedHashSet<>();
            if (data.isArray()) {
                for (JsonNode item : data) {
                    JsonNode idNode = item.get("id");
                    if (idNode != null && idNode.isTextual()) {
                        String id = idNode.asText().trim();
                        if (!id.isEmpty()) {
                            ids.add(id);
                        }
                    }
                }
            }
            return new ArrayList<>(ids);
        } catch (Exception ex) {
            throw new ExternalServiceException(ERROR_AI_PROVIDER_ERROR, "Malformed models list response", null);
        }
    }
}
