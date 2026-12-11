package vn.unicom.thi360.commerce.order;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.promotion.domain.DiscountType;
import vn.unicom.thi360.commerce.promotion.domain.PromotionAudienceType;
import vn.unicom.thi360.commerce.promotion.domain.PromotionScope;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRepository;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;

/**
 * D-10 / R-5.6 (ĐT 29): mức tối thiểu VNPAY ({@code 10.000đ}) — đúng 10.000đ vẫn mở VNPAY; khuyến mãi tự động
 * không hạ dưới 10.000đ; voucher kéo còn 1..9.999đ nâng về mức sàn 10.000đ qua VNPAY (mã giảm phần chênh).
 */
@TestPropertySource(properties = "thi360.commerce.vnpay-min-amount=10000")
class OrderAmountBoundaryIT extends AbstractIntegrationTest {

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private CatalogLookup catalogLookup;
    @Autowired private PromotionRepository promotionRepository;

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
    void clampsAutoPromoAtMinAmountAndZeroesSubMinimumVoucherDueToFreeOrder() throws Exception {
        var buyer1 = fixtures.createLearner();
        var buyer2 = fixtures.createLearner();
        var buyer3 = fixtures.createLearner();

        // 1. Đúng ngưỡng 10_000đ -> đơn VNPAY.
        var minPriceProduct = fixtures.insertOnSaleProduct("HSA", 10_000L, 1);
        mockMvc.perform(post("/api/v1/me/orders")
                        .with(fixtures.asLearner(buyer1))
                        .header("Idempotency-Key", "min-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "code", minPriceProduct.code(),
                                "expectedAccountId", buyer1.id(),
                                "expectedVersionNo", 1,
                                "expectedAmountDue", 10_000L))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.next").value("REDIRECT"))
                .andExpect(jsonPath("$.order.paymentMethod").value("VNPAY"))
                .andExpect(jsonPath("$.order.amountDueVnd").value(10_000L));

        // 2. Sản phẩm 15_000đ kèm auto-promo giảm 8_000đ -> kẹp sàn ở 10_000đ, vẫn qua VNPAY.
        var promoProduct = fixtures.insertOnSaleProduct("QDA", 15_000L, 1);
        var autoPromo = fixtures.createAutoPromotion(
                "Floor Clamp", DiscountType.AMOUNT, 8_000L, null,
                Instant.now().minusSeconds(60), Instant.now().plusSeconds(3600),
                10, PromotionScope.ALL);
        mockMvc.perform(post("/api/v1/me/orders")
                        .with(fixtures.asLearner(buyer2))
                        .header("Idempotency-Key", "flr-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "code", promoProduct.code(),
                                "expectedAccountId", buyer2.id(),
                                "expectedVersionNo", 1,
                                "expectedAmountDue", 10_000L))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.next").value("REDIRECT"))
                .andExpect(jsonPath("$.order.amountDueVnd").value(10_000L));
        jdbc.update("UPDATE commerce.promotion SET status = 'STOPPED' WHERE id = ?", autoPromo.getId());

        // 3. D-10: Voucher giảm sản phẩm 15_000đ đi 5_001đ -> còn 9_999đ < 10_000đ -> nâng về sàn 10_000đ (mã giảm 5_000đ), qua VNPAY.
        var flooredProduct1 = fixtures.insertOnSaleProduct("BCA", 15_000L, 2);
        var subMinVoucher = fixtures.createVoucher(
                "SUBMIN", DiscountType.AMOUNT, 5_001L, null,
                5, 1, false, PromotionScope.ALL, PromotionAudienceType.ALL);
        mockMvc.perform(post("/api/v1/me/orders")
                        .with(fixtures.asLearner(buyer3))
                        .header("Idempotency-Key", "submin-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "code", flooredProduct1.code(),
                                "voucherCode", subMinVoucher.getCode(),
                                "expectedAccountId", buyer3.id(),
                                "expectedVersionNo", 1,
                                "expectedAmountDue", 10_000L))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.next").value("REDIRECT"))
                .andExpect(jsonPath("$.order.paymentMethod").value("VNPAY"))
                .andExpect(jsonPath("$.order.amountDueVnd").value(10_000L))
                .andExpect(jsonPath("$.order.voucherDiscountVnd").value(5_000L))
                .andExpect(jsonPath("$.order.state").value("PENDING_PAYMENT"));

        // 4. D-10: Voucher kéo còn đúng 1 VND < 10_000đ -> nâng về sàn 10_000đ (mã giảm 5_000đ), qua VNPAY.
        var buyer4 = fixtures.createLearner();
        var oneVndAfterVoucherProduct = fixtures.insertOnSaleProduct("SPT", 15_000L, 1);
        var toOneVndVoucher = fixtures.createVoucher(
                "TOONE", DiscountType.AMOUNT, 14_999L, null,
                5, 1, false, PromotionScope.ALL, PromotionAudienceType.ALL);
        mockMvc.perform(post("/api/v1/me/orders")
                        .with(fixtures.asLearner(buyer4))
                        .header("Idempotency-Key", "onefree-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "code", oneVndAfterVoucherProduct.code(),
                                "voucherCode", toOneVndVoucher.getCode(),
                                "expectedAccountId", buyer4.id(),
                                "expectedVersionNo", 1,
                                "expectedAmountDue", 10_000L))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.next").value("REDIRECT"))
                .andExpect(jsonPath("$.order.paymentMethod").value("VNPAY"))
                .andExpect(jsonPath("$.order.amountDueVnd").value(10_000L))
                .andExpect(jsonPath("$.order.voucherDiscountVnd").value(5_000L))
                .andExpect(jsonPath("$.order.state").value("PENDING_PAYMENT"));
    }

    @Nested
    @TestPropertySource(properties = "thi360.commerce.vnpay-min-amount=0")
    class ZeroMinAmountAllowsOneVndVnpay {

        @Test
        void allowsOneVndOrderViaVnpayWhenMinAmountIsZero() throws Exception {
            var buyer = fixtures.createLearner();
            var oneVndProduct = fixtures.insertOnSaleProduct("HSA", 1L, 1);

            mockMvc.perform(post("/api/v1/me/orders")
                            .with(fixtures.asLearner(buyer))
                            .header("Idempotency-Key", "min0-" + UUID.randomUUID())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "code", oneVndProduct.code(),
                                    "expectedAccountId", buyer.id(),
                                    "expectedVersionNo", 1,
                                    "expectedAmountDue", 1L))))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.next").value("REDIRECT"))
                    .andExpect(jsonPath("$.order.paymentMethod").value("VNPAY"))
                    .andExpect(jsonPath("$.order.amountDueVnd").value(1L))
                    .andExpect(jsonPath("$.paymentUrl").value(org.hamcrest.Matchers.containsString("vnp_Amount=100")));
        }
    }
}
