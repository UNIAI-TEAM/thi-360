package vn.unicom.thi360.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRepository;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.security.SecurityProperties;

class CartContractIT extends AbstractIntegrationTest {

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private CatalogLookup catalogLookup;
    @Autowired private PromotionRepository promotionRepository;
    @Autowired private SecurityProperties securityProperties;

    private CommerceTestFixtures fixtures;

    @BeforeEach
    void setUp() {
        fixtures = new CommerceTestFixtures(jdbc, mapper, catalogLookup, promotionRepository, testSecuritySupport);
    }

    @AfterEach
    void tearDown() {
        fixtures.cleanup();
    }

    @Test
    void openApiHasCartSchemas() throws Exception {
        String rawJson = mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8);

        JsonNode liveRoot = mapper.readTree(rawJson);
        assertCartOpenApiContract(liveRoot);

        Path exportedOpenApi = Path.of("target", "openapi.json");
        if (Files.exists(exportedOpenApi)) {
            JsonNode exportedRoot = mapper.readTree(Files.readString(exportedOpenApi, StandardCharsets.UTF_8));
            assertCartOpenApiContract(exportedRoot);
        }

        Path schemaDts = Path.of("..", "packages", "api-client", "src", "schema.d.ts");
        assertThat(Files.exists(schemaDts)).as("schema.d.ts exists").isTrue();
        String generatedTypes = Files.readString(schemaDts, StandardCharsets.UTF_8);
        for (String schemaName : List.of(
                "CartQuote:",
                "CartQuoteRequest:",
                "LineReturnView:",
                "LineReturnQuote:",
                "CreateLineReturnRequest:",
                "PromotionCartPreviewRequest:")) {
            assertThat(generatedTypes).as("schema.d.ts contains %s", schemaName).contains(schemaName);
        }
    }

    @Test
    void permissions() throws Exception {
        var learner = fixtures.createLearner(true, "vi");
        String adminOrigin = securityProperties.adminOrigins().getFirst();
        UUID lineId = UUID.randomUUID();
        UUID returnId = UUID.randomUUID();
        UUID promotionId = UUID.randomUUID();
        UUID productId = UUID.randomUUID();

        String cartQuoteBody = mapper.writeValueAsString(Map.of(
                "lines", List.of(Map.of("code", "HSA-01", "quantity", 1))));
        String createReturnBody = mapper.writeValueAsString(Map.of(
                "units", 1,
                "reason", "Yeu cau tra lai don vi"));
        String actionBody = mapper.writeValueAsString(Map.of(
                "reason", "Ly do thao tac"));
        String cartPreviewBody = mapper.writeValueAsString(Map.of(
                "promotionId", promotionId,
                "lines", List.of(Map.of("productType", "EXAM", "productId", productId, "quantity", 1))));

        mockMvc.perform(post("/api/v1/me/cart-quote")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(cartQuoteBody))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/me/cart-quote")
                        .with(asUser(UUID.randomUUID(), "order-viewer", Permissions.ORDER_VIEW))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(cartQuoteBody))
                .andExpect(status().isForbidden());
        int learnerCartQuoteStatus = mockMvc.perform(post("/api/v1/me/cart-quote")
                        .with(fixtures.asLearner(learner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(cartQuoteBody))
                .andReturn().getResponse().getStatus();
        assertThat(learnerCartQuoteStatus).as("learner cart-quote status").isNotIn(401, 403);

        String returnQuotePath = "/api/v1/admin/orders/DH-CONTRACT-01/lines/" + lineId + "/return-quote?units=1";
        assertAdminPermissionMatrix(
                () -> get(returnQuotePath),
                learner,
                Permissions.ORDER_VIEW,
                Permissions.PROMOTION_VIEW,
                adminOrigin);

        String createReturnPath = "/api/v1/admin/orders/DH-CONTRACT-01/lines/" + lineId + "/returns";
        assertAdminPermissionMatrix(
                () -> post(createReturnPath)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createReturnBody),
                learner,
                Permissions.ORDER_REFUND,
                Permissions.ORDER_VIEW,
                adminOrigin);

        String cancelReturnPath = "/api/v1/admin/line-returns/" + returnId + "/cancel";
        assertAdminPermissionMatrix(
                () -> post(cancelReturnPath)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(actionBody),
                learner,
                Permissions.ORDER_REFUND,
                Permissions.ORDER_VIEW,
                adminOrigin);

        String restoreReturnPath = "/api/v1/admin/line-returns/" + returnId + "/restore-attempts";
        assertAdminPermissionMatrix(
                () -> post(restoreReturnPath)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(actionBody),
                learner,
                Permissions.ORDER_REFUND,
                Permissions.ORDER_VIEW,
                adminOrigin);

        assertAdminPermissionMatrix(
                () -> post("/api/v1/admin/promotions/cart-preview")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(cartPreviewBody),
                learner,
                Permissions.PROMOTION_VIEW,
                Permissions.ORDER_VIEW,
                adminOrigin);
    }

    private void assertAdminPermissionMatrix(
            java.util.function.Supplier<MockHttpServletRequestBuilder> requestFactory,
            CommerceTestFixtures.LearnerAccount learner,
            String requiredPermission,
            String wrongPermission,
            String adminOrigin) throws Exception {
        mockMvc.perform(requestFactory.get().header(HttpHeaders.ORIGIN, adminOrigin))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(requestFactory.get()
                        .with(fixtures.asLearner(learner))
                        .header(HttpHeaders.ORIGIN, adminOrigin))
                .andExpect(status().isForbidden());

        mockMvc.perform(requestFactory.get()
                        .with(asUser(UUID.randomUUID(), "missing-perm-admin", wrongPermission))
                        .header(HttpHeaders.ORIGIN, adminOrigin))
                .andExpect(status().isForbidden());

        int grantedStatus = mockMvc.perform(requestFactory.get()
                        .with(asUser(UUID.randomUUID(), "granted-admin", requiredPermission))
                        .header(HttpHeaders.ORIGIN, adminOrigin))
                .andReturn().getResponse().getStatus();
        assertThat(grantedStatus).as("granted %s status", requiredPermission).isNotIn(401, 403);

        int platformAdminStatus = mockMvc.perform(requestFactory.get()
                        .with(asPlatformAdmin())
                        .header(HttpHeaders.ORIGIN, adminOrigin))
                .andReturn().getResponse().getStatus();
        assertThat(platformAdminStatus).as("platform admin status").isNotIn(401, 403);
    }

    private static void assertCartOpenApiContract(JsonNode root) {
        JsonNode paths = root.path("paths");
        JsonNode schemas = root.path("components").path("schemas");

        JsonNode cartQuoteOp = paths.path("/api/v1/me/cart-quote").path("post");
        assertThat(cartQuoteOp.isObject()).isTrue();
        assertThat(cartQuoteOp.at("/requestBody/content/application~1json/schema/$ref").asText())
                .isEqualTo("#/components/schemas/CartQuoteRequest");
        assertThat(cartQuoteOp.at("/responses/200/content/application~1json/schema/$ref").asText())
                .isEqualTo("#/components/schemas/CartQuote");

        JsonNode returnQuoteOp = paths.path("/api/v1/admin/orders/{code}/lines/{lineId}/return-quote").path("get");
        assertThat(returnQuoteOp.isObject()).isTrue();
        assertThat(returnQuoteOp.at("/responses/200/content/application~1json/schema/$ref").asText())
                .isEqualTo("#/components/schemas/LineReturnQuote");

        JsonNode createReturnOp = paths.path("/api/v1/admin/orders/{code}/lines/{lineId}/returns").path("post");
        assertThat(createReturnOp.isObject()).isTrue();
        assertThat(createReturnOp.at("/requestBody/content/application~1json/schema/$ref").asText())
                .isEqualTo("#/components/schemas/CreateLineReturnRequest");
        assertThat(createReturnOp.at("/responses/201/content/application~1json/schema/$ref").asText())
                .isEqualTo("#/components/schemas/LineReturnView");

        JsonNode cancelReturnOp = paths.path("/api/v1/admin/line-returns/{id}/cancel").path("post");
        assertThat(cancelReturnOp.isObject()).isTrue();
        assertThat(cancelReturnOp.at("/requestBody/content/application~1json/schema/$ref").asText())
                .isEqualTo("#/components/schemas/LineReturnActionRequest");
        assertThat(cancelReturnOp.at("/responses/200/content/application~1json/schema/$ref").asText())
                .isEqualTo("#/components/schemas/LineReturnView");

        JsonNode restoreReturnOp = paths.path("/api/v1/admin/line-returns/{id}/restore-attempts").path("post");
        assertThat(restoreReturnOp.isObject()).isTrue();
        assertThat(restoreReturnOp.at("/requestBody/content/application~1json/schema/$ref").asText())
                .isEqualTo("#/components/schemas/LineReturnActionRequest");
        assertThat(restoreReturnOp.at("/responses/200/content/application~1json/schema/$ref").asText())
                .isEqualTo("#/components/schemas/LineReturnView");

        JsonNode cartPreviewOp = paths.path("/api/v1/admin/promotions/cart-preview").path("post");
        assertThat(cartPreviewOp.isObject()).isTrue();
        assertThat(cartPreviewOp.at("/requestBody/content/application~1json/schema/$ref").asText())
                .isEqualTo("#/components/schemas/PromotionCartPreviewRequest");
        assertThat(cartPreviewOp.at("/responses/200/content/application~1json/schema/$ref").asText())
                .isEqualTo("#/components/schemas/CartQuote");

        assertSchemaFields(schemas, "CartQuoteRequest", "lines", "voucherCode");
        assertSchemaFields(schemas, "CartLineRequest", "code", "quantity");
        assertSchemaFields(schemas, "CartQuote", "lines", "voucher", "totals", "purchasable", "quoteFingerprint");
        assertSchemaFields(schemas, "CartQuoteLine",
                "position", "code", "productType", "productName", "versionNo",
                "quantity", "attemptsPerUnit", "status", "units", "groups", "lineTotalVnd");
        assertThat(schemas.path("CartQuoteLine").path("properties").path("status").path("enum"))
                .extracting(JsonNode::asText)
                .containsExactlyInAnyOrder("AVAILABLE", "UNAVAILABLE");
        assertSchemaFields(schemas, "CartQuoteUnit",
                "ordinal", "listPriceVnd", "promotion", "voucherShareVnd", "amountDueVnd");
        assertSchemaFields(schemas, "CartQuoteUnitPromotion", "id", "name", "discountVnd");
        assertSchemaFields(schemas, "CartQuoteGroup",
                "count", "listPriceVnd", "promotionId", "priceAfterPromotionVnd");
        assertSchemaFields(schemas, "CartQuoteVoucher", "code", "state", "discountVnd", "shortfallVnd");
        assertThat(schemas.path("CartQuoteVoucher").path("properties").path("state").path("enum"))
                .extracting(JsonNode::asText)
                .containsExactlyInAnyOrder(
                        "APPLIED", "NOT_BETTER", "INVALID", "EXPIRED", "EXHAUSTED",
                        "USER_LIMIT", "NOT_APPLICABLE", "NOT_ELIGIBLE", "MIN_SUBTOTAL");
        assertSchemaFields(schemas, "CartQuoteTotals", "listVnd", "promotionVnd", "voucherVnd", "amountDueVnd");
        assertSchemaFields(schemas, "LineReturnQuote", "maxUnits", "ordinals", "amountVnd", "blockedBy");
        assertSchemaFields(schemas, "CreateLineReturnRequest", "units", "reason");
        assertSchemaFields(schemas, "LineReturnActionRequest", "reason");
        assertSchemaFields(schemas, "LineReturnView",
                "id", "lineId", "ordinals", "amountVnd", "state",
                "decisionId", "refundId", "createdAt", "attemptsRestoredAt");
        assertThat(schemas.path("LineReturnView").path("properties").path("state").path("enum"))
                .extracting(JsonNode::asText)
                .containsExactlyInAnyOrder("PROCESSING", "WAITING_MANUAL", "COMPLETED", "CANCELLED", "REVERSED");
        assertSchemaFields(schemas, "PromotionCartPreviewRequest", "promotionId", "lines");
        assertSchemaFields(schemas, "PromotionCartPreviewLine", "productType", "productId", "quantity");
    }

    private static void assertSchemaFields(JsonNode schemas, String schemaName, String... expectedFields) {
        JsonNode props = schemas.path(schemaName).path("properties");
        assertThat(props.isObject()).as("schema %s exists", schemaName).isTrue();
        for (String field : expectedFields) {
            assertThat(props.has(field)).as("%s.%s exists", schemaName, field).isTrue();
        }
    }
}
