package vn.unicom.thi360.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.InputStream;
import java.math.BigDecimal;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MvcResult;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.ai.application.UsageQueryService;
import vn.unicom.thi360.ai.application.UsageQueryService.UsageRow;
import vn.unicom.thi360.ai.domain.ModelRequest;
import vn.unicom.thi360.ai.domain.ProviderKind;
import vn.unicom.thi360.ai.domain.ResolvedTarget;
import vn.unicom.thi360.ai.domain.SecretKey;
import vn.unicom.thi360.ai.domain.UsageFeature;
import vn.unicom.thi360.ai.domain.UsagePeriod;
import vn.unicom.thi360.ai.provider.ModelCallExecutor;
import vn.unicom.thi360.ai.support.FakeAiProvider;
import vn.unicom.thi360.ai.support.FakeAiProvider.TranscriptionUsageMode;
import vn.unicom.thi360.shared.ids.Ids;

class AiUsageQueryIT extends AbstractIntegrationTest {

    private static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private UsageQueryService usageQueryService;

    @Autowired
    private ModelCallExecutor modelCallExecutor;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private Clock clock;

    @BeforeEach
    @AfterEach
    void cleanModelCalls() {
        jdbcTemplate.update("DELETE FROM ai.model_call");
    }

    @Test
    void aggregatesByPeriodAtAsiaHoChiMinhMidnightBoundary_splitByModelAndFeature() throws Exception {
        Instant fixedNow = Instant.parse("2026-12-09T03:00:00Z");
        Instant todayVn = Instant.parse("2026-12-08T17:30:00Z");
        Instant day29AgoVn = Instant.parse("2026-11-09T17:30:00Z");
        Instant day30AgoVn = Instant.parse("2026-11-09T16:30:00Z");

        insertCall("EXPLANATION", "model-A", "model-A", 100L, 20L, null, false, "OK", todayVn);
        insertCall("EXPLANATION", "model-B", "model-B", 50L, 10L, null, false, "OK", day29AgoVn);
        insertCall("EXPLANATION", "model-A", "model-A", 40L, 8L, null, false, "OK", day30AgoVn);
        insertCall("CONNECTION_TEST", "model-A", "model-A", 5L, 1L, null, false, "OK", todayVn);
        insertCall("EXPLANATION", "model-A", "model-A", null, null, null, false, "OK", todayVn);

        List<UsageRow> todayRows = usageQueryService.query(UsagePeriod.TODAY, fixedNow);
        assertThat(sumInput(todayRows)).isEqualTo(105L);
        assertThat(sumOutput(todayRows)).isEqualTo(21L);
        assertThat(sumUnknownCalls(todayRows)).isEqualTo(1L);
        assertThat(todayRows)
                .anySatisfy(r -> {
                    assertThat(r.usageFeature()).isEqualTo(UsageFeature.CONNECTION_TEST);
                    assertThat(r.model()).isEqualTo("model-A");
                    assertThat(r.inputTokens()).isEqualTo(5L);
                    assertThat(r.outputTokens()).isEqualTo(1L);
                })
                .anySatisfy(r -> {
                    assertThat(r.usageFeature()).isEqualTo(UsageFeature.EXPLANATION);
                    assertThat(r.model()).isEqualTo("model-A");
                    assertThat(r.inputTokens()).isNull();
                    assertThat(r.outputTokens()).isNull();
                    assertThat(r.unknownTokenCalls()).isEqualTo(1L);
                });

        List<UsageRow> d30Rows = usageQueryService.query(UsagePeriod.D30, fixedNow);
        assertThat(sumInput(d30Rows)).isEqualTo(155L);
        assertThat(sumOutput(d30Rows)).isEqualTo(31L);
        assertThat(sumUnknownCalls(d30Rows)).isEqualTo(1L);

        List<UsageRow> allRows = usageQueryService.query(UsagePeriod.ALL, fixedNow);
        assertThat(sumInput(allRows)).isEqualTo(195L);
        assertThat(sumOutput(allRows)).isEqualTo(39L);
        assertThat(sumUnknownCalls(allRows)).isEqualTo(1L);

        jdbcTemplate.update("DELETE FROM ai.model_call");
        LocalDate currentTodayVn = Instant.now(clock).atZone(VN_ZONE).toLocalDate();
        Instant liveToday = currentTodayVn.atStartOfDay(VN_ZONE).plusMinutes(5).toInstant();
        Instant live29DaysAgo = currentTodayVn.minusDays(29).atStartOfDay(VN_ZONE).plusMinutes(5).toInstant();
        Instant live30DaysAgo = currentTodayVn.minusDays(30).atStartOfDay(VN_ZONE).plusHours(23).plusMinutes(55).toInstant();

        insertCall("EXPLANATION", "model-A", "model-A", 100L, 20L, null, false, "OK", liveToday);
        insertCall("EXPLANATION", "model-B", "model-B", 50L, 10L, null, false, "OK", live29DaysAgo);
        insertCall("EXPLANATION", "model-A", "model-A", 40L, 8L, null, false, "OK", live30DaysAgo);
        insertCall("CONNECTION_TEST", "model-A", "model-A", 5L, 1L, null, false, "OK", liveToday);
        insertCall("EXPLANATION", "model-A", "model-A", null, null, null, false, "OK", liveToday);

        assertUsageHttpTotals("TODAY", 105L, 21L, 1L);
        assertUsageHttpTotals("D30", 155L, 31L, 1L);
        assertUsageHttpTotals("ALL", 195L, 39L, 1L);
    }

