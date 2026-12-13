package vn.unicom.thi360;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

class MobileContractCompatTest {

    private static final Set<String> HTTP_METHODS = Set.of(
            "get", "put", "post", "delete", "options", "head", "patch", "trace");

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void currentMobileContractIsBackwardCompatibleWithT0Baseline() throws Exception {
        JsonNode baseline = loadBaseline();
        JsonNode current = loadCurrent();

        assertThat(baseline.path("paths").size()).isPositive();
        assertThat(baseline.path("components").path("schemas").size()).isPositive();
        assertThat(findBreakingChanges(baseline, current)).isEmpty();
    }

    @Test
    void sensitivityChecksDetectEveryBreakingMutationAndAllowOptionalAdditions() throws Exception {
        JsonNode baseline = loadBaseline();

        ObjectNode removedProperty = baseline.deepCopy();
        ((ObjectNode) removedProperty.at("/components/schemas/MeResponse/properties")).remove("fullName");
        assertThat(findBreakingChanges(baseline, removedProperty))
                .anySatisfy(msg -> assertThat(msg).contains("MeResponse").contains("fullName"));

        ObjectNode changedType = baseline.deepCopy();
        ((ObjectNode) changedType.at("/components/schemas/MeResponse/properties/fullName")).put("type", "integer");
        assertThat(findBreakingChanges(baseline, changedType))
                .anySatisfy(msg -> assertThat(msg).contains("MeResponse").contains("fullName").contains("type"));

        ObjectNode changedFormat = baseline.deepCopy();
        ((ObjectNode) changedFormat.at("/components/schemas/EmailCodeErrorResponse/properties/retryAfter"))
                .put("format", "int32");
        assertThat(findBreakingChanges(baseline, changedFormat))
                .anySatisfy(msg -> assertThat(msg).contains("EmailCodeErrorResponse").contains("retryAfter").contains("format"));

        ObjectNode changedRef = baseline.deepCopy();
        ((ObjectNode) changedRef.at("/components/schemas/ApiError/properties/fieldErrors/items"))
                .put("$ref", "#/components/schemas/OtherError");
        assertThat(findBreakingChanges(baseline, changedRef))
                .anySatisfy(msg -> assertThat(msg).contains("ApiError").contains("fieldErrors").contains("$ref"));

        ObjectNode addedRequired = baseline.deepCopy();
        ((ArrayNode) addedRequired.at("/components/schemas/ProfileResponse/required")).add("avatarUrl");
        assertThat(findBreakingChanges(baseline, addedRequired))
                .anySatisfy(msg -> assertThat(msg).contains("ProfileResponse").contains("required").contains("avatarUrl"));

        ObjectNode addedEnum = baseline.deepCopy();
        ((ArrayNode) addedEnum.at("/components/schemas/MeResponse/properties/access/enum")).add("TSA");
        assertThat(findBreakingChanges(baseline, addedEnum))
                .anySatisfy(msg -> assertThat(msg).contains("MeResponse").contains("access").contains("enum").contains("TSA"));

        ObjectNode removedPath = baseline.deepCopy();
        ((ObjectNode) removedPath.path("paths")).remove("/api/v1/me");
        assertThat(findBreakingChanges(baseline, removedPath))
                .anySatisfy(msg -> assertThat(msg).contains("/api/v1/me"));

        ObjectNode removedSchema = baseline.deepCopy();
        ((ObjectNode) removedSchema.at("/components/schemas")).remove("ProfileResponse");
        assertThat(findBreakingChanges(baseline, removedSchema))
                .anySatisfy(msg -> assertThat(msg).contains("ProfileResponse"));

        ObjectNode optionalAddition = baseline.deepCopy();
        ((ObjectNode) optionalAddition.at("/components/schemas/MeResponse/properties"))
                .putObject("shortageHint")
                .put("type", "string");
        assertThat(findBreakingChanges(baseline, optionalAddition)).isEmpty();
    }

