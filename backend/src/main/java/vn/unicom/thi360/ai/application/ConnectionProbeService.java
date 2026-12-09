package vn.unicom.thi360.ai.application;

import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import vn.unicom.thi360.ai.domain.CallOutcome;
import vn.unicom.thi360.ai.domain.ConnectionInput;
import vn.unicom.thi360.ai.domain.ConnectionRole;
import vn.unicom.thi360.ai.domain.ModelRequest;
import vn.unicom.thi360.ai.domain.ResolvedTarget;
import vn.unicom.thi360.ai.domain.UsageFeature;
import vn.unicom.thi360.ai.provider.AiProviderProperties;
import vn.unicom.thi360.ai.provider.ModelCallExecutor;

@Service
public class ConnectionProbeService {

    public static final String VISION_PROBE_RESOURCE = "ai/probe/vision-probe.png";
    public static final String STT_PROBE_RESOURCE = "ai/probe/stt-probe.mp3";

    private final ConnectionProbeTargetResolver targetResolver;
    private final ModelCallExecutor modelCallExecutor;
    private final AiProviderProperties properties;
    private final byte[] visionProbeBytes;
    private final byte[] sttProbeBytes;

    public ConnectionProbeService(
            ConnectionProbeTargetResolver targetResolver,
            ModelCallExecutor modelCallExecutor,
            AiProviderProperties properties) {
        this.targetResolver = Objects.requireNonNull(targetResolver);
        this.modelCallExecutor = Objects.requireNonNull(modelCallExecutor);
        this.properties = Objects.requireNonNull(properties);
        this.visionProbeBytes = loadResourceBytes(VISION_PROBE_RESOURCE);
        this.sttProbeBytes = loadResourceBytes(STT_PROBE_RESOURCE);
    }

    public record ProbeResult(
            boolean ok,
            String modelReturned,
            long latencyMs,
            Integer httpStatus,
            String providerCode,
            String message) {
    }

    public ProbeResult probe(
            ConnectionRole role,
            Map<ConnectionRole, ConnectionInput> formInputs) {
        ConnectionRole effectiveRole = role == null ? ConnectionRole.MAIN : role;
        ResolvedTarget target = targetResolver.resolveForProbe(effectiveRole, formInputs, true);

        ModelRequest request = buildProbeRequest(effectiveRole);
        Function<CallOutcome.Ok, String> validator = validatorFor(effectiveRole);

        ModelCallExecutor.ExecutedCall executed = modelCallExecutor.execute(
                UsageFeature.CONNECTION_TEST,
                target,
                request,
                properties.effectiveCallTimeout(),
                validator);

        if (executed.outcome() instanceof CallOutcome.Ok ok) {
            return new ProbeResult(true, ok.modelReturned(), executed.latencyMs(), 200, null, null);
        }
        if (executed.outcome() instanceof CallOutcome.Retryable retryable) {
            return new ProbeResult(
                    false,
                    null,
                    executed.latencyMs(),
                    retryable.httpStatus(),
                    retryable.providerCode(),
                    retryable.detail());
        }
        if (executed.outcome() instanceof CallOutcome.Fatal fatal) {
            return new ProbeResult(
                    false,
                    null,
                    executed.latencyMs(),
                    fatal.httpStatus(),
                    fatal.providerCode(),
                    fatal.detail());
        }
        throw new IllegalStateException("Unhandled CallOutcome: " + executed.outcome());
    }

    private ModelRequest buildProbeRequest(ConnectionRole role) {
        return switch (role) {
            case MAIN -> new ModelRequest.TextPrompt(
                    "You are a concise connection check assistant.",
                    "Reply with just: ok");
            case VISION -> new ModelRequest.ImagePrompt(
                    "You read equations from images accurately.",
                    "Read the exact math equation shown in this image (for example: a + b = c) and solve for x.",
                    visionProbeBytes,
                    "image/png");
            case STT -> new ModelRequest.AudioTranscription(
                    sttProbeBytes,
                    "audio/mpeg",
                    "stt-probe.mp3");
        };
    }

    private static Function<CallOutcome.Ok, String> validatorFor(ConnectionRole role) {
        return switch (role) {
            case MAIN -> ok -> (ok.text() == null || ok.text().isBlank())
                    ? "Empty model response"
                    : null;
            case VISION -> ok -> matchesVisionProbe(ok.text())
                    ? null
                    : "Vision model did not read sample equation";
            case STT -> ok -> matchesSttProbe(ok.text())
                    ? null
                    : "STT transcript did not match sample sentence";
        };
    }

    static boolean matchesVisionProbe(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        String compact = text.toLowerCase(Locale.ROOT).replaceAll("\\s+", "");
        return compact.contains("x+7=12") || compact.contains("x=5");
    }

    static boolean matchesSttProbe(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        String lower = text.toLowerCase(Locale.ROOT);
        boolean hasWords = lower.contains("library")
                && lower.contains("opens")
                && lower.contains("monday");
        boolean hasTime = lower.contains("9:30")
                || lower.contains("9 30")
                || lower.contains("930")
                || lower.contains("nine thirty")
                || lower.contains("nine-thirty");
        return hasWords && hasTime;
    }

    private static byte[] loadResourceBytes(String path) {
        ClassPathResource resource = new ClassPathResource(path);
        try (InputStream in = resource.getInputStream()) {
            return in.readAllBytes();
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to load AI probe resource: " + path, ex);
        }
    }
}