    @Test
    void countsRetriedCustom5xxAndElevenLabsAudioCallsAs126SecondsUnknownTokens() throws Exception {
        byte[] mp342s = readResource("ai/audio/silence-42s.mp3");
        try (FakeAiProvider provider = new FakeAiProvider()) {
            provider.enqueueError(500, "internal_error", "Temporary failure");
            provider.transcriptionReply("Audio A transcript", "whisper-v3-returned", TranscriptionUsageMode.NONE, null, null, null);
            provider.elevenLabsReply("Audio B transcript", "scribe_v2", 50);

            ResolvedTarget customStt = new ResolvedTarget(
                    ProviderKind.CUSTOM,
                    null,
                    URI.create(provider.baseUrl()),
                    new SecretKey("sk-test-stt-custom-" + UUID.randomUUID()),
                    "whisper-1");
            ResolvedTarget elevenStt = new ResolvedTarget(
                    ProviderKind.ELEVENLABS,
                    null,
                    URI.create(provider.rootUrl()),
                    new SecretKey("sk-test-stt-eleven-" + UUID.randomUUID()),
                    "scribe_v2");

            ModelRequest.AudioTranscription audioReq =
                    new ModelRequest.AudioTranscription(mp342s, "audio/mpeg", "a.mp3");

            modelCallExecutor.execute(UsageFeature.AUDIO_TRANSCRIPT, customStt, audioReq, Duration.ofSeconds(10));
            modelCallExecutor.execute(UsageFeature.AUDIO_TRANSCRIPT, customStt, audioReq, Duration.ofSeconds(10));
            modelCallExecutor.execute(UsageFeature.AUDIO_TRANSCRIPT, elevenStt, audioReq, Duration.ofSeconds(10));

            MvcResult res = mockMvc.perform(get("/api/v1/admin/ai/usage")
                            .param("period", "TODAY")
                            .with(asPlatformAdmin()))
                    .andExpect(status().isOk())
                    .andReturn();

            JsonNode rows = objectMapper.readTree(res.getResponse().getContentAsString()).path("rows");
            long totalCalls = 0;
            long unknownCalls = 0;
            BigDecimal unknownAudioSeconds = BigDecimal.ZERO;
            for (JsonNode row : rows) {
                assertThat(row.path("usageFeature").asText()).isEqualTo("AUDIO_TRANSCRIPT");
                totalCalls += row.path("calls").asLong();
                unknownCalls += row.path("unknownTokenCalls").asLong();
                assertThat(row.path("inputTokens").isNull()).isTrue();
                assertThat(row.path("outputTokens").isNull()).isTrue();
                unknownAudioSeconds = unknownAudioSeconds.add(new BigDecimal(row.path("audioSeconds").asText()));
            }
            assertThat(totalCalls).isEqualTo(3L);
            assertThat(unknownCalls).isEqualTo(3L);
            assertThat(unknownAudioSeconds).isEqualByComparingTo("126.000");
        }
    }

