package vn.unicom.thi360.ai.task;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.ai.application.task.AiTaskService;
import vn.unicom.thi360.ai.application.task.AiTaskWorker;
import vn.unicom.thi360.ai.application.task.MediaStepCoordinator;
import vn.unicom.thi360.ai.application.task.TaskSpecRegistry;
import vn.unicom.thi360.ai.domain.ApiStyle;
import vn.unicom.thi360.ai.domain.CallOutcome;
import vn.unicom.thi360.ai.domain.ConnectionMode;
import vn.unicom.thi360.ai.domain.ConnectionRole;
import vn.unicom.thi360.ai.domain.MediaAssetRef;
import vn.unicom.thi360.ai.domain.MediaKind;
import vn.unicom.thi360.ai.domain.ModelRequest;
import vn.unicom.thi360.ai.domain.ProviderKind;
import vn.unicom.thi360.ai.domain.TaskFeature;
import vn.unicom.thi360.ai.domain.Usage;
import vn.unicom.thi360.ai.infrastructure.AiSecretCipher;
import vn.unicom.thi360.ai.task.AiTaskTestSupport.StubAssetContentPort;
import vn.unicom.thi360.ai.task.AiTaskTestSupport.StubContext;
import vn.unicom.thi360.ai.task.AiTaskTestSupport.StubExplanationSpec;
import vn.unicom.thi360.ai.task.AiTaskTestSupport.StubModelGateway;
import vn.unicom.thi360.questionbank.spi.QuestionAssetContentPort.AssetKind;
import vn.unicom.thi360.shared.testapi.MutableClock;

@Import(AiTaskTestSupport.TestRuntimeConfig.class)
class MediaStepIT extends AbstractIntegrationTest {

    @Autowired private AiTaskService taskService;
    @Autowired private AiTaskWorker worker;
    @Autowired private TaskSpecRegistry specRegistry;
    @Autowired private StubModelGateway modelGateway;
    @Autowired private StubAssetContentPort assetContentPort;
    @Autowired private AiSecretCipher secretCipher;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private MutableClock mutableClock;

    private StubExplanationSpec spec;

    @BeforeEach
    void setUp() {
        mutableClock.reset();
        modelGateway.reset();
        assetContentPort.clear();
        AiTaskTestSupport.cleanAiRuntimeTables(jdbcTemplate);
        AiTaskTestSupport.configureMain(
                jdbcTemplate,
                secretCipher,
                true,
                1L,
                ProviderKind.CUSTOM,
                ApiStyle.CHAT_COMPLETIONS,
                "https://relay.example.test/v1",
                "gpt-6.1-terra",
                "sk-test-media-main-1111");
        AiTaskTestSupport.configureSubConnection(
                jdbcTemplate,
                secretCipher,
                ConnectionRole.VISION,
                true,
                ConnectionMode.SHARED,
                null,
                null,
                null,
                "gpt-6.1-terra",
                null);
        AiTaskTestSupport.configureSubConnection(
                jdbcTemplate,
                secretCipher,
                ConnectionRole.STT,
                true,
                ConnectionMode.OWN,
                ProviderKind.ELEVENLABS,
                null,
                "https://eleven.example.test",
                "scribe_v2",
                "sk-test-media-stt-2222");
        spec = new StubExplanationSpec();
        specRegistry.register(spec);
    }

    @AfterEach
    void tearDown() {
        specRegistry.unregister(TaskFeature.EXPLANATION);
        modelGateway.reset();
        assetContentPort.clear();
        mutableClock.reset();
        AiTaskTestSupport.cleanAiRuntimeTables(jdbcTemplate);
    }

