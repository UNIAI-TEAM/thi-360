package vn.unicom.thi360.attempt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;
import vn.unicom.thi360.attempt.domain.Attempt;
import vn.unicom.thi360.attempt.domain.AttemptItem;
import vn.unicom.thi360.attempt.domain.AttemptPart;
import vn.unicom.thi360.commerce.entitlement.application.GrantOrderResult;
import vn.unicom.thi360.identity.infrastructure.KeycloakIdentityClient;
import vn.unicom.thi360.identity.infrastructure.KeycloakIdentityClient.CreateUserCommand;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.questionbank.api.BulkQuestionStatusRequest;
import vn.unicom.thi360.questionbank.api.SaveQuestionRequest;
import vn.unicom.thi360.questionbank.domain.QuestionAsset;
import vn.unicom.thi360.questionbank.domain.QuestionAssetKind;
import vn.unicom.thi360.questionbank.domain.QuestionBody;
import vn.unicom.thi360.questionbank.infrastructure.QuestionAssetRepository;
import vn.unicom.thi360.questionbank.spi.QuestionType;
import vn.unicom.thi360.shared.security.ClientIpResolver;
import vn.unicom.thi360.shared.storage.ObjectStorage;
import vn.unicom.thi360.shared.storage.S3ObjectStorage;
import vn.unicom.thi360.shared.storage.StoredObject;

