package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import vn.unicom.thi360.shared.security.AuthCookieService;
import vn.unicom.thi360.shared.security.ClientIpResolver;

class RefundCreditManualVerificationIT extends RefundCreditFixture {
    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final Pattern UUID_PATTERN =
            Pattern.compile("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");

    @Autowired vn.unicom.thi360.shared.outbox.OutboxRelay relay;

    @Test
    void manualVerificationSucceedsWithOrderRefundAndAuditsDocumentAndDate() throws Exception {
        staff(QUEUE, "ORDER.VIEW", "ORDER.REFUND", "AUDIT.VIEW");
        var actorId = account.getId();
        var accountant = login(true, null);
        var src = recordedRefund(actorId);

        JsonNode before = ok(read(accountant, src.path()));
        assertThat(before.required("canConfirm").asBoolean()).isTrue();
        assertThat(before.required("verification").isNull()).isTrue();

        JsonNode confirmed = ok(send(accountant, null, src.path(),
                Map.of("documentId", "  VCB-20201215/001  ", "effectiveDate", "2020-12-15")));
        assertThat(confirmed.required("status").asText()).isEqualTo("VERIFIED");
        assertThat(confirmed.required("canConfirm").asBoolean()).isFalse();
        JsonNode v = confirmed.required("verification");
        assertThat(v.required("documentId").asText()).isEqualTo("VCB-20201215/001");
        assertThat(v.required("effectiveDate").asText()).isEqualTo("2020-12-15");
        assertThat(v.required("verifierId").asText()).isEqualTo(actorId.toString());
        assertThat(v.required("verifierName").asText()).isNotBlank();
        assertThat(UUID_PATTERN.matcher(v.required("verifierName").asText()).matches()).isFalse();

        var auditRows = jdbc.queryForList(
                "SELECT payload::text FROM shared.outbox_event WHERE payload->>'action'='REFUND_CREDIT_VERIFIED' AND payload->>'targetId'=?",
                String.class, src.refund().toString());
        assertThat(auditRows).hasSize(1);
        JsonNode after = mapper.readTree(auditRows.getFirst()).required("after");
        assertThat(after.required("documentId").asText()).isEqualTo("VCB-20201215/001");
        assertThat(after.required("effectiveDate").asText()).isEqualTo("2020-12-15");

        while (relay.relayBatch(500) > 0) {}
        JsonNode delivered = ok(read(accountant, "/api/v1/admin/audit-events?targetType=refund&targetId="
                + src.refund() + "&action=REFUND_CREDIT_VERIFIED")).required("items");
        assertThat(delivered).hasSize(1);
        assertThat(delivered.get(0).required("after").required("documentId").asText()).isEqualTo("VCB-20201215/001");
        assertThat(delivered.get(0).required("after").required("effectiveDate").asText()).isEqualTo("2020-12-15");

        // Missing ORDER.REFUND returns 403.
        newAccount();
        staff(QUEUE, "ORDER.VIEW");
        var viewer = login(true, null);
        read(viewer, src.path()).andExpect(status().isForbidden());
        send(viewer, null, src.path(), Map.of("documentId", "VCB-999", "effectiveDate", "2020-12-15"))
                .andExpect(status().isForbidden());

        // Platform admin bypasses permission gate and can confirm directly.
        var platformSrc = recordedRefund(actorId);
        var platformLogin = mockMvc.perform(post("/api/v1/auth/login")
                        .header(ClientIpResolver.X_FORWARDED_FOR, SelfRegistrationSupport.freshIp())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"identifier\":\"platform\",\"password\":\"" + TEST_PLATFORM_PASSWORD + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse();
        var platformCookie = platformLogin.getCookie(AuthCookieService.ACCESS_TOKEN_COOKIE);
        var platformXsrf = platformLogin.getCookie(AuthCookieService.XSRF_COOKIE);
        var platformConfirmed = mockMvc.perform(post(platformSrc.path())
                        .cookie(platformCookie, platformXsrf)
                        .header(AuthCookieService.XSRF_HEADER, platformXsrf.getValue())
                        .header("Origin", adminOrigin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(
                                Map.of("documentId", "BIDV_2020.12.16", "effectiveDate", "2020-12-16"))))
                .andExpect(status().isOk())
                .andReturn().getResponse();
        JsonNode platformJson = mapper.readTree(platformConfirmed.getContentAsByteArray());
        assertThat(platformJson.required("status").asText()).isEqualTo("VERIFIED");
        assertThat(platformJson.required("verification").required("verifierName").asText()).isNotBlank();
        assertThat(UUID_PATTERN.matcher(platformJson.required("verification").required("verifierName").asText()).matches())
                .isFalse();
    }

    @Test
    void manualVerificationEnforcesDocumentRulesAndVietnamDateBoundaries() throws Exception {
        staff(QUEUE, "ORDER.VIEW", "ORDER.REFUND");
        var accountant = login(true, null);
        var src = recordedRefund(account.getId());
        // 2020-12-15T16:30:00Z == 2020-12-15 23:30:00+07:00 (near Vietnam midnight).
        jdbc.update("UPDATE commerce.refund_decision SET approved_at = '2020-12-15 16:30:00+00' WHERE id = ?",
                src.decision());

        LocalDate tomorrowVn = LocalDate.now(VN).plusDays(1);
        for (Map<String, String> invalid : List.of(
                Map.of("documentId", "VCB-001", "effectiveDate", "2020-12-14"),
                Map.of("documentId", "VCB-001", "effectiveDate", tomorrowVn.toString()),
                Map.of("documentId", "   ", "effectiveDate", "2020-12-15"),
                Map.of("documentId", "A".repeat(129), "effectiveDate", "2020-12-15"),
                Map.of("documentId", "VCB\n001", "effectiveDate", "2020-12-15"))) {
            int status = send(accountant, null, src.path(), invalid).andReturn().getResponse().getStatus();
            assertThat(status).as("Rejected payload %s", invalid).isIn(400, 422);
        }

        // Same calendar day in Vietnam (2020-12-15) must be accepted even when approved at 23:30 +07.
        JsonNode accepted = ok(send(accountant, null, src.path(),
                Map.of("documentId", "TCB-2020-12-15", "effectiveDate", "2020-12-15")));
        assertThat(accepted.required("status").asText()).isEqualTo("VERIFIED");
        assertThat(accepted.required("verification").required("effectiveDate").asText()).isEqualTo("2020-12-15");
    }

    @Test
    void manualVerificationBlocksNonSucceededOrReopenedAndEnforcesIdempotencyAndConcurrency() throws Exception {
        staff(QUEUE, "ORDER.VIEW", "ORDER.REFUND");
        var accountant = login(true, null);

        // Non-succeeded refund cannot be confirmed.
        var pending = recordedRefund(account.getId());
        jdbc.update("UPDATE commerce.refund SET state = 'PROCESSING', finished_at = NULL WHERE id = ?", pending.refund());
        JsonNode pendingView = ok(read(accountant, pending.path()));
        assertThat(pendingView.required("canConfirm").asBoolean()).isFalse();
        int pendingStatus = send(accountant, null, pending.path(),
                Map.of("documentId", "VCB-PENDING", "effectiveDate", "2020-12-15"))
                .andReturn().getResponse().getStatus();
        assertThat(pendingStatus).isIn(409, 422);

        // Reopened refund (requires reconciliation) cannot be confirmed.
        var reopened = recordedRefund(account.getId());
        UUID originalTransition = jdbc.queryForObject(
                "SELECT id FROM commerce.money_transition WHERE refund_id = ? AND kind = 'REFUND'",
                UUID.class, reopened.refund());
        jdbc.update("""
                INSERT INTO commerce.money_transition(id, payment_id, refund_id, kind, amount_vnd, corrects_id, occurred_at)
                VALUES (?, ?, ?, 'REVERSAL', 50000, ?, now())
                """, UUID.randomUUID(), reopened.payment(), reopened.refund(), originalTransition);
        JsonNode reopenedView = ok(read(accountant, reopened.path()));
        assertThat(reopenedView.required("status").asText()).isEqualTo("RECONCILIATION_REQUIRED");
        assertThat(reopenedView.required("canConfirm").asBoolean()).isFalse();
        send(accountant, null, reopened.path(), Map.of("documentId", "VCB-REV", "effectiveDate", "2020-12-15"))
                .andExpect(status().isConflict());

        // Concurrent confirmation with same content creates exactly one verification and one audit event.
        var src = recordedRefund(account.getId());
        var body = Map.of("documentId", "VCB-CONCURRENT-1", "effectiveDate", "2020-12-16");
        var pool = Executors.newFixedThreadPool(2);
        try {
            Callable<JsonNode> confirmCall = () -> ok(send(accountant, null, src.path(), body));
            var futures = pool.invokeAll(List.of(confirmCall, confirmCall));
            JsonNode r1 = futures.get(0).get();
            JsonNode r2 = futures.get(1).get();
            assertThat(r1.required("verification")).isEqualTo(r2.required("verification"));
        } finally {
            pool.shutdownNow();
        }
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM commerce.refund_credit_verification WHERE refund_id = ?",
                Integer.class, src.refund())).isOne();
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM shared.outbox_event WHERE payload->>'action'='REFUND_CREDIT_VERIFIED' AND payload->>'targetId'=?",
                Integer.class, src.refund().toString())).isOne();

        // Replay with identical content returns 200 and same record; different document or date returns 409.
        JsonNode replay = ok(send(accountant, null, src.path(), body));
        assertThat(replay.required("verification").required("documentId").asText()).isEqualTo("VCB-CONCURRENT-1");
        send(accountant, null, src.path(), Map.of("documentId", "VCB-OTHER", "effectiveDate", "2020-12-16"))
                .andExpect(status().isConflict());
        send(accountant, null, src.path(), Map.of("documentId", "VCB-CONCURRENT-1", "effectiveDate", "2020-12-17"))
                .andExpect(status().isConflict());
    }
}
