package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import vn.unicom.thi360.commerce.payment.gateway.MockVnpayGateway;
import vn.unicom.thi360.commerce.payment.gateway.VnpayGateway;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

@TestPropertySource(
        properties = {
            "thi360.operations.business-calendar.years[2020].version=synthetic-2020",
            "thi360.operations.business-calendar.years[2020].source=FLOW test",
            "thi360.operations.business-calendar.years[2020].holidays[0]=2020-01-01"
        })
class RefundCreditMatchedIT extends RefundCreditFixture {
    @Autowired vn.unicom.thi360.shared.outbox.OutboxRelay relay;
    @MockitoBean MockVnpayGateway gateway;
    final String effectiveDate = "2020-12-17";

    @Test
    void confirmsManuallyAndRetainsEffectiveDateAndVerificationTimeSeparately() throws Exception {
        staff(QUEUE, "ORDER.VIEW", "ORDER.REFUND", "AUDIT.VIEW");
        var actor = account.getId();
        var session = login(true, null);
        var s = recordedRefund(actor);
        var document = "VCB-20201217-001";
        var confirmed = ok(send(session, null, s.path(), Map.of("documentId", document, "effectiveDate", effectiveDate)));
        assertThat(confirmed.required("status").asText()).isEqualTo("VERIFIED");
        var v = confirmed.required("verification");
        assertThat(v.required("documentId").asText()).isEqualTo(document);
        assertThat(v.required("effectiveDate").asText()).isEqualTo(effectiveDate);
        assertThat(Instant.parse(v.required("verifiedAt").asText())).isAfter(Instant.parse("2020-12-17T00:00:00Z"));
        assertThat(v.required("verifierId").asText()).isEqualTo(actor.toString());
        assertThat(v.required("verifierName").asText()).isNotBlank();
        assertThat(
                        ok(send(session, null, s.path(), Map.of("documentId", document, "effectiveDate", effectiveDate)))
                                .required("verification"))
                .isEqualTo(v);
        var auditRows =
                jdbc.queryForList(
                        "SELECT payload::text FROM shared.outbox_event WHERE"
                                + " payload->>'action'='REFUND_CREDIT_VERIFIED' AND"
                                + " payload->>'targetId'=?",
                        String.class,
                        s.refund().toString());
        assertThat(auditRows).hasSize(1);
        var storedTime = jdbc.queryForObject(
                "SELECT verified_at FROM commerce.refund_credit_verification WHERE refund_id=?",
                java.sql.Timestamp.class, s.refund()).toInstant().toString();
        assertThat(storedTime).isEqualTo(v.required("verifiedAt").asText());
        com.fasterxml.jackson.databind.JsonNode expectedAfter = mapper.valueToTree(
                Map.of(
                        "status", "VERIFIED",
                        "version", 1,
                        "documentId", document,
                        "effectiveDate", effectiveDate,
                        "verifiedAt", storedTime));
        var payload = mapper.readTree(auditRows.getFirst());
        assertThat(payload.required("after")).isEqualTo(expectedAfter);
        assertThat(payload.required("actorId").asText()).isEqualTo(actor.toString());
        assertThat(payload.required("targetId").asText()).isEqualTo(s.refund().toString());
        while (relay.relayBatch(500) > 0) {}
        var events = ok(read(session, "/api/v1/admin/audit-events?targetType=refund&targetId="
                + s.refund() + "&action=REFUND_CREDIT_VERIFIED")).required("items");
        assertThat(events).hasSize(1);
        var delivered = events.get(0);
        assertThat(delivered.required("after")).isEqualTo(expectedAfter);
        assertThat(delivered.required("actorId").asText()).isEqualTo(actor.toString());
        assertThat(delivered.required("targetId").asText()).isEqualTo(s.refund().toString());
        verifyNoInteractions(gateway);
    }

    @Test
    void revokingOrderRefundPermissionClosesAnOpenPageForReadAndWrite() throws Exception {
        staff(QUEUE, "ORDER.VIEW", "ORDER.REFUND");
        var actor = account.getId();
        var session = login(true, null);
        var s = recordedRefund(actor);
        ok(read(session, s.path()));
        jdbc.update("""
                DELETE FROM identity.role_permission
                WHERE role_id IN (SELECT role_id FROM identity.user_role WHERE user_id = ?)
                  AND permission_id = (SELECT id FROM identity.permission WHERE code = 'ORDER.REFUND')
                """, actor);
        read(session, s.path()).andExpect(status().isForbidden());
        send(session, null, s.path(), Map.of("documentId", "VCB-REVOKED", "effectiveDate", effectiveDate))
                .andExpect(status().isForbidden());
        newAccount();
        staff(QUEUE, "ORDER.VIEW");
        var withoutBit = login(true, null);
        read(withoutBit, s.path()).andExpect(status().isForbidden());
        send(withoutBit, null, s.path(), Map.of("documentId", "VCB-NOBIT", "effectiveDate", effectiveDate))
                .andExpect(status().isForbidden());
        verifyNoInteractions(gateway);
    }

