package vn.unicom.thi360.attempt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MvcResult;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.attempt.api.AttemptChoiceController.ConfirmPartChoiceRequest;
import vn.unicom.thi360.attempt.api.AttemptChoiceController.RetryPartRequest;
import vn.unicom.thi360.attempt.api.ClaimSessionRequest;
import vn.unicom.thi360.attempt.api.FinishPartRequest;
import vn.unicom.thi360.attempt.api.SaveAnswersRequest;
import vn.unicom.thi360.attempt.api.StartAttemptRequest;
import vn.unicom.thi360.attempt.api.SubmitAttemptRequest;
import vn.unicom.thi360.attempt.domain.Attempt;
import vn.unicom.thi360.attempt.domain.AttemptItem;
import vn.unicom.thi360.attempt.domain.AttemptPart;
import vn.unicom.thi360.attempt.domain.AttemptState;
import vn.unicom.thi360.attempt.domain.PartState;
import vn.unicom.thi360.questionbank.spi.QuestionType;
import vn.unicom.thi360.attempt.infrastructure.AttemptEventRepository;
import vn.unicom.thi360.attempt.infrastructure.AttemptItemRepository;
import vn.unicom.thi360.attempt.infrastructure.AttemptPartRepository;
import vn.unicom.thi360.attempt.infrastructure.AttemptRepository;
import vn.unicom.thi360.commerce.entitlement.application.EntitlementGrantService;
import vn.unicom.thi360.commerce.entitlement.application.GrantOrderResult;
import vn.unicom.thi360.exam.spi.PublishedExamPort;
import vn.unicom.thi360.exam.spi.PublishedExamPort.ServingExam;
import vn.unicom.thi360.shared.testapi.MutableClock;
import vn.unicom.thi360.support.PublishedExamSetSupport;

/**
 * Shared base for AT-1 DS integration tests using one PostgreSQL DS database and mutable clock per
 * Spring context.
 */
@Import(AttemptTestFixtures.MutableClockConfig.class)
abstract class AbstractAttemptDsIT extends AbstractIntegrationTest {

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
    @Autowired protected AttemptRepository attemptRepository;
    @Autowired protected AttemptPartRepository attemptPartRepository;
    @Autowired protected AttemptItemRepository attemptItemRepository;
    @Autowired protected AttemptEventRepository attemptEventRepository;

    protected final List<UUID> createdUserIds = new ArrayList<>();

    @BeforeEach
    void initDsAndClock() {
        AttemptTestFixtures.ensureDsBuilt(context);
        mutableClock.setAt(AttemptTestFixtures.DEFAULT_CLOCK_START);
    }

    @AfterEach
    void cleanupCreatedUsers() {
        mutableClock.setAt(AttemptTestFixtures.DEFAULT_CLOCK_START);
        for (UUID userId : createdUserIds) {
            AttemptTestFixtures.cleanupUser(jdbc, userId);
        }
        createdUserIds.clear();
    }

    protected UUID createStudent(String label) {
        UUID id = AttemptTestFixtures.createStudentAccount(jdbc, label + "-" + UUID.randomUUID().toString().substring(0, 6));
        createdUserIds.add(id);
        return id;
    }

    protected UUID createManager(String label) {
        UUID id = AttemptTestFixtures.createManageAccount(jdbc, label + "-" + UUID.randomUUID().toString().substring(0, 6));
        createdUserIds.add(id);
        return id;
    }

    protected GrantOrderResult.Line grant(UUID userId, String examCode, int attempts, List<String> optionCodes) {
        UUID examId = AttemptTestFixtures.dsExamId(jdbc, examCode);
        ServingExam serving = publishedExamPort.findServing(examId).orElseThrow();
        return AttemptTestFixtures.grantExam(
                grantService,
                userId,
                examId,
                attempts,
                optionCodes,
                serving.version().versionNo());
    }

    protected MvcResult performPrepare(UUID userId, UUID entitlementId) throws Exception {
        return mockMvc.perform(
                        get("/api/v1/me/entitlements/{entitlementId}/prepare", entitlementId)
                                .with(AttemptTestFixtures.asExamUser(userId, "learner")))
                .andReturn();
    }

    protected MvcResult performStart(UUID userId, String idempotencyKey, UUID entitlementId)
            throws Exception {
        return performStart(userId, idempotencyKey, entitlementId, null);
    }