    @Test
    void readsTokensVsDurationVsElevenLabs_usesFileDurationNotProvider50s_andHandlesWavOggAndOverflowWav()
            throws Exception {
        byte[] mp342s = readResource("ai/audio/silence-42s.mp3");
        byte[] wav3s = readResource("ai/audio/silence-3s.wav");
        byte[] ogg = readResource("ai/audio/sample.ogg");

        try (FakeAiProvider provider = new FakeAiProvider()) {
            ResolvedTarget customStt = new ResolvedTarget(
                    ProviderKind.CUSTOM,
                    null,
                    URI.create(provider.baseUrl()),
                    new SecretKey("sk-test-ac10d-custom-" + UUID.randomUUID()),
                    "gpt-4o-transcribe");
            ResolvedTarget elevenStt = new ResolvedTarget(
                    ProviderKind.ELEVENLABS,
                    null,
                    URI.create(provider.rootUrl()),
                    new SecretKey("sk-test-ac10d-eleven-" + UUID.randomUUID()),
                    "scribe_v2");

            provider.transcriptionReply(
                    "File one", "gpt-4o-transcribe", TranscriptionUsageMode.TOKENS, 12, 3, 50);
            modelCallExecutor.execute(
                    UsageFeature.AUDIO_TRANSCRIPT,
                    customStt,
                    new ModelRequest.AudioTranscription(mp342s, "audio/mpeg", "one.mp3"),
                    Duration.ofSeconds(10));

            provider.transcriptionReply(
                    "File two", "gpt-4o-transcribe", TranscriptionUsageMode.DURATION, null, null, 50);
            modelCallExecutor.execute(
                    UsageFeature.AUDIO_TRANSCRIPT,
                    customStt,
                    new ModelRequest.AudioTranscription(mp342s, "audio/mpeg", "two.mp3"),
                    Duration.ofSeconds(10));

            provider.elevenLabsReply("File three", "scribe_v2", 50);
            modelCallExecutor.execute(
                    UsageFeature.AUDIO_TRANSCRIPT,
                    elevenStt,
                    new ModelRequest.AudioTranscription(mp342s, "audio/mpeg", "three.mp3"),
                    Duration.ofSeconds(10));

            List<UsageRow> afterThree = usageQueryService.query(UsagePeriod.TODAY);
            long totalCalls = afterThree.stream().mapToLong(UsageRow::calls).sum();
            long knownIn = sumInput(afterThree);
            long knownOut = sumOutput(afterThree);
            long unknownCalls = sumUnknownCalls(afterThree);
            BigDecimal unknownSeconds = afterThree.stream()
                    .filter(r -> r.unknownTokenCalls() > 0)
                    .map(UsageRow::audioSeconds)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);

            assertThat(totalCalls).isEqualTo(3L);
            assertThat(knownIn).isEqualTo(12L);
            assertThat(knownOut).isEqualTo(3L);
            assertThat(unknownCalls).isEqualTo(2L);
            assertThat(unknownSeconds).isEqualByComparingTo("84.000");

            jdbcTemplate.update("DELETE FROM ai.model_call");
            provider.elevenLabsReply("Wav clip", "scribe_v2", 50);
            modelCallExecutor.execute(
                    UsageFeature.AUDIO_TRANSCRIPT,
                    elevenStt,
                    new ModelRequest.AudioTranscription(wav3s, "audio/wav", "clip.wav"),
                    Duration.ofSeconds(10));

            List<UsageRow> wavRows = usageQueryService.query(UsagePeriod.TODAY);
            assertThat(wavRows).hasSize(1);
            assertThat(wavRows.getFirst().audioSeconds()).isEqualByComparingTo("3.000");
            assertThat(wavRows.getFirst().audioUnreadableCalls()).isZero();

            jdbcTemplate.update("DELETE FROM ai.model_call");
            modelCallExecutor.execute(
                    UsageFeature.AUDIO_TRANSCRIPT,
                    elevenStt,
                    new ModelRequest.AudioTranscription(ogg, "audio/ogg", "clip.ogg"),
                    Duration.ofSeconds(10));

            List<UsageRow> oggRows = usageQueryService.query(UsagePeriod.TODAY);
            assertThat(oggRows).hasSize(1);
            assertThat(oggRows.getFirst().audioSeconds()).isEqualByComparingTo(BigDecimal.ZERO);
            assertThat(oggRows.getFirst().audioUnreadableCalls()).isEqualTo(1L);

            jdbcTemplate.update("DELETE FROM ai.model_call");
            byte[] overflowingWav = buildCorruptOverflowWav(10_000_001);
            modelCallExecutor.execute(
                    UsageFeature.AUDIO_TRANSCRIPT,
                    elevenStt,
                    new ModelRequest.AudioTranscription(overflowingWav, "audio/wav", "overflow.wav"),
                    Duration.ofSeconds(10));

            List<UsageRow> overflowRows = usageQueryService.query(UsagePeriod.TODAY);
            assertThat(overflowRows).hasSize(1);
            assertThat(overflowRows.getFirst().audioSeconds()).isEqualByComparingTo(BigDecimal.ZERO);
            assertThat(overflowRows.getFirst().audioUnreadableCalls()).isEqualTo(1L);
        }
    }

    private void assertUsageHttpTotals(
            String period, long expectedIn, long expectedOut, long expectedUnknown) throws Exception {
        MvcResult res = mockMvc.perform(get("/api/v1/admin/ai/usage")
                        .param("period", period)
                        .with(asPlatformAdmin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.period").value(period))
                .andReturn();
        JsonNode rows = objectMapper.readTree(res.getResponse().getContentAsString()).path("rows");
        long inSum = 0;
        long outSum = 0;
        long unknownSum = 0;
        for (JsonNode row : rows) {
            if (!row.path("inputTokens").isNull()) {
                inSum += row.path("inputTokens").asLong();
            }
            if (!row.path("outputTokens").isNull()) {
                outSum += row.path("outputTokens").asLong();
            }
            unknownSum += row.path("unknownTokenCalls").asLong();
        }
        assertThat(inSum).as("inputTokens for " + period).isEqualTo(expectedIn);
        assertThat(outSum).as("outputTokens for " + period).isEqualTo(expectedOut);
        assertThat(unknownSum).as("unknownTokenCalls for " + period).isEqualTo(expectedUnknown);
    }

    private void insertCall(
            String usageFeature,
            String modelSent,
            String modelReturned,
            Long inputTokens,
            Long outputTokens,
            BigDecimal audioSeconds,
            boolean audioUnreadable,
            String outcome,
            Instant sentAt) {
        jdbcTemplate.update(
                """
                INSERT INTO ai.model_call (
                    id, task_id, usage_feature, call_no, model_sent, model_returned,
                    input_tokens, output_tokens, audio_seconds, audio_duration_unreadable,
                    outcome, http_status, sent_at, finished_at
                ) VALUES (?, NULL, ?, 1, ?, ?, ?, ?, ?, ?, ?, 200, ?, ?)
                """,
                Ids.newId(),
                usageFeature,
                modelSent,
                modelReturned,
                inputTokens,
                outputTokens,
                audioSeconds,
                audioUnreadable,
                outcome,
                Timestamp.from(sentAt),
                Timestamp.from(sentAt.plusMillis(100)));
    }

    private static long sumInput(List<UsageRow> rows) {
        return rows.stream().filter(r -> r.inputTokens() != null).mapToLong(UsageRow::inputTokens).sum();
    }

    private static long sumOutput(List<UsageRow> rows) {
        return rows.stream().filter(r -> r.outputTokens() != null).mapToLong(UsageRow::outputTokens).sum();
    }

    private static long sumUnknownCalls(List<UsageRow> rows) {
        return rows.stream().mapToLong(UsageRow::unknownTokenCalls).sum();
    }

    private static byte[] readResource(String path) throws Exception {
        try (InputStream in = new ClassPathResource(path).getInputStream()) {
            return in.readAllBytes();
        }
    }

    private static byte[] buildCorruptOverflowWav(int dataBytes) {
        int pad = dataBytes & 1;
        int totalBody = 4 + (8 + 16) + (8 + dataBytes + pad);
        byte[] wav = new byte[8 + totalBody];
        System.arraycopy("RIFF".getBytes(StandardCharsets.US_ASCII), 0, wav, 0, 4);
        writeUint32Le(wav, 4, totalBody);
        System.arraycopy("WAVE".getBytes(StandardCharsets.US_ASCII), 0, wav, 8, 4);
        System.arraycopy("fmt ".getBytes(StandardCharsets.US_ASCII), 0, wav, 12, 4);
        writeUint32Le(wav, 16, 16);
        writeUint16Le(wav, 20, 1);
        writeUint16Le(wav, 22, 1);
        writeUint32Le(wav, 24, 8_000L);
        writeUint32Le(wav, 28, 1L);
        writeUint16Le(wav, 32, 2);
        writeUint16Le(wav, 34, 16);
        System.arraycopy("data".getBytes(StandardCharsets.US_ASCII), 0, wav, 36, 4);
        writeUint32Le(wav, 40, dataBytes);
        return wav;
    }

    private static void writeUint16Le(byte[] buf, int offset, int val) {
        buf[offset] = (byte) (val & 0xFF);
        buf[offset + 1] = (byte) ((val >>> 8) & 0xFF);
    }

    private static void writeUint32Le(byte[] buf, int offset, long val) {
        buf[offset] = (byte) (val & 0xFF);
        buf[offset + 1] = (byte) ((val >>> 8) & 0xFF);
        buf[offset + 2] = (byte) ((val >>> 16) & 0xFF);
        buf[offset + 3] = (byte) ((val >>> 24) & 0xFF);
    }
}