    @Test
    void lateRejectionReopensReconciliationWithoutRepeatingPaymentOrLosingVerification()
            throws Exception {
        staff(QUEUE, "ORDER.VIEW", "ORDER.REFUND");
        var first = login(true, null);
        var s = recordedRefund(account.getId());
        var doc = "PSP-20201217-01";
        var confirmed = ok(send(first, null, s.path(), Map.of("documentId", doc, "effectiveDate", effectiveDate)));
        var verified = confirmed.required("verification");
        var original =
                jdbc.queryForObject(
                        "SELECT id FROM commerce.money_transition WHERE kind='REFUND' AND"
                                + " refund_id=?",
                        UUID.class,
                        s.refund());
        var grantCount =
                jdbc.queryForObject(
                        "SELECT count(*) FROM commerce.entitlement_grant WHERE order_id=?",
                        Integer.class,
                        s.order());
        newAccount();
        staff(QUEUE, "ORDER.VIEW", "ORDER.REFUND");
        var second = login(true, null);
        doReturn(
                        new VnpayGateway.QueryDrResult(
                                true,
                                "query-id",
                                "00",
                                "Rejected refund",
                                s.payment().toString(),
                                50_000L,
                                "NCB",
                                "20201218150000",
                                "90000001",
                                "03",
                                "09",
                                "Refund",
                                "",
                                "",
                                Map.of()))
                .when(gateway)
                .queryDr(any());
        for (int i = 0; i < 2; i++) {
            var correction =
                    ok(
                            send(
                                    second,
                                    null,
                                    "/api/v1/admin/refunds/" + s.refund() + "/query",
                                    Map.of()));
            assertThat(correction.required("requiresReconciliation").asBoolean()).isTrue();
        }
        var reopened = ok(read(second, s.path()));
        assertThat(reopened.required("status").asText()).isEqualTo("RECONCILIATION_REQUIRED");
        assertThat(reopened.required("verification")).isEqualTo(verified);
        send(second, null, s.path(), Map.of("documentId", doc, "effectiveDate", effectiveDate))
                .andExpect(status().isConflict());
        var reference = "fixture-" + UUID.randomUUID();
        jdbc.update(
                "INSERT INTO"
                    + " commerce.verified_manual_settlement(external_ref,decision_id,amount_vnd,verified_at)"
                    + " VALUES(?,?,50000,now())",
                reference,
                s.decision());
        // The command owner normalizes its public order code.
        jdbc.update("UPDATE commerce.purchase_order SET code=upper(code) WHERE id=?", s.order());
        var path = "/api/v1/admin/orders/" + s.order() + "/payments/" + s.payment() + "/refunds";
        var rejected =
                mockMvc.perform(
                                second.authorize(post(path))
                                        .header("Origin", adminOrigin)
                                        .header("Idempotency-Key", UUID.randomUUID().toString())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                mapper.writeValueAsBytes(
                                                        Map.of(
                                                                "kind",
                                                                "MANUAL",
                                                                "amountVnd",
                                                                50_000,
                                                                "reason",
                                                                "Fixture",
                                                                "decisionId",
                                                                s.decision(),
                                                                "externalRef",
                                                                reference,
                                                                "confirmManualSettlement",
                                                                true))))
                        .andExpect(status().isConflict())
                        .andReturn()
                        .getResponse();
        assertThat(mapper.readTree(rejected.getContentAsByteArray()).required("code").asText())
                .isEqualTo("REFUND_RECONCILIATION_REQUIRED");
        assertThat(
                        jdbc.queryForList(
                                "SELECT corrects_id FROM commerce.money_transition WHERE"
                                        + " kind='REVERSAL' AND refund_id=?",
                                UUID.class,
                                s.refund()))
                .containsExactly(original);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM commerce.refund WHERE payment_id=?",
                                Integer.class,
                                s.payment()))
                .isOne();
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM commerce.entitlement_grant WHERE order_id=?",
                                Integer.class,
                                s.order()))
                .isEqualTo(grantCount);
        verify(gateway, never()).refund(any());
        verify(gateway, times(1)).queryDr(any());
    }
}
