package vn.unicom.thi360.attempt.tsa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.InputStream;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.attempt.AttemptTestFixtures;
import vn.unicom.thi360.attempt.api.AnswerChange;
import vn.unicom.thi360.attempt.api.ClaimSessionRequest;
import vn.unicom.thi360.attempt.api.FinishPartRequest;
import vn.unicom.thi360.attempt.api.SaveAnswersRequest;
import vn.unicom.thi360.attempt.api.StartAttemptRequest;
import vn.unicom.thi360.attempt.api.SubmitAttemptRequest;
import vn.unicom.thi360.attempt.domain.AnswerValue;
import vn.unicom.thi360.attempt.domain.Attempt;
import vn.unicom.thi360.attempt.domain.AttemptItem;
import vn.unicom.thi360.attempt.domain.AttemptState;
import vn.unicom.thi360.attempt.infrastructure.AttemptEventRepository;
import vn.unicom.thi360.attempt.infrastructure.AttemptItemRepository;
import vn.unicom.thi360.attempt.infrastructure.AttemptPartRepository;
import vn.unicom.thi360.attempt.infrastructure.AttemptRepository;
import vn.unicom.thi360.commerce.entitlement.application.EntitlementGrantService;
import vn.unicom.thi360.commerce.entitlement.application.GrantOrderResult;
import vn.unicom.thi360.exam.spi.PublishedExamPort;
import vn.unicom.thi360.exam.spi.PublishedExamPort.ServingExam;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort.Version;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort.VersionKey;
import vn.unicom.thi360.shared.outbox.OutboxRelay;
import vn.unicom.thi360.shared.testapi.MutableClock;
import vn.unicom.thi360.support.PublishedExamSetSupport;

@Import(AttemptTestFixtures.MutableClockConfig.class)
abstract class AbstractTsaAttemptIT extends AbstractIntegrationTest {

    private static final String PUBLISHED_EXAM_SET_RESOURCE = "devdata/published-exam-set.json";

    @DynamicPropertySource
    static void dsDatabase(DynamicPropertyRegistry registry) {
        PublishedExamSetSupport.useDatabase(registry, POSTGRES);
    }

    @Autowired protected ApplicationContext context;
    @Autowired protected JdbcTemplate jdbc;
    @Autowired protected ObjectMapper objectMapper;
    @Autowired protected MutableClock mutableClock;
    @Autowired protected EntitlementGrantService grantService;
    @Autowired protected PublishedExamPort publishedExamPort;
    @Autowired protected QuestionSourcePort questionSourcePort;
    @Autowired protected AttemptRepository attemptRepository;
    @Autowired protected AttemptPartRepository attemptPartRepository;
    @Autowired protected AttemptItemRepository attemptItemRepository;
    @Autowired protected AttemptEventRepository attemptEventRepository;
    @Autowired protected OutboxRelay outboxRelay;

    protected final List<UUID> createdUserIds = new ArrayList<>();
    protected final List<UUID> createdExamIds = new ArrayList<>();
    protected final List<String> createdIdempotencyKeys = new ArrayList<>();

    @BeforeEach
    void initDsAndClock() {
        AttemptTestFixtures.ensureDsBuilt(context);
        mutableClock.setAt(AttemptTestFixtures.DEFAULT_CLOCK_START);
        drainOutbox();
    }

    @AfterEach
    void cleanupResources() {
        mutableClock.setAt(AttemptTestFixtures.DEFAULT_CLOCK_START);
        try {
            for (UUID userId : createdUserIds) {
                AttemptTestFixtures.cleanupUser(jdbc, userId);
            }
            createdUserIds.clear();
        } finally {
            try {
                for (UUID examId : createdExamIds) {
                    cleanupSyntheticExam(examId);
                }
                createdExamIds.clear();
            } finally {
                for (String key : createdIdempotencyKeys) {
                    jdbc.update("DELETE FROM shared.idempotency_key WHERE key = ?", key);
                }
                createdIdempotencyKeys.clear();
            }
        }
    }

    protected JsonNode readPublishedExamSet() throws Exception {
        try (InputStream in = new ClassPathResource(PUBLISHED_EXAM_SET_RESOURCE).getInputStream()) {
            return objectMapper.readTree(in);
        }
    }