/**
 * Attempt assets served from a real MinIO bucket over a real HTTP port to a learner holding a real
 * Keycloak mobile token, so the streamed path runs end to end (pattern of {@code ImportBatchMinioIT}).
 * Storage is wrapped in {@link CountingObjectStorage} to observe what the server reads.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(AbstractAttemptAssetMinioIT.CountingStorageConfig.class)
abstract class AbstractAttemptAssetMinioIT extends AbstractAttemptDsIT {

    private static final String MINIO_USER = "thi360it";
    private static final String MINIO_PASS = "thi360it-secret-key";
    private static final String STUDENT_PASSWORD = "Valid@1234";

    private static final GenericContainer<?> MINIO =
            new GenericContainer<>(DockerImageName.parse("cgr.dev/chainguard/minio:latest"))
                    .withCommand("server", "/data")
                    .withEnv("MINIO_ROOT_USER", MINIO_USER)
                    .withEnv("MINIO_ROOT_PASSWORD", MINIO_PASS)
                    .withExposedPorts(9000)
                    .waitingFor(Wait.forHttp("/minio/health/live").forPort(9000).withStartupTimeout(Duration.ofSeconds(60)));

    static {
        MINIO.start();
        ensureKeycloakStarted();
    }

    @DynamicPropertySource
    static void minioAndKeycloak(DynamicPropertyRegistry registry) {
        registry.add("thi360.s3.mode", () -> "s3");
        registry.add("thi360.s3.endpoint", () -> "http://" + MINIO.getHost() + ":" + MINIO.getMappedPort(9000));
        registry.add("thi360.s3.bucket", () -> "thi360-it-private");
        registry.add("thi360.s3.access-key", () -> MINIO_USER);
        registry.add("thi360.s3.secret-key", () -> MINIO_PASS);
        registry.add("thi360.s3.auto-create-bucket", () -> "true");
        registry.add("thi360.keycloak.url", KEYCLOAK::getAuthServerUrl);
    }

    @Autowired protected CountingObjectStorage storage;
    @Autowired private KeycloakIdentityClient keycloakClient;
    @Autowired private QuestionAssetRepository assetRepository;

    @LocalServerPort private int port;

    private final HttpClient http =
            HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(10)).build();
    private final List<UUID> keycloakUsers = new ArrayList<>();
    private final List<UUID> questions = new ArrayList<>();
    private final List<UUID> assets = new ArrayList<>();

    /** A learner with an attempt in progress whose first item shows {@code assetId} (inline image or attachment). */
    protected record ServedAsset(String token, UUID attemptId, UUID assetId, UUID partId) {
    }

    @BeforeEach
    void resetStorageCounters() {
        storage.reset();
    }

    @AfterEach
    void cleanupAssetFixtures() {
        AttemptTestFixtures.cleanupSyntheticQuestions(jdbc, questions);
        assets.forEach(id -> jdbc.update("DELETE FROM questionbank.question_asset WHERE id = ?", id));
        keycloakUsers.forEach(keycloakClient::deleteUser);
        questions.clear();
        assets.clear();
        keycloakUsers.clear();
    }

    protected ServedAsset serveAsset(
            String label, QuestionAssetKind kind, String fileName, String mime, byte[] content) throws Exception {
        UUID assetId = saveAsset(kind, fileName, mime, content);
        UUID questionId = kind == QuestionAssetKind.IMAGE
                ? createReadyQuestion("<p>" + label + " <img data-asset-id=\"" + assetId + "\"></p>", List.of())
                : createReadyQuestion("<p>" + label + "</p>", List.of(assetId));
        String username = "ast." + label + "." + UUID.randomUUID().toString().substring(0, 8);
        UUID student = createKeycloakStudent(username);
        GrantOrderResult.Line line = grant(student, "DS-HSA-PART-MATH-MINI", 2, List.of());
        Attempt attempt = startAndAwaitOpen(student, "ast-" + label, line.entitlementId(), null);
        AttemptPart part = attemptPartRepository.findByAttemptIdOrderByOrdAsc(attempt.getId()).getFirst();
        AttemptItem item = attemptItemRepository.findByPartIdOrderByOrdAsc(part.getId()).getFirst();
        jdbc.update(
                "UPDATE attempt.attempt_item SET question_id = ?, question_version_no = 1, question_type = 'SINGLE_CHOICE',"
                        + " option_order = '[\"o1\",\"o2\"]'::jsonb WHERE id = ?",
                questionId,
                item.getId());
        return new ServedAsset(login(username), attempt.getId(), assetId, part.getId());
    }

    /** Starts a listening session for an audio asset: an in-progress play with a live lease. */
    protected UUID startAudioPlay(ServedAsset asset) {
        UUID playId = UUID.randomUUID();
        jdbc.update(
                """
                INSERT INTO attempt.attempt_audio_play
                    (id, attempt_id, part_id, asset_id, duration_ms, play_count, play_id, state,
                     position_ms, anchor_position_ms, segment_excess_ms, tolerance_used_ms,
                     lease_until, version, created_at, updated_at)
                VALUES (?, ?, ?, ?, 600000, 1, ?, 'PLAYING', 0, 0, 0, 0, ?, 0, now(), now())
                """,
                UUID.randomUUID(),
                asset.attemptId(),
                asset.partId(),
                asset.assetId(),
                playId,
                Timestamp.from(mutableClock.instant().plus(Duration.ofHours(1))));
        return playId;
    }

    protected HttpResponse<byte[]> fetch(ServedAsset asset, Map<String, String> headers) throws Exception {
        return http.send(request(asset, null, headers), HttpResponse.BodyHandlers.ofByteArray());
    }

    protected HttpResponse<InputStream> open(ServedAsset asset, UUID playId) throws Exception {
        return http.send(request(asset, playId, Map.of()), HttpResponse.BodyHandlers.ofInputStream());
    }

    private HttpRequest request(ServedAsset asset, UUID playId, Map<String, String> headers) {
        String url = "http://localhost:" + port + "/api/v1/me/attempts/" + asset.attemptId() + "/assets/" + asset.assetId()
                + (playId == null ? "" : "?playId=" + playId);
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofMinutes(5))
                .header("Authorization", "Bearer " + asset.token());
        headers.forEach(builder::header);
        return builder.GET().build();
    }

    /** Reads and discards the body, returning how many bytes arrived. */
    protected static long drain(InputStream body) throws IOException {
        try (body) {
            return body.transferTo(OutputStream.nullOutputStream());
        }
    }

    protected static byte[] bytes(int size, int seed) {
        byte[] data = new byte[size];
        new Random(seed).nextBytes(data);
        return data;
    }

    protected void awaitOpenStreams(int expected, Duration timeout) throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (storage.openStreams() != expected && System.nanoTime() < deadline) {
            Thread.sleep(50);
        }
        assertThat(storage.openStreams()).as("storage streams open").isEqualTo(expected);
    }

    private UUID saveAsset(QuestionAssetKind kind, String fileName, String mime, byte[] content) throws Exception {
        UUID id = UUID.randomUUID();
        String objectKey = "questions/perf3a/" + id + "-" + fileName;
        storage.put(objectKey, content, mime);
        boolean image = kind == QuestionAssetKind.IMAGE;
        assetRepository.saveAndFlush(new QuestionAsset(
                id, kind, objectKey, fileName, mime, content.length,
                MessageDigest.getInstance("SHA-256").digest(content),
                image ? 8 : null, image ? 8 : null, null, Instant.now()));
        assets.add(id);
        storage.reset();
        return id;
    }

    private UUID createReadyQuestion(String contentHtml, List<UUID> attachmentIds) throws Exception {
        UUID adminId = UUID.randomUUID();
        SaveQuestionRequest req = new SaveQuestionRequest(
                QuestionType.SINGLE_CHOICE, "TOAN", "G12", "TH", null, null, BigDecimal.ONE,
                List.of(), List.of(), contentHtml, null, List.of(), attachmentIds,
                new QuestionBody.SingleChoiceBody(
                        QuestionType.SINGLE_CHOICE,
                        List.of(
                                new QuestionBody.ChoiceOption("o1", "<p>A</p>", true),
                                new QuestionBody.ChoiceOption("o2", "<p>B</p>", false)),
                        true),
                "PERF3A-" + UUID.randomUUID().toString().substring(0, 8));
        MvcResult created = mockMvc.perform(post("/api/v1/admin/questions")
                        .with(asUser(adminId, "q-admin", Permissions.QUESTION_MODIFY))
                        .header("Idempotency-Key", "perf3a-cr-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andReturn();
        assertThat(created.getResponse().getStatus()).isBetween(200, 201);
        UUID id = UUID.fromString(json(created).path("summary").path("id").asText());
        questions.add(id);
        MvcResult ready = mockMvc.perform(post("/api/v1/admin/questions/bulk/ready")
                        .with(asUser(adminId, "q-admin", Permissions.QUESTION_MODIFY))
                        .header("Idempotency-Key", "perf3a-rd-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new BulkQuestionStatusRequest(List.of(id)))))
                .andReturn();
        assertThat(ready.getResponse().getStatus()).isEqualTo(200);
        return id;
    }

    private UUID createKeycloakStudent(String username) {
        String email = username + "@thi360.vn";
        UUID userId = keycloakClient.createUser(
                new CreateUserCommand(username, email, "Stream", "Asset", STUDENT_PASSWORD, true, false, true));
        keycloakUsers.add(userId);
        Long seq = jdbc.queryForObject("SELECT nextval('identity.user_code_seq')", Long.class);
        Timestamp now = Timestamp.from(Instant.now());
        jdbc.update(
                """
                INSERT INTO identity.user_account
                    (id, code, username, username_normalized, full_name, email, email_normalized,
                     email_verified_at, preferred_locale, source, status, must_change_password,
                     created_at, created_by, updated_at, updated_by, version)
                VALUES (?, ?, ?, ?, 'Stream Asset', ?, ?, ?, 'vi', 1, 2, false, ?, ?, ?, ?, 0)
                """,
                userId, String.format("U%06d", seq), username, username.toLowerCase(), email, email.toLowerCase(),
                now, now, userId, now, userId);
        createdUserIds.add(userId);
        return userId;
    }

    private String login(String username) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/auth/mobile/login"))
                .header("Content-Type", "application/json")
                .header(ClientIpResolver.X_FORWARDED_FOR, "203.0.113." + ThreadLocalRandom.current().nextInt(1, 255))
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(
                        Map.of("identifier", username, "password", STUDENT_PASSWORD))))
                .build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as("mobile login").isEqualTo(200);
        return objectMapper.readTree(response.body()).path("accessToken").asText();
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class CountingStorageConfig {

        @Bean
        @Primary
        CountingObjectStorage countingObjectStorage(S3ObjectStorage s3) {
            return new CountingObjectStorage(s3);
        }
    }

    /**
     * Counts bytes the application pulls from storage, whether through {@code get} or a stream,
     * and how many storage streams are open right now.
     */
    static final class CountingObjectStorage implements ObjectStorage {

        private final ObjectStorage delegate;
        private final AtomicLong bytesRead = new AtomicLong();
        private final AtomicInteger openStreams = new AtomicInteger();

        CountingObjectStorage(ObjectStorage delegate) {
            this.delegate = delegate;
        }

        void reset() {
            bytesRead.set(0);
        }

        long bytesRead() {
            return bytesRead.get();
        }

        int openStreams() {
            return openStreams.get();
        }

        @Override
        public void put(String key, byte[] content, String contentType) {
            delegate.put(key, content, contentType);
        }

        @Override
        public Optional<byte[]> get(String key) {
            Optional<byte[]> content = delegate.get(key);
            content.ifPresent(b -> bytesRead.addAndGet(b.length));
            return content;
        }

        @Override
        public void delete(String key) {
            delegate.delete(key);
        }

        @Override
        public boolean exists(String key) {
            return delegate.exists(key);
        }

        @Override
        public Optional<StoredObject> open(String key) {
            return delegate.open(key).map(this::counted);
        }

        @Override
        public Optional<StoredObject> openRange(String key, long start, long endInclusive) {
            return delegate.openRange(key, start, endInclusive).map(this::counted);
        }

        private StoredObject counted(StoredObject object) {
            openStreams.incrementAndGet();
            InputStream content = new FilterInputStream(object.content()) {
                @Override
                public int read() throws IOException {
                    int b = super.read();
                    if (b >= 0) {
                        bytesRead.incrementAndGet();
                    }
                    return b;
                }

                @Override
                public int read(byte[] buffer, int offset, int length) throws IOException {
                    int n = super.read(buffer, offset, length);
                    if (n > 0) {
                        bytesRead.addAndGet(n);
                    }
                    return n;
                }

                @Override
                public long skip(long n) throws IOException {
                    long skipped = super.skip(n);
                    bytesRead.addAndGet(skipped);
                    return skipped;
                }

                @Override
                public void close() throws IOException {
                    try {
                        super.close();
                    } finally {
                        openStreams.decrementAndGet();
                    }
                }
            };
            return new StoredObject(content, object.length(), object.totalLength());
        }
    }
}