    @Test
    void removing501IsAllowedWhileRemoving200Or4xxIsReported() throws Exception {
        JsonNode baseline = loadBaseline();

        ObjectNode removed501 = baseline.deepCopy();
        JsonNode removed501Node = ((ObjectNode) removed501.path("paths")
                .path("/api/v1/auth/change-password")
                .path("post")
                .path("responses"))
                .remove("501");
        assertThat(removed501Node).isNotNull();
        assertThat(findBreakingChanges(baseline, removed501)).isEmpty();

        ObjectNode removed200 = baseline.deepCopy();
        JsonNode removed200Node = ((ObjectNode) removed200.path("paths")
                .path("/api/v1/auth/change-password")
                .path("post")
                .path("responses"))
                .remove("200");
        assertThat(removed200Node).isNotNull();
        assertThat(findBreakingChanges(baseline, removed200))
                .anySatisfy(msg -> assertThat(msg)
                        .contains("/api/v1/auth/change-password")
                        .contains("missing status 200"));

        ObjectNode removed401 = baseline.deepCopy();
        JsonNode removed401Node = ((ObjectNode) removed401.path("paths")
                .path("/api/v1/auth/change-password")
                .path("post")
                .path("responses"))
                .remove("401");
        assertThat(removed401Node).isNotNull();
        assertThat(findBreakingChanges(baseline, removed401))
                .anySatisfy(msg -> assertThat(msg)
                        .contains("/api/v1/auth/change-password")
                        .contains("missing status 401"));
    }

    /**
     * Trường/schema/thao tác bỏ có chủ đích so với bản ghim UNI-2820:
     * <ul>
     *   <li>{@code blankNumberStart} (UNI-3078): số ô trống của câu chùm lấy theo số câu con khi trộn câu.</li>
     *   <li>{@code resultView} và {@code DetailBenefits.practice} (UNI-3105): gỡ Mức xem kết quả và Ôn luyện bổ sung.</li>
     *   <li>{@code preChoice} / {@code PreChoiceInput} / {@code PreChoiceView} (UNI-3180): mọi đề đều chọn nhánh sau
     *       khi vào làm bài ({@code AFTER_START}), không còn bước chọn trước khi bắt đầu.</li>
     *   <li>{@code omittedGroups} / {@code OmittedGroupView} / {@code omittedEssayGroups} / {@code OmittedEssayGroup}
     *       (UNI-3223 / UNI-3254): bỏ trạng thái "Tạm bỏ qua" cho nhóm tự luận; mọi nhóm tự luận đều nằm trong đề.</li>
     *   <li>Ba thao tác mua hàng (UNI-3215 / UNI-3232, R-11): app không mua nên bỏ {@code POST /api/v1/me/price-quote},
     *       {@code POST /api/v1/me/orders}, {@code POST /api/v1/me/orders/{code}/pay}; chuẩn hoá 409 của 3 thao tác
     *       đơn còn lại về {@code ApiError} (thay {@code OrderPriceChangedResponse} của {@code OrderExceptionAdvice});
     *       bộ xuất tự loại 8 schema báo giá/tạo đơn không còn được tham chiếu.</li>
     * </ul>
     */
    private static final Set<String> INTENTIONAL_REMOVALS = Set.of(
            "components.schemas.AttemptReviewQuestionBody.properties: missing property blankNumberStart",
            "components.schemas.QuestionSet.allOf[1].properties: missing property blankNumberStart",
            "components.schemas.AttemptHistoryItem.properties: missing property resultView",
            "components.schemas.AttemptResultResponse.properties: missing property resultView",
            "components.schemas.AttemptReviewResponse.properties: missing property resultView",
            "components.schemas.BundleDetailItem.properties: missing property resultView",
            "components.schemas.DetailBenefits.properties: missing property practice",
            "components.schemas.OrderDetail.properties: missing property resultView",
            "components.schemas.OrderItemView.properties: missing property resultView",
            "components.schemas.ProductDetail.properties: missing property resultView",
            "components.schemas.AttemptPrepareResponse.properties: missing property preChoice",
            "components.schemas.StartAttemptRequest.properties: missing property preChoice",
            "components.schemas: missing schema PreChoiceInput",
            "components.schemas: missing schema PreChoiceView",
            "components.schemas.AttemptPrepareResponse.properties: missing property omittedGroups",
            "components.schemas.ProductDetail.properties: missing property omittedEssayGroups",
            "components.schemas: missing schema OmittedGroupView",
            "components.schemas: missing schema OmittedEssayGroup",
            "missing path: /api/v1/me/price-quote",
            "missing operation: post /api/v1/me/orders",
            "missing path: /api/v1/me/orders/{code}/pay",
            "paths./api/v1/me/orders.get.responses.409.content.*/*.schema: $ref changed from \"#/components/schemas/OrderPriceChangedResponse\" to \"#/components/schemas/ApiError\"",
            "paths./api/v1/me/orders/{code}.get.responses.409.content.*/*.schema: $ref changed from \"#/components/schemas/OrderPriceChangedResponse\" to \"#/components/schemas/ApiError\"",
            "paths./api/v1/me/orders/{code}/cancel.post.responses.409.content.*/*.schema: $ref changed from \"#/components/schemas/OrderPriceChangedResponse\" to \"#/components/schemas/ApiError\"",
            "components.schemas: missing schema CreateOrderRequest",
            "components.schemas: missing schema CreateOrderResponse",
            "components.schemas: missing schema OrderPriceChangedResponse",
            "components.schemas: missing schema PayOrderResponse",
            "components.schemas: missing schema PriceQuote",
            "components.schemas: missing schema PriceQuotePromotion",
            "components.schemas: missing schema PriceQuoteRequest",
            "components.schemas: missing schema PriceQuoteVoucher");