    protected String tsaExamCode(String key) throws Exception {
        JsonNode root = readPublishedExamSet();
        JsonNode tsaNode = root.path("tsa");
        assertThat(tsaNode.isObject())
                .as("devdata/published-exam-set.json must declare 'tsa' contract block")
                .isTrue();
        String code = tsaNode.path(key).asText("");
        assertThat(code)
                .as("devdata/published-exam-set.json tsa.%s must be non-blank", key)
                .isNotBlank();
        return code;
    }

    protected UUID dsExamId(String examCode) {
        AttemptTestFixtures.bindJdbc(jdbc);
        List<UUID> ids =
                jdbc.queryForList("SELECT id FROM exam.exam WHERE code = ?", UUID.class, examCode);
        assertThat(ids).as("published exam %s must exist in exam.exam", examCode).hasSize(1);
        return ids.getFirst();
    }

    protected UUID createStudent(String label) {
        UUID id =
                AttemptTestFixtures.createStudentAccount(
                        jdbc, label + "-" + UUID.randomUUID().toString().substring(0, 6));
        createdUserIds.add(id);
        return id;
    }

    protected GrantOrderResult.Line grant(UUID userId, String examCode, int attempts) {
        return grantExamId(userId, dsExamId(examCode), attempts);
    }

    protected GrantOrderResult.Line grantExamId(UUID userId, UUID examId, int attempts) {
        AttemptTestFixtures.bindJdbc(jdbc);
        ServingExam serving = publishedExamPort.findServing(examId).orElseThrow();
        return AttemptTestFixtures.grantExam(
                grantService,
                userId,
                examId,
                attempts,
                List.of(),
                "SCORE_AND_ANSWERS",
                serving.version().versionNo());
    }

    protected RequestPostProcessor asExamAdmin() {
        return asUser(
                UUID.randomUUID(),
                "tsa.w3.admin",
                Permissions.EXAM_VIEW,
                Permissions.EXAM_MODIFY,
                Permissions.EXAM_PUBLISH);
    }

    protected void drainOutbox() {
        while (outboxRelay.relayBatch(500) > 0) {
            // Drain pending outbox events synchronously in-process
        }
    }

    protected void ensureStorefrontProductExists(String code) throws Exception {
        drainOutbox();
        Integer count =
                jdbc.queryForObject(
                        "SELECT count(*) FROM commerce.storefront_product WHERE code = ?",
                        Integer.class,
                        code);
        if (count == null || count == 0) {
            mockMvc.perform(post("/api/v1/admin/storefront/rebuild").with(asPlatformAdmin()))
                    .andExpect(status().isOk());
            drainOutbox();
        }
    }

    protected JsonNode listStorefrontCard(String code) throws Exception {
        String raw =
                mockMvc.perform(
                                get("/api/v1/public/storefront/products")
                                        .param("q", code)
                                        .header("X-Forwarded-For", randomClientIp()))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        JsonNode items = objectMapper.readTree(raw).path("items");
        assertThat(items.isArray() && items.size() > 0)
                .as("storefront search for %s must return at least one card", code)
                .isTrue();
        for (JsonNode item : items) {
            if (code.equals(item.path("code").asText())) {
                return item;
            }
        }
        throw new AssertionError("No storefront card found for code " + code + " in " + raw);
    }

    protected JsonNode getStorefrontDetail(String code) throws Exception {
        String raw =
                mockMvc.perform(
                                get("/api/v1/public/storefront/products/{code}", code)
                                        .header("X-Forwarded-For", randomClientIp()))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        return objectMapper.readTree(raw);
    }

    protected MvcResult performPrepare(UUID userId, UUID entitlementId) throws Exception {
        return mockMvc.perform(
                        get("/api/v1/me/entitlements/{entitlementId}/prepare", entitlementId)
                                .with(AttemptTestFixtures.asExamUser(userId, "learner")))
                .andReturn();
    }

