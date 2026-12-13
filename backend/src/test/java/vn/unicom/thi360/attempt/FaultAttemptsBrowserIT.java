package vn.unicom.thi360.attempt;

import static org.assertj.core.api.Assertions.assertThat;
import static vn.unicom.thi360.attempt.ExamBrowserOrigins.origin;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import vn.unicom.thi360.commerce.refund.VerifiedRefundClaimFixture;
import vn.unicom.thi360.commerce.storefront.application.StorefrontProjectionService;
import vn.unicom.thi360.identity.infrastructure.KeycloakIdentityClient;

@EnabledIfEnvironmentVariable(named = "EXAM_PRIVATE_STAGE", matches = ".+")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "server.address=127.0.0.1", "thi360.vnpay.mode=MOCK"
})
class FaultAttemptsBrowserIT extends ExhaustedGenerationFixture {
    static final String CTX = UUID.randomUUID().toString() + UUID.randomUUID();
    static final String PASSWORD = UUID.randomUUID() + "aA1!";
    @LocalServerPort int port;
    @Autowired KeycloakIdentityClient identities;
    @Autowired StorefrontProjectionService storefront;

    @DynamicPropertySource static void configure(DynamicPropertyRegistry r) {
        r.add("thi360.keycloak.url", () -> ensureKeycloakStarted().getAuthServerUrl());
        r.add("thi360.ctx.secret", () -> CTX);
        r.add("thi360.security.admin-origins[0]", () -> origin("ADMIN"));
        r.add("thi360.security.admin-origins[1]", () -> origin("WEB"));
    }

    record OpenFault(UUID attempt, UUID evidence, UUID grant, UUID entitlement) {}
    private OpenFault openFault(ExamRealmAccount learner) throws Exception {
        var purchased = grant(learner.id(), "DS-HSA-FULL-MINI", 1, List.of());
        var attempt = startAndAwaitOpen(learner.id(), UUID.randomUUID().toString(), purchased.entitlementId(), null);
        UUID proof = exhaustSelectedPart(learner.id(), attempt, claimSession(learner.id(), attempt.getId()));
        return new OpenFault(attempt.getId(), proof, purchased.grantId(), purchased.entitlementId());
    }

    @Test void operatorUsesExhaustedGenerationEvidenceBeforeCompensating() throws Exception {
        // Advance the domain clock through two complete retry schedules before ordinary realm login.
        mutableClock.setAt(Instant.now().minusSeconds(900));
        storefront.project(AttemptTestFixtures.dsExamId(jdbc, "DS-HSA-FULL-MINI"));
        var buyer = ExamRealmAccount.create(jdbc, identities, PASSWORD);
        var refundedBuyer = ExamRealmAccount.create(jdbc, identities, PASSWORD);
        var operator = ExamRealmAccount.create(jdbc, identities, PASSWORD, "ATTEMPT.VIEW", "ATTEMPT.COMPENSATE",
                "ORDER.VIEW", "ORDER.REFUND");
        OpenFault a = openFault(buyer), b = openFault(refundedBuyer);
        assertThat(a.evidence()).isNotEqualTo(b.evidence());
        var payment = CapturedFaultPayment.forGrant(jdbc, b.grant());
        var claims = new VerifiedRefundClaimFixture(jdbc, objectMapper, mockMvc, origin("ADMIN"));
        UUID document = claims.finding(payment.id(), UUID.randomUUID(), payment.amount());
        var root = Path.of(System.getenv("EXAM_PRIVATE_STAGE")).toRealPath();
        var box = Files.createTempDirectory(root.resolve("backend/target"), "fault-browser-");
        Files.write(box.resolve("fault.json"), objectMapper.writeValueAsBytes(Map.of("a", a, "b", b,
                "payment", payment, "document", document)));
        var command = new ProcessBuilder("node", "e2e/prepare-runner.mjs", "fault").directory(root.toFile())
                .redirectErrorStream(true).redirectOutput(box.resolve("browser.log").toFile());
        var env = command.environment();
        var inherit = Set.of("PATH","SYSTEMROOT","WINDIR","COMSPEC","PATHEXT","USERPROFILE","LOCALAPPDATA",
                "APPDATA","HOME","TEMP","TMP","TMPDIR","PLAYWRIGHT_BROWSERS_PATH");
        env.keySet().removeIf(k -> !inherit.contains(k.toUpperCase(Locale.ROOT)));
        env.put("THI360_API_URL", "http://127.0.0.1:" + port);
        env.put("THI360_ADMIN_URL", origin("ADMIN")); env.put("THI360_WEB_URL", origin("WEB"));
        env.put("THI360_CTX_SECRET", CTX); env.put("EXAM_BOX", box.toString());
        env.put("EXAM_LOGIN_BUYER", buyer.name()); env.put("EXAM_LOGIN_OPERATOR", operator.name());
        env.put("EXAM_FIXTURE_PASSWORD", PASSWORD);
        var child = command.start();
        try {
            assertThat(child.waitFor(5, TimeUnit.MINUTES)).as("browser timeout: %s", box.getFileName()).isTrue();
            assertThat(child.exitValue()).as("browser log %s:%n%s", box.getFileName(), browserLogTail(box)).isZero();
            assertThat(Files.isRegularFile(box.resolve("asserted.json"))).as("browser reached the last assertion").isTrue();
            for (var f : List.of(a,b)) {
                var closed = attemptRepository.findById(f.attempt()).orElseThrow();
                assertThat(closed.getFaultEvidenceId()).isEqualTo(f.evidence());
                assertThat(closed.getFaultFlag()).isEqualTo("SYSTEM_FAULT");
                assertThat(closed.getEndReason().name()).isEqualTo("FAULT_CLOSED");
                assertThat(jdbc.queryForObject("select count(*) from commerce.entitlement_grant where compensation_attempt_id=?",
                        Integer.class, f.attempt())).isEqualTo(f.equals(a) ? 1 : 0);
            }
            assertThat(jdbc.queryForObject("select count(*) from commerce.refund where payment_id=? and amount_vnd=? and state='SUCCEEDED'",
                    Integer.class, payment.id(), payment.amount())).isOne();
            if (System.getenv("EXAM_CALL_ID") != null) System.out.println("FA4 verified " + UUID.fromString(System.getenv("EXAM_CALL_ID")));
        } finally {
            if (child.isAlive()) {
                child.descendants().forEach(ProcessHandle::destroyForcibly);
                child.destroyForcibly();
            }
        }
    }

    /** Last lines of the Playwright output, so a CI failure shows the browser step that broke. */
    private static String browserLogTail(Path box) {
        try {
            var lines = Files.readAllLines(box.resolve("browser.log"));
            return String.join(System.lineSeparator(), lines.subList(Math.max(0, lines.size() - 80), lines.size()));
        } catch (java.io.IOException e) {
            return "(browser.log unreadable: " + e.getMessage() + ")";
        }
    }
}
