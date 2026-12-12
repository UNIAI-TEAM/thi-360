package vn.unicom.thi360.mobilecontract;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.bundle.api.BundleDetailResponse;
import vn.unicom.thi360.commerce.bundle.api.BundleRevisionRequest;
import vn.unicom.thi360.commerce.bundle.api.CreateBundleRequest;
import vn.unicom.thi360.commerce.bundle.application.BundleAdminService;
import vn.unicom.thi360.commerce.order.domain.OrderState;
import vn.unicom.thi360.commerce.order.domain.PaymentMethod;
import vn.unicom.thi360.commerce.payment.domain.PaymentState;
import vn.unicom.thi360.commerce.payment.gateway.MockVnpayGateway;
import vn.unicom.thi360.commerce.payment.gateway.VnpaySigner;
import vn.unicom.thi360.commerce.pricing.cart.api.CartLineRequest;
import vn.unicom.thi360.commerce.promotion.domain.DiscountType;
import vn.unicom.thi360.commerce.promotion.domain.PromotionAudienceType;
import vn.unicom.thi360.commerce.promotion.domain.PromotionScope;
import vn.unicom.thi360.commerce.promotion.domain.PromotionScopeItem;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRepository;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionScopeItemRepository;
import vn.unicom.thi360.commerce.storefront.application.StorefrontProjectionService;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;
import vn.unicom.thi360.commerce.support.OrderRequestBodies;
import vn.unicom.thi360.exam.spi.PublishedExamPort;
import vn.unicom.thi360.identity.spi.UserDirectory;
import vn.unicom.thi360.shared.ids.Ids;
import vn.unicom.thi360.shared.security.Access;
import vn.unicom.thi360.shared.security.CurrentUser;
import vn.unicom.thi360.shared.security.CurrentUserAuthenticationToken;
import vn.unicom.thi360.shared.security.PermissionSet;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.support.PublishedExamSetSupport;

public class MobileCommerceFixturesIT extends AbstractIntegrationTest {

