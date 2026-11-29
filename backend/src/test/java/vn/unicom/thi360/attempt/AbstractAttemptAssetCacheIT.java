package vn.unicom.thi360.attempt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.math.BigDecimal;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MvcResult;
import vn.unicom.thi360.attempt.application.AttemptAssetSetRedisStore;
import vn.unicom.thi360.attempt.application.AttemptAssetSetStore;
import vn.unicom.thi360.attempt.infrastructure.AttemptItemRepository;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.questionbank.api.BulkQuestionStatusRequest;
import vn.unicom.thi360.questionbank.api.SaveQuestionRequest;
import vn.unicom.thi360.questionbank.domain.QuestionAsset;
import vn.unicom.thi360.questionbank.domain.QuestionAssetKind;
import vn.unicom.thi360.questionbank.domain.QuestionBody;
import vn.unicom.thi360.questionbank.infrastructure.QuestionAssetRepository;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort;
import vn.unicom.thi360.questionbank.spi.QuestionType;
import vn.unicom.thi360.shared.storage.ObjectStorage;

/**
 * Shared context for the attempt-asset cache ITs (spec R-5, R-6): spies on the question store,
 * the snapshot port and object storage, and an asset-set store that can be switched to fail,
 * return garbage or hang.
 */
@Import(AbstractAttemptAssetCacheIT.FaultyStoreConfig.class)
abstract class AbstractAttemptAssetCacheIT extends AbstractAttemptDsIT {

    @MockitoSpyBean protected AttemptItemRepository itemRepositorySpy;
    @MockitoSpyBean protected QuestionSourcePort questionSourcePort;
    @MockitoSpyBean protected ObjectStorage objectStorage;

    @Autowired protected FaultyAssetSetStore assetSetStore;
    @Autowired protected StringRedisTemplate redis;
    @Autowired private QuestionAssetRepository assetRepository;

    private final List<UUID> createdAssets = new ArrayList<>();
    private final List<UUID> createdQuestions = new ArrayList<>();

    // The first command on a cold Redis connection can exceed the 200 ms cache budget; the service then
    // correctly falls back to the database, which would hide what these tests observe in Redis.
    @BeforeEach
    void warmRedisConnection() {
        redis.hasKey("perf3b:warm-up");
    }

    @AfterEach
    void cleanupAssetFixtures() {
        assetSetStore.reset();
        AttemptTestFixtures.cleanupSyntheticQuestions(jdbc, createdQuestions);
        for (UUID id : createdAssets) {
            jdbc.update("DELETE FROM questionbank.question_asset WHERE id = ?", id);
        }
        createdQuestions.clear();
        createdAssets.clear();
    }

    protected UUID storeAsset(QuestionAssetKind kind, String fileName, String mime, byte[] bytes) throws Exception {
        UUID id = UUID.randomUUID();
        String objectKey = "questions/perf3b-test/" + id + "-" + fileName;
        objectStorage.put(objectKey, bytes, mime);
        assetRepository.saveAndFlush(
                new QuestionAsset(
                        id,
                        kind,
                        objectKey,
                        fileName,
                        mime,
                        bytes.length,
                        MessageDigest.getInstance("SHA-256").digest(bytes),
                        kind == QuestionAssetKind.IMAGE ? 8 : null,
                        kind == QuestionAssetKind.IMAGE ? 8 : null,
                        UUID.randomUUID(),
                        Instant.now()));
        createdAssets.add(id);
        return id;
    }

    protected UUID storeImage(String label) throws Exception {
        return storeAsset(QuestionAssetKind.IMAGE, label + ".png", "image/png", ("PNG-" + label).getBytes());
    }

    /** A ready single-choice question; {@code solutionHtml} may be {@code null}. */
    protected UUID readyQuestion(String contentHtml, List<UUID> attachmentIds, String solutionHtml) throws Exception {
        SaveQuestionRequest req =
                new SaveQuestionRequest(
                        QuestionType.SINGLE_CHOICE,
                        "TOAN",
                        "G12",
                        "TH",
                        null,
                        null,
                        BigDecimal.ONE,
                        List.of(),
                        List.of(),
                        contentHtml,
                        solutionHtml,
                        List.of(),
                        attachmentIds,
                        new QuestionBody.SingleChoiceBody(
                                QuestionType.SINGLE_CHOICE,
                                List.of(
                                        new QuestionBody.ChoiceOption("o1", "<p>A</p>", true),
                                        new QuestionBody.ChoiceOption("o2", "<p>B</p>", false)),
                                true),
                        "PERF3B-" + UUID.randomUUID().toString().substring(0, 8));
        UUID adminId = UUID.randomUUID();
        MvcResult created =
                mockMvc.perform(
                                post("/api/v1/admin/questions")
                                        .with(asUser(adminId, "q-admin", Permissions.QUESTION_MODIFY))
                                        .header("Idempotency-Key", "perf3b-cr-" + UUID.randomUUID())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(objectMapper.writeValueAsString(req)))
                        .andReturn();
        assertThat(created.getResponse().getStatus()).isBetween(200, 201);
        UUID id = UUID.fromString(json(created).path("summary").path("id").asText());
        createdQuestions.add(id);
        MvcResult ready =
                mockMvc.perform(
                                post("/api/v1/admin/questions/bulk/ready")
                                        .with(asUser(adminId, "q-admin", Permissions.QUESTION_MODIFY))
                                        .header("Idempotency-Key", "perf3b-rd-" + UUID.randomUUID())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(objectMapper.writeValueAsString(new BulkQuestionStatusRequest(List.of(id)))))
                        .andReturn();
        assertThat(ready.getResponse().getStatus()).isEqualTo(200);
        return id;
    }

