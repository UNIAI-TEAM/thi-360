package vn.unicom.thi360.mobilecontract;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MvcResult;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.attempt.AttemptTestFixtures;
import vn.unicom.thi360.attempt.api.AnswerChange;
import vn.unicom.thi360.attempt.api.ClaimSessionRequest;
import vn.unicom.thi360.attempt.api.SaveAnswersRequest;
import vn.unicom.thi360.attempt.api.StartAttemptRequest;
import vn.unicom.thi360.attempt.api.SubmitAttemptRequest;
import vn.unicom.thi360.attempt.application.AttemptPaperAssembler;
import vn.unicom.thi360.attempt.domain.AnswerValue;
import vn.unicom.thi360.attempt.domain.Attempt;
import vn.unicom.thi360.attempt.domain.AttemptItem;
import vn.unicom.thi360.attempt.domain.AttemptState;
import vn.unicom.thi360.attempt.infrastructure.AttemptItemRepository;
import vn.unicom.thi360.attempt.infrastructure.AttemptRepository;
import vn.unicom.thi360.commerce.entitlement.application.EntitlementGrantService;
import vn.unicom.thi360.commerce.entitlement.application.GrantOrderResult;
import vn.unicom.thi360.commerce.storefront.application.StorefrontProjectionService;
import vn.unicom.thi360.exam.ExamListingFixture;
import vn.unicom.thi360.exam.spi.PublishedExamPort;
import vn.unicom.thi360.exam.spi.PublishedExamPort.ServingExam;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.outbox.OutboxRelay;
import vn.unicom.thi360.shared.security.ClientIpResolver;
import vn.unicom.thi360.shared.security.RateLimitFilter;
import vn.unicom.thi360.shared.testapi.MutableClock;

@Import(AttemptTestFixtures.MutableClockConfig.class)
public class TsaMobileContractIT extends AbstractIntegrationTest {

    public static final class Fixtures {
        public static final Set<String> SET = Set.of(
                "api/storefront-products-list-200-tsa.json",
                "api/storefront-products-list-200-hsa.json",
                "api/attempts-detail-200-tsa.json",
                "api/attempts-detail-200-hsa.json",
                "api/attempts-result-200-tsa.json",
                "api/attempts-result-200-hsa.json");

        private Fixtures() {}
    }

    private static final Set<String> PRODUCT_LIST_DYNAMIC_FIELDS = Set.of("$.items[*].code");

    private static final Set<String> DETAIL_DYNAMIC_FIELDS = Set.of(
            "attemptId",
            "examId",
            "partId",
            "itemId",
            "parentItemId",
            "serverNow",
            "startedAt",
            "deadlineAt",
            "closedAt",
            "optionOrder",
            "content",
            "$.parts[*].items[*].questionBody.options[*].id",
            "$.parts[*].items[*].questionBody.options[*].content",
            "$.parts[*].items[*].questionBody.statements[*].id",
            "$.parts[*].items[*].questionBody.statements[*].content",
            "$.parts[*].items[*].questionBody.left[*].id",
            "$.parts[*].items[*].questionBody.left[*].content",
            "$.parts[*].items[*].questionBody.right[*].id",
            "$.parts[*].items[*].questionBody.right[*].content");

    private static final Set<String> RESULT_DYNAMIC_FIELDS = Set.of(
            "attemptId", "examId", "partId", "startedAt", "finishedAt", "gradedAt");

    private record ExamRunSpec(
            String kindCode,
            String examCode,
            String examName,
            String partName,
            String expectedScore,
            String storefrontFixture,
            String detailFixture,
            String resultFixture) {}

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private MutableClock mutableClock;
    @Autowired private StringRedisTemplate redis;
    @Autowired private EntitlementGrantService grantService;
    @Autowired private PublishedExamPort publishedExamPort;
    @Autowired private StorefrontProjectionService storefrontProjectionService;
    @Autowired private AttemptRepository attemptRepository;
    @Autowired private AttemptItemRepository attemptItemRepository;
    @Autowired private OutboxRelay outboxRelay;

