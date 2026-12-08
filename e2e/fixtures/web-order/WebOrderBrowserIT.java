package vn.unicom.thi360.identity;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRepository;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;

/** Test classpath only. Use the receipt fixture's same two-owner peer and real scanner samples. */
@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.DEFINED_PORT, properties={
    "server.address=127.0.0.1", "server.port=39363", "thi360.web-url=http://localhost:39362",
    "thi360.cookie.secure=false", "thi360.vnpay.mode=MOCK",
    "thi360.vnpay.mock-pay-url=http://127.0.0.1:39363/mock-vnpay"})
class WebOrderBrowserIT extends WebReceiptBrowserIT {
    @Autowired CatalogLookup catalog;
    @Autowired PromotionRepository promotions;

    @Test void checkoutReceipt() throws Exception {
        releases(WEB);
        var first = account;
        newAccount();
        releases(WEB);
        assertNotEquals(first.getId(), account.getId());
        var product = new CommerceTestFixtures(jdbc, mapper, catalog, promotions, testSecuritySupport)
                .insertOnSaleProduct("HSA", 29000, 3, 1, List.of());
        var out = Files.createTempDirectory(Path.of("target").toRealPath(), "checkout-receipt-");
        var command = new ProcessBuilder("node", "node_modules/@playwright/test/cli.js", "test",
                "--config", "fixtures/web-order/order.config.mjs").directory(Path.of("../e2e").toRealPath().toFile())
                .redirectErrorStream(true).redirectOutput(out.resolve("browser.log").toFile());
        var env = command.environment();
        env.put("THI360_WEB_URL", "http://localhost:39362");
        env.put("THI360_API_URL", "http://127.0.0.1:" + port);
        env.put("THI360_CTX_SECRET", ctx);
        env.put("RECEIPT_LINK", secret);
        env.put("RECEIPT_OUT", out.toString());
        env.put("SUPPORT_ORDER_PRODUCT", product.code());
        env.put("HT_A_USER", first.getUsername()); env.put("HT_A_PASSWORD", PASSWORD);
        env.put("HT_B_USER", account.getUsername()); env.put("HT_B_PASSWORD", PASSWORD);
        owners = Map.of(first.getUsername(), first.getId(), account.getUsername(), account.getId());
        var browser = command.start();
        try {
            assertTrue(browser.waitFor(5, TimeUnit.MINUTES));
            assertEquals(0, browser.exitValue(), "See private browser.log");
            var report = mapper.readTree(out.resolve("browser.json").toFile());
            for (String field : List.of("expected", "unexpected", "flaky", "skipped"))
                assertEquals(field.equals("expected") ? 1 : 0, report.required("stats").required(field).asInt());
            var spec = report.required("suites").required(0).required("specs").required(0);
            assertEquals("student-support.spec.ts", spec.required("file").asText());
            assertTrue(spec.required("title").asText().startsWith("@open order submission "));
        } finally {
            owners = Map.of();
            if (browser.isAlive()) {
                browser.descendants().toList().reversed().forEach(ProcessHandle::destroyForcibly);
                browser.destroyForcibly();
            }
        }
    }
}
