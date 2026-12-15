package vn.unicom.thi360;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.BooleanNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.ActiveProfiles;
import vn.unicom.thi360.mobilecontract.MobileFixtureCertifier;
import vn.unicom.thi360.shared.security.PrincipalTag;

@ActiveProfiles({"api", "openapi", "test"})
class MobileOpenApiExportIT extends AbstractIntegrationTest {

    private static final String SCHEMA_REF_PREFIX = "#/components/schemas/";
    private static final String ANSWER_VALUE_REF = SCHEMA_REF_PREFIX + "AnswerValue";
    private static final Set<String> ANSWER_VALUE_SUBTYPE_REFS = Set.of(
            SCHEMA_REF_PREFIX + "SingleChoiceAnswer",
            SCHEMA_REF_PREFIX + "MultipleChoiceAnswer",
            SCHEMA_REF_PREFIX + "ShortAnswerValue",
            SCHEMA_REF_PREFIX + "ClozeAnswer",
            SCHEMA_REF_PREFIX + "TrueFalseAnswer",
            SCHEMA_REF_PREFIX + "MatchingAnswer",
            SCHEMA_REF_PREFIX + "EssayAnswer");
    private static final String AI_BLOCK_STATE_REF = SCHEMA_REF_PREFIX + "AiBlockStateDto";
    private static final Set<String> AI_BLOCK_STATE_SUBTYPE_REFS = Set.of(
            SCHEMA_REF_PREFIX + "AiBlockStateHidden",
            SCHEMA_REF_PREFIX + "AiBlockStateCreatable",
            SCHEMA_REF_PREFIX + "AiBlockStateGenerating",
            SCHEMA_REF_PREFIX + "AiBlockStateFailed",
            SCHEMA_REF_PREFIX + "AiBlockStateReady",
            SCHEMA_REF_PREFIX + "AiBlockStateOutdated",
            SCHEMA_REF_PREFIX + "AiBlockStatePaused",
            SCHEMA_REF_PREFIX + "AiBlockStateNoBenefit",
            SCHEMA_REF_PREFIX + "AiBlockStateMediaUnsupported",
            SCHEMA_REF_PREFIX + "AiBlockStateNotEnoughData");
    private static final Map<String, String> ATTEMPT_QUESTION_BODY_MAPPING = Map.of(
            "SINGLE_CHOICE", SCHEMA_REF_PREFIX + "SingleChoice",
            "MULTIPLE_CHOICE", SCHEMA_REF_PREFIX + "MultipleChoice",
            "SHORT_ANSWER", SCHEMA_REF_PREFIX + "ShortAnswer",
            "CLOZE", SCHEMA_REF_PREFIX + "Cloze",
            "QUESTION_SET", SCHEMA_REF_PREFIX + "QuestionSet",
            "TRUE_FALSE", SCHEMA_REF_PREFIX + "TrueFalse",
            "MATCHING", SCHEMA_REF_PREFIX + "Matching",
            "ESSAY", SCHEMA_REF_PREFIX + "Essay");

    private static final String STUDENT_NOTIFICATION_REF = SCHEMA_REF_PREFIX + "StudentNotificationView";
    private static final Set<String> STUDENT_NOTIFICATION_SUBTYPE_REFS = Set.of(
            SCHEMA_REF_PREFIX + "SystemNotificationView",
            SCHEMA_REF_PREFIX + "AnnouncementNotificationView");
    private static final Map<String, String> STUDENT_NOTIFICATION_MAPPING = Map.of(
            "ESSAY_GRADED", SCHEMA_REF_PREFIX + "SystemNotificationView",
            "ESSAY_REGRADED", SCHEMA_REF_PREFIX + "SystemNotificationView",
            "APPEAL_APPROVED", SCHEMA_REF_PREFIX + "SystemNotificationView",
            "APPEAL_REJECTED", SCHEMA_REF_PREFIX + "SystemNotificationView",
            "ANNOUNCEMENT", SCHEMA_REF_PREFIX + "AnnouncementNotificationView");

    private static final Map<String, List<String>> MOBILE_OPERATIONS = orderedMobileOperations();

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void exportsFilteredMobileOpenApiJsonToTarget() throws Exception {
        String rawJson = mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8);

        JsonNode fullSpec = objectMapper.readTree(rawJson);
        JsonNode fullPaths = fullSpec.path("paths");
        JsonNode fullMeEventsOp = fullPaths.path("/api/v1/me/events").path("get");
        assertThat(fullMeEventsOp.path("operationId").asText())
                .as("full OpenAPI GET /api/v1/me/events operationId")
                .isEqualTo("streamMyEvents");
        assertRealtimeEventStreamOperation(fullMeEventsOp, "full GET /api/v1/me/events");
        JsonNode fullAdminEventsOp = fullPaths.path("/api/v1/admin/events").path("get");
        assertThat(fullAdminEventsOp.path("operationId").asText())
                .as("full OpenAPI GET /api/v1/admin/events operationId")
                .isEqualTo("streamAdminEvents");
        assertRealtimeEventStreamOperation(fullAdminEventsOp, "full GET /api/v1/admin/events");
        assertReadAllNotificationsContract(
                fullPaths.path("/api/v1/me/notifications/read-all").path("post"),
                "full POST /api/v1/me/notifications/read-all");
        assertThat(fullPaths.has("/api/v1/test/realtime/drop"))
                .as("test realtime drop endpoint must not appear in full OpenAPI")
                .isFalse();
        ObjectNode filtered = filterForMobile(fullSpec);

        String mobileOpenApiJson = OpenApiExportIT.serializeDeterministicLf(objectMapper, filtered);
        assertThat(mobileOpenApiJson).doesNotContain("\r");