    @Test
    void multipleMainTasksShareOneMediaStepAndSubsequentTasksReuseSavedMediaTextWithoutExtraCallsOrSeconds() {
        UUID audioId = UUID.randomUUID();
        byte[] mp342 = AiTaskTestSupport.readTestResource("ai/audio/silence-42s.mp3");
        assetContentPort.put(audioId, AssetKind.ATTACHMENT, "track-42s.mp3", "audio/mpeg", mp342);

        List<MediaAssetRef> media = List.of(new MediaAssetRef(audioId, MediaKind.AUDIO_TRANSCRIPT));
        StubContext ctxA = new StubContext("ac7-a-" + UUID.randomUUID(), "fp-a", UUID.randomUUID(), "vi", "Q1", media);
        StubContext ctxB = new StubContext("ac7-b-" + UUID.randomUUID(), "fp-b", UUID.randomUUID(), "en", "Q1", media);
        spec.putContext(ctxA);
        spec.putContext(ctxB);

        AtomicInteger sttCalls = new AtomicInteger(0);
        AtomicInteger mainCalls = new AtomicInteger(0);
        modelGateway.setHandler((target, request, timeout) -> {
            if (request instanceof ModelRequest.AudioTranscription) {
                sttCalls.incrementAndGet();
                return new CallOutcome.Ok("The library opens at 9:30 on Monday.", target.model(), null);
            }
            mainCalls.incrementAndGet();
            ModelRequest.TextPrompt tp = (ModelRequest.TextPrompt) request;
            assertThat(tp.userPrompt()).contains("The library opens at 9:30 on Monday.");
            return new CallOutcome.Ok("{\"answer\":\"Library opens at 9:30\"}", target.model(), new Usage(40, 15));
        });

        taskService.requestOrRead(spec, ctxA);
        taskService.requestOrRead(spec, ctxB);

        UUID taskAId = jdbcTemplate.queryForObject("SELECT id FROM ai.task WHERE result_key = ?", UUID.class, ctxA.resultKey());
        UUID taskBId = jdbcTemplate.queryForObject("SELECT id FROM ai.task WHERE result_key = ?", UUID.class, ctxB.resultKey());
        assertThat(worker.processTaskById(taskAId)).isTrue();
        assertThat(worker.processTaskById(taskBId)).isTrue();

        assertThat(jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM ai.task WHERE feature = 'AUDIO_TRANSCRIPT'", Integer.class))
                .isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM ai.task_wait", Integer.class))
                .isEqualTo(2);

        worker.drainAll();

        assertThat(sttCalls.get()).isEqualTo(1);
        assertThat(mainCalls.get()).isEqualTo(2);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM ai.task_wait", Integer.class)).isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM ai.media_text", Integer.class)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT state FROM ai.task WHERE id = ?", String.class, taskAId))
                .isEqualTo("COMPLETED");
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT state FROM ai.task WHERE id = ?", String.class, taskBId))
                .isEqualTo("COMPLETED");

        StubContext ctxC = new StubContext("ac7-c-" + UUID.randomUUID(), "fp-c", UUID.randomUUID(), "vi", "Q1", media);
        spec.putContext(ctxC);
        taskService.requestOrRead(spec, ctxC);
        worker.drainAll();

        assertThat(sttCalls.get()).isEqualTo(1);
        assertThat(mainCalls.get()).isEqualTo(3);
        BigDecimal totalSeconds = jdbcTemplate.queryForObject(
                "SELECT SUM(audio_seconds) FROM ai.model_call WHERE usage_feature = 'AUDIO_TRANSCRIPT'",
                BigDecimal.class);
        assertThat(totalSeconds).isEqualByComparingTo("42");
    }