    private static final String DS_MATH_CODE = "DS-SP2E-MATH-2026";
    private static final String DS_VAN_CODE = "DS-SP2E-VAN-OLD";
    private static final String MIXED_BENEFITS_NOTE =
            "Quyền lợi khác nhau theo sản phẩm, xem chi tiết trên web";

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        PublishedExamSetSupport.useDatabase(registry, POSTGRES);
    }

    public static final class Fixtures {
        public static final Set<String> SET = Set.of(
                "api/orders-list-200.json",
                "api/orders-list-200-empty.json",
                "api/orders-list-200-multi-line.json",
                "api/orders-detail-200-pending-payment.json",
                "api/orders-detail-200-paid.json",
                "api/orders-detail-200-fulfilled.json",
                "api/orders-detail-200-multi-line.json",
                "api/orders-detail-200-multi-line-mixed.json",
                "api/orders-detail-200-replaced.json",
                "api/orders-detail-200-expired.json",
                "api/orders-detail-200-cancelled.json",
                "api/orders-detail-200-refunded.json",
                "api/orders-detail-200-payment-failed.json",
                "api/orders-detail-200-free-voucher.json",
                "api/orders-detail-200-duplicate-payment.json",
                "api/orders-detail-404-order-not-found.json",
                "api/orders-cancel-200.json",
                "api/orders-cancel-200-multi-line.json",
                "api/orders-cancel-409-order-not-pending.json",
                "api/vnpay-return-200-succeeded.json",
                "api/vnpay-return-200-failed.json",
                "api/vnpay-return-200-pending.json",
                "api/vnpay-return-404-order-not-found.json",
                "api/vnpay-return-422-vnpay-signature-invalid.json");

        private Fixtures() {}
    }

    public static final Set<String> FIXTURES = Fixtures.SET;

    private static final Set<String> ORDER_DYNAMIC = Set.of(
            "id",
            "code",
            "userId",
            "buyerUsername",
            "buyerFullName",
            "paymentUrl",
            "txnRef",
            "productCode",
            "productName",
            "examId",
            "examCode",
            "examName",
            "bundleId",
            "promotionId",
            "voucherId",
            "voucherCode",
            "replacedByOrderId",
            "replacedByOrderCode",
            "expiresAt",
            "paidAt",
            "fulfilledAt",
            "cancelledAt",
            "refundedAt",
            "createdAt",
            "updatedAt",
            "at",
            "vnpCreateDate",
            "vnpExpireDate",
            "vnpTransactionNo",
            "$.history[*].reason",
            "$.order.history[*].reason");

    @Autowired private ApplicationContext context;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private CatalogLookup catalogLookup;
    @Autowired private PromotionRepository promotionRepository;
    @Autowired private PromotionScopeItemRepository promotionScopeItemRepository;
    @Autowired private PublishedExamPort publishedExamPort;
    @Autowired private StorefrontProjectionService storefrontProjectionService;
    @Autowired private BundleAdminService bundleAdminService;
    @Autowired private UserDirectory userDirectory;

    private CommerceTestFixtures fixtures;
    private MobileFixtureCertifier certifier;
    private UUID createdBundleId;
    private boolean projectedMathHere;
    private UUID projectedMathExamId;

    @BeforeEach
    void setUp() {
        fixtures = new CommerceTestFixtures(jdbc, objectMapper, catalogLookup, promotionRepository, testSecuritySupport);
        certifier = new MobileFixtureCertifier(objectMapper);
        createdBundleId = null;
        projectedMathHere = false;
        projectedMathExamId = null;
    }

    @AfterEach
    void tearDown() {
        fixtures.cleanup();
        if (createdBundleId != null) {
            jdbc.update("DELETE FROM commerce.storefront_product WHERE bundle_id = ?", createdBundleId);
            jdbc.update("DELETE FROM commerce.bundle_version WHERE bundle_id = ?", createdBundleId);
            jdbc.update("DELETE FROM commerce.bundle_item WHERE bundle_id = ?", createdBundleId);
            jdbc.update("DELETE FROM commerce.bundle WHERE id = ?", createdBundleId);
        }
        if (projectedMathHere && projectedMathExamId != null) {
            jdbc.update("DELETE FROM commerce.storefront_product WHERE exam_id = ?", projectedMathExamId);
        }
    }

    @Test
    void allCommerceContractFixturesMatchLiveResponses() throws Exception {
        certifyOrderListDetailCancelFixtures();
        certifyMultiLineOrderFixtures();
        certifyVnpayReturnFixtures();
        certifier.assertCertifiedExactly(FIXTURES);
    }

    private void certifyOrderListDetailCancelFixtures() throws Exception {
        var buyer = fixtures.createLearner();
        var emptyBuyer = fixtures.createLearner();
        var freeBuyer = fixtures.createLearner();

        var product = fixtures.insertOnSaleProduct("HSA", 200_000L, 3);
        var freeVoucher = fixtures.createVoucher(
                "FREE", DiscountType.PERCENT, 100L, null, 10, 2, false, PromotionScope.ALL, PromotionAudienceType.ALL);

        Map<String, Object> redirectReq = OrderRequestBodies.plainSingle(
                product.code(), 1, 200_000L, buyer.id());
        MvcResult createRedirect = postOrder(buyer, "ord-redir-" + UUID.randomUUID(), redirectReq);
        JsonNode createdOrder = objectMapper.readTree(createRedirect.getResponse().getContentAsString()).path("order");
        String pendingOrderCode = createdOrder.path("code").asText();

        postOrder(buyer, "ord-reuse-" + UUID.randomUUID(), redirectReq);

        Map<String, Object> freeReq = OrderRequestBodies.quotedSingle(
                mockMvc, objectMapper, fixtures.asLearner(freeBuyer), freeBuyer.id(), product.code(), freeVoucher.getCode(), 0L);
        MvcResult createFulfilled = postOrder(freeBuyer, "ord-free-ok-" + UUID.randomUUID(), freeReq);
        String freeFulfilledCode = objectMapper.readTree(createFulfilled.getResponse().getContentAsString())
                .path("order").path("code").asText();

        certifier.certify("api/orders-list-200.json", 200,
                mockMvc.perform(get("/api/v1/me/orders").with(fixtures.asLearner(buyer))).andReturn(),
                ORDER_DYNAMIC);
        certifier.certify("api/orders-list-200-empty.json", 200,
                mockMvc.perform(get("/api/v1/me/orders").with(fixtures.asLearner(emptyBuyer))).andReturn(),
                Set.of());

        certifier.certify("api/orders-detail-200-pending-payment.json", 200,
                mockMvc.perform(get("/api/v1/me/orders/" + pendingOrderCode).with(fixtures.asLearner(buyer))).andReturn(),
                ORDER_DYNAMIC);

        certifier.certify("api/orders-detail-200-free-voucher.json", 200,
                mockMvc.perform(get("/api/v1/me/orders/" + freeFulfilledCode).with(fixtures.asLearner(freeBuyer))).andReturn(),
                ORDER_DYNAMIC);

        var detailBuyer = fixtures.createLearner();
        Instant now = Instant.now();

        var paidOrder = fixtures.insertStubOrder(
                detailBuyer, product, OrderState.PAID, PaymentMethod.VNPAY, 200_000L, now.plusSeconds(900), now);
        fixtures.insertStubPayment(paidOrder, 1, 200_000L, PaymentState.SUCCEEDED);
        certifier.certify("api/orders-detail-200-paid.json", 200,
                mockMvc.perform(get("/api/v1/me/orders/" + paidOrder.code()).with(fixtures.asLearner(detailBuyer))).andReturn(),
                ORDER_DYNAMIC);

        var fulfilledOrder = fixtures.insertStubOrder(
                detailBuyer, product, OrderState.FULFILLED, PaymentMethod.VNPAY, 200_000L, now.plusSeconds(900), now);
        jdbc.update("UPDATE commerce.purchase_order SET fulfilled_at = now() WHERE id = ?", fulfilledOrder.id());
        fixtures.insertStubPayment(fulfilledOrder, 1, 200_000L, PaymentState.SUCCEEDED);
        certifier.certify("api/orders-detail-200-fulfilled.json", 200,
                mockMvc.perform(get("/api/v1/me/orders/" + fulfilledOrder.code()).with(fixtures.asLearner(detailBuyer))).andReturn(),
                ORDER_DYNAMIC);

        var replacedOrder = fixtures.insertStubOrder(
                detailBuyer, product, OrderState.REPLACED, PaymentMethod.VNPAY, 200_000L, now.plusSeconds(900), null);
        jdbc.update("UPDATE commerce.purchase_order SET replaced_by_order_id = ? WHERE id = ?",
                fulfilledOrder.id(), replacedOrder.id());
        fixtures.insertStubPayment(replacedOrder, 1, 200_000L, PaymentState.CREATED);
        certifier.certify("api/orders-detail-200-replaced.json", 200,
                mockMvc.perform(get("/api/v1/me/orders/" + replacedOrder.code()).with(fixtures.asLearner(detailBuyer))).andReturn(),
                ORDER_DYNAMIC);

        var expiredOrder = fixtures.insertStubOrder(
                detailBuyer, product, OrderState.EXPIRED, PaymentMethod.VNPAY, 200_000L, now.minusSeconds(60), null);
        fixtures.insertStubPayment(expiredOrder, 1, 200_000L, PaymentState.CREATED);
        certifier.certify("api/orders-detail-200-expired.json", 200,
                mockMvc.perform(get("/api/v1/me/orders/" + expiredOrder.code()).with(fixtures.asLearner(detailBuyer))).andReturn(),
                ORDER_DYNAMIC);

        var cancelledOrder = fixtures.insertStubOrder(
                detailBuyer, product, OrderState.CANCELLED, PaymentMethod.VNPAY, 200_000L, now.plusSeconds(900), null);
        fixtures.insertStubPayment(cancelledOrder, 1, 200_000L, PaymentState.CREATED);
        certifier.certify("api/orders-detail-200-cancelled.json", 200,
                mockMvc.perform(get("/api/v1/me/orders/" + cancelledOrder.code()).with(fixtures.asLearner(detailBuyer))).andReturn(),
                ORDER_DYNAMIC);

        var refundedOrder = fixtures.insertStubOrder(
                detailBuyer, product, OrderState.REFUNDED, PaymentMethod.VNPAY, 200_000L, now.plusSeconds(900), now);
        jdbc.update("UPDATE commerce.purchase_order SET fulfilled_at = now() WHERE id = ?", refundedOrder.id());
        fixtures.insertStubPayment(refundedOrder, 1, 200_000L, PaymentState.SUCCEEDED);
        certifier.certify("api/orders-detail-200-refunded.json", 200,
                mockMvc.perform(get("/api/v1/me/orders/" + refundedOrder.code()).with(fixtures.asLearner(detailBuyer))).andReturn(),
                ORDER_DYNAMIC);

        var failedPayOrder = fixtures.insertStubOrder(
                detailBuyer, product, OrderState.PENDING_PAYMENT, PaymentMethod.VNPAY, 200_000L, now.plusSeconds(900), null);
        fixtures.insertStubPayment(failedPayOrder, 1, 200_000L, PaymentState.FAILED);
        certifier.certify("api/orders-detail-200-payment-failed.json", 200,
                mockMvc.perform(get("/api/v1/me/orders/" + failedPayOrder.code()).with(fixtures.asLearner(detailBuyer))).andReturn(),
                ORDER_DYNAMIC);

        var dupBuyer = fixtures.createLearner();
        var dupOrder = fixtures.insertStubOrder(
                dupBuyer, product, OrderState.FULFILLED, PaymentMethod.VNPAY, 200_000L, now.plusSeconds(900), now);
        jdbc.update("UPDATE commerce.purchase_order SET fulfilled_at = now() WHERE id = ?", dupOrder.id());
        fixtures.insertStubPayment(dupOrder, 1, 200_000L, PaymentState.SUCCEEDED);
        var dupPay2 = fixtures.insertStubPayment(dupOrder, 2, 200_000L, PaymentState.CREATED);
        callIpn(dupPay2.txnRef(), 200_000L, "93000991");
        certifier.certify("api/orders-detail-200-duplicate-payment.json", 200,
                mockMvc.perform(get("/api/v1/me/orders/" + dupOrder.code()).with(fixtures.asLearner(dupBuyer))).andReturn(),
                ORDER_DYNAMIC);

        certifier.certify("api/orders-detail-404-order-not-found.json", 404,
                mockMvc.perform(get("/api/v1/me/orders/DH999999ZZZZZZ").with(fixtures.asLearner(buyer))).andReturn(),
                Set.of("traceId"));

        mockMvc.perform(post("/api/v1/me/orders/" + pendingOrderCode + "/pay")
                        .with(fixtures.asLearner(buyer)))
                .andExpect(status().isOk());

        certifier.certify("api/orders-cancel-200.json", 200,
                mockMvc.perform(post("/api/v1/me/orders/" + pendingOrderCode + "/cancel")
                                .with(fixtures.asLearner(buyer)))
                        .andReturn(),
                ORDER_DYNAMIC);

        certifier.certify("api/orders-cancel-409-order-not-pending.json", 409,
                mockMvc.perform(post("/api/v1/me/orders/" + pendingOrderCode + "/cancel")
                                .with(fixtures.asLearner(buyer)))
                        .andReturn(),
                Set.of("traceId"));
    }

    private void certifyMultiLineOrderFixtures() throws Exception {
        var multiBuyer = fixtures.createLearner();
        var examA = fixtures.insertOnSaleProduct("HSA", 100_000L, 2, 1, List.of("OPT-A", "OPT-B"));
        var examB = fixtures.insertOnSaleProduct("QDA", 140_000L, 3, 1, List.of("OPT-B", "OPT-C"));
        var examC = fixtures.insertOnSaleProduct("HSA", 100_000L, 4, 1, List.of("OPT-B"));
        for (UUID examId : List.of(examA.examId(), examB.examId(), examC.examId())) {
            jdbc.update("""
                    UPDATE commerce.storefront_product
                    SET detail = jsonb_set(detail, '{benefits}', '{"aiExplanation":true,"strengthWeakness":true}'::jsonb)
                    WHERE exam_id = ?
                    """, examId);
        }

        Instant now = Instant.now();
        var autoA = fixtures.createAutoPromotion(
                "Mobile Multi Auto A " + UUID.randomUUID(), DiscountType.PERCENT, 20L, null,
                now.minus(1, ChronoUnit.HOURS), now.plus(1, ChronoUnit.DAYS), null, PromotionScope.EXAM);
        promotionScopeItemRepository.saveAndFlush(PromotionScopeItem.forExam(Ids.newId(), autoA.getId(), examA.examId()));

        var stackVoucher = fixtures.createVoucher(
                "CART40K", DiscountType.AMOUNT, 40_000L, null, 10, 2, true,
                PromotionScope.ALL, PromotionAudienceType.ALL);

        List<CartLineRequest> allAiCart = List.of(
                new CartLineRequest(examA.code(), 2),
                new CartLineRequest(examB.code(), 1),
                new CartLineRequest(examC.code(), 1));
        Map<String, Object> allAiReq = OrderRequestBodies.quotedCart(
                mockMvc, objectMapper, fixtures.asLearner(multiBuyer), multiBuyer.id(),
                allAiCart, stackVoucher.getCode(), 360_000L);
        MvcResult createAllAi = postOrder(multiBuyer, "ord-multi-ai-" + UUID.randomUUID(), allAiReq);
        String multiCode = objectMapper.readTree(createAllAi.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("order").path("code").asText();

        MvcResult multiListRes = mockMvc.perform(get("/api/v1/me/orders").with(fixtures.asLearner(multiBuyer)))
                .andReturn();
        JsonNode multiListJson = objectMapper.readTree(multiListRes.getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertThat(multiListJson.path("items").get(0).path("productName").asText()).isEqualTo(examA.name() + " +2");
        assertThat(multiListJson.path("items").get(0).path("lineCount").asInt()).isEqualTo(3);
        certifier.certify("api/orders-list-200-multi-line.json", 200, multiListRes, ORDER_DYNAMIC);

        MvcResult multiDetailRes = mockMvc.perform(get("/api/v1/me/orders/" + multiCode).with(fixtures.asLearner(multiBuyer)))
                .andReturn();
        JsonNode multiDetailJson = objectMapper.readTree(multiDetailRes.getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertThat(multiDetailJson.path("productName").asText()).isEqualTo(examA.name() + " +2");
        assertThat(multiDetailJson.path("lines")).hasSize(3);
        assertThat(multiDetailJson.path("benefits").path("aiExplanation").asBoolean()).isTrue();
        certifier.certify("api/orders-detail-200-multi-line.json", 200, multiDetailRes, ORDER_DYNAMIC);

        MvcResult multiCancelRes = mockMvc.perform(post("/api/v1/me/orders/" + multiCode + "/cancel")
                        .with(fixtures.asLearner(multiBuyer)))
                .andReturn();
        JsonNode multiCancelJson = objectMapper.readTree(multiCancelRes.getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertThat(multiCancelJson.path("state").asText()).isEqualTo("CANCELLED");
        assertThat(multiCancelJson.path("lines")).hasSize(3);
        certifier.certify("api/orders-cancel-200-multi-line.json", 200, multiCancelRes, ORDER_DYNAMIC);

        PublishedExamSetSupport.ensureBuilt(context);
        UUID mathExamId = examIdByCode(DS_MATH_CODE);
        UUID vanExamId = examIdByCode(DS_VAN_CODE);
        Integer mathProjected = jdbc.queryForObject(
                "SELECT COUNT(*) FROM commerce.storefront_product WHERE exam_id = ?", Integer.class, mathExamId);
        projectedMathHere = (mathProjected == null || mathProjected == 0);
        projectedMathExamId = mathExamId;
        if (projectedMathHere) {
            storefrontProjectionService.project(mathExamId);
        }

        String mixedBundleCode = publishBundleWithoutAi(List.of(mathExamId, vanExamId));
        var examD = fixtures.insertOnSaleProduct("HSA", 120_000L, 4, 1, List.of());
        jdbc.update("""
                UPDATE commerce.storefront_product
                SET detail = jsonb_set(detail, '{benefits}', '{"aiExplanation":true,"strengthWeakness":false}'::jsonb)
                WHERE exam_id = ?
                """, examD.examId());

        var mixedBuyer = fixtures.createLearner();
        List<CartLineRequest> mixedCart = List.of(
                new CartLineRequest(DS_MATH_CODE, 2),
                new CartLineRequest(mixedBundleCode, 1),
                new CartLineRequest(examD.code(), 1));
        Map<String, Object> mixedReq = OrderRequestBodies.quotedCart(
                mockMvc, objectMapper, fixtures.asLearner(mixedBuyer), mixedBuyer.id(),
                mixedCart, null, 378_000L);
        MvcResult createMixed = postOrder(mixedBuyer, "ord-multi-mix-" + UUID.randomUUID(), mixedReq);
        String mixedCode = objectMapper.readTree(createMixed.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("order").path("code").asText();

        MvcResult mixedDetailRes = mockMvc.perform(get("/api/v1/me/orders/" + mixedCode).with(fixtures.asLearner(mixedBuyer)))
                .andReturn();
        JsonNode mixedDetailJson = objectMapper.readTree(mixedDetailRes.getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertThat(mixedDetailJson.path("productName").asText()).endsWith(" +2");
        assertThat(mixedDetailJson.path("benefits").path("aiExplanation").asBoolean()).isFalse();
        assertThat(mixedDetailJson.path("benefits").path("note").asText()).isEqualTo(MIXED_BENEFITS_NOTE);
        JsonNode mixedItems = mixedDetailJson.path("items");
        assertThat(mixedItems).hasSize(4);
        assertThat(mixedItems.get(0).path("examId").asText()).isEqualTo(mathExamId.toString());
        assertThat(mixedItems.get(0).path("attemptsGranted").asInt()).isEqualTo(6);
        assertThat(mixedItems.get(0).path("benefits").path("aiExplanation").asBoolean()).isTrue();
        assertThat(mixedItems.get(1).path("examId").asText()).isEqualTo(mathExamId.toString());
        assertThat(mixedItems.get(1).path("attemptsGranted").asInt()).isEqualTo(2);
        assertThat(mixedItems.get(1).path("benefits").path("aiExplanation").asBoolean()).isFalse();
        certifier.certify("api/orders-detail-200-multi-line-mixed.json", 200, mixedDetailRes, ORDER_DYNAMIC);
    }

    private String publishBundleWithoutAi(List<UUID> examIds) {
        UUID sp2eKindId = catalogLookup.findActiveItem("EXAM", "SP2E").orElseThrow().id();
        UserDirectory.UserSummary actor = userDirectory.findActiveByUsername("sys.admin")
                .orElseThrow(() -> new IllegalStateException("Missing active devdata actor: sys.admin"));
        String bundleCode = "BDMIX" + UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase();

        SecurityContext previous = SecurityContextHolder.getContext();
        try {
            SecurityContext ctx = SecurityContextHolder.createEmptyContext();
            ctx.setAuthentication(new CurrentUserAuthenticationToken(
                    new CurrentUser(actor.id(), actor.username(), Realm.APP, Access.MANAGE, PermissionSet.all()),
                    null));
            SecurityContextHolder.setContext(ctx);
            BundleDetailResponse created = bundleAdminService.create(new CreateBundleRequest(
                    bundleCode,
                    "Bộ đề B không AI",
                    "Bộ đề thử nghiệm quyền lợi hỗn hợp",
                    "Bộ đề gồm 2 đề SP2E không kèm giải thích AI",
                    null,
                    sp2eKindId,
                    180_000L,
                    2,
                    false,
                    false,
                    null,
                    examIds));
            createdBundleId = created.id();
            bundleAdminService.publish(created.id(), new BundleRevisionRequest(created.revision()));
            return bundleCode;
        } finally {
            SecurityContextHolder.setContext(previous);
        }
    }

    private UUID examIdByCode(String code) {
        return publishedExamPort.listPublishedExamIds().stream()
                .map(id -> publishedExamPort.findServing(id).orElse(null))
                .filter(s -> s != null && s.version() != null && code.equals(s.version().code()))
                .map(PublishedExamPort.ServingExam::examId)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Missing DS exam: " + code));
    }

    private void certifyVnpayReturnFixtures() throws Exception {
        var buyer = fixtures.createLearner();
        var product = fixtures.insertOnSaleProduct("HSA", 200_000L, 3);
        var order = fixtures.insertStubOrder(
                buyer, product, OrderState.PENDING_PAYMENT, PaymentMethod.VNPAY,
                200_000L, Instant.now().plusSeconds(900), null);
        var payment = fixtures.insertStubPayment(order, 1, 200_000L, PaymentState.CREATED);

        certifier.certify("api/vnpay-return-200-succeeded.json", 200,
                getVnpayReturn(signedVnpayParams(payment.txnRef(), 200_000L, "00", "00")),
                Set.of("orderCode"));

        certifier.certify("api/vnpay-return-200-failed.json", 200,
                getVnpayReturn(signedVnpayParams(payment.txnRef(), 200_000L, "24", "02")),
                Set.of("orderCode"));

        certifier.certify("api/vnpay-return-200-pending.json", 200,
                getVnpayReturn(signedVnpayParams(payment.txnRef(), 200_000L, "99", "01")),
                Set.of("orderCode"));

        certifier.certify("api/vnpay-return-404-order-not-found.json", 404,
                getVnpayReturn(signedVnpayParams("DH999999ZZZZZZ01", 200_000L, "00", "00")),
                Set.of("traceId"));

        Map<String, String> tampered = new TreeMap<>(signedVnpayParams(payment.txnRef(), 200_000L, "00", "00"));
        tampered.put("vnp_Amount", "100");
        certifier.certify("api/vnpay-return-422-vnpay-signature-invalid.json", 422,
                getVnpayReturn(tampered),
                Set.of("traceId"));
    }

    private MvcResult postOrder(
            CommerceTestFixtures.LearnerAccount learner, String idempotencyKey, Map<String, Object> payload)
            throws Exception {
        return mockMvc.perform(post("/api/v1/me/orders")
                        .with(fixtures.asLearner(learner))
                        .header("Idempotency-Key", idempotencyKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(payload)))
                .andExpect(status().isCreated())
                .andReturn();
    }

    private MvcResult getVnpayReturn(Map<String, String> params) throws Exception {
        MockHttpServletRequestBuilder req = get("/api/v1/public/payments/vnpay/return");
        params.forEach(req::param);
        return mockMvc.perform(req).andReturn();
    }

    private void callIpn(String txnRef, long amountVnd, String txnNo) throws Exception {
        Map<String, String> params = new TreeMap<>();
        params.put("vnp_Amount", Long.toString(amountVnd * 100L));
        params.put("vnp_BankCode", "NCB");
        params.put("vnp_CardType", "ATM");
        params.put("vnp_OrderInfo", "Thanh toan don test");
        params.put("vnp_PayDate", "20261121100100");
        params.put("vnp_ResponseCode", "00");
        params.put("vnp_TmnCode", MockVnpayGateway.DEFAULT_MOCK_TMN_CODE);
        params.put("vnp_TransactionNo", txnNo);
        params.put("vnp_TransactionStatus", "00");
        params.put("vnp_TxnRef", txnRef);
        params.put("vnp_SecureHash", VnpaySigner.signPayParams(params, MockVnpayGateway.DEFAULT_MOCK_SECRET));
        MockHttpServletRequestBuilder req = get("/api/v1/public/payments/vnpay/ipn");
        params.forEach(req::param);
        mockMvc.perform(req).andExpect(status().isOk());
    }

    private static Map<String, String> signedVnpayParams(
            String txnRef, long amountVnd, String responseCode, String txnStatus) {
        Map<String, String> params = new TreeMap<>();
        params.put("vnp_Amount", Long.toString(amountVnd * 100L));
        params.put("vnp_BankCode", "NCB");
        params.put("vnp_CardType", "ATM");
        params.put("vnp_OrderInfo", "Thanh toan don test");
        params.put("vnp_PayDate", "20261121100100");
        params.put("vnp_ResponseCode", responseCode);
        params.put("vnp_TmnCode", MockVnpayGateway.DEFAULT_MOCK_TMN_CODE);
        params.put("vnp_TransactionNo", "92000001");
        params.put("vnp_TransactionStatus", txnStatus);
        params.put("vnp_TxnRef", txnRef);
        params.put("vnp_SecureHash", VnpaySigner.signPayParams(params, MockVnpayGateway.DEFAULT_MOCK_SECRET));
        return params;
    }
}