    @Test
    void removingFourthOperationFromCurrentContractIsDetected() throws Exception {
        JsonNode pinned = loadPinnedUni2820();
        ObjectNode mutated = loadCurrent().deepCopy();
        ((ObjectNode) mutated.path("paths").path("/api/v1/me/orders")).remove("get");

        List<String> changes = findBreakingChanges(pinned, mutated);
        assertThat(changes).contains("missing operation: get /api/v1/me/orders");
        assertThat(INTENTIONAL_REMOVALS).doesNotContain("missing operation: get /api/v1/me/orders");
    }

    @Test
    void removedSchemasHaveNoRemainingRefsInCurrentContract() throws Exception {
        String missingSchemaPrefix = "components.schemas: missing schema ";
        List<String> removedSchemas = INTENTIONAL_REMOVALS.stream()
                .filter(entry -> entry.startsWith(missingSchemaPrefix))
                .map(entry -> entry.substring(missingSchemaPrefix.length()))
                .toList();
        assertThat(removedSchemas).isNotEmpty();

        JsonNode current = loadCurrent();
        JsonNode schemas = current.path("components").path("schemas");
        Set<String> allRefs = new LinkedHashSet<>();
        collectRefs(current, allRefs);

        for (String schemaName : removedSchemas) {
            assertThat(schemas.has(schemaName))
                    .as("Removed schema %s must not exist in components.schemas", schemaName)
                    .isFalse();
            assertThat(allRefs)
                    .as("Removed schema %s must have no remaining $ref in current contract", schemaName)
                    .doesNotContain("#/components/schemas/" + schemaName);
        }
    }

    private static void collectRefs(JsonNode node, Set<String> refs) {
        if (node.isObject()) {
            JsonNode ref = node.get("$ref");
            if (ref != null && ref.isTextual()) {
                refs.add(ref.asText());
            }
            node.properties().forEach(entry -> collectRefs(entry.getValue(), refs));
        } else if (node.isArray()) {
            for (JsonNode item : node) {
                collectRefs(item, refs);
            }
        }
    }