    @MockitoSpyBean private AttemptPaperAssembler attemptPaperAssembler;

    private final List<UUID> createdUserIds = new ArrayList<>();
    private final List<UUID> createdExamIds = new ArrayList<>();
    private final List<UUID> createdQuestionIds = new ArrayList<>();
    private final List<UUID> createdTagIds = new ArrayList<>();
    private final List<String> rateLimitIps = new ArrayList<>();
    private MobileFixtureCertifier certifier;

    @BeforeEach
    void setUp() {
        AttemptTestFixtures.bindJdbc(jdbc);
        mutableClock.setAt(AttemptTestFixtures.DEFAULT_CLOCK_START);
        certifier = new MobileFixtureCertifier(objectMapper);
        reset(attemptPaperAssembler);
        pinAssemblerSeed();
        drainAllOutbox();
    }

    @AfterEach
    void tearDown() {
        reset(attemptPaperAssembler);
        mutableClock.setAt(AttemptTestFixtures.DEFAULT_CLOCK_START);
        for (UUID userId : createdUserIds) {
            jdbc.update(
                    "DELETE FROM attempt.attempt_audio_play WHERE attempt_id IN "
                            + "(SELECT id FROM attempt.attempt WHERE user_id = ?)",
                    userId);
            AttemptTestFixtures.cleanupUser(jdbc, userId);
        }
        createdUserIds.clear();
        for (UUID examId : createdExamIds) {
            cleanupSyntheticExam(examId);
        }
        createdExamIds.clear();
        AttemptTestFixtures.cleanupSyntheticQuestions(jdbc, createdQuestionIds);
        createdQuestionIds.clear();
        for (UUID tagId : createdTagIds) {
            jdbc.update("DELETE FROM questionbank.question_tag WHERE tag_item_id = ?", tagId);
            jdbc.update("DELETE FROM catalog.catalog_item WHERE id = ?", tagId);
        }
        createdTagIds.clear();
        for (String ip : rateLimitIps) {
            redis.delete(RateLimitFilter.PUBLIC_KEY_PREFIX + ip);
        }
        rateLimitIps.clear();
    }