    protected UUID imageQuestion(UUID... imageIds) throws Exception {
        StringBuilder html = new StringBuilder("<p>Q");
        for (UUID imageId : imageIds) {
            html.append(" <img data-asset-id=\"").append(imageId).append("\">");
        }
        return readyQuestion(html.append("</p>").toString(), List.of(), null);
    }

    /** Points a generated item at {@code questionId}; must run before the part serves its first asset. */
    protected void pointItemAt(UUID itemId, UUID questionId, boolean inScope) {
        jdbc.update(
                "UPDATE attempt.attempt_item SET question_id = ?, question_version_no = 1, question_type = 'SINGLE_CHOICE',"
                        + " option_order = '[\"o1\",\"o2\"]'::jsonb, in_scope = ? WHERE id = ?",
                questionId,
                inScope,
                itemId);
    }

    protected List<UUID> rootItemIds(UUID partId) {
        return attemptItemRepository.findByPartIdOrderByOrdAsc(partId).stream()
                .filter(item -> item.getParentItemId() == null && item.getQuestionType() != QuestionType.QUESTION_SET)
                .map(item -> item.getId())
                .toList();
    }

    protected MvcResult getAsset(UUID userId, UUID attemptId, UUID assetId) throws Exception {
        return mockMvc.perform(
                        get("/api/v1/me/attempts/{attemptId}/assets/{assetId}", attemptId, assetId)
                                .with(AttemptTestFixtures.asExamUser(userId, "learner")))
                .andReturn();
    }

    protected int status(UUID userId, UUID attemptId, UUID assetId) throws Exception {
        return getAsset(userId, attemptId, assetId).getResponse().getStatus();
    }

    protected static String setKey(UUID attemptId, UUID partId) {
        return AttemptAssetSetRedisStore.key(attemptId, partId);
    }

    @TestConfiguration
    static class FaultyStoreConfig {
        @Bean
        @Primary
        FaultyAssetSetStore faultyAssetSetStore(StringRedisTemplate redis) {
            return new FaultyAssetSetStore(new AttemptAssetSetRedisStore(redis));
        }
    }

    /** Real Redis store unless a test switches reads or writes to a failure mode. */
    static final class FaultyAssetSetStore implements AttemptAssetSetStore {

        enum Mode {
            REAL,
            THROW,
            GARBAGE,
            HANG
        }

        private final AttemptAssetSetStore real;
        private volatile Mode readMode = Mode.REAL;
        private volatile Mode writeMode = Mode.REAL;
        private volatile Map<UUID, Set<String>> garbage = Map.of();

        FaultyAssetSetStore(AttemptAssetSetStore real) {
            this.real = real;
        }

        void reset() {
            readMode = Mode.REAL;
            writeMode = Mode.REAL;
            garbage = Map.of();
        }

        void readMode(Mode mode) {
            readMode = mode;
        }

        void writeMode(Mode mode) {
            writeMode = mode;
        }

        void readGarbage(Map<UUID, Set<String>> members) {
            garbage = members;
            readMode = Mode.GARBAGE;
        }

        @Override
        public Map<UUID, Set<String>> read(UUID attemptId, List<UUID> partIds) {
            return switch (readMode) {
                case REAL -> real.read(attemptId, partIds);
                case THROW -> throw new IllegalStateException("cache down");
                case GARBAGE -> garbage;
                case HANG -> hang();
            };
        }

        @Override
        public void write(UUID attemptId, UUID partId, Set<String> members, Duration ttl) {
            switch (writeMode) {
                case REAL -> real.write(attemptId, partId, members, ttl);
                case THROW -> throw new IllegalStateException("cache down");
                case GARBAGE -> real.write(attemptId, partId, Set.of("not-a-uuid"), ttl);
                case HANG -> hang();
            }
        }

        private static <T> T hang() {
            try {
                Thread.sleep(Duration.ofSeconds(30));
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
            throw new IllegalStateException("cache hung");
        }
    }
}