    @Test
    void currentMobileContractIsBackwardCompatibleWithPinnedUni2820AndExposesTsaOptionalFields() throws Exception {
        JsonNode pinned = loadPinnedUni2820();
        JsonNode current = loadCurrent();

        assertThat(pinned.path("paths").size()).isPositive();
        assertThat(pinned.path("components").path("schemas").size()).isPositive();
        assertThat(findBreakingChanges(pinned, current)).containsExactlyInAnyOrderElementsOf(INTENTIONAL_REMOVALS);

        JsonNode currSchemas = current.path("components").path("schemas");
        assertOptionalProperty(currSchemas, "StartAttemptResponse", "shortage");
        assertOptionalProperty(currSchemas, "AttemptStateResponse", "shortage");
        assertOptionalProperty(currSchemas, "AttemptPrepareResponse", "scoringPresentation");
        assertOptionalProperty(currSchemas, "AttemptStateResponse", "scoringPresentation");
        assertOptionalProperty(currSchemas, "AttemptResultResponse", "scoringPresentation");
        assertOptionalProperty(currSchemas, "AttemptReviewResponse", "scoringPresentation");
        assertOptionalProperty(currSchemas, "ProductCard", "maxPoints");
        assertOptionalProperty(currSchemas, "ProductCard", "parts");
        assertOptionalProperty(currSchemas, "OrderSummary", "lineCount");
        assertOptionalProperty(currSchemas, "OrderDetail", "lines");

        assertThat(currSchemas.path("OrderLineView").isObject()).isTrue();
        assertThat(currSchemas.path("OrderLineUnitGroupView").isObject()).isTrue();

        JsonNode pinnedSchemas = pinned.path("components").path("schemas");
        JsonNode pinnedCardProps = pinnedSchemas.path("ProductCard").path("properties");
        assertThat(pinnedCardProps.has("maxPoints")).isFalse();
        assertThat(pinnedCardProps.has("parts")).isFalse();
        assertThat(pinnedSchemas.path("OrderSummary").path("properties").has("lineCount")).isFalse();
        assertThat(pinnedSchemas.path("OrderDetail").path("properties").has("lines")).isFalse();
        assertThat(pinnedSchemas.has("OrderLineView")).isFalse();
        assertThat(pinnedSchemas.has("OrderLineUnitGroupView")).isFalse();
    }

    private static void assertOptionalProperty(JsonNode schemas, String schemaName, String propertyName) {
        JsonNode schema = schemas.path(schemaName);
        assertThat(schema.isObject()).as("schema %s must exist", schemaName).isTrue();
        assertThat(schema.path("properties").has(propertyName))
                .as("%s.properties.%s must exist", schemaName, propertyName)
                .isTrue();
        List<String> required = new ArrayList<>();
        schema.path("required").forEach(item -> required.add(item.asText()));
        assertThat(required)
                .as("%s.required must not include optional property %s", schemaName, propertyName)
                .doesNotContain(propertyName);
    }

    static List<String> findBreakingChanges(JsonNode baseline, JsonNode current) {
        List<String> issues = new ArrayList<>();
        comparePaths(baseline.path("paths"), current.path("paths"), issues);
        compareNamedSchemas(
                baseline.path("components").path("schemas"),
                current.path("components").path("schemas"),
                issues);
        return issues;
    }

    private static void comparePaths(JsonNode basePaths, JsonNode currPaths, List<String> issues) {
        for (Map.Entry<String, JsonNode> pathEntry : basePaths.properties()) {
            String path = pathEntry.getKey();
            JsonNode basePathItem = pathEntry.getValue();
            JsonNode currPathItem = currPaths.get(path);
            if (currPathItem == null || !currPathItem.isObject()) {
                issues.add("missing path: " + path);
                continue;
            }
            for (Map.Entry<String, JsonNode> opEntry : basePathItem.properties()) {
                String method = opEntry.getKey();
                if (!HTTP_METHODS.contains(method)) {
                    continue;
                }
                JsonNode currOp = currPathItem.get(method);
                if (currOp == null || !currOp.isObject()) {
                    issues.add("missing operation: " + method + " " + path);
                    continue;
                }
                String opLoc = "paths." + path + "." + method;
                compareParameters(opLoc, opEntry.getValue().path("parameters"), currOp.path("parameters"), issues);
                compareMediaContent(
                        opLoc + ".requestBody",
                        opEntry.getValue().path("requestBody").path("content"),
                        currOp.path("requestBody").path("content"),
                        issues);
                compareResponses(opLoc, opEntry.getValue().path("responses"), currOp.path("responses"), issues);
            }
        }
    }