    @Test
    void tsaAndHsaContractFixturesAndLiveResponsesMatchPinnedAndCurrentSchemas() throws Exception {
        MobileContractSchema pinnedSchema = MobileContractSchema.load(pinnedContractPath(), objectMapper);
        MobileContractSchema currentSchema = MobileContractSchema.load(currentContractPath(), objectMapper);

        UUID subjectId = catalogSubjectId("TOAN");
        String tagCode = createQuestionTag();
        UUID qSc = insertSingleChoice(subjectId, tagCode);
        UUID qTf = insertTrueFalsePerStatement(subjectId, tagCode);
        UUID qMatch = insertMatchingFourPairs(subjectId, tagCode);

        UUID student = createStudent("tsa-mc");
        String token = UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase(Locale.ROOT);

        List<ExamRunSpec> specs = List.of(
                new ExamRunSpec(
                        "TSA",
                        "A1MC-TSA-" + token,
                        "Đề thi thử TSA chuẩn A1",
                        "Tư duy Toán học",
                        "2.00",
                        "api/storefront-products-list-200-tsa.json",
                        "api/attempts-detail-200-tsa.json",
                        "api/attempts-result-200-tsa.json"),
                new ExamRunSpec(
                        "HSA",
                        "A1MC-HSA-" + token,
                        "Đề thi thử HSA chuẩn A1",
                        "Toán học và xử lí số liệu",
                        "2.75",
                        "api/storefront-products-list-200-hsa.json",
                        "api/attempts-detail-200-hsa.json",
                        "api/attempts-result-200-hsa.json"));

        Map<String, JsonNode> cardsByKind = new LinkedHashMap<>();
        for (ExamRunSpec spec : specs) {
            UUID examId = insertCheckPublishAndProject(spec, subjectId, tagCode);
            ServingExam serving = publishedExamPort.findServing(examId).orElseThrow();
            GrantOrderResult.Line grant = AttemptTestFixtures.grantExam(
                    grantService, student, examId, 2, List.of(), "SCORE_AND_ANSWERS", serving.version().versionNo());

            MvcResult storefrontRes = mockMvc.perform(get("/api/v1/public/storefront/products")
                            .param("q", spec.examCode())
                            .header(ClientIpResolver.X_FORWARDED_FOR, freshIp()))
                    .andExpect(status().isOk())
                    .andReturn();
            verifyFixtureAndLive("listStorefrontProducts", 200, spec.storefrontFixture(),
                    storefrontRes, PRODUCT_LIST_DYNAMIC_FIELDS, pinnedSchema, currentSchema);

            JsonNode storefrontJson = json(storefrontRes);
            assertThat(storefrontJson.path("items")).hasSize(1);
            cardsByKind.put(spec.kindCode(), storefrontJson.path("items").get(0));

            Attempt attempt = startAndAwaitOpen(student, grant.entitlementId());
            UUID sessionId = claimSession(student, attempt.getId());
            saveStandardAnswers(student, attempt.getId(), sessionId, qSc, qTf, qMatch);

            MvcResult detailRes = mockMvc.perform(get("/api/v1/me/attempts/{attemptId}", attempt.getId())
                            .with(AttemptTestFixtures.asExamUser(student, "learner")))
                    .andExpect(status().isOk())
                    .andReturn();
            verifyFixtureAndLive("getState", 200, spec.detailFixture(),
                    detailRes, DETAIL_DYNAMIC_FIELDS, pinnedSchema, currentSchema);

            submitAndGrade(student, attempt.getId(), sessionId);

            MvcResult resultRes = mockMvc.perform(get("/api/v1/me/attempts/{attemptId}/result", attempt.getId())
                            .with(AttemptTestFixtures.asExamUser(student, "learner")))
                    .andExpect(status().isOk())
                    .andReturn();
            verifyFixtureAndLive("getResult", 200, spec.resultFixture(),
                    resultRes, RESULT_DYNAMIC_FIELDS, pinnedSchema, currentSchema);
            assertThat(json(resultRes).path("rawScore").decimalValue()).isEqualByComparingTo(spec.expectedScore());
        }

        assertProductCardContract(cardsByKind.get("TSA"), cardsByKind.get("HSA"));
        certifier.assertCertifiedExactly(Fixtures.SET);
    }

    @Test
    void schemaValidatorSensitivityAndPinnedHashChecks() throws Exception {
        JsonNode pinMeta = objectMapper.readTree(Files.readString(
                pinnedContractPath().resolveSibling("pin.json"), StandardCharsets.UTF_8));
        byte[] pinnedBytes = Files.readAllBytes(pinnedContractPath());
        String actualSha256 = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(pinnedBytes));
        assertThat(actualSha256).isEqualTo(pinMeta.path("sha256").asText());

        MobileContractSchema pinnedSchema = MobileContractSchema.load(pinnedContractPath(), objectMapper);
        MobileContractSchema currentSchema = MobileContractSchema.load(currentContractPath(), objectMapper);

        Path mobileDir = MobileFixtureCertifier.contractsMobileDir();
        JsonNode tsaDetail = objectMapper.readTree(Files.readString(
                mobileDir.resolve("api/attempts-detail-200-tsa.json"), StandardCharsets.UTF_8));
        JsonNode tsaProducts = objectMapper.readTree(Files.readString(
                mobileDir.resolve("api/storefront-products-list-200-tsa.json"), StandardCharsets.UTF_8));

        ObjectNode missingState = tsaDetail.deepCopy();
        missingState.remove("state");
        assertThat(currentSchema.validateResponse("getState", 200, missingState))
                .anySatisfy(v -> assertThat(v.toString()).contains("$.state").contains("state"));

        ObjectNode missingCardName = tsaProducts.deepCopy();
        ((ObjectNode) missingCardName.path("items").get(0)).remove("name");
        assertThat(currentSchema.validateResponse("listStorefrontProducts", 200, missingCardName))
                .anySatisfy(v -> assertThat(v.toString()).contains("$.items[0].name").contains("name"));

