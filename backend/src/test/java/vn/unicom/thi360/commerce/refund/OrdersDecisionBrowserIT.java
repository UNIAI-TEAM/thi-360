package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.order.domain.OrderState;
import vn.unicom.thi360.commerce.order.domain.PaymentMethod;
import vn.unicom.thi360.commerce.payment.domain.PaymentState;
import vn.unicom.thi360.commerce.payment.gateway.VnpayGateway;
import vn.unicom.thi360.commerce.payment.gateway.VnpaySigner;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRepository;
import vn.unicom.thi360.commerce.refund.VerifiedRefundClaimFixture;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;

/** Opt in with the integration checkout that supplies the local browser and web app. */
@EnabledIfEnvironmentVariable(named = "MONEY_BROWSER_STAGE", matches = ".+")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "server.address=127.0.0.1")
class OrdersDecisionBrowserIT extends SupportHttpFixture {
    @LocalServerPort int apiPort;
    @Autowired CatalogLookup catalog;
    @Autowired PromotionRepository promotions;
    @MockitoSpyBean VnpayGateway gateway;

    static final int UI_PORT = availablePort();
    static final String ORIGIN = "http://localhost:" + UI_PORT;
    private static int availablePort() {
        try (var socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) { return socket.getLocalPort(); }
        catch (java.io.IOException failure) { throw new IllegalStateException(failure); }
    }
    @DynamicPropertySource static void uiOrigin(DynamicPropertyRegistry r) {
        r.add("spring.datasource.hikari.maximum-pool-size", () -> 10);
        r.add("thi360.security.admin-origins[0]", () -> ORIGIN);
    }