    private static void compareParameters(
            String opLoc, JsonNode baseParams, JsonNode currParams, List<String> issues) {
        if (!baseParams.isArray()) {
            return;
        }
        Map<String, JsonNode> currByKey = new LinkedHashMap<>();
        if (currParams.isArray()) {
            for (JsonNode p : currParams) {
                currByKey.put(p.path("in").asText() + ":" + p.path("name").asText(), p);
            }
        }
        for (JsonNode baseParam : baseParams) {
            String key = baseParam.path("in").asText() + ":" + baseParam.path("name").asText();
            JsonNode currParam = currByKey.get(key);
            if (currParam == null) {
                issues.add(opLoc + ".parameters: missing parameter " + key);
                continue;
            }
            if (!baseParam.path("required").asBoolean(false) && currParam.path("required").asBoolean(false)) {
                issues.add(opLoc + ".parameters." + key + ": became required");
            }
            if (baseParam.has("schema")) {
                compareSchema(opLoc + ".parameters." + key + ".schema",
                        baseParam.get("schema"), currParam.get("schema"), issues);
            }
        }
    }

    private static void compareResponses(
            String opLoc, JsonNode baseResponses, JsonNode currResponses, List<String> issues) {
        for (Map.Entry<String, JsonNode> respEntry : baseResponses.properties()) {
            String statusCode = respEntry.getKey();
            JsonNode currResp = currResponses.get(statusCode);
            if (currResp == null || !currResp.isObject()) {
                // P-16 / O-35 (UNI-3223): đã gỡ handler 501 chết ở GlobalExceptionHandler;
                // app chưa từng dựa vào 501 (O-48).
                if ("501".equals(statusCode)) {
                    continue;
                }
                issues.add(opLoc + ".responses: missing status " + statusCode);
                continue;
            }
            compareMediaContent(
                    opLoc + ".responses." + statusCode,
                    respEntry.getValue().path("content"),
                    currResp.path("content"),
                    issues);
        }
    }

    private static void compareMediaContent(
            String loc, JsonNode baseContent, JsonNode currContent, List<String> issues) {
        if (!baseContent.isObject()) {
            return;
        }
        for (Map.Entry<String, JsonNode> mediaEntry : baseContent.properties()) {
            String mediaType = mediaEntry.getKey();
            JsonNode currMedia = currContent.get(mediaType);
            if (currMedia == null || !currMedia.isObject()) {
                issues.add(loc + ".content: missing media type " + mediaType);
                continue;
            }
            if (mediaEntry.getValue().has("schema")) {
                compareSchema(loc + ".content." + mediaType + ".schema",
                        mediaEntry.getValue().get("schema"), currMedia.get("schema"), issues);
            }
        }
    }

    private static void compareNamedSchemas(JsonNode baseSchemas, JsonNode currSchemas, List<String> issues) {
        for (Map.Entry<String, JsonNode> entry : baseSchemas.properties()) {
            String schemaName = entry.getKey();
            JsonNode currSchema = currSchemas.get(schemaName);
            if (currSchema == null || !currSchema.isObject()) {
                issues.add("components.schemas: missing schema " + schemaName);
                continue;
            }
            compareSchema("components.schemas." + schemaName, entry.getValue(), currSchema, issues);
        }
    }