    protected MvcResult performStart(UUID userId, String idempotencyKey, UUID entitlementId)
            throws Exception {
        StartAttemptRequest payload = new StartAttemptRequest(entitlementId, null);
        var req =
                post("/api/v1/me/attempts")
                        .with(AttemptTestFixtures.asExamUser(userId, "learner"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(payload));
        if (idempotencyKey != null) {
            req = req.header("Idempotency-Key", idempotencyKey);
        }
        return mockMvc.perform(req).andReturn();
    }

    protected Attempt startAndAwaitOpen(UUID userId, String keyPrefix, UUID entitlementId)
            throws Exception {
        MvcResult startRes = performStart(userId, keyPrefix + "-" + UUID.randomUUID(), entitlementId);
        assertThat(startRes.getResponse().getStatus()).isEqualTo(202);
        UUID attemptId = UUID.fromString(json(startRes).path("attemptId").asText());
        return awaitTerminalStartState(attemptId, AttemptState.IN_PROGRESS);
    }

    protected Attempt awaitTerminalStartState(UUID attemptId, AttemptState... targets)
            throws InterruptedException {
        Set<AttemptState> targetSet = EnumSet.noneOf(AttemptState.class);
        targetSet.addAll(List.of(targets));
        long deadlineNanos = System.nanoTime() + Duration.ofSeconds(15).toNanos();
        while (System.nanoTime() < deadlineNanos) {
            Attempt current = attemptRepository.findById(attemptId).orElse(null);
            if (current != null && targetSet.contains(current.getState())) {
                return current;
            }
            Thread.sleep(25);
        }
        Attempt latest = attemptRepository.findById(attemptId).orElse(null);
        throw new AssertionError(
                "Timed out waiting for attempt "
                        + attemptId
                        + " to reach "
                        + targetSet
                        + ", actual="
                        + (latest == null ? "MISSING" : latest.getState()));
    }

    protected MvcResult performGetState(UUID userId, UUID attemptId) throws Exception {
        return mockMvc.perform(
                        get("/api/v1/me/attempts/{attemptId}", attemptId)
                                .with(AttemptTestFixtures.asExamUser(userId, "learner")))
                .andReturn();
    }

    protected MvcResult performClaimSession(UUID userId, UUID attemptId, ClaimSessionRequest request)
            throws Exception {
        var req =
                post("/api/v1/me/attempts/{attemptId}/session", attemptId)
                        .with(AttemptTestFixtures.asExamUser(userId, "learner"));
        if (request != null) {
            req =
                    req.contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request));
        }
        return mockMvc.perform(req).andReturn();
    }

    protected UUID claimSession(UUID userId, UUID attemptId) throws Exception {
        MvcResult res = performClaimSession(userId, attemptId, null);
        assertThat(res.getResponse().getStatus()).isEqualTo(200);
        return UUID.fromString(json(res).path("sessionId").asText());
    }

    protected MvcResult performPutAnswers(
            UUID userId, UUID attemptId, UUID sessionId, SaveAnswersRequest request)
            throws Exception {
        var req =
                put("/api/v1/me/attempts/{attemptId}/answers", attemptId)
                        .with(AttemptTestFixtures.asExamUser(userId, "learner"));
        if (sessionId != null) {
            req = req.header("X-Attempt-Session", sessionId.toString());
        }
        if (request != null) {
            req =
                    req.contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request));
        }
        return mockMvc.perform(req).andReturn();
    }

    protected MvcResult performFinishPart(
            UUID userId, UUID attemptId, UUID partId, UUID sessionId, FinishPartRequest request)
            throws Exception {
        var req =
                post("/api/v1/me/attempts/{attemptId}/parts/{partId}/finish", attemptId, partId)
                        .with(AttemptTestFixtures.asExamUser(userId, "learner"));
        if (sessionId != null) {
            req = req.header("X-Attempt-Session", sessionId.toString());
        }
        if (request != null) {
            req =
                    req.contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request));
        }
        return mockMvc.perform(req).andReturn();
    }

    protected MvcResult performSubmit(
            UUID userId,
            UUID attemptId,
            String idempotencyKey,
            UUID sessionId,
            SubmitAttemptRequest request)
            throws Exception {
        var req =
                post("/api/v1/me/attempts/{attemptId}/submit", attemptId)
                        .with(AttemptTestFixtures.asExamUser(userId, "learner"));
        if (idempotencyKey != null) {
            req = req.header("Idempotency-Key", idempotencyKey);
        }
        if (sessionId != null) {
            req = req.header("X-Attempt-Session", sessionId.toString());
        }
        if (request != null) {
            req =
                    req.contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request));
        }
        return mockMvc.perform(req).andReturn();
    }

    protected MvcResult performGetResult(UUID userId, UUID attemptId) throws Exception {
        return mockMvc.perform(
                        get("/api/v1/me/attempts/{attemptId}/result", attemptId)
                                .with(AttemptTestFixtures.asExamUser(userId, "learner")))
                .andReturn();
    }

    protected MvcResult performGetReview(UUID userId, UUID attemptId) throws Exception {
        return mockMvc.perform(
                        get("/api/v1/me/attempts/{attemptId}/review", attemptId)
                                .with(AttemptTestFixtures.asExamUser(userId, "learner")))
                .andReturn();
    }

    protected JsonNode json(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
    }

    protected Map<VersionKey, JsonNode> loadSnapshots(List<AttemptItem> items) {
        if (items.isEmpty()) {
            return Map.of();
        }
        Set<VersionKey> keys = new LinkedHashSet<>();
        for (AttemptItem item : items) {
            keys.add(new VersionKey(item.getQuestionId(), item.getQuestionVersionNo()));
        }
        Map<VersionKey, JsonNode> map = new LinkedHashMap<>();
        for (Version version : questionSourcePort.loadVersions(List.copyOf(keys))) {
            map.put(version.key(), version.snapshot());
            JsonNode children = version.snapshot().path("body").path("children");
            if (children.isArray()) {
                for (JsonNode child : children) {
                    String idText = child.path("id").asText(null);
                    if (idText != null && !idText.isBlank()) {
                        map.putIfAbsent(
                                new VersionKey(UUID.fromString(idText), version.key().versionNo()),
                                child);
                    }
                }
            }
        }
        return map;
    }

    protected AnswerValue buildCorrectAnswer(AttemptItem item, Map<VersionKey, JsonNode> snapshots) {
        JsonNode snapshot = snapshots.get(new VersionKey(item.getQuestionId(), item.getQuestionVersionNo()));
        assertThat(snapshot)
                .as("snapshot for question %s v%d", item.getQuestionId(), item.getQuestionVersionNo())
                .isNotNull();
        JsonNode body = snapshot.path("body");
        return switch (item.getQuestionType()) {
            case SINGLE_CHOICE -> {
                String correctOptionId = null;
                for (JsonNode opt : body.path("options")) {
                    if (opt.path("correct").asBoolean(false)) {
                        correctOptionId = opt.path("id").asText();
                        break;
                    }
                }
                assertThat(correctOptionId).as("correct option for %s", item.getQuestionId()).isNotBlank();
                yield new AnswerValue.SingleChoice(correctOptionId);
            }
            case TRUE_FALSE -> {
                Map<String, Boolean> statements = new LinkedHashMap<>();
                for (JsonNode stmt : body.path("statements")) {
                    statements.put(stmt.path("id").asText(), stmt.path("answer").asBoolean());
                }
                assertThat(statements).as("true/false statements for %s", item.getQuestionId()).isNotEmpty();
                yield new AnswerValue.TrueFalse(statements);
            }
            case SHORT_ANSWER -> {
                JsonNode answers = body.path("answers");
                assertThat(answers.isArray() && !answers.isEmpty())
                        .as("short answer accepted texts for %s", item.getQuestionId())
                        .isTrue();
                yield new AnswerValue.ShortAnswer(answers.get(0).asText());
            }
            case MATCHING -> {
                Map<String, String> pairs = new LinkedHashMap<>();
                for (JsonNode pair : body.path("pairs")) {
                    pairs.put(pair.path("leftId").asText(), pair.path("rightId").asText());
                }
                assertThat(pairs).as("matching pairs for %s", item.getQuestionId()).isNotEmpty();
                yield new AnswerValue.Matching(pairs);
            }
            default -> throw new AssertionError(
                    "Unexpected TSA answerable question type: " + item.getQuestionType());
        };
    }

    protected AnswerValue buildWrongAnswer(AttemptItem item, Map<VersionKey, JsonNode> snapshots) {
        JsonNode snapshot = snapshots.get(new VersionKey(item.getQuestionId(), item.getQuestionVersionNo()));
        assertThat(snapshot)
                .as("snapshot for question %s v%d", item.getQuestionId(), item.getQuestionVersionNo())
                .isNotNull();
        JsonNode body = snapshot.path("body");
        return switch (item.getQuestionType()) {
            case SINGLE_CHOICE -> {
                String wrongOptionId = null;
                for (JsonNode opt : body.path("options")) {
                    if (!opt.path("correct").asBoolean(false)) {
                        wrongOptionId = opt.path("id").asText();
                        break;
                    }
                }
                assertThat(wrongOptionId).as("wrong option for %s", item.getQuestionId()).isNotBlank();
                yield new AnswerValue.SingleChoice(wrongOptionId);
            }
            case TRUE_FALSE -> {
                Map<String, Boolean> statements = new LinkedHashMap<>();
                int index = 0;
                for (JsonNode stmt : body.path("statements")) {
                    boolean correct = stmt.path("answer").asBoolean();
                    statements.put(stmt.path("id").asText(), index == 0 ? !correct : correct);
                    index++;
                }
                assertThat(statements).as("true/false statements for %s", item.getQuestionId()).isNotEmpty();
                yield new AnswerValue.TrueFalse(statements);
            }
            case SHORT_ANSWER -> {
                Set<String> accepted = new LinkedHashSet<>();
                for (JsonNode ans : body.path("answers")) {
                    accepted.add(ans.asText("").trim().toLowerCase(Locale.ROOT));
                }
                String wrongText = null;
                for (String candidate : List.of("987654321", "987654322", "__WRONG_TSA_999999__")) {
                    if (!accepted.contains(candidate.toLowerCase(Locale.ROOT))) {
                        wrongText = candidate;
                        break;
                    }
                }
                assertThat(wrongText).isNotNull();
                yield new AnswerValue.ShortAnswer(wrongText);
            }
            case MATCHING -> {
                List<String> leftIds = new ArrayList<>();
                List<String> rightIds = new ArrayList<>();
                for (JsonNode pair : body.path("pairs")) {
                    leftIds.add(pair.path("leftId").asText());
                    rightIds.add(pair.path("rightId").asText());
                }
                assertThat(leftIds).as("matching pairs for %s", item.getQuestionId()).isNotEmpty();
                Map<String, String> wrongPairs = new LinkedHashMap<>();
                if (leftIds.size() >= 2) {
                    for (int i = 0; i < leftIds.size(); i++) {
                        wrongPairs.put(leftIds.get(i), rightIds.get((i + 1) % rightIds.size()));
                    }
                } else {
                    String differentRight = null;
                    for (JsonNode right : body.path("right")) {
                        String candidate = right.path("id").asText();
                        if (!candidate.equals(rightIds.getFirst())) {
                            differentRight = candidate;
                            break;
                        }
                    }
                    assertThat(differentRight).isNotNull();
                    wrongPairs.put(leftIds.getFirst(), differentRight);
                }
                yield new AnswerValue.Matching(wrongPairs);
            }
            default -> throw new AssertionError(
                    "Unexpected TSA answerable question type: " + item.getQuestionType());
        };
    }

    protected void saveAnswersInBatches(
            UUID userId, UUID attemptId, UUID sessionId, List<AnswerChange> changes)
            throws Exception {
        for (int start = 0; start < changes.size(); start += 40) {
            List<AnswerChange> batch = changes.subList(start, Math.min(start + 40, changes.size()));
            MvcResult res =
                    performPutAnswers(
                            userId,
                            attemptId,
                            sessionId,
                            new SaveAnswersRequest(batch, null, null));
            assertThat(res.getResponse().getStatus()).isEqualTo(200);
            JsonNode results = json(res).path("results");
            assertThat(results).hasSize(batch.size());
            for (JsonNode entry : results) {
                assertThat(entry.path("status").asText()).isEqualTo("SAVED");
            }
        }
    }

    private String randomClientIp() {
        return "10.89."
                + ThreadLocalRandom.current().nextInt(256)
                + "."
                + ThreadLocalRandom.current().nextInt(256);
    }

    private void cleanupSyntheticExam(UUID examId) {
        if (examId == null) {
            return;
        }
        jdbc.update("DELETE FROM commerce.storefront_product WHERE exam_id = ?", examId);
        for (String table :
                List.of(
                        "questionbank.question_usage_ledger",
                        "exam.exam_check_unit",
                        "exam.exam_check_job",
                        "exam.exam_block_ref",
                        "exam.exam_version",
                        "exam.exam_check_run",
                        "exam.exam_structure",
                        "exam.exam_listing",
                        "exam.exam_cover_asset")) {
            jdbc.update("DELETE FROM " + table + " WHERE exam_id = ?", examId);
        }
        jdbc.update(
                "DELETE FROM shared.outbox_event WHERE payload->>'examId' = ? OR payload->>'targetId' = ?",
                examId.toString(),
                examId.toString());
        jdbc.update("DELETE FROM exam.exam WHERE id = ?", examId);
    }
}