        JsonNode exportedRoot = objectMapper.readTree(mobileOpenApiJson);
        JsonNode exportedPaths = exportedRoot.path("paths");
        OpenApiExportIT.assertEvidenceDownload(exportedPaths.required("/api/v1/me/support/files/{id}/content"));
        OpenApiExportIT.assertEvidenceUpload(exportedPaths);
        assertThat(MOBILE_OPERATIONS).hasSize(73);
        JsonNode appVersionOp = exportedPaths.required("/api/v1/public/app-versions/{platform}").required("get");
        assertThat(appVersionOp.required("operationId").asText()).isEqualTo("getAppVersionPolicy");
        assertThat(appVersionOp.at("/responses/200/content/application~1json/schema/$ref").asText())
                .isEqualTo("#/components/schemas/AppVersionPolicy");
        assertThat(appVersionOp.at("/responses/400/content/application~1json/schema/$ref").asText())
                .isEqualTo("#/components/schemas/ApiError");
        assertThat(appVersionOp.at("/responses/429/content/application~1json/schema/$ref").asText())
                .isEqualTo("#/components/schemas/ApiError");
        JsonNode intake = exportedPaths.required("/api/v1/me/support/intake-state").required("get");
        assertThat(intake.required("operationId").asText()).isEqualTo("getMySupportIntakeState");
        assertThat(intake.at("/responses/200/content/application~1json/schema/$ref").asText())
                .isEqualTo("#/components/schemas/SupportIntakeState");
        assertThat(intake.at("/responses/401/content/application~1json/schema/$ref").asText())
                .isEqualTo("#/components/schemas/ApiError");
        assertThat(exportedPaths.size()).isEqualTo(MOBILE_OPERATIONS.size());
        for (Map.Entry<String, List<String>> entry : MOBILE_OPERATIONS.entrySet()) {
            JsonNode pathItem = exportedPaths.path(entry.getKey());
            assertThat(pathItem.isObject()).as("path %s must exist", entry.getKey()).isTrue();
            assertThat(pathItem.size())
                    .as("path %s must expose only declared mobile methods", entry.getKey())
                    .isEqualTo(entry.getValue().size());
            for (String method : entry.getValue()) {
                JsonNode op = pathItem.path(method);
                assertThat(op.isObject()).as("%s %s must exist", method, entry.getKey()).isTrue();
                assertNoCookieParameters(entry.getKey(), method, op);
            }
        }
        assertThat(exportedPaths.has("/api/v1/auth/login")).isFalse();
        assertThat(exportedPaths.has("/api/v1/auth/refresh")).isFalse();
        assertThat(exportedPaths.has("/api/v1/auth/logout")).isFalse();
        assertThat(exportedPaths.has("/api/v1/public/storefront/covers/{assetId}")).isFalse();
        assertThat(exportedPaths.has("/api/v1/me/price-quote")).isFalse();
        assertThat(exportedPaths.path("/api/v1/me/orders").has("post")).isFalse();
        assertThat(exportedPaths.has("/api/v1/me/orders/{code}/pay")).isFalse();
        assertThat(exportedPaths.has("/api/v1/admin/events")).isFalse();
        assertThat(exportedPaths.has("/api/v1/test/realtime/drop")).isFalse();
        exportedPaths.properties().forEach(pathEntry -> pathEntry.getValue().properties().forEach(methodEntry ->
                assertThat(methodEntry.getValue().path("operationId").asText())
                        .as("mobile contract must not expose streamAdminEvents")
                        .isNotEqualTo("streamAdminEvents")));
        JsonNode mobileMeEventsOp = exportedPaths.path("/api/v1/me/events").path("get");
        assertThat(mobileMeEventsOp.path("operationId").asText()).isEqualTo("streamMyEvents");
        assertRealtimeEventStreamOperation(mobileMeEventsOp, "mobile GET /api/v1/me/events");
        assertThat(exportedPaths.path("/api/v1/me/profile").has("patch")).isTrue();
        assertThat(exportedPaths.path("/api/v1/me/avatar").has("put")).isTrue();
        assertThat(exportedPaths.path("/api/v1/me/avatar").has("delete")).isTrue();
        assertThat(exportedPaths.path("/api/v1/me/avatar/focus").has("put")).isTrue();
        assertThat(exportedPaths.path("/api/v1/me/avatar/source/{sourceId}").has("get")).isTrue();
        assertThat(exportedPaths.path("/api/v1/avatars/{assetId}").has("get")).isTrue();
        assertThat(exportedPaths.path("/api/v1/me/email/verification").has("post")).isTrue();
        assertThat(exportedPaths.path("/api/v1/me/email/verify").has("post")).isTrue();
        assertThat(exportedPaths.path("/api/v1/me/email/change").has("post")).isTrue();
        assertThat(exportedPaths.path("/api/v1/me/email/change/confirm").has("post")).isTrue();
        JsonNode deletionCheckOp = exportedPaths.path("/api/v1/me/account/deletion-check").path("get");
        assertThat(deletionCheckOp.isObject()).isTrue();
        for (String code : List.of("200", "401", "403")) {
            assertThat(deletionCheckOp.path("responses").has(code))
                    .as("GET /api/v1/me/account/deletion-check response %s", code)
                    .isTrue();
        }
        JsonNode deletionOp = exportedPaths.path("/api/v1/me/account/deletion").path("post");
        assertThat(deletionOp.isObject()).isTrue();
        for (String code : List.of("204", "400", "401", "403", "409", "429")) {
            assertThat(deletionOp.path("responses").has(code))
                    .as("POST /api/v1/me/account/deletion response %s", code)
                    .isTrue();
        }

        JsonNode startAttemptOp = exportedPaths.path("/api/v1/me/attempts").path("post");
        assertRequiredHeader(startAttemptOp, "Idempotency-Key");
        assertThat(startAttemptOp.path("responses").has("202")).isTrue();

        JsonNode submitAppealOp = exportedPaths.path("/api/v1/me/attempts/{attemptId}/appeals").path("post");
        assertThat(submitAppealOp.isObject()).isTrue();
        assertRequiredHeader(submitAppealOp, "Idempotency-Key");
        assertThat(exportedPaths.path("/api/v1/me/notifications").has("get")).isTrue();
        assertThat(exportedPaths.path("/api/v1/me/notifications/{id}").has("get")).isTrue();
        assertThat(exportedPaths.path("/api/v1/me/notifications/unread-count").has("get")).isTrue();
        assertThat(exportedPaths.path("/api/v1/me/notifications/{id}/read").has("post")).isTrue();
        assertThat(exportedPaths.path("/api/v1/me/notifications/read-all").has("post")).isTrue();
        assertReadAllNotificationsContract(
                exportedPaths.path("/api/v1/me/notifications/read-all").path("post"),
                "mobile POST /api/v1/me/notifications/read-all");
        JsonNode putPushDeviceOp = exportedPaths.path("/api/v1/me/push-devices/{installationId}").path("put");
        assertThat(putPushDeviceOp.isObject()).isTrue();
        for (String code : List.of("200", "400", "401", "403", "409")) {
            assertThat(putPushDeviceOp.path("responses").has(code))
                    .as("PUT /api/v1/me/push-devices/{installationId} response %s", code)
                    .isTrue();
        }
        JsonNode deletePushDeviceOp = exportedPaths.path("/api/v1/me/push-devices/{installationId}").path("delete");
        assertThat(deletePushDeviceOp.isObject()).isTrue();
        for (String code : List.of("204", "400", "401", "403")) {
            assertThat(deletePushDeviceOp.path("responses").has(code))
                    .as("DELETE /api/v1/me/push-devices/{installationId} response %s", code)
                    .isTrue();
        }