    private static void compareSchema(String loc, JsonNode base, JsonNode curr, List<String> issues) {
        if (curr == null || curr.isMissingNode() || curr.isNull()) {
            issues.add(loc + ": schema removed");
            return;
        }
        if (base.has("type") && !Objects.equals(base.get("type"), curr.get("type"))) {
            issues.add(loc + ": type changed from " + base.get("type") + " to " + curr.get("type"));
        }
        if (base.has("format") && !Objects.equals(base.get("format"), curr.get("format"))) {
            issues.add(loc + ": format changed from " + base.get("format") + " to " + curr.get("format"));
        }
        if (base.has("$ref") && !Objects.equals(base.get("$ref"), curr.get("$ref"))) {
            issues.add(loc + ": $ref changed from " + base.get("$ref") + " to " + curr.get("$ref"));
        }

        compareRequired(loc, base.get("required"), curr.get("required"), issues);
        compareEnum(loc, base.get("enum"), curr.get("enum"), issues);

        JsonNode baseProps = base.get("properties");
        if (baseProps != null && baseProps.isObject()) {
            JsonNode currProps = curr.get("properties");
            if (currProps == null || !currProps.isObject()) {
                issues.add(loc + ": properties object missing");
            } else {
                for (Map.Entry<String, JsonNode> prop : baseProps.properties()) {
                    String propName = prop.getKey();
                    JsonNode currProp = currProps.get(propName);
                    if (currProp == null || currProp.isMissingNode()) {
                        issues.add(loc + ".properties: missing property " + propName);
                    } else {
                        compareSchema(loc + ".properties." + propName, prop.getValue(), currProp, issues);
                    }
                }
            }
        }

        if (base.has("items")) {
            compareSchema(loc + ".items", base.get("items"), curr.get("items"), issues);
        }
        if (base.has("additionalProperties") && base.get("additionalProperties").isObject()) {
            compareSchema(loc + ".additionalProperties",
                    base.get("additionalProperties"), curr.get("additionalProperties"), issues);
        }
        for (String combinator : List.of("allOf", "oneOf", "anyOf")) {
            JsonNode baseComb = base.get(combinator);
            if (baseComb != null && baseComb.isArray()) {
                JsonNode currComb = curr.get(combinator);
                if (currComb == null || !currComb.isArray() || currComb.size() != baseComb.size()) {
                    issues.add(loc + "." + combinator + ": structure changed");
                } else {
                    for (int i = 0; i < baseComb.size(); i++) {
                        compareSchema(loc + "." + combinator + "[" + i + "]",
                                baseComb.get(i), currComb.get(i), issues);
                    }
                }
            }
        }
    }

    private static void compareRequired(String loc, JsonNode baseRequired, JsonNode currRequired, List<String> issues) {
        if (currRequired == null || !currRequired.isArray()) {
            return;
        }
        Set<String> allowed = new LinkedHashSet<>();
        if (baseRequired != null && baseRequired.isArray()) {
            baseRequired.forEach(item -> allowed.add(item.asText()));
        }
        for (JsonNode item : currRequired) {
            String field = item.asText();
            if (!allowed.contains(field)) {
                issues.add(loc + ".required: added field " + field);
            }
        }
    }

    private static void compareEnum(String loc, JsonNode baseEnum, JsonNode currEnum, List<String> issues) {
        if (baseEnum == null) {
            if (currEnum != null) {
                issues.add(loc + ".enum: added enum constraint");
            }
            return;
        }
        if (currEnum == null || !currEnum.isArray()) {
            issues.add(loc + ".enum: removed enum constraint");
            return;
        }
        Set<JsonNode> baseValues = new LinkedHashSet<>();
        baseEnum.forEach(baseValues::add);
        for (JsonNode value : currEnum) {
            if (!baseValues.contains(value)) {
                issues.add(loc + ".enum: added enum value " + value.asText());
            }
        }
    }

    private JsonNode loadBaseline() throws IOException {
        ClassPathResource resource = new ClassPathResource("baseline/openapi-mobile.json");
        try (InputStream in = resource.getInputStream()) {
            return mapper.readTree(in);
        }
    }

    private JsonNode loadCurrent() throws IOException {
        Path contractPath = resolveWorkspaceFile(Path.of("contracts", "mobile", "openapi-mobile.json"));
        return mapper.readTree(Files.readString(contractPath, StandardCharsets.UTF_8));
    }

    private JsonNode loadPinnedUni2820() throws IOException {
        Path pinnedPath = resolveWorkspaceFile(
                Path.of("contracts", "mobile", "pinned", "uni-2820", "openapi-mobile.json"));
        return mapper.readTree(Files.readString(pinnedPath, StandardCharsets.UTF_8));
    }

    private static Path resolveWorkspaceFile(Path relativeFromRepoRoot) {
        Path current = Path.of("").toAbsolutePath();
        while (current != null) {
            Path candidate = current.resolve(relativeFromRepoRoot);
            if (Files.isRegularFile(candidate)) {
                return candidate;
            }
            current = current.getParent();
        }
        throw new IllegalStateException(
                "Could not locate " + relativeFromRepoRoot + " from " + Path.of("").toAbsolutePath());
    }
}
