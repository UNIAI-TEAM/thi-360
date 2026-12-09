package vn.unicom.thi360.ai.provider;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.ai.domain.AudioSeconds;
import vn.unicom.thi360.ai.domain.CallOutcome;
import vn.unicom.thi360.ai.domain.ModelGateway;
import vn.unicom.thi360.ai.domain.ModelRequest;
import vn.unicom.thi360.ai.domain.ResolvedTarget;
import vn.unicom.thi360.ai.domain.Usage;
import vn.unicom.thi360.ai.domain.UsageFeature;
import vn.unicom.thi360.attempt.spi.AudioDurationPort;
import vn.unicom.thi360.shared.ids.Ids;

@Component
public class ModelCallExecutor {

    // Matches ai.model_call.audio_seconds numeric(10, 3) ceiling to prevent DB numeric overflow on corrupt WAV headers.
    public static final BigDecimal MAX_AUDIO_SECONDS = new BigDecimal("9999999.999");

    private final ModelGateway modelGateway;
    private final AudioDurationPort audioDurationPort;
    private final JdbcTemplate jdbcTemplate;
    private final TransactionTemplate requiresNewTx;
    private final Clock clock;
    private final AiProviderProperties properties;

    public ModelCallExecutor(
            ModelGateway modelGateway,
            AudioDurationPort audioDurationPort,
            JdbcTemplate jdbcTemplate,
            PlatformTransactionManager transactionManager,
            Clock clock,
            AiProviderProperties properties) {
        this.modelGateway = Objects.requireNonNull(modelGateway);
        this.audioDurationPort = Objects.requireNonNull(audioDurationPort);
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate);
        this.clock = Objects.requireNonNull(clock);
        this.properties = Objects.requireNonNull(properties);
        TransactionTemplate tt = new TransactionTemplate(Objects.requireNonNull(transactionManager));
        tt.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.requiresNewTx = tt;
    }

    public record ExecutedCall(
            UUID callId,
            CallOutcome outcome,
            String recordedOutcome,
            AudioSeconds audioSeconds,
            long latencyMs) {
    }

    public static AudioSeconds boundAudioDuration(AudioDurationPort.Duration measured) {
        if (measured == null || !measured.readable()) {
            return new AudioSeconds(BigDecimal.ZERO, true);
        }
        BigDecimal scaled = measured.seconds().setScale(3, RoundingMode.HALF_UP);
        if (scaled.signum() <= 0 || scaled.compareTo(MAX_AUDIO_SECONDS) > 0) {
            return new AudioSeconds(BigDecimal.ZERO, true);
        }
        return new AudioSeconds(scaled, false);
    }

    public AudioSeconds measureAudio(byte[] content, String mimeType) {
        return boundAudioDuration(audioDurationPort.read(content, mimeType));
    }

    public ExecutedCall execute(
            UsageFeature usageFeature,
            ResolvedTarget target,
            ModelRequest request,
            Duration timeout) {
        return execute(usageFeature, target, request, timeout, null);
    }

    public ExecutedCall execute(
            UsageFeature usageFeature,
            ResolvedTarget target,
            ModelRequest request,
            Duration timeout,
            Function<CallOutcome.Ok, String> okValidator) {
        Objects.requireNonNull(usageFeature, "usageFeature must not be null");
        Objects.requireNonNull(target, "target must not be null");
        Objects.requireNonNull(request, "request must not be null");
        AdapterRegistry.of(target, request);

        AudioSeconds audioSeconds = (request instanceof ModelRequest.AudioTranscription audio)
                ? measureAudio(audio.audioBytes(), audio.mimeType())
                : null;

        UUID callId = Ids.newId();
        Instant sentAt = Instant.now(clock);
        insertPendingCall(callId, usageFeature, target.model(), audioSeconds, sentAt);

        Duration effectiveTimeout = (timeout != null && !timeout.isZero() && !timeout.isNegative())
                ? timeout
                : properties.effectiveCallTimeout();
        long startNanos = System.nanoTime();
        CallOutcome rawOutcome = modelGateway.call(target, request, effectiveTimeout);
        long latencyMs = Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);

        String recordedOutcome;
        String modelReturned = null;
        Usage usage = null;
        Integer httpStatus = null;
        String providerCode = null;
        CallOutcome finalOutcome = rawOutcome;

        if (rawOutcome instanceof CallOutcome.Ok ok) {
            modelReturned = (ok.modelReturned() != null && !ok.modelReturned().isBlank())
                    ? ok.modelReturned()
                    : target.model();
            usage = ok.usage();
            httpStatus = 200;
            String rejectionReason = okValidator != null ? okValidator.apply(ok) : null;
            if (rejectionReason != null) {
                recordedOutcome = "INVALID_RESULT";
                providerCode = "INVALID_RESULT";
                finalOutcome = new CallOutcome.Fatal("INVALID_RESULT", 200, "INVALID_RESULT", rejectionReason);
            } else {
                recordedOutcome = "OK";
            }
        } else if (rawOutcome instanceof CallOutcome.Retryable retryable) {
            recordedOutcome = retryable.outcome();
            httpStatus = retryable.httpStatus();
            providerCode = retryable.providerCode();
        } else if (rawOutcome instanceof CallOutcome.Fatal fatal) {
            recordedOutcome = fatal.outcome();
            httpStatus = fatal.httpStatus();
            providerCode = fatal.providerCode();
        } else {
            throw new IllegalStateException("Unhandled CallOutcome: " + rawOutcome);
        }

        Instant finishedAt = Instant.now(clock);
        completeCall(callId, modelReturned, usage, recordedOutcome, httpStatus, providerCode, finishedAt);
        return new ExecutedCall(callId, finalOutcome, recordedOutcome, audioSeconds, latencyMs);
    }

    private void insertPendingCall(
            UUID callId,
            UsageFeature usageFeature,
            String modelSent,
            AudioSeconds audioSeconds,
            Instant sentAt) {
        BigDecimal seconds = audioSeconds == null ? null : audioSeconds.seconds();
        boolean unreadable = audioSeconds != null && audioSeconds.unreadable();
        requiresNewTx.executeWithoutResult(status -> jdbcTemplate.update(
                """
                INSERT INTO ai.model_call (
                    id, task_id, usage_feature, call_no, model_sent,
                    audio_seconds, audio_duration_unreadable, outcome, sent_at
                ) VALUES (?, NULL, ?, 1, ?, ?, ?, NULL, ?)
                """,
                callId,
                usageFeature.name(),
                modelSent,
                seconds,
                unreadable,
                Timestamp.from(sentAt)));
    }

    private void completeCall(
            UUID callId,
            String modelReturned,
            Usage usage,
            String outcome,
            Integer httpStatus,
            String providerCode,
            Instant finishedAt) {
        Long inputTokens = usage == null ? null : usage.inputTokens();
        Long outputTokens = usage == null ? null : usage.outputTokens();
        requiresNewTx.executeWithoutResult(status -> jdbcTemplate.update(
                """
                UPDATE ai.model_call
                SET model_returned = ?,
                    input_tokens = ?,
                    output_tokens = ?,
                    outcome = ?,
                    http_status = ?,
                    provider_code = ?,
                    finished_at = ?
                WHERE id = ? AND finished_at IS NULL
                """,
                modelReturned,
                inputTokens,
                outputTokens,
                outcome,
                httpStatus,
                providerCode,
                Timestamp.from(finishedAt),
                callId));
    }
}