    @Test void scopedBrowserJourneysUseTheRealPrivateProducer() throws Exception {
        Path web = Path.of(System.getenv("MONEY_BROWSER_STAGE")).toRealPath();
        Path launcher = web.resolve("e2e/node_modules/@playwright/test/cli.js");
        assertThat(launcher).isRegularFile();
        var learner = login(false, ANDROID);
        var commerce = new CommerceTestFixtures(jdbc, mapper, catalog, promotions, testSecuritySupport);
        var evidence = new VerifiedRefundClaimFixture(jdbc, mapper, mockMvc, ORIGIN);
        var buyer = new CommerceTestFixtures.LearnerAccount(account.getId(), account.getUsername(), "Buyer", null);
        UUID followUpA = create(learner, ANDROID), followUpB = create(learner, ANDROID);
        var product = commerce.insertOnSaleProduct("HSA", 120_000, 2);
        var shared = commerce.insertStubOrder(buyer, product, OrderState.PAID, PaymentMethod.VNPAY, 120_000, null, Instant.now());
        UUID ticketA = orderTicket(learner, shared.id()), ticketB = orderTicket(learner, shared.id());
        assertThat(ticketA).isNotEqualTo(ticketB);
        var payment = commerce.insertStubPayment(shared, 1, 120_000, PaymentState.SUCCEEDED);
        var manual = commerce.insertStubOrder(buyer, product, OrderState.PAID, PaymentMethod.VNPAY, 120_000, null, Instant.now());
        var separate = commerce.insertStubPayment(manual, 1, 120_000, PaymentState.SUCCEEDED);
        UUID cause = UUID.randomUUID();
        String first = operator(true);
        Session firstSession = login(true, null);
        String second = operator(true);
        Session secondSession = login(true, null);
        String support = operator(false);
        String external = "TEST-RECEIPT-" + UUID.randomUUID();
        try {
            var docsA = evidence.finding(payment.id(), cause, 30_000);
            var docsB = evidence.finding(payment.id(), cause, 30_000);
            var manualDoc = evidence.finding(separate.id(), UUID.randomUUID(), 20_000);
            String base = "/api/v1/admin/orders/" + manual.code() + "/payments/" + separate.id();
            var decision = ok(send(secondSession, null, base + "/refund-decisions", Map.of(
                    "sourceCaseId", manualDoc, "amountVnd", 20_000, "reason", "Verified synthetic source")));
            UUID id = UUID.fromString(decision.required("id").asText());
            jdbc.update("UPDATE commerce.payment SET vnp_transaction_no=?,pay_date='20261121100500' WHERE id=?",
                    "MC" + System.nanoTime(), separate.id());
            jdbc.update("UPDATE commerce.payment SET vnp_transaction_no=?,pay_date='20261121100500' WHERE id=?",
                    "SC" + System.nanoTime(), payment.id());
            String signer = UUID.randomUUID().toString();
            doAnswer(invocation -> {
                VnpayGateway.RefundRequest req = invocation.getArgument(0);
                if (!req.txnRef().equals(separate.txnRef())) return invocation.callRealMethod();
                Map<String,String> signed = new HashMap<>(Map.of("vnp_TxnRef", req.txnRef(), "vnp_Amount",
                        Long.toString(req.amountVnd() * 100), "vnp_ResponseCode", "91", "vnp_TransactionStatus", "09"));
                signed.put("vnp_SecureHash", VnpaySigner.signPayParams(signed, signer));
                boolean verified = VnpaySigner.verifyPayParams(signed, signer);
                assertThat(verified).isTrue();
                return new VnpayGateway.RefundResult(verified, req.requestId(), "91", "Test gateway decline",
                        req.txnRef(), req.amountVnd(), "NCB", req.transactionDate(), req.transactionNo(),
                        req.transactionType(), "09", req.orderInfo(), new HashMap<String,Object>(signed));
            }).when(gateway).refund(any());
            var failure = mockMvc.perform(secondSession.authorize(post(base + "/refunds"))
                    .header("Origin", ORIGIN).header("Idempotency-Key", UUID.randomUUID())
                    .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsBytes(Map.of(
                            "decisionId", id, "amountVnd", 20_000, "kind", "API", "reason", "Gateway receipt"))))
                    .andExpect(status().isCreated()).andReturn().getResponse();
            assertThat(mapper.readTree(failure.getContentAsByteArray()).required("verifiedGatewayDecline").asBoolean()).isTrue();
            evidence.settlement(id, external, 20_000);

            var extra = new HashMap<String,Map<String,Object>>();
            for (boolean reversed : List.of(false, true)) {
                long amount = reversed ? 50_000 : 30_000;
                var nextOrder = commerce.insertStubOrder(buyer, product, OrderState.PAID, PaymentMethod.VNPAY, 120_000, null, Instant.now());
                var pay = commerce.insertStubPayment(nextOrder, 1, 120_000, PaymentState.SUCCEEDED);
                String transaction = "P" + System.nanoTime();
                jdbc.update("UPDATE commerce.payment SET vnp_transaction_no=?,pay_date='20261121100500' WHERE id=?",transaction,pay.id());
                String endpoint = "/api/v1/admin/orders/" + nextOrder.code() + "/payments/" + pay.id();
                UUID doc = evidence.finding(pay.id(), UUID.randomUUID(), amount);
                var firstDecision = ok(send(firstSession,null,endpoint+"/refund-decisions",Map.of("sourceCaseId",doc,
                        "amountVnd",amount,"reason","Initial verified test finding","ticketId",followUpA)));
                String decisionId = firstDecision.required("id").asText();
                var payout = mockMvc.perform(firstSession.authorize(post(endpoint+"/refunds")).header("Origin",ORIGIN)
                        .header("Idempotency-Key",UUID.randomUUID()).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of("kind","API","decisionId",decisionId,"amountVnd",amount,
                                "reason","Initial test command")))).andExpect(status().isCreated()).andReturn().getResponse();
                var original = mapper.readTree(payout.getContentAsByteArray());
                assertThat(original.required("state").asText()).isEqualTo("SUCCEEDED");
                String ext = "TEST-MANUAL-"+UUID.randomUUID();
                if (reversed) {
                    evidence.settlement(UUID.fromString(decisionId),ext,amount);
                    org.mockito.Mockito.doReturn(new VnpayGateway.QueryDrResult(true,"test-reply","00","Reversed",
                            pay.txnRef(),amount,"NCB","20261121100500",transaction,"03","09","Refund","","",Map.of()))
                            .when(gateway).queryDr(org.mockito.ArgumentMatchers.argThat(q -> q != null && pay.txnRef().equals(q.txnRef())));
                    var readback = mockMvc.perform(secondSession.authorize(post("/api/v1/admin/refunds/"+original.required("id").asText()+"/query"))
                            .header("Origin",ORIGIN)).andExpect(status().isOk()).andReturn().getResponse();
                    assertThat(mapper.readTree(readback.getContentAsByteArray()).required("requiresReconciliation").asBoolean()).isTrue();
                }
                extra.put(reversed?"reversed":"supplement",Map.of("order",nextOrder.code(),"payment",pay.id(),
                        "original",original.required("id").asText(),"decision",decisionId,"document",evidence.finding(pay.id(),UUID.randomUUID(),90_000),
                        "ticket",followUpB,"external",ext,"tt",jdbc.queryForObject("SELECT code FROM commerce.payment_lookup_code WHERE payment_id=?",String.class,pay.id())));
            }
            var payload = Map.of("supplement",extra.get("supplement"),"reversed",extra.get("reversed"),"admin", ORIGIN, "password", PASSWORD, "staffA", first, "staffB", second,
                    "supportOnly", support, "shared", Map.of("order", shared.code(), "payment", payment.id(),
                            "documentA", docsA, "documentB", docsB, "ticketA", ticketA, "ticketB", ticketB),
                    "manual", Map.of("order", manual.code(), "payment", separate.id(), "decision", id,
                            "claim", decision.required("verifiedClaimId").asText(), "externalRef", external));
            // Failsafe uses the fork's standard streams for its control protocol.
            // Playwright owns its own input/output, independent of the test JVM.
            Path browserLog = Files.createTempFile("refund-browser-", ".log");
            var pb = new ProcessBuilder("node", launcher.toString(), "test", "--config",
                    "tests/helpers/money-browser/playwright.config.ts").directory(web.resolve("e2e").toFile())
                    .redirectInput(ProcessBuilder.Redirect.PIPE)
                    .redirectErrorStream(true).redirectOutput(browserLog.toFile());
            pb.environment().put("MONEY_BROWSER_FIXTURE", mapper.writeValueAsString(payload));
            pb.environment().put("THI360_ADMIN_URL", ORIGIN);
            pb.environment().put("THI360_API_URL", "http://127.0.0.1:" + apiPort);
            var process = pb.start();
            try {
                process.getOutputStream().close();
                assertThat(process.waitFor(6, TimeUnit.MINUTES)).isTrue();
                assertThat(process.exitValue()).as("Playwright result; see %s", browserLog).isZero();
                Files.deleteIfExists(browserLog);
            } finally {
                if (process.isAlive()) {
                    process.toHandle().descendants().forEach(ProcessHandle::destroyForcibly);
                    process.destroyForcibly();
                }
            }
            for (String mode : List.of("supplement","reversed")) {
                var payId = (UUID)extra.get(mode).get("payment");
                assertThat(jdbc.queryForObject("SELECT count(*) FROM commerce.refund WHERE payment_id=?",Integer.class,payId))
                    .isEqualTo(mode.equals("reversed") ? 1 : 2);
                if (mode.equals("reversed"))
                    assertThat(jdbc.queryForObject("SELECT count(*) FROM commerce.money_transition WHERE payment_id=? AND kind='REVERSAL'",Integer.class,payId)).isOne();
            }
            assertThat(jdbc.queryForObject("SELECT count(*) FROM commerce.refund WHERE payment_id=?",Integer.class,payment.id())).isOne();
            assertThat(jdbc.queryForList("SELECT ticket_id FROM commerce.refund_decision_ticket t JOIN commerce.refund_decision d ON d.id=t.decision_id WHERE d.payment_id=?",UUID.class,payment.id()))
                    .containsExactlyInAnyOrder(ticketA,ticketB);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM commerce.refund WHERE decision_id=? AND kind='MANUAL' AND state='SUCCEEDED'",Integer.class,id)).isOne();
        } finally { evidence.cleanup(); commerce.cleanup(); }
    }
    private UUID orderTicket(Session learner, UUID orderId) throws Exception {
        return UUID.fromString(ok(send(learner, ANDROID, TICKETS, Map.of(
                "category", "ORDER", "description", "Order enquiry", "source", Map.of("kind", "ORDER", "id", orderId),
                "requestKey", key()))).required("ticketId").asText());
    }

    private String operator(boolean money) {
        newAccount();
        if (money) staff(QUEUE, "SUPPORT.VIEW","SUPPORT.MODIFY","ORDER.VIEW","ORDER.REFUND","ORDER.RECOVER");
        else staff(QUEUE, "SUPPORT.VIEW","SUPPORT.MODIFY");
        return account.getUsername();
    }
}
