package vn.unicom.thi360.commerce.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import vn.unicom.thi360.commerce.pricing.PriceCalculator;
import vn.unicom.thi360.commerce.pricing.PriceCalculator.CartPricingResult;
import vn.unicom.thi360.commerce.pricing.PriceCalculator.CartQuoteCommand;
import vn.unicom.thi360.commerce.pricing.cart.QuoteFingerprint;
import vn.unicom.thi360.commerce.pricing.cart.QuoteFingerprint.FingerprintLine;
import vn.unicom.thi360.commerce.pricing.cart.QuoteFingerprint.FingerprintUnit;
import vn.unicom.thi360.commerce.pricing.cart.api.CartLineRequest;

public final class OrderRequestBodies {

    private OrderRequestBodies() {
    }

    public static Map<String, Object> cart(
            List<CartLineRequest> lines,
            String voucherCode,
            String quoteFingerprint,
            long expectedAmountDue,
            UUID expectedAccountId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("lines", lines.stream()
                .map(l -> Map.<String, Object>of("code", l.code(), "quantity", l.quantity()))
                .toList());
        if (voucherCode != null) {
            body.put("voucherCode", voucherCode);
        }
        body.put("quoteFingerprint", quoteFingerprint);
        body.put("expectedAmountDue", expectedAmountDue);
        body.put("expectedAccountId", expectedAccountId);
        return body;
    }

    public static Map<String, Object> single(
            String productCode,
            String voucherCode,
            String quoteFingerprint,
            long expectedAmountDue,
            UUID expectedAccountId) {
        return cart(
                List.of(new CartLineRequest(productCode, 1)),
                voucherCode,
                quoteFingerprint,
                expectedAmountDue,
                expectedAccountId);
    }

    public static Map<String, Object> plainSingle(
            String productCode,
            int versionNo,
            long listPriceVnd,
            UUID expectedAccountId) {
        return plainSingle(productCode, versionNo, listPriceVnd, listPriceVnd, expectedAccountId);
    }

    public static Map<String, Object> plainSingle(
            String productCode,
            int versionNo,
            long listPriceVnd,
            long expectedAmountDue,
            UUID expectedAccountId) {
        String fp = plainSingleFingerprint(productCode, versionNo, listPriceVnd);
        return single(productCode, null, fp, expectedAmountDue, expectedAccountId);
    }

    public static String plainSingleFingerprint(String productCode, int versionNo, long listPriceVnd) {
        return QuoteFingerprint.of(
                List.of(new FingerprintLine(
                        1,
                        productCode,
                        versionNo,
                        1,
                        List.of(new FingerprintUnit(1, listPriceVnd, null, 0L, 0L)))),
                null,
                null);
    }

    public static Map<String, Object> cartQuote(List<CartLineRequest> lines, String voucherCode) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("lines", lines.stream()
                .map(l -> Map.<String, Object>of("code", l.code(), "quantity", l.quantity()))
                .toList());
        if (voucherCode != null) {
            body.put("voucherCode", voucherCode);
        }
        return body;
    }

    public static Map<String, Object> singleQuote(String productCode, String voucherCode) {
        return cartQuote(List.of(new CartLineRequest(productCode, 1)), voucherCode);
    }

    public static JsonNode fetchCartQuote(
            MockMvc mockMvc,
            ObjectMapper mapper,
            RequestPostProcessor auth,
            List<CartLineRequest> lines,
            String voucherCode) throws Exception {
        String raw = mockMvc.perform(post("/api/v1/me/cart-quote")
                        .with(auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(toJson(mapper, cartQuote(lines, voucherCode))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return mapper.readTree(raw);
    }

    public static Map<String, Object> quotedCart(
            MockMvc mockMvc,
            ObjectMapper mapper,
            RequestPostProcessor auth,
            UUID expectedAccountId,
            List<CartLineRequest> lines,
            String voucherCode,
            long expectedAmountDue) throws Exception {
        JsonNode quote = fetchCartQuote(mockMvc, mapper, auth, lines, voucherCode);
        long actualAmountDue = quote.path("totals").path("amountDueVnd").asLong();
        assertThat(actualAmountDue).isEqualTo(expectedAmountDue);
        return cart(
                lines,
                voucherCode,
                quote.path("quoteFingerprint").asText(),
                expectedAmountDue,
                expectedAccountId);
    }

    public static Map<String, Object> quotedSingle(
            MockMvc mockMvc,
            ObjectMapper mapper,
            RequestPostProcessor auth,
            UUID expectedAccountId,
            String productCode,
            String voucherCode,
            long expectedAmountDue) throws Exception {
        return quotedCart(
                mockMvc, mapper, auth, expectedAccountId,
                List.of(new CartLineRequest(productCode, 1)), voucherCode, expectedAmountDue);
    }

    public static Map<String, Object> quotedSingle(
            MockMvc mockMvc,
            ObjectMapper mapper,
            RequestPostProcessor auth,
            UUID expectedAccountId,
            String productCode,
            long expectedAmountDue) throws Exception {
        return quotedSingle(mockMvc, mapper, auth, expectedAccountId, productCode, null, expectedAmountDue);
    }

    public static Map<String, Object> singleFromCalculator(
            PriceCalculator priceCalculator,
            UUID userId,
            String productCode,
            String voucherCode,
            UUID excludedPendingOrderId) {
        List<CartLineRequest> lines = List.of(new CartLineRequest(productCode, 1));
        CartPricingResult res = priceCalculator.quoteCart(
                new CartQuoteCommand(userId, lines, voucherCode, excludedPendingOrderId, null, null));
        return cart(lines, voucherCode, res.pricing().fingerprint(), res.pricing().amountDueVnd(), userId);
    }

    public static String toJson(ObjectMapper mapper, Map<String, Object> body) {
        try {
            return mapper.writeValueAsString(body);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Cannot serialize order request body", ex);
        }
    }
}