        ObjectNode wrongType = tsaProducts.deepCopy();
        ((ObjectNode) wrongType.path("items").get(0)).put("versionNo", "1");
        assertThat(currentSchema.validateResponse("listStorefrontProducts", 200, wrongType))
                .anySatisfy(v -> assertThat(v.toString()).contains("$.items[0].versionNo").contains("integer"));

        ObjectNode unknownEnum = tsaDetail.deepCopy();
        unknownEnum.put("state", "UNKNOWN_TSA_STATE");
        assertThat(currentSchema.validateResponse("getState", 200, unknownEnum))
                .anySatisfy(v -> assertThat(v.toString()).contains("$.state").contains("enum"));

        ObjectNode extraKeys = tsaDetail.deepCopy();
        extraKeys.put("futureClientHint", "ignored-by-app");
        assertThat(pinnedSchema.validateResponse("getState", 200, extraKeys)).isEmpty();
        assertThat(currentSchema.validateResponse("getState", 200, extraKeys)).isEmpty();

        ObjectNode unknownKeywordSpec = objectMapper.readTree(
                Files.readString(currentContractPath(), StandardCharsets.UTF_8)).deepCopy();
        ((ObjectNode) unknownKeywordSpec.at("/components/schemas/ProductCard"))
                .put("x-unknown-keyword", true);
        MobileContractSchema brokenSchema = new MobileContractSchema(unknownKeywordSpec);
        assertThatThrownBy(() -> brokenSchema.validateResponse("listStorefrontProducts", 200, tsaProducts))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("x-unknown-keyword");
    }

    private void verifyFixtureAndLive(
            String operationId,
            int statusCode,
            String fixtureRelativePath,
            MvcResult liveResult,
            Set<String> dynamicFields,
            MobileContractSchema pinnedSchema,
            MobileContractSchema currentSchema) throws Exception {
        Path fixturePath = MobileFixtureCertifier.contractsMobileDir().resolve(fixtureRelativePath);
        assertThat(fixturePath).as("fixture file exists: %s", fixtureRelativePath).isRegularFile();
        JsonNode fixtureJson = objectMapper.readTree(Files.readString(fixturePath, StandardCharsets.UTF_8));

        assertNoViolations(fixtureRelativePath + " (fixture vs pinned)",
                pinnedSchema.validateResponse(operationId, statusCode, fixtureJson));
        assertNoViolations(fixtureRelativePath + " (fixture vs current)",
                currentSchema.validateResponse(operationId, statusCode, fixtureJson));

        JsonNode liveJson = json(liveResult);
        assertNoViolations(fixtureRelativePath + " (live vs pinned)",
                pinnedSchema.validateResponse(operationId, statusCode, liveJson));
        assertNoViolations(fixtureRelativePath + " (live vs current)",
                currentSchema.validateResponse(operationId, statusCode, liveJson));

        certifier.certify(fixtureRelativePath, statusCode, liveResult, dynamicFields);
    }

    private static void assertNoViolations(String label, List<MobileContractSchema.Violation> violations) {
        assertThat(violations)
                .as("Schema violations for %s: %s", label, violations)
                .isEmpty();
    }

    private void assertProductCardContract(JsonNode tsaCard, JsonNode hsaCard) throws Exception {
        assertThat(tsaCard.has("maxPoints")).isTrue();
        assertThat(tsaCard.path("maxPoints").decimalValue()).isEqualByComparingTo("3");
        assertThat(tsaCard.path("parts").isArray()).isTrue();
        assertThat(tsaCard.path("parts")).hasSize(1);
        JsonNode part = tsaCard.path("parts").get(0);
        assertThat(part.path("name").asText()).isEqualTo("Tư duy Toán học");
        assertThat(part.path("questionCount").asInt()).isEqualTo(3);
        assertThat(part.path("durationMinutes").asInt()).isEqualTo(60);

        assertThat(hsaCard.has("maxPoints")).isFalse();
        assertThat(hsaCard.has("parts")).isFalse();

        JsonNode currentCard = objectMapper.readTree(Files.readString(currentContractPath(), StandardCharsets.UTF_8))
                .path("components").path("schemas").path("ProductCard");
        assertThat(currentCard.path("properties").has("maxPoints")).isTrue();
        assertThat(currentCard.path("properties").has("parts")).isTrue();
        List<String> currentRequired = new ArrayList<>();
        currentCard.path("required").forEach(item -> currentRequired.add(item.asText()));
        assertThat(currentRequired).doesNotContain("maxPoints", "parts");

        JsonNode pinnedCardProps = objectMapper.readTree(Files.readString(pinnedContractPath(), StandardCharsets.UTF_8))
                .path("components").path("schemas").path("ProductCard").path("properties");
        assertThat(pinnedCardProps.has("maxPoints")).isFalse();
        assertThat(pinnedCardProps.has("parts")).isFalse();
    }

    private UUID insertCheckPublishAndProject(ExamRunSpec spec, UUID subjectId, String tagCode) throws Exception {
        UUID examId = UUID.randomUUID();
        createdExamIds.add(examId);
        UUID kindItemId = jdbc.queryForObject(
                """
                SELECT ci.id FROM catalog.catalog_item ci
                JOIN catalog.catalog_group cg ON cg.id = ci.group_id
                WHERE cg.code_normalized = 'exam' AND ci.code_normalized = ?
                LIMIT 1
                """,
                UUID.class,
                spec.kindCode().toLowerCase(Locale.ROOT));
        jdbc.update(
                """
                INSERT INTO exam.exam
                    (id, code, code_normalized, name, kind_item_id, scope, timing, duration_minutes,
                     question_count, max_score, practice_scoring, has_unpublished_changes)
                VALUES (?, ?, ?, ?, ?, 'FULL', 'PER_PART', NULL, 3, 3.00, 'RAW', true)
                """,
                examId,
                spec.examCode(),
                spec.examCode().toLowerCase(Locale.ROOT),
                spec.examName(),
                kindItemId);

        String partsJson = """
                [{"id":"TOAN","order":1,"name":"%s","durationMinutes":60,"questionCount":3,
                  "questionCountOnPaper":3,"questionCountRequired":3,"maxPoints":3.00,
                  "participation":{"mode":"ALL","choose":null},
                  "sections":[{"id":"sec-toan","subjectCode":"TOAN","questionCount":3,
                    "blocks":[
                      {"id":"b-sc","name":"SC","questionType":"SINGLE_CHOICE","questionCount":1,"requiredPointsPerQuestion":1,"tagCodes":["%s"]},
                      {"id":"b-tf","name":"TF","questionType":"TRUE_FALSE","questionCount":1,"requiredPointsPerQuestion":1,"tagCodes":["%s"]},
                      {"id":"b-ma","name":"MA","questionType":"MATCHING","questionCount":1,"requiredPointsPerQuestion":1,"tagCodes":["%s"]}
                    ]}],"options":[]}]
                """.formatted(spec.partName(), tagCode, tagCode, tagCode);
        jdbc.update(
                "INSERT INTO exam.exam_structure (exam_id, parts, structure_hash) VALUES (?, cast(? as jsonb), 'tsa-mc')",
                examId,
                "{\"parts\":" + partsJson + "}");
        for (String blockId : List.of("b-sc", "b-tf", "b-ma")) {
            jdbc.update(
                    "INSERT INTO exam.exam_block_ref(id, exam_id, block_id, part_id, section_id, subject_item_id) "
                            + "VALUES (?, ?, ?, 'TOAN', 'sec-toan', ?)",
                    UUID.randomUUID(),
                    examId,
                    blockId,
                    subjectId);
        }
        ExamListingFixture.fill(jdbc, examId);

        JsonNode checked = json(mockMvc.perform(post("/api/v1/admin/exams/{id}/check", examId)
                        .with(asUser(Permissions.EXAM_MODIFY)))
                .andExpect(status().isOk())
                .andReturn());
        ArrayNode validPaths = objectMapper.createArrayNode();
        checked.path("paths").forEach(p -> {
            if ("VALID".equals(p.path("result").asText())) {
                validPaths.add(p.path("pathId").asText());
            }
        });
        assertThat(validPaths).as(checked.toString()).isNotEmpty();

        long rev = jdbc.queryForObject("SELECT revision FROM exam.exam WHERE id = ?", Long.class, examId);
        ObjectNode pubBody = objectMapper.createObjectNode().put("expectedRevision", rev);
        pubBody.set("pathIds", validPaths);
        mockMvc.perform(post("/api/v1/admin/exams/{id}/publish", examId)
                        .with(asUser(Permissions.EXAM_PUBLISH))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(pubBody.toString()))
                .andExpect(status().isOk());

        storefrontProjectionService.project(examId);
        return examId;
    }

    private void saveStandardAnswers(
            UUID student, UUID attemptId, UUID sessionId, UUID qSc, UUID qTf, UUID qMatch) throws Exception {
        List<AttemptItem> items = attemptItemRepository.findByAttemptIdOrderByPartIdAscOrdAsc(attemptId);
        Map<UUID, AttemptItem> byQuestion = new HashMap<>();
        for (AttemptItem item : items) {
            byQuestion.put(item.getQuestionId(), item);
        }
        List<AnswerChange> changes = List.of(
                new AnswerChange(byQuestion.get(qSc).getId(), 1L, new AnswerValue.SingleChoice("a")),
                new AnswerChange(byQuestion.get(qTf).getId(), 1L,
                        new AnswerValue.TrueFalse(Map.of("s1", true, "s2", false, "s3", true, "s4", true))),
                new AnswerChange(byQuestion.get(qMatch).getId(), 1L,
                        new AnswerValue.Matching(Map.of("l1", "r1", "l2", "r2", "l3", "r3", "l4", "r4"))));
        mockMvc.perform(put("/api/v1/me/attempts/{attemptId}/answers", attemptId)
                        .with(AttemptTestFixtures.asExamUser(student, "learner"))
                        .header("X-Attempt-Session", sessionId.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new SaveAnswersRequest(changes, List.of(), null))))
                .andExpect(status().isOk());
    }

    private void submitAndGrade(UUID student, UUID attemptId, UUID sessionId) throws Exception {
        mockMvc.perform(post("/api/v1/me/attempts/{attemptId}/submit", attemptId)
                        .with(AttemptTestFixtures.asExamUser(student, "learner"))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .header("X-Attempt-Session", sessionId.toString()))
                .andExpect(status().isOk());
        drainAllOutbox();
    }

    private Attempt startAndAwaitOpen(UUID userId, UUID entitlementId) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/v1/me/attempts")
                        .with(AttemptTestFixtures.asExamUser(userId, "learner"))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new StartAttemptRequest(entitlementId, null))))
                .andExpect(status().isAccepted())
                .andReturn();
        UUID attemptId = UUID.fromString(json(res).path("attemptId").asText());
        long deadlineNanos = System.nanoTime() + Duration.ofSeconds(15).toNanos();
        while (System.nanoTime() < deadlineNanos) {
            Attempt current = attemptRepository.findById(attemptId).orElse(null);
            if (current != null && current.getState() == AttemptState.IN_PROGRESS) {
                return current;
            }
            Thread.sleep(25);
        }
        throw new AssertionError("Timed out waiting for attempt " + attemptId + " to become IN_PROGRESS");
    }

    private UUID claimSession(UUID userId, UUID attemptId) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/v1/me/attempts/{attemptId}/session", attemptId)
                        .with(AttemptTestFixtures.asExamUser(userId, "learner"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new ClaimSessionRequest(null, false))))
                .andExpect(status().isOk())
                .andReturn();
        return UUID.fromString(json(res).path("sessionId").asText());
    }

    private UUID catalogSubjectId(String code) {
        return jdbc.queryForObject(
                """
                SELECT ci.id FROM catalog.catalog_item ci
                JOIN catalog.catalog_group cg ON cg.id = ci.group_id
                WHERE cg.code_normalized = 'subject' AND ci.code = ?
                LIMIT 1
                """,
                UUID.class,
                code);
    }

    private String createQuestionTag() {
        UUID id = UUID.randomUUID();
        createdTagIds.add(id);
        UUID tagGroup = jdbc.queryForObject(
                "SELECT id FROM catalog.catalog_group WHERE code_normalized = 'question_tag' LIMIT 1",
                UUID.class);
        String code = "A1MCTAG_" + id.toString().replace("-", "");
        jdbc.update(
                """
                INSERT INTO catalog.catalog_item (id, group_id, code, code_normalized, value,
                    name_vi, name_en, display_order, status, is_system, depth, path)
                VALUES (?, ?, ?, ?, (SELECT COALESCE(MAX(value),0)+1 FROM catalog.catalog_item WHERE group_id = ?),
                    'A1 Mobile Tag', 'A1 Mobile Tag', 0, 1, false, 1, ?)
                """,
                id, tagGroup, code, code.toLowerCase(Locale.ROOT), tagGroup, "/" + id + "/");
        return code;
    }

    private UUID tagItemId(String tagCode) {
        return jdbc.queryForObject(
                """
                SELECT ci.id FROM catalog.catalog_item ci
                JOIN catalog.catalog_group cg ON cg.id = ci.group_id
                WHERE cg.code_normalized = 'question_tag' AND ci.code_normalized = ?
                """,
                UUID.class,
                tagCode.toLowerCase(Locale.ROOT));
    }

    private UUID insertSingleChoice(UUID subjectId, String tagCode) {
        String snapshot = """
                {
                  "content": "<p>Câu hỏi một lựa chọn mẫu</p>",
                  "points": 1,
                  "body": {
                    "type": "SINGLE_CHOICE",
                    "options": [
                      {"id": "a", "content": "<p>Phương án A</p>", "correct": true},
                      {"id": "b", "content": "<p>Phương án B</p>", "correct": false},
                      {"id": "c", "content": "<p>Phương án C</p>", "correct": false},
                      {"id": "d", "content": "<p>Phương án D</p>", "correct": false}
                    ]
                  }
                }
                """;
        return insertReadyQuestion(subjectId, tagCode, "A1MC-SC-", "SINGLE_CHOICE", snapshot);
    }

    private UUID insertTrueFalsePerStatement(UUID subjectId, String tagCode) throws Exception {
        boolean[] answers = {true, false, true, false};
        List<Map<String, Object>> statements = new ArrayList<>(4);
        for (int i = 0; i < 4; i++) {
            Map<String, Object> stmt = new LinkedHashMap<>();
            stmt.put("id", "s" + (i + 1));
            stmt.put("content", "<p>Mệnh đề " + (i + 1) + "</p>");
            stmt.put("answer", answers[i]);
            stmt.put("points", new BigDecimal("0.25"));
            statements.add(stmt);
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", "TRUE_FALSE");
        body.put("scoringMethod", "PER_STATEMENT");
        body.put("statements", statements);
        String snapshot = objectMapper.writeValueAsString(Map.of(
                "content", "<p>Câu hỏi Đúng/Sai mẫu</p>",
                "points", 1,
                "body", body));
        return insertReadyQuestion(subjectId, tagCode, "A1MC-TF-", "TRUE_FALSE", snapshot);
    }

    private UUID insertMatchingFourPairs(UUID subjectId, String tagCode) {
        String snapshot = """
                {
                  "content": "<p>Câu hỏi ghép đôi mẫu</p>",
                  "points": 1,
                  "body": {
                    "type": "MATCHING",
                    "reuseRight": false,
                    "left": [
                      {"id": "l1", "content": "<p>Vế trái 1</p>"},
                      {"id": "l2", "content": "<p>Vế trái 2</p>"},
                      {"id": "l3", "content": "<p>Vế trái 3</p>"},
                      {"id": "l4", "content": "<p>Vế trái 4</p>"}
                    ],
                    "right": [
                      {"id": "r1", "content": "<p>Vế phải 1</p>"},
                      {"id": "r2", "content": "<p>Vế phải 2</p>"},
                      {"id": "r3", "content": "<p>Vế phải 3</p>"},
                      {"id": "r4", "content": "<p>Vế phải 4</p>"}
                    ],
                    "pairs": [
                      {"leftId": "l1", "rightId": "r1", "points": 0.25},
                      {"leftId": "l2", "rightId": "r2", "points": 0.25},
                      {"leftId": "l3", "rightId": "r3", "points": 0.25},
                      {"leftId": "l4", "rightId": "r4", "points": 0.25}
                    ]
                  }
                }
                """;
        return insertReadyQuestion(subjectId, tagCode, "A1MC-MA-", "MATCHING", snapshot);
    }

    private UUID insertReadyQuestion(
            UUID subjectId, String tagCode, String codePrefix, String type, String snapshot) {
        UUID id = UUID.randomUUID();
        createdQuestionIds.add(id);
        jdbc.update(
                "INSERT INTO questionbank.question(id, code, type, status, subject_item_id, current_version_no, points) "
                        + "VALUES (?,?,?,'READY',?,1,1)",
                id, codePrefix + id, type, subjectId);
        jdbc.update(
                "INSERT INTO questionbank.question_version(question_id, version_no, snapshot) VALUES (?, 1, cast(? as jsonb))",
                id, snapshot);
        jdbc.update("INSERT INTO questionbank.question_tag(question_id, tag_item_id) VALUES (?, ?)",
                id, tagItemId(tagCode));
        return id;
    }

    private UUID createStudent(String label) {
        UUID id = AttemptTestFixtures.createStudentAccount(
                jdbc, label + "-" + UUID.randomUUID().toString().substring(0, 6));
        createdUserIds.add(id);
        return id;
    }

    private void pinAssemblerSeed() {
        doAnswer(inv -> {
            long partSeed = inv.getArgument(3);
            if (partSeed != 42L) {
                return attemptPaperAssembler.assemble(
                        inv.getArgument(0), inv.getArgument(1), inv.getArgument(2),
                        42L, inv.getArgument(4));
            }
            return inv.callRealMethod();
        }).when(attemptPaperAssembler).assemble(any(), any(), any(), anyLong(), anyInt());
    }

    private String freshIp() {
        String ip = "10.88." + ThreadLocalRandom.current().nextInt(1, 250) + "."
                + ThreadLocalRandom.current().nextInt(1, 250);
        rateLimitIps.add(ip);
        return ip;
    }

    private void cleanupSyntheticExam(UUID examId) {
        jdbc.update("DELETE FROM commerce.storefront_product WHERE exam_id = ?", examId);
        jdbc.update("DELETE FROM questionbank.question_usage_ledger WHERE exam_id = ?", examId);
        jdbc.update(
                "DELETE FROM shared.outbox_event WHERE payload->>'examId' = ? OR payload->>'targetId' = ?",
                examId.toString(),
                examId.toString());
        jdbc.update("DELETE FROM exam.exam_check_run WHERE exam_id = ?", examId);
        jdbc.update("DELETE FROM exam.exam_version WHERE exam_id = ?", examId);
        jdbc.update("DELETE FROM exam.exam_block_ref WHERE exam_id = ?", examId);
        jdbc.update("DELETE FROM exam.exam_listing WHERE exam_id = ?", examId);
        jdbc.update("DELETE FROM exam.exam_cover_asset WHERE exam_id = ?", examId);
        jdbc.update("DELETE FROM exam.exam_structure WHERE exam_id = ?", examId);
        jdbc.update("DELETE FROM exam.exam WHERE id = ?", examId);
    }

    private int drainAllOutbox() {
        int total = 0;
        int batch;
        do {
            batch = outboxRelay.relayBatch(500);
            total += batch;
        } while (batch > 0);
        return total;
    }

    private JsonNode json(MvcResult res) throws Exception {
        return objectMapper.readTree(res.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private static Path pinnedContractPath() {
        return MobileFixtureCertifier.contractsMobileDir().resolve("pinned/uni-2820/openapi-mobile.json");
    }

    private static Path currentContractPath() {
        return MobileFixtureCertifier.contractsMobileDir().resolve("openapi-mobile.json");
    }
}