    protected MvcResult performStart(
            UUID userId, String idempotencyKey, UUID entitlementId, String preparationToken)
            throws Exception {
        StartAttemptRequest payload = new StartAttemptRequest(entitlementId, preparationToken);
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

    protected MvcResult performHeartbeat(UUID userId, UUID attemptId, UUID sessionId)
            throws Exception {
        var req =
                post("/api/v1/me/attempts/{attemptId}/heartbeat", attemptId)
                        .with(AttemptTestFixtures.asExamUser(userId, "learner"));
        if (sessionId != null) {
            req = req.header("X-Attempt-Session", sessionId.toString());
        }
        return mockMvc.perform(req).andReturn();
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
            UUID userId,
            UUID attemptId,
            UUID partId,
            UUID sessionId,
            FinishPartRequest request)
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

    protected MvcResult performChoice(
            UUID userId,
            UUID attemptId,
            UUID partId,
            String idempotencyKey,
            UUID sessionId,
            ConfirmPartChoiceRequest request)
            throws Exception {
        var req =
                post("/api/v1/me/attempts/{attemptId}/parts/{partId}/choice", attemptId, partId)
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

    protected MvcResult performRetry(
            UUID userId,
            UUID attemptId,
            UUID partId,
            String idempotencyKey,
            UUID sessionId,
            RetryPartRequest request)
            throws Exception {
        var req =
                post("/api/v1/me/attempts/{attemptId}/parts/{partId}/retry", attemptId, partId)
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

    protected AttemptPart awaitPartState(UUID partId, PartState... targets)
            throws InterruptedException {
        Set<PartState> targetSet = EnumSet.noneOf(PartState.class);
        targetSet.addAll(List.of(targets));
        long deadlineNanos = System.nanoTime() + Duration.ofSeconds(15).toNanos();
        while (System.nanoTime() < deadlineNanos) {
            AttemptPart current = attemptPartRepository.findById(partId).orElse(null);
            if (current != null && targetSet.contains(current.getState())) {
                return current;
            }
            Thread.sleep(25);
        }
        AttemptPart latest = attemptPartRepository.findById(partId).orElse(null);
        throw new AssertionError(
                "Timed out waiting for part "
                        + partId
                        + " to reach "
                        + targetSet
                        + ", actual="
                        + (latest == null ? "MISSING" : latest.getState()));
    }

    protected AttemptPart confirmChoiceAndAwaitOpen(
            UUID userId, UUID attemptId, UUID partId, UUID sessionId, String optionCode)
            throws Exception {
        MvcResult res =
                performChoice(
                        userId,
                        attemptId,
                        partId,
                        "ch-" + UUID.randomUUID(),
                        sessionId,
                        new ConfirmPartChoiceRequest(optionCode, null));
        assertThat(res.getResponse().getStatus()).isEqualTo(202);
        return awaitPartState(partId, PartState.OPEN);
    }

    protected Attempt startAndAwaitOpen(UUID userId, String keyPrefix, UUID entitlementId)
            throws Exception {
        return startAndAwaitOpen(userId, keyPrefix, entitlementId, null);
    }

    protected Attempt startAndAwaitOpen(
            UUID userId, String keyPrefix, UUID entitlementId, String preparationToken)
            throws Exception {
        MvcResult startRes = performStart(userId, keyPrefix + "-" + UUID.randomUUID(), entitlementId, preparationToken);
        assertThat(startRes.getResponse().getStatus()).isEqualTo(202);
        UUID attemptId = UUID.fromString(json(startRes).path("attemptId").asText());
        return awaitTerminalStartState(attemptId, AttemptState.IN_PROGRESS);
    }

    protected int countOutboxEvents(UUID attemptId, String topic) {
        Integer count =
                jdbc.queryForObject(
                        "SELECT COUNT(*) FROM shared.outbox_event WHERE topic = ? AND payload->>'attemptId' = ?",
                        Integer.class,
                        topic,
                        attemptId.toString());
        assertThat(count).isNotNull();
        return count;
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

    protected List<AttemptItem> singleChoiceItems(UUID partId) {
        return attemptItemRepository.findByPartIdOrderByOrdAsc(partId).stream()
                .filter(
                        i ->
                                i.isInScope()
                                        && i.getQuestionType() == QuestionType.SINGLE_CHOICE
                                        && i.getOptionOrder() != null
                                        && i.getOptionOrder().size() >= 2)
                .toList();
    }

    protected JsonNode json(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }

    protected int countEntitlementUsage(UUID attemptId, String state) {
        Integer count =
                jdbc.queryForObject(
                        "SELECT COUNT(*) FROM commerce.entitlement_usage WHERE attempt_id = ? AND state = ?",
                        Integer.class,
                        attemptId,
                        state);
        assertThat(count).isNotNull();
        return count;
    }

    protected int countEntitlementUsageForGrant(UUID grantId, String state) {
        Integer count =
                jdbc.queryForObject(
                        "SELECT COUNT(*) FROM commerce.entitlement_usage WHERE grant_id = ? AND state = ?",
                        Integer.class,
                        grantId,
                        state);
        assertThat(count).isNotNull();
        return count;
    }
}