    @Test
    void failedStepPropagatesFailureToWaiters_retryOnlyCreatesMissingStep_andMissingAssetIsSourceUnavailable() {
        UUID imgId = UUID.randomUUID();
        UUID audioId = UUID.randomUUID();
        assetContentPort.put(imgId, AssetKind.IMAGE, "chart.png", "image/png", new byte[] {10, 20, 30});
        assetContentPort.put(audioId, AssetKind.ATTACHMENT, "clip.wav", "audio/wav",
                AiTaskTestSupport.readTestResource("ai/audio/silence-3s.wav"));

        List<MediaAssetRef> both = List.of(
                new MediaAssetRef(imgId, MediaKind.IMAGE_DESCRIPTION),
                new MediaAssetRef(audioId, MediaKind.AUDIO_TRANSCRIPT));
        String key = "ac7-partial-" + UUID.randomUUID();
        StubContext ctx = new StubContext(key, "fp-partial", UUID.randomUUID(), "vi", "Image + audio", both);
        spec.putContext(ctx);

        AtomicInteger visionCalls = new AtomicInteger(0);
        AtomicInteger sttCalls = new AtomicInteger(0);
        AtomicInteger mainCalls = new AtomicInteger(0);
        modelGateway.setHandler((target, request, timeout) -> {
            if (request instanceof ModelRequest.ImagePrompt) {
                visionCalls.incrementAndGet();
                return new CallOutcome.Retryable("HTTP_5XX", 503, "unavailable", "vision down");
            }
            if (request instanceof ModelRequest.AudioTranscription) {
                sttCalls.incrementAndGet();
                return new CallOutcome.Ok("Audio transcript ok", target.model(), null);
            }
            mainCalls.incrementAndGet();
            return new CallOutcome.Ok("{\"answer\":\"combined\"}", target.model(), new Usage(30, 10));
        });

        taskService.requestOrRead(spec, ctx);
        worker.drainAll();

        assertThat(visionCalls.get()).isEqualTo(3);
        assertThat(sttCalls.get()).isEqualTo(1);
        assertThat(mainCalls.get()).isZero();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT state FROM ai.task WHERE result_key = ?", String.class, key))
                .isEqualTo("FAILED");
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT failure FROM ai.task WHERE result_key = ?", String.class, key))
                .isEqualTo("PROVIDER_UNAVAILABLE");
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM ai.media_text WHERE kind = 'AUDIO_TRANSCRIPT'", Integer.class))
                .isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM ai.media_text WHERE kind = 'IMAGE_DESCRIPTION'", Integer.class))
                .isZero();

        modelGateway.setHandler((target, request, timeout) -> {
            if (request instanceof ModelRequest.ImagePrompt) {
                visionCalls.incrementAndGet();
                return new CallOutcome.Ok("Bar chart showing 5 and 10", target.model(), new Usage(15, 8));
            }
            if (request instanceof ModelRequest.AudioTranscription) {
                sttCalls.incrementAndGet();
                return new CallOutcome.Ok("Should not be called again", target.model(), null);
            }
            mainCalls.incrementAndGet();
            return new CallOutcome.Ok("{\"answer\":\"retry succeeded\"}", target.model(), new Usage(35, 12));
        });

        taskService.requestOrRead(spec, ctx);
        worker.drainAll();

        assertThat(visionCalls.get()).isEqualTo(4);
        assertThat(sttCalls.get()).isEqualTo(1);
        assertThat(mainCalls.get()).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM ai.output WHERE result_key = ? AND published_at IS NOT NULL",
                        Integer.class,
                        key))
                .isEqualTo(1);

        modelGateway.reset();
        UUID missingAssetId = UUID.randomUUID();
        String missingKey = "ac7-missing-" + UUID.randomUUID();
        StubContext missingCtx = new StubContext(
                missingKey,
                "fp-missing",
                UUID.randomUUID(),
                "vi",
                "Missing image",
                List.of(new MediaAssetRef(missingAssetId, MediaKind.IMAGE_DESCRIPTION)));
        spec.putContext(missingCtx);

        taskService.requestOrRead(spec, missingCtx);
        worker.drainAll();

        assertThat(modelGateway.callCount()).isZero();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT failure FROM ai.task WHERE result_key = ?", String.class, missingKey))
                .isEqualTo("SOURCE_UNAVAILABLE");

        modelGateway.reset();
        UUID disabledImg = UUID.randomUUID();
        assetContentPort.put(disabledImg, AssetKind.IMAGE, "fig2.png", "image/png", new byte[] {7, 8, 9});
        String disabledKey = "ac7-sub-disabled-" + UUID.randomUUID();
        StubContext disabledCtx = new StubContext(
                disabledKey,
                "fp-sub-disabled",
                UUID.randomUUID(),
                "vi",
                "Sub disabled",
                List.of(new MediaAssetRef(disabledImg, MediaKind.IMAGE_DESCRIPTION)));
        spec.putContext(disabledCtx);

        taskService.requestOrRead(spec, disabledCtx);
        UUID mainId = jdbcTemplate.queryForObject(
                "SELECT id FROM ai.task WHERE result_key = ?", UUID.class, disabledKey);
        assertThat(worker.processTaskById(mainId)).isTrue();
        jdbcTemplate.update("UPDATE ai.connection SET enabled = false WHERE role = 'VISION'");
        worker.drainAll();

        assertThat(modelGateway.callCount()).isZero();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT failure FROM ai.task WHERE id = ?", String.class, mainId))
                .isEqualTo("PROVIDER_UNAVAILABLE");
    }

    @Test
    void sttRecordsExactSecondsForMp3WavAndOggFlag_andEmptyTranscriptFailsWithoutRetryOrMainCall() {
        UUID mp3Id = UUID.randomUUID();
        UUID wavId = UUID.randomUUID();
        UUID oggId = UUID.randomUUID();
        assetContentPort.put(mp3Id, AssetKind.ATTACHMENT, "a42.mp3", "audio/mpeg",
                AiTaskTestSupport.readTestResource("ai/audio/silence-42s.mp3"));
        assetContentPort.put(wavId, AssetKind.ATTACHMENT, "a3.wav", "audio/wav",
                AiTaskTestSupport.readTestResource("ai/audio/silence-3s.wav"));
        assetContentPort.put(oggId, AssetKind.ATTACHMENT, "a.ogg", "audio/ogg",
                AiTaskTestSupport.readTestResource("ai/audio/sample.ogg"));

        modelGateway.setHandler((target, request, timeout) -> {
            if (request instanceof ModelRequest.AudioTranscription) {
                return new CallOutcome.Ok("Transcribed text", target.model(), null);
            }
            return new CallOutcome.Ok("{\"answer\":\"done\"}", target.model(), new Usage(20, 10));
        });

        StubContext mp3Ctx = new StubContext("ac9-mp3-" + UUID.randomUUID(), "fp-mp3", UUID.randomUUID(), "vi", "MP3",
                List.of(new MediaAssetRef(mp3Id, MediaKind.AUDIO_TRANSCRIPT)));
        StubContext wavCtx = new StubContext("ac9-wav-" + UUID.randomUUID(), "fp-wav", UUID.randomUUID(), "vi", "WAV",
                List.of(new MediaAssetRef(wavId, MediaKind.AUDIO_TRANSCRIPT)));
        StubContext oggCtx = new StubContext("ac9-ogg-" + UUID.randomUUID(), "fp-ogg", UUID.randomUUID(), "vi", "OGG",
                List.of(new MediaAssetRef(oggId, MediaKind.AUDIO_TRANSCRIPT)));
        spec.putContext(mp3Ctx);
        spec.putContext(wavCtx);
        spec.putContext(oggCtx);

        taskService.requestOrRead(spec, mp3Ctx);
        taskService.requestOrRead(spec, wavCtx);
        taskService.requestOrRead(spec, oggCtx);
        worker.drainAll();

        BigDecimal mp3Seconds = queryAudioSecondsForAsset(mp3Id);
        Boolean mp3Unreadable = queryAudioUnreadableForAsset(mp3Id);
        BigDecimal wavSeconds = queryAudioSecondsForAsset(wavId);
        Boolean wavUnreadable = queryAudioUnreadableForAsset(wavId);
        BigDecimal oggSeconds = queryAudioSecondsForAsset(oggId);
        Boolean oggUnreadable = queryAudioUnreadableForAsset(oggId);

        assertThat(mp3Seconds).isEqualByComparingTo("42");
        assertThat(mp3Unreadable).isFalse();
        assertThat(wavSeconds).isEqualByComparingTo("3");
        assertThat(wavUnreadable).isFalse();
        assertThat(oggSeconds).isEqualByComparingTo("0");
        assertThat(oggUnreadable).isTrue();

        modelGateway.reset();
        UUID blankAudioId = UUID.randomUUID();
        assetContentPort.put(blankAudioId, AssetKind.ATTACHMENT, "blank.wav", "audio/wav",
                AiTaskTestSupport.readTestResource("ai/audio/silence-3s.wav"));
        String blankKey = "ac9-blank-" + UUID.randomUUID();
        StubContext blankCtx = new StubContext(blankKey, "fp-blank", UUID.randomUUID(), "vi", "Blank STT",
                List.of(new MediaAssetRef(blankAudioId, MediaKind.AUDIO_TRANSCRIPT)));
        spec.putContext(blankCtx);

        AtomicInteger mainCalls = new AtomicInteger(0);
        modelGateway.setHandler((target, request, timeout) -> {
            if (request instanceof ModelRequest.AudioTranscription) {
                return new CallOutcome.Ok("   ", target.model(), null);
            }
            mainCalls.incrementAndGet();
            return new CallOutcome.Ok("{\"answer\":\"should not run\"}", target.model(), new Usage(10, 5));
        });

        taskService.requestOrRead(spec, blankCtx);
        worker.drainAll();

        assertThat(modelGateway.callCount()).isEqualTo(1);
        assertThat(mainCalls.get()).isZero();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT failure FROM ai.task WHERE result_key = ?", String.class, blankKey))
                .isEqualTo("INVALID_RESULT");
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM ai.media_text WHERE asset_id = ?", Integer.class, blankAudioId))
                .isZero();
    }

    @Test
    void racedMediaStepWhoseMediaTextAlreadyExistsCompletesWithZeroModelCallsEvenIfSubModelDisabled() {
        UUID audioId = UUID.randomUUID();
        byte[] wav3 = AiTaskTestSupport.readTestResource("ai/audio/silence-3s.wav");
        assetContentPort.put(audioId, AssetKind.ATTACHMENT, "raced.wav", "audio/wav", wav3);
        String digest = MediaStepCoordinator.mediaDigest(wav3, MediaKind.AUDIO_TRANSCRIPT);
        String stepKey = MediaStepCoordinator.mediaResultKey(audioId, digest, MediaKind.AUDIO_TRANSCRIPT);

        jdbcTemplate.update(
                """
                INSERT INTO ai.media_text (id, asset_id, content_digest, kind, text, model, created_at)
                VALUES (?, ?, ?, 'AUDIO_TRANSCRIPT', 'Cached transcript from concurrent step', 'scribe_v2', now())
                """,
                UUID.randomUUID(),
                audioId,
                digest);

        UUID racedStepId = UUID.randomUUID();
        jdbcTemplate.update(
                """
                INSERT INTO ai.task (
                    id, feature, result_key, owner_id, subject, locale, fingerprint,
                    state, created_at, calls_sent, lease_epoch
                ) VALUES (?, 'AUDIO_TRANSCRIPT', ?, NULL, ?::jsonb, NULL, ?, 'REQUESTED', now(), 0, 0)
                """,
                racedStepId,
                stepKey,
                "{\"assetId\":\"" + audioId + "\",\"contentDigest\":\"" + digest + "\",\"kind\":\"AUDIO_TRANSCRIPT\"}",
                digest);

        String mainKey = "ac7-raced-main-" + UUID.randomUUID();
        StubContext mainCtx = new StubContext(
                mainKey,
                "fp-raced",
                UUID.randomUUID(),
                "vi",
                "Raced main task",
                List.of(new MediaAssetRef(audioId, MediaKind.AUDIO_TRANSCRIPT)));
        spec.putContext(mainCtx);
        taskService.requestOrRead(spec, mainCtx);
        UUID mainId = jdbcTemplate.queryForObject("SELECT id FROM ai.task WHERE result_key = ?", UUID.class, mainKey);
        jdbcTemplate.update("INSERT INTO ai.task_wait (task_id, step_id) VALUES (?, ?)", mainId, racedStepId);

        jdbcTemplate.update("UPDATE ai.connection SET enabled = false WHERE role = 'STT'");

        AtomicInteger sttCalls = new AtomicInteger(0);
        AtomicInteger mainCalls = new AtomicInteger(0);
        modelGateway.setHandler((target, request, timeout) -> {
            if (request instanceof ModelRequest.AudioTranscription) {
                sttCalls.incrementAndGet();
                return new CallOutcome.Ok("should not be called", target.model(), null);
            }
            mainCalls.incrementAndGet();
            ModelRequest.TextPrompt tp = (ModelRequest.TextPrompt) request;
            assertThat(tp.userPrompt()).contains("Cached transcript from concurrent step");
            return new CallOutcome.Ok("{\"answer\":\"used cached transcript\"}", target.model(), new Usage(20, 10));
        });

        worker.drainAll();

        assertThat(sttCalls.get()).isZero();
        assertThat(mainCalls.get()).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM ai.model_call WHERE usage_feature = 'AUDIO_TRANSCRIPT'", Integer.class))
                .isZero();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT state FROM ai.task WHERE id = ?", String.class, racedStepId))
                .isEqualTo("COMPLETED");
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT state FROM ai.task WHERE id = ?", String.class, mainId))
                .isEqualTo("COMPLETED");
    }

    private BigDecimal queryAudioSecondsForAsset(UUID assetId) {
        return jdbcTemplate.queryForObject(
                """
                SELECT mc.audio_seconds
                FROM ai.model_call mc
                JOIN ai.task t ON t.id = mc.task_id
                WHERE t.feature = 'AUDIO_TRANSCRIPT'
                  AND t.subject->>'assetId' = ?
                """,
                BigDecimal.class,
                assetId.toString());
    }

    private Boolean queryAudioUnreadableForAsset(UUID assetId) {
        return jdbcTemplate.queryForObject(
                """
                SELECT mc.audio_duration_unreadable
                FROM ai.model_call mc
                JOIN ai.task t ON t.id = mc.task_id
                WHERE t.feature = 'AUDIO_TRANSCRIPT'
                  AND t.subject->>'assetId' = ?
                """,
                Boolean.class,
                assetId.toString());
    }
}