        JsonNode schemas = exportedRoot.path("components").path("schemas");
        for (String requiredSchema : List.of(
                "AppVersionPolicy",
                "MobileTokenResponse",
                "ProfileResponse",
                "ProfileUpdateRequest",
                "FocusPoint",
                "UpdateAvatarFocusRequest",
                "EmailCodeChangeRequest",
                "EmailCodeVerifyRequest",
                "EmailCodeErrorResponse",
                "AttemptSessionConflictResponse",
                "AttemptAudioPlayView",
                "AudioPolicyView",
                "AttemptResultResponse",
                "AttemptReviewResponse",
                "MyExamsResponse",
                "PageResponseAttemptHistoryItem",
                "CatalogOptionResponse",
                "AccountDeletionCheckResponse",
                "AccountDeletionRequest",
                "AccountDeletionBlockedResponse",
                "AttemptExplanationsResponse",
                "ItemExplanationResponse",
                "AiBlockStateDto",
                "AiOutputDto",
                "PracticeAnalysisResponse",
                "PracticeAnalysisSuggestions",
                "CommentaryResponse",
                "CommentaryBlockState",
                "CommentaryOutputDto",
                "CommentaryOutput",
                "StudentNotificationView",
                "SystemNotificationView",
                "AnnouncementNotificationView",
                "AnnouncementNotificationLink",
                "PageResponseStudentNotificationView",
                "UnreadNotificationCountResponse",
                "RegisterPushDeviceRequest",
                "RegisterPushDeviceResponse",
                "SubmitAppealRequest",
                "AppealView",
                "AttemptPreliminaryResult",
                "AttemptPreliminaryItem",
                "AttemptPreliminaryCriterion",
                "AttemptPreliminaryTotal",
                "AttemptAppealStatus",
                "AttemptOpenAppeal",
                "AttemptLastAppeal")) {
            assertThat(schemas.has(requiredSchema))
                    .as("mobile schema %s must exist", requiredSchema)
                    .isTrue();
        }
        assertThat(schemas.path("AttemptReviewEssayCriterionScore").path("properties").has("max"))
                .as("AttemptReviewEssayCriterionScore.max must exist")
                .isTrue();
        assertThat(schemas.path("AttemptReviewEssayCriterionScore").path("properties").has("name"))
                .as("AttemptReviewEssayCriterionScore.name must exist")
                .isTrue();
        assertThat(schemas.path("SourceRef").path("properties").has("label"))
                .as("SourceRef.label must exist")
                .isTrue();
        for (String studentSchema : List.of(
                "AttemptResultResponse",
                "AttemptReviewResponse",
                "AttemptReviewItem",
                "AttemptReviewEssayFeedback",
                "AttemptReviewEssayCriterionScore",
                "AttemptPreliminaryResult",
                "AttemptPreliminaryItem",
                "AttemptPreliminaryCriterion",
                "AttemptPreliminaryTotal",
                "AttemptAppealStatus",
                "AttemptOpenAppeal",
                "AttemptLastAppeal",
                "AppealView",
                "SubmitAppealRequest",
                "SystemNotificationView",
                "AnnouncementNotificationView")) {
            JsonNode schemaNode = schemas.path(studentSchema);
            for (String forbidden : List.of("rubric", "gradingGuide", "sampleAnswer")) {
                assertThat(schemaHasProperty(schemaNode, forbidden))
                        .as("Student mobile schema %s must not contain %s", studentSchema, forbidden)
                        .isFalse();
            }
        }
        JsonNode deletionCheckProps = schemas.path("AccountDeletionCheckResponse").path("properties");
        for (String prop : List.of("canDelete", "blockers", "unusedAttempts", "pendingGrading")) {
            assertThat(deletionCheckProps.has(prop))
                    .as("AccountDeletionCheckResponse.%s must exist", prop)
                    .isTrue();
        }
        JsonNode blockerEnum = deletionCheckProps.path("blockers").path("items").path("enum");
        if (blockerEnum.isMissingNode() || !blockerEnum.isArray()) {
            blockerEnum = schemas.path("AccountDeletionBlocker").path("enum");
        }
        assertThat(blockerEnum)
                .extracting(JsonNode::asText)
                .containsExactlyInAnyOrder(
                        "ATTEMPT_IN_PROGRESS", "ORDER_BEING_CHECKED", "ORDER_PENDING_PAYMENT");
        JsonNode fullNameSchema = schemas.path("ProfileUpdateRequest").path("properties").path("fullName");
        assertThat(fullNameSchema.path("maxLength").asInt()).isEqualTo(200);
        assertThat(fullNameSchema.path("description").asText()).contains("200");

        assertThat(schemas.has("SseEmitter"))
                .as("mobile OpenAPI schemas must not leak Spring SseEmitter")
                .isFalse();
        assertNoObjectTypedAdditionalProperties(exportedRoot);
        assertAnswerValueUsesDiscriminatorRef(exportedRoot);
        assertAiBlockStateUsesDiscriminatorRef(exportedRoot);
        assertStudentNotificationViewUsesDiscriminatorRef(exportedRoot);
        assertAttemptQuestionBodyUsesDiscriminatorWithoutCycle(schemas);

        Path targetOut = Path.of("target", "openapi-mobile.json");
        Files.createDirectories(targetOut.getParent());
        Files.writeString(targetOut, mobileOpenApiJson, StandardCharsets.UTF_8);
        assertThat(Files.readString(targetOut, StandardCharsets.UTF_8)).doesNotContain("\r");
    }

    @Test
    void committedContractHasNoObjectTypedAdditionalProperties() throws IOException {
        assertNoObjectTypedAdditionalProperties(readCommittedMobileContract());
    }

    @Test
    void committedContractReferencesAnswerValueSchema() throws IOException {
        assertAnswerValueUsesDiscriminatorRef(readCommittedMobileContract());
    }

    @Test
    void committedContractReferencesAiBlockStateSchema() throws IOException {
        assertAiBlockStateUsesDiscriminatorRef(readCommittedMobileContract());
    }

    @Test
    void committedContractNormalizesAttemptQuestionBodyDiscriminator() throws IOException {
        assertAttemptQuestionBodyUsesDiscriminatorWithoutCycle(
                readCommittedMobileContract().path("components").path("schemas"));
    }

    @Test
    void committedContractUsesLfEndings() throws IOException {
        Path committedPath = MobileFixtureCertifier.contractsMobileDir().resolve("openapi-mobile.json");
        String content = Files.readString(committedPath, StandardCharsets.UTF_8);
        assertThat(content).doesNotContain("\r");
    }

    private JsonNode readCommittedMobileContract() throws IOException {
        Path committedPath = MobileFixtureCertifier.contractsMobileDir().resolve("openapi-mobile.json");
        assertThat(committedPath).as("contracts/mobile/openapi-mobile.json must exist").isRegularFile();
        return objectMapper.readTree(Files.readString(committedPath, StandardCharsets.UTF_8));
    }

    private static ObjectNode filterForMobile(JsonNode fullSpec) {
        ObjectNode filtered = JsonNodeFactory.instance.objectNode();
        copyIfPresent(fullSpec, filtered, "openapi");
        copyIfPresent(fullSpec, filtered, "info");
        copyIfPresent(fullSpec, filtered, "servers");
        copyIfPresent(fullSpec, filtered, "security");

        JsonNode sourcePaths = fullSpec.path("paths");
        ObjectNode targetPaths = JsonNodeFactory.instance.objectNode();
        Set<String> usedTags = new TreeSet<>();

        for (Map.Entry<String, List<String>> entry : MOBILE_OPERATIONS.entrySet()) {
            String pathKey = entry.getKey();
            JsonNode sourcePathItem = sourcePaths.path(pathKey);
            assertThat(sourcePathItem.isObject())
                    .as("Expected mobile path %s in /v3/api-docs", pathKey)
                    .isTrue();

            ObjectNode targetPathItem = JsonNodeFactory.instance.objectNode();
            for (String method : entry.getValue()) {
                JsonNode operation = sourcePathItem.path(method);
                assertThat(operation.isObject())
                        .as("Expected %s %s in /v3/api-docs", method, pathKey)
                        .isTrue();
                assertNoCookieParameters(pathKey, method, operation);
                targetPathItem.set(method, operation.deepCopy());
                JsonNode opTags = operation.path("tags");
                if (opTags.isArray()) {
                    for (JsonNode tag : opTags) {
                        usedTags.add(tag.asText());
                    }
                }
            }
            targetPaths.set(pathKey, targetPathItem);
        }
        rewriteRemovedOrderPriceChangedResponses(targetPaths);
        filtered.set("paths", targetPaths);

        if (fullSpec.has("tags") && fullSpec.get("tags").isArray()) {
            ArrayNode filteredTags = JsonNodeFactory.instance.arrayNode();
            for (JsonNode tag : fullSpec.get("tags")) {
                if (usedTags.contains(tag.path("name").asText())) {
                    filteredTags.add(tag.deepCopy());
                }
            }
            if (!filteredTags.isEmpty()) {
                filtered.set("tags", filteredTags);
            }
        }

        JsonNode sourceComponents = fullSpec.path("components");
        if (sourceComponents.isObject()) {
            ObjectNode targetComponents = JsonNodeFactory.instance.objectNode();
            copyIfPresent(sourceComponents, targetComponents, "securitySchemes");

            JsonNode allSchemas = sourceComponents.path("schemas");
            if (allSchemas.isObject()) {
                Set<String> reachableSchemas = collectReachableSchemas(targetPaths, allSchemas);
                ObjectNode filteredSchemas = JsonNodeFactory.instance.objectNode();
                for (String schemaName : reachableSchemas) {
                    JsonNode schema = allSchemas.get(schemaName);
                    assertThat(schema).as("Referenced schema %s must exist", schemaName).isNotNull();
                    filteredSchemas.set(schemaName, schema.deepCopy());
                }
                targetComponents.set("schemas", filteredSchemas);
            }
            filtered.set("components", targetComponents);
        }
        normalizeForMobileGenerators(filtered);
        return filtered;
    }

    private static void normalizeForMobileGenerators(ObjectNode filteredSpec) {
        normalizeArbitraryObjectMaps(filteredSpec);
        normalizeInlineAnswerValueOneOf(filteredSpec);
        normalizeInlineAiBlockStateOneOf(filteredSpec);
        normalizeInlineStudentNotificationOneOf(filteredSpec);
        JsonNode schemasNode = filteredSpec.path("components").get("schemas");
        if (schemasNode instanceof ObjectNode schemas) {
            normalizeAttemptQuestionBody(schemas);
            normalizeStudentNotificationSubtypes(schemas);
        }
    }

    private static void normalizeArbitraryObjectMaps(JsonNode node) {
        if (node instanceof ObjectNode obj) {
            if ("object".equals(obj.path("type").asText())
                    && isBareObjectSchema(obj.get("additionalProperties"))) {
                obj.set("additionalProperties", BooleanNode.TRUE);
            }
            obj.properties().forEach(entry -> normalizeArbitraryObjectMaps(entry.getValue()));
        } else if (node instanceof ArrayNode array) {
            for (JsonNode item : array) {
                normalizeArbitraryObjectMaps(item);
            }
        }
    }

    private static boolean isBareObjectSchema(JsonNode node) {
        return node != null
                && node.isObject()
                && node.size() == 1
                && "object".equals(node.path("type").asText());
    }

    private static void normalizeInlineAnswerValueOneOf(JsonNode node) {
        if (node instanceof ObjectNode obj) {
            if (isAnswerValueOneOf(obj.get("oneOf"))) {
                obj.removeAll();
                obj.put("$ref", ANSWER_VALUE_REF);
                return;
            }
            obj.properties().forEach(entry -> normalizeInlineAnswerValueOneOf(entry.getValue()));
        } else if (node instanceof ArrayNode array) {
            for (JsonNode item : array) {
                normalizeInlineAnswerValueOneOf(item);
            }
        }
    }

    private static boolean isAnswerValueOneOf(JsonNode oneOf) {
        return isSubtypeRefOneOf(oneOf, ANSWER_VALUE_SUBTYPE_REFS);
    }

    private static void normalizeInlineAiBlockStateOneOf(JsonNode node) {
        if (node instanceof ObjectNode obj) {
            if (isSubtypeRefOneOf(obj.get("oneOf"), AI_BLOCK_STATE_SUBTYPE_REFS)) {
                obj.removeAll();
                obj.put("$ref", AI_BLOCK_STATE_REF);
                return;
            }
            obj.properties().forEach(entry -> normalizeInlineAiBlockStateOneOf(entry.getValue()));
        } else if (node instanceof ArrayNode array) {
            for (JsonNode item : array) {
                normalizeInlineAiBlockStateOneOf(item);
            }
        }
    }

    private static void normalizeInlineStudentNotificationOneOf(JsonNode node) {
        if (node instanceof ObjectNode obj) {
            if (isSubtypeRefOneOf(obj.get("oneOf"), STUDENT_NOTIFICATION_SUBTYPE_REFS)) {
                obj.removeAll();
                obj.put("$ref", STUDENT_NOTIFICATION_REF);
                return;
            }
            obj.properties().forEach(entry -> normalizeInlineStudentNotificationOneOf(entry.getValue()));
        } else if (node instanceof ArrayNode array) {
            for (JsonNode item : array) {
                normalizeInlineStudentNotificationOneOf(item);
            }
        }
    }

    private static boolean isSubtypeRefOneOf(JsonNode oneOf, Set<String> expectedSubtypeRefs) {
        if (oneOf == null || !oneOf.isArray() || oneOf.size() != expectedSubtypeRefs.size()) {
            return false;
        }
        Set<String> refs = new LinkedHashSet<>();
        for (JsonNode branch : oneOf) {
            if (!branch.isObject() || branch.size() != 1) {
                return false;
            }
            JsonNode ref = branch.get("$ref");
            if (ref == null || !ref.isTextual()) {
                return false;
            }
            refs.add(ref.asText());
        }
        return refs.equals(expectedSubtypeRefs);
    }

    private static void normalizeAttemptQuestionBody(ObjectNode schemas) {
        JsonNode bodyNode = schemas.get("AttemptQuestionBody");
        if (bodyNode instanceof ObjectNode body) {
            JsonNode description = body.get("description");
            body.removeAll();
            if (description != null) {
                body.set("description", description);
            }
            body.put("type", "object");
            ArrayNode required = JsonNodeFactory.instance.arrayNode();
            required.add("type");
            body.set("required", required);

            ObjectNode typeProperty = JsonNodeFactory.instance.objectNode();
            typeProperty.put("type", "string");
            ObjectNode properties = JsonNodeFactory.instance.objectNode();
            properties.set("type", typeProperty);
            body.set("properties", properties);

            ObjectNode mapping = JsonNodeFactory.instance.objectNode();
            ATTEMPT_QUESTION_BODY_MAPPING.forEach(mapping::put);
            ObjectNode discriminator = JsonNodeFactory.instance.objectNode();
            discriminator.put("propertyName", "type");
            discriminator.set("mapping", mapping);
            body.set("discriminator", discriminator);
        }

        for (String subtypeRef : ATTEMPT_QUESTION_BODY_MAPPING.values()) {
            String subtypeName = subtypeRef.substring(SCHEMA_REF_PREFIX.length());
            JsonNode subtypeNode = schemas.get(subtypeName);
            if (subtypeNode != null && subtypeNode.path("allOf").isArray()) {
                for (JsonNode part : subtypeNode.path("allOf")) {
                    if (part instanceof ObjectNode partObj) {
                        if (partObj.get("properties") instanceof ObjectNode subtypeProps) {
                            subtypeProps.remove("type");
                        }
                        if (partObj.get("required") instanceof ArrayNode subtypeReq) {
                            ArrayNode kept = removeStringElement(subtypeReq, "type");
                            if (kept.isEmpty()) {
                                partObj.remove("required");
                            } else {
                                partObj.set("required", kept);
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * UNI-3215 / T15 (plan B6): {@code OrderExceptionAdvice} gắn phản hồi 409 {@code OrderPriceChangedResponse}
     * cho toàn bộ {@code OrderController}, nhưng sau khi bỏ {@code createMyOrder} các thao tác còn lại chỉ trả
     * {@code ApiError} khi 409 (ví dụ {@code ORDER_NOT_PENDING}). Chuẩn hoá lại về {@code ApiError} để bộ lọc
     * tự loại các schema báo giá và tạo đơn không còn được dùng.
     */
    private static void rewriteRemovedOrderPriceChangedResponses(ObjectNode targetPaths) {
        String orderPriceChangedRef = SCHEMA_REF_PREFIX + "OrderPriceChangedResponse";
        String apiErrorRef = SCHEMA_REF_PREFIX + "ApiError";
        targetPaths.properties().forEach(pathEntry -> pathEntry.getValue().properties().forEach(methodEntry -> {
            JsonNode content = methodEntry.getValue().path("responses").path("409").path("content");
            if (content instanceof ObjectNode contentObj) {
                contentObj.properties().forEach(mediaEntry -> {
                    JsonNode schema = mediaEntry.getValue().get("schema");
                    if (schema instanceof ObjectNode schemaObj
                            && orderPriceChangedRef.equals(schemaObj.path("$ref").asText())) {
                        schemaObj.put("$ref", apiErrorRef);
                    }
                });
            }
        }));
    }

    private static ArrayNode removeStringElement(ArrayNode source, String target) {
        ArrayNode filtered = JsonNodeFactory.instance.arrayNode();
        for (JsonNode item : source) {
            if (!item.isTextual() || !target.equals(item.asText())) {
                filtered.add(item.deepCopy());
            }
        }
        return filtered;
    }

    private static void assertNoObjectTypedAdditionalProperties(JsonNode root) {
        List<String> offendingPaths = new ArrayList<>();
        collectObjectTypedAdditionalProperties(root, "$", offendingPaths);
        assertThat(offendingPaths)
                .as("openapi-mobile.json must not contain additionalProperties: {\"type\":\"object\"}")
                .isEmpty();

        JsonNode schemas = root.path("components").path("schemas");
        for (String[] propertyPath : List.of(
                new String[] {"AttemptPartStateView", "choice"},
                new String[] {"AttemptStateResponse", "choices"},
                new String[] {"AttemptStateResponse", "lastPosition"},
                new String[] {"OrderDetail", "benefits"},
                new String[] {"OrderItemView", "benefits"},
                new String[] {"AiOutputDto", "content"},
                new String[] {"PracticeAnalysisNotice", "params"})) {
            JsonNode prop = schemas.path(propertyPath[0]).path("properties").path(propertyPath[1]);
            assertThat(prop.path("type").asText())
                    .as("%s.%s type", propertyPath[0], propertyPath[1])
                    .isEqualTo("object");
            JsonNode additionalProps = prop.get("additionalProperties");
            assertThat(additionalProps != null && additionalProps.isBoolean() && additionalProps.asBoolean())
                    .as("%s.%s must declare additionalProperties: true", propertyPath[0], propertyPath[1])
                    .isTrue();
        }
        assertThat(schemas.path("ClozeAnswer").path("allOf").path(1).path("properties")
                        .path("blanks").path("additionalProperties").path("type").asText())
                .isEqualTo("string");
        assertThat(schemas.path("AttemptHistoryItem").path("properties").path("choices")
                        .path("additionalProperties").path("$ref").asText())
                .isEqualTo(SCHEMA_REF_PREFIX + "AttemptChoiceSummary");
    }

    private static void collectObjectTypedAdditionalProperties(
            JsonNode node, String path, List<String> offendingPaths) {
        if (node.isObject()) {
            if (isBareObjectSchema(node.get("additionalProperties"))) {
                offendingPaths.add(path);
            }
            node.properties().forEach(entry ->
                    collectObjectTypedAdditionalProperties(
                            entry.getValue(), path + "." + entry.getKey(), offendingPaths));
        } else if (node.isArray()) {
            for (int i = 0; i < node.size(); i++) {
                collectObjectTypedAdditionalProperties(node.get(i), path + "[" + i + "]", offendingPaths);
            }
        }
    }

    private static void assertAnswerValueUsesDiscriminatorRef(JsonNode root) {
        JsonNode schemas = root.path("components").path("schemas");
        for (String[] propertyPath : List.of(
                new String[] {"AnswerChange", "answer"},
                new String[] {"AttemptItemView", "answer"},
                new String[] {"AttemptReviewItem", "studentAnswer"},
                new String[] {"FinalAnswerChange", "answer"})) {
            JsonNode prop = schemas.path(propertyPath[0]).path("properties").path(propertyPath[1]);
            assertThat(prop.has("oneOf"))
                    .as("%s.%s must not emit undispatched inline oneOf", propertyPath[0], propertyPath[1])
                    .isFalse();
            assertThat(prop.path("$ref").asText())
                    .as("%s.%s must reference AnswerValue", propertyPath[0], propertyPath[1])
                    .isEqualTo(ANSWER_VALUE_REF);
        }

        List<String> inlineAnswerOneOfPaths = new ArrayList<>();
        collectInlineSubtypeOneOf(root, "$", ANSWER_VALUE_SUBTYPE_REFS, inlineAnswerOneOfPaths);
        assertThat(inlineAnswerOneOfPaths)
                .as("No schema may retain undispatched inline AnswerValue oneOf")
                .isEmpty();

        JsonNode answerValue = schemas.path("AnswerValue");
        assertThat(answerValue.path("discriminator").path("propertyName").asText()).isEqualTo("type");
        Set<String> mappedRefs = new LinkedHashSet<>();
        answerValue.path("discriminator").path("mapping")
                .properties()
                .forEach(entry -> mappedRefs.add(entry.getValue().asText()));
        assertThat(mappedRefs).containsExactlyInAnyOrderElementsOf(ANSWER_VALUE_SUBTYPE_REFS);
        for (String subtypeRef : ANSWER_VALUE_SUBTYPE_REFS) {
            String subtypeName = subtypeRef.substring(SCHEMA_REF_PREFIX.length());
            assertThat(schemas.has(subtypeName))
                    .as("AnswerValue subtype schema %s must remain reachable", subtypeName)
                    .isTrue();
        }
    }

    private static void assertAiBlockStateUsesDiscriminatorRef(JsonNode root) {
        JsonNode schemas = root.path("components").path("schemas");
        JsonNode stateProp = schemas.path("ItemExplanationResponse").path("properties").path("state");
        assertThat(stateProp.has("oneOf"))
                .as("ItemExplanationResponse.state must not emit undispatched inline oneOf")
                .isFalse();
        assertThat(stateProp.path("$ref").asText())
                .as("ItemExplanationResponse.state must reference AiBlockStateDto")
                .isEqualTo(AI_BLOCK_STATE_REF);

        JsonNode postRespSchema = root.path("paths")
                .path("/api/v1/me/attempts/{attemptId}/ai-explanations/{itemId}")
                .path("post")
                .path("responses")
                .path("200")
                .path("content")
                .path("*/*")
                .path("schema");
        assertThat(postRespSchema.has("oneOf"))
                .as("POST ai-explanations/{itemId} 200 response must not emit inline oneOf")
                .isFalse();
        assertThat(postRespSchema.path("$ref").asText())
                .as("POST ai-explanations/{itemId} 200 response must reference AiBlockStateDto")
                .isEqualTo(AI_BLOCK_STATE_REF);

        List<String> inlineAiStateOneOfPaths = new ArrayList<>();
        collectInlineSubtypeOneOf(root, "$", AI_BLOCK_STATE_SUBTYPE_REFS, inlineAiStateOneOfPaths);
        assertThat(inlineAiStateOneOfPaths)
                .as("No schema may retain undispatched inline AiBlockStateDto oneOf")
                .isEmpty();

        JsonNode aiBlockState = schemas.path("AiBlockStateDto");
        assertThat(aiBlockState.path("discriminator").path("propertyName").asText()).isEqualTo("kind");
        Set<String> mappedRefs = new LinkedHashSet<>();
        aiBlockState.path("discriminator").path("mapping")
                .properties()
                .forEach(entry -> mappedRefs.add(entry.getValue().asText()));
        assertThat(mappedRefs).containsExactlyInAnyOrderElementsOf(AI_BLOCK_STATE_SUBTYPE_REFS);
        for (String subtypeRef : AI_BLOCK_STATE_SUBTYPE_REFS) {
            String subtypeName = subtypeRef.substring(SCHEMA_REF_PREFIX.length());
            assertThat(schemas.has(subtypeName))
                    .as("AiBlockStateDto subtype schema %s must remain reachable", subtypeName)
                    .isTrue();
        }
    }

    private static boolean schemaHasProperty(JsonNode schemaNode, String propertyName) {
        if (schemaNode.path("properties").has(propertyName)) {
            return true;
        }
        JsonNode allOf = schemaNode.path("allOf");
        if (allOf.isArray()) {
            for (JsonNode part : allOf) {
                if (part.path("properties").has(propertyName)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static void assertStudentNotificationViewUsesDiscriminatorRef(JsonNode root) {
        JsonNode schemas = root.path("components").path("schemas");
        JsonNode pageItemSchema = schemas.path("PageResponseStudentNotificationView")
                .path("properties")
                .path("items")
                .path("items");
        assertThat(pageItemSchema.has("oneOf"))
                .as("PageResponseStudentNotificationView.items must not emit inline oneOf")
                .isFalse();
        assertThat(pageItemSchema.path("$ref").asText())
                .as("PageResponseStudentNotificationView.items must reference StudentNotificationView")
                .isEqualTo(STUDENT_NOTIFICATION_REF);

        JsonNode getRespSchema = root.path("paths")
                .path("/api/v1/me/notifications/{id}")
                .path("get")
                .path("responses")
                .path("200")
                .path("content")
                .path("application/json")
                .path("schema");
        assertThat(getRespSchema.has("oneOf"))
                .as("GET /api/v1/me/notifications/{id} 200 response must not emit inline oneOf")
                .isFalse();
        assertThat(getRespSchema.path("$ref").asText())
                .as("GET /api/v1/me/notifications/{id} 200 response must reference StudentNotificationView")
                .isEqualTo(STUDENT_NOTIFICATION_REF);

        List<String> inlineNotificationOneOfPaths = new ArrayList<>();
        collectInlineSubtypeOneOf(root, "$", STUDENT_NOTIFICATION_SUBTYPE_REFS, inlineNotificationOneOfPaths);
        assertThat(inlineNotificationOneOfPaths)
                .as("No schema may retain undispatched inline StudentNotificationView oneOf")
                .isEmpty();

        JsonNode notifView = schemas.path("StudentNotificationView");
        assertThat(notifView.path("discriminator").path("propertyName").asText()).isEqualTo("kind");
        Map<String, String> actualMapping = new LinkedHashMap<>();
        notifView.path("discriminator").path("mapping")
                .properties()
                .forEach(entry -> actualMapping.put(entry.getKey(), entry.getValue().asText()));
        assertThat(actualMapping).containsExactlyInAnyOrderEntriesOf(STUDENT_NOTIFICATION_MAPPING);
        for (String subtypeRef : STUDENT_NOTIFICATION_SUBTYPE_REFS) {
            String subtypeName = subtypeRef.substring(SCHEMA_REF_PREFIX.length());
            JsonNode subtype = schemas.path(subtypeName);
            assertThat(subtype.isObject())
                    .as("StudentNotificationView subtype schema %s must remain reachable", subtypeName)
                    .isTrue();
            JsonNode allOf = subtype.path("allOf");
            assertThat(allOf.isArray() && allOf.size() >= 2)
                    .as("subtype %s must use allOf inheritance", subtypeName)
                    .isTrue();
            assertThat(allOf.get(0).path("$ref").asText())
                    .as("subtype %s allOf[0] must reference StudentNotificationView", subtypeName)
                    .isEqualTo(STUDENT_NOTIFICATION_REF);
            assertThat(allOf.get(1).path("properties").has("kind"))
                    .as("subtype %s allOf[1].properties must not redeclare kind", subtypeName)
                    .isFalse();
        }
    }

    private static void normalizeStudentNotificationSubtypes(ObjectNode schemas) {
        for (String subtypeRef : STUDENT_NOTIFICATION_SUBTYPE_REFS) {
            String subtypeName = subtypeRef.substring(SCHEMA_REF_PREFIX.length());
            JsonNode subtypeNode = schemas.get(subtypeName);
            if (subtypeNode instanceof ObjectNode subtypeObj) {
                if (subtypeObj.get("required") instanceof ArrayNode outerReq) {
                    ArrayNode kept = removeStringElement(outerReq, "kind");
                    if (kept.isEmpty()) {
                        subtypeObj.remove("required");
                    } else {
                        subtypeObj.set("required", kept);
                    }
                }
                if (subtypeObj.path("allOf").isArray()) {
                    for (JsonNode part : subtypeObj.path("allOf")) {
                        if (part instanceof ObjectNode partObj) {
                            if (partObj.get("properties") instanceof ObjectNode subtypeProps) {
                                subtypeProps.remove("kind");
                            }
                            if (partObj.get("required") instanceof ArrayNode subtypeReq) {
                                ArrayNode kept = removeStringElement(subtypeReq, "kind");
                                if (kept.isEmpty()) {
                                    partObj.remove("required");
                                } else {
                                    partObj.set("required", kept);
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private static void collectInlineSubtypeOneOf(
            JsonNode node, String path, Set<String> subtypeRefs, List<String> offendingPaths) {
        if (node.isObject()) {
            if (isSubtypeRefOneOf(node.get("oneOf"), subtypeRefs)) {
                offendingPaths.add(path);
            }
            node.properties().forEach(entry ->
                    collectInlineSubtypeOneOf(
                            entry.getValue(), path + "." + entry.getKey(), subtypeRefs, offendingPaths));
        } else if (node.isArray()) {
            for (int i = 0; i < node.size(); i++) {
                collectInlineSubtypeOneOf(node.get(i), path + "[" + i + "]", subtypeRefs, offendingPaths);
            }
        }
    }

    private static void assertAttemptQuestionBodyUsesDiscriminatorWithoutCycle(JsonNode schemas) {
        JsonNode body = schemas.path("AttemptQuestionBody");
        assertThat(body.isObject()).as("AttemptQuestionBody must exist").isTrue();
        assertThat(body.has("oneOf")).as("AttemptQuestionBody must not declare cyclic oneOf").isFalse();
        assertThat(body.has("allOf")).as("AttemptQuestionBody must not declare cyclic allOf").isFalse();
        assertThat(body.path("description").asText()).isNotBlank();
        assertThat(body.path("type").asText()).isEqualTo("object");
        assertThat(body.path("required")).extracting(JsonNode::asText).containsExactly("type");
        assertThat(body.path("properties").size()).isEqualTo(1);
        assertThat(body.path("properties").path("type").path("type").asText()).isEqualTo("string");

        JsonNode discriminator = body.path("discriminator");
        assertThat(discriminator.path("propertyName").asText()).isEqualTo("type");
        Map<String, String> actualMapping = new LinkedHashMap<>();
        discriminator.path("mapping")
                .properties()
                .forEach(entry -> actualMapping.put(entry.getKey(), entry.getValue().asText()));
        assertThat(actualMapping).containsExactlyInAnyOrderEntriesOf(ATTEMPT_QUESTION_BODY_MAPPING);

        for (String subtypeRef : ATTEMPT_QUESTION_BODY_MAPPING.values()) {
            String subtypeName = subtypeRef.substring(SCHEMA_REF_PREFIX.length());
            JsonNode subtype = schemas.path(subtypeName);
            assertThat(subtype.isObject()).as("subtype %s must exist", subtypeName).isTrue();
            assertThat(subtype.has("oneOf")).as("subtype %s must not declare oneOf", subtypeName).isFalse();
            JsonNode allOf = subtype.path("allOf");
            assertThat(allOf.isArray() && allOf.size() >= 2)
                    .as("subtype %s must use allOf inheritance", subtypeName)
                    .isTrue();
            assertThat(allOf.get(0).path("$ref").asText())
                    .as("subtype %s allOf[0] must reference AttemptQuestionBody", subtypeName)
                    .isEqualTo(SCHEMA_REF_PREFIX + "AttemptQuestionBody");
            JsonNode subtypeProps = allOf.get(1).path("properties");
            assertThat(subtypeProps.has("type"))
                    .as("subtype %s allOf[1].properties must not redeclare type", subtypeName)
                    .isFalse();
            assertThat(subtypeProps.size())
                    .as("subtype %s must retain its own properties", subtypeName)
                    .isPositive();
        }
    }

    private static Set<String> collectReachableSchemas(JsonNode root, JsonNode allSchemas) {
        Set<String> visited = new LinkedHashSet<>();
        Deque<String> queue = new ArrayDeque<>();
        findSchemaRefs(root, queue);
        while (!queue.isEmpty()) {
            String schemaName = queue.removeFirst();
            if (visited.add(schemaName)) {
                JsonNode schema = allSchemas.get(schemaName);
                if (schema != null) {
                    findSchemaRefs(schema, queue);
                }
            }
        }
        return visited;
    }

    private static void findSchemaRefs(JsonNode node, Deque<String> queue) {
        if (node == null) {
            return;
        }
        if (node.isObject()) {
            JsonNode ref = node.get("$ref");
            if (ref != null && ref.isTextual() && ref.asText().startsWith(SCHEMA_REF_PREFIX)) {
                queue.addLast(ref.asText().substring(SCHEMA_REF_PREFIX.length()));
            }
            node.properties().forEach(entry -> findSchemaRefs(entry.getValue(), queue));
        } else if (node.isArray()) {
            for (JsonNode item : node) {
                findSchemaRefs(item, queue);
            }
        }
    }

    private static void assertNoCookieParameters(String path, String method, JsonNode operation) {
        JsonNode params = operation.path("parameters");
        if (params.isArray()) {
            for (JsonNode param : params) {
                assertThat(param.path("in").asText())
                        .as("Operation %s %s must not declare cookie parameters", method, path)
                        .isNotEqualTo("cookie");
            }
        }
    }

    private static void copyIfPresent(JsonNode source, ObjectNode target, String field) {
        if (source.has(field)) {
            target.set(field, source.get(field).deepCopy());
        }
    }

    private static void assertRequiredHeader(JsonNode operation, String headerName) {
        JsonNode params = operation.path("parameters");
        assertThat(params.isArray()).as("parameters must be an array").isTrue();
        boolean found = false;
        for (JsonNode param : params) {
            if ("header".equals(param.path("in").asText()) && headerName.equals(param.path("name").asText())) {
                assertThat(param.path("required").asBoolean())
                        .as("header %s must be required", headerName)
                        .isTrue();
                found = true;
            }
        }
        assertThat(found).as("required header %s must exist", headerName).isTrue();
    }

    private static void assertRealtimeEventStreamOperation(JsonNode operation, String label) {
        assertThat(operation.isObject()).as("%s must exist", label).isTrue();
        JsonNode okResponse = operation.path("responses").path("200");
        assertThat(okResponse.at("/content/text~1event-stream/schema/type").asText())
                .as("%s 200 text/event-stream schema type", label)
                .isEqualTo("string");
        assertThat(okResponse.path("headers").has("Cache-Control"))
                .as("%s 200 Cache-Control header", label)
                .isTrue();
        assertThat(okResponse.path("headers").has("X-Accel-Buffering"))
                .as("%s 200 X-Accel-Buffering header", label)
                .isTrue();
        assertStringResponseHeader(okResponse, PrincipalTag.HEADER_NAME, label + " 200");
        for (String code : List.of("401", "403")) {
            assertThat(operation.at("/responses/" + code + "/content/application~1json/schema/$ref").asText())
                    .as("%s %s ApiError schema", label, code)
                    .isEqualTo(SCHEMA_REF_PREFIX + "ApiError");
        }
    }

    private static void assertReadAllNotificationsContract(JsonNode operation, String label) {
        assertThat(operation.isObject()).as("%s must exist", label).isTrue();
        assertThat(operation.path("operationId").asText())
                .as("%s operationId", label)
                .isEqualTo("markAllMyNotificationsRead");
        JsonNode params = operation.path("parameters");
        assertThat(params.isArray()).as("%s parameters must be an array", label).isTrue();
        JsonNode expectedPrincipalParam = null;
        for (JsonNode param : params) {
            if ("query".equals(param.path("in").asText())
                    && "expectedPrincipal".equals(param.path("name").asText())) {
                expectedPrincipalParam = param;
                break;
            }
        }
        assertThat(expectedPrincipalParam)
                .as("%s must declare optional query parameter expectedPrincipal", label)
                .isNotNull();
        assertThat(expectedPrincipalParam.path("required").asBoolean(false))
                .as("%s expectedPrincipal must be optional", label)
                .isFalse();
        assertThat(expectedPrincipalParam.at("/schema/type").asText())
                .as("%s expectedPrincipal schema type", label)
                .isEqualTo("string");

        JsonNode responses = operation.path("responses");
        assertStringResponseHeader(responses.path("204"), PrincipalTag.HEADER_NAME, label + " 204");
        JsonNode conflictResponse = responses.path("409");
        assertThat(conflictResponse.isObject()).as("%s must declare 409 response", label).isTrue();
        assertStringResponseHeader(conflictResponse, PrincipalTag.HEADER_NAME, label + " 409");
        assertThat(conflictResponse.at("/content/application~1json/schema/$ref").asText())
                .as("%s 409 ApiError schema", label)
                .isEqualTo(SCHEMA_REF_PREFIX + "ApiError");
    }

    private static void assertStringResponseHeader(JsonNode response, String headerName, String label) {
        JsonNode header = response.path("headers").path(headerName);
        assertThat(header.isObject())
                .as("%s must declare %s header", label, headerName)
                .isTrue();
        assertThat(header.at("/schema/type").asText())
                .as("%s %s header schema type", label, headerName)
                .isEqualTo("string");
    }

    private static Map<String, List<String>> orderedMobileOperations() {
        Map<String, List<String>> ops = new LinkedHashMap<>();
        ops.put("/api/v1/auth/mobile/login", List.of("post"));
        ops.put("/api/v1/auth/mobile/refresh", List.of("post"));
        ops.put("/api/v1/auth/mobile/logout", List.of("post"));
        ops.put("/api/v1/auth/mobile/register/verify", List.of("post"));
        ops.put("/api/v1/auth/register", List.of("post"));
        ops.put("/api/v1/auth/register/resend", List.of("post"));
        ops.put("/api/v1/auth/password/forgot", List.of("post"));
        ops.put("/api/v1/auth/password/reset", List.of("post"));
        ops.put("/api/v1/auth/change-password", List.of("post"));
        ops.put("/api/v1/me", List.of("get"));
        ops.put("/api/v1/me/profile", List.of("get", "patch"));
        ops.put("/api/v1/me/support/intake-state", List.of("get"));
        ops.put("/api/v1/me/support/tickets", List.of("get", "post"));
        ops.put("/api/v1/me/support/tickets/{id}", List.of("get"));
        ops.put("/api/v1/me/support/receipts", List.of("get"));
        ops.put("/api/v1/me/support/receipts/{requestKey}", List.of("get"));
        ops.put("/api/v1/me/support/tickets/{id}/messages", List.of("get", "post"));
        ops.put("/api/v1/me/support/tickets/{id}/receipts/{messageKey}", List.of("get"));
        ops.put("/api/v1/me/support/sources", List.of("get"));
        ops.put("/api/v1/me/support/uploads/{messageKey}/{fileKey}", List.of("put", "get", "delete"));
        ops.put("/api/v1/me/support/files/{id}/content", List.of("get", "head"));
        ops.put("/api/v1/me/avatar", List.of("put", "delete"));
        ops.put("/api/v1/me/avatar/focus", List.of("put"));
        ops.put("/api/v1/me/avatar/source/{sourceId}", List.of("get"));
        ops.put("/api/v1/avatars/{assetId}", List.of("get"));
        ops.put("/api/v1/me/email/verification", List.of("post"));
        ops.put("/api/v1/me/email/verify", List.of("post"));
        ops.put("/api/v1/me/email/change", List.of("post"));
        ops.put("/api/v1/me/email/change/confirm", List.of("post"));
        ops.put("/api/v1/me/account/deletion-check", List.of("get"));
        ops.put("/api/v1/me/account/deletion", List.of("post"));
        ops.put("/api/v1/public/storefront/filters", List.of("get"));
        ops.put("/api/v1/public/storefront/products", List.of("get"));
        ops.put("/api/v1/public/storefront/products/{code}", List.of("get"));
        ops.put("/api/v1/me/exam-access/query", List.of("post"));
        ops.put("/api/v1/me/orders", List.of("get"));
        ops.put("/api/v1/me/orders/{code}", List.of("get"));
        ops.put("/api/v1/me/orders/{code}/cancel", List.of("post"));
        ops.put("/api/v1/public/payments/vnpay/return", List.of("get"));
        ops.put("/api/v1/me/exams", List.of("get"));
        ops.put("/api/v1/me/attempts", List.of("get", "post"));
        ops.put("/api/v1/catalog/options", List.of("get"));
        ops.put("/api/v1/me/entitlements/{entitlementId}/prepare", List.of("get"));
        ops.put("/api/v1/me/attempts/{attemptId}", List.of("get"));
        ops.put("/api/v1/me/attempts/{attemptId}/session", List.of("post"));
        ops.put("/api/v1/me/attempts/{attemptId}/heartbeat", List.of("post"));
        ops.put("/api/v1/me/attempts/{attemptId}/answers", List.of("put"));
        ops.put("/api/v1/me/attempts/{attemptId}/parts/{partId}/finish", List.of("post"));
        ops.put("/api/v1/me/attempts/{attemptId}/submit", List.of("post"));
        ops.put("/api/v1/me/attempts/{attemptId}/parts/{partId}/choice", List.of("post"));
        ops.put("/api/v1/me/attempts/{attemptId}/parts/{partId}/retry", List.of("post"));
        ops.put("/api/v1/me/attempts/{attemptId}/assets/{assetId}", List.of("get"));
        ops.put("/api/v1/me/attempts/{attemptId}/solution-assets/{assetId}", List.of("get"));
        ops.put("/api/v1/me/attempts/{attemptId}/audio/{assetId}/plays", List.of("post"));
        ops.put("/api/v1/me/attempts/{attemptId}/audio/{assetId}/plays/{playId}/end", List.of("post"));
        ops.put("/api/v1/me/attempts/{attemptId}/audio/{assetId}/plays/{playId}/progress", List.of("put"));
        ops.put("/api/v1/me/attempts/{attemptId}/audio/{assetId}/plays/{playId}/resume", List.of("post"));
        ops.put("/api/v1/me/attempts/{attemptId}/result", List.of("get"));
        ops.put("/api/v1/me/attempts/{attemptId}/review", List.of("get"));
        ops.put("/api/v1/me/ai-outputs/{outputId}/view", List.of("post"));
        ops.put("/api/v1/me/attempts/{attemptId}/ai-explanations", List.of("get"));
        ops.put("/api/v1/me/attempts/{attemptId}/ai-explanations/{itemId}", List.of("post"));
        ops.put("/api/v1/me/practice-analysis", List.of("get"));
        ops.put("/api/v1/me/practice-analysis/commentary", List.of("get", "post"));
        ops.put("/api/v1/me/notifications", List.of("get"));
        ops.put("/api/v1/me/notifications/{id}", List.of("get"));
        ops.put("/api/v1/me/notifications/unread-count", List.of("get"));
        ops.put("/api/v1/me/notifications/{id}/read", List.of("post"));
        ops.put("/api/v1/me/notifications/read-all", List.of("post"));
        ops.put("/api/v1/me/push-devices/{installationId}", List.of("put", "delete"));
        ops.put("/api/v1/me/events", List.of("get"));
        ops.put("/api/v1/me/attempts/{attemptId}/appeals", List.of("post"));
        ops.put("/api/v1/public/app-versions/{platform}", List.of("get"));
        return ops;
    }
}
