package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import vn.unicom.thi360.commerce.payment.gateway.MockVnpayGateway;
import vn.unicom.thi360.commerce.payment.gateway.VnpayGateway;
import vn.unicom.thi360.commerce.reconciliation.credit.OfficialCreditStatements;
import vn.unicom.thi360.commerce.reconciliation.credit.OfficialCreditStatements.Credit;
import vn.unicom.thi360.commerce.reconciliation.credit.OfficialCreditStatements.Issuer;
import vn.unicom.thi360.commerce.spi.RefundCreditSource;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Import(RefundCreditMatchedIT.SyntheticSources.class)
@TestPropertySource(
        properties = {
            "thi360.operations.business-calendar.years[2020].version=synthetic-2020",
            "thi360.operations.business-calendar.years[2020].source=FLOW test",
            "thi360.operations.business-calendar.years[2020].holidays[0]=2020-01-01"
        })
class RefundCreditMatchedIT extends RefundCreditFixture {
    /**
     * Synthetic controlled document + original instrument only; decisions, ledger, locks and
     * authority are real.
     */
    static class SyntheticDocuments implements OfficialCreditStatements {
        final Map<UUID, Credit> finalCredits = new ConcurrentHashMap<>();
        final Map<UUID, UUID> permittedVerifier = new ConcurrentHashMap<>();
        final Map<UUID, String> boundOriginalMethods = new ConcurrentHashMap<>();

        public Optional<Credit> findFinalCredit(Lookup scope, UUID id) {
            var verifier = permittedVerifier.get(id);
            if (verifier == null || !verifier.equals(scope.delegate().owner().principalId())) {
                return Optional.empty();
            }
            return Optional.ofNullable(finalCredits.get(id));
        }
    }

    @TestConfiguration
    static class SyntheticSources {
        @Bean
        SyntheticDocuments controlledDocuments() {
            return new SyntheticDocuments();
        }

        @Bean
        @Primary
        RefundCreditSource instrumentFixture(
                @Qualifier("refundCreditSourceReader") RefundCreditSource real,
                SyntheticDocuments documents) {
            return (o, p, d, r) ->
                    real.lockForCredit(o, p, d, r)
                            .map(
                                    f ->
                                            new RefundCreditSource.Facts(
                                                    f.orderId(),
                                                    f.paymentId(),
                                                    f.decisionId(),
                                                    f.refundId(),
                                                    f.amountVnd(),
                                                    f.approvedAt(),
                                                    f.approvalRevision(),
                                                    f.state(),
                                                    f.recordedAt(),
                                                    f.recordedTransitionId(),
                                                    f.reversalTransitionId(),
                                                    f.requiresReconciliation(),
                                                    documents.boundOriginalMethods.get(
                                                            f.paymentId())));
        }
    }

    @Autowired SyntheticDocuments documents;
    @Autowired vn.unicom.thi360.shared.outbox.OutboxRelay relay;
    @MockitoBean MockVnpayGateway gateway;
    final Instant effective = Instant.parse("2020-12-17T08:10:00Z");

    @Test
    void authorizedStatementWithoutAnOriginalMethodNeverConfirmsCredit() throws Exception {
        staff(QUEUE, "ORDER.VIEW", "ORDER.REFUND");
        var actor = account.getId();
        var session = login(true, null);
        var s = recordedRefund(actor);
        delegate(actor, s);
        var document = UUID.randomUUID();
        documents.permittedVerifier.put(document, actor);
        documents.finalCredits.put(document, new Credit(document, Issuer.BANK,
                s.payment(), s.refund(), 50_000, "fixture-only-statement-alias", effective));
        // The statement alias cannot substitute for the absent independent payment-side alias.
        var before = ok(read(session, s.path()));
        assertThat(before.required("status").asText()).isEqualTo("DUE_UNCONFIRMED");
        assertThat(before.required("canConfirm").asBoolean()).isFalse();
        send(session, null, s.path(), Map.of("documentId", document))
                .andExpect(status().isUnprocessableEntity());
        assertThat(ok(read(session, s.path()))).isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM commerce.refund_credit_verification WHERE refund_id=?",
                Integer.class, s.refund())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM shared.outbox_event WHERE payload->>'action'='REFUND_CREDIT_VERIFIED' AND payload->>'targetId'=?",
                Integer.class, s.refund().toString())).isZero();
        verifyNoInteractions(gateway);
    }

    @Test
    void checksAllFourBindingsAndRetainsHumanAndEffectiveTimesSeparately() throws Exception {
        staff(QUEUE, "ORDER.VIEW", "ORDER.REFUND", "AUDIT.VIEW");
        var actor = account.getId();
        var session = login(true, null);
        var s = recordedRefund(actor);
        delegate(actor, s);
        var method = "fixture-alias-" + UUID.randomUUID();
        var document = UUID.randomUUID();
        documents.permittedVerifier.put(document, actor);
        documents.boundOriginalMethods.put(s.payment(), method);
        // Uncontrolled material (including a screenshot or command acknowledgement) has no document
        // lookup.
        send(session, null, s.path(), Map.of("documentId", document))
                .andExpect(status().isUnprocessableEntity());
        for (Credit wrong :
                List.of(
                        new Credit(
                                document,
                                Issuer.BANK,
                                UUID.randomUUID(),
                                s.refund(),
                                50_000,
                                method,
                                effective),
                        new Credit(
                                document,
                                Issuer.BANK,
                                s.payment(),
                                UUID.randomUUID(),
                                50_000,
                                method,
                                effective),
                        new Credit(
                                document,
                                Issuer.FINAL_PSP,
                                s.payment(),
                                s.refund(),
                                49_999,
                                method,
                                effective),
                        new Credit(
                                document,
                                Issuer.BANK,
                                s.payment(),
                                s.refund(),
                                50_000,
                                "different-alias",
                                effective))) {
            documents.finalCredits.put(document, wrong);
            send(session, null, s.path(), Map.of("documentId", document))
                    .andExpect(status().isUnprocessableEntity());
            assertThat(ok(read(session, s.path())).required("status").asText())
                    .isEqualTo("DUE_UNCONFIRMED");
        }
        documents.finalCredits.put(
                document,
                new Credit(
                        document, Issuer.BANK, s.payment(), s.refund(), 50_000, method, effective));
        documents.permittedVerifier.put(document, UUID.randomUUID());
        send(session, null, s.path(), Map.of("documentId", document))
                .andExpect(status().isUnprocessableEntity());
        documents.permittedVerifier.put(document, actor);
        var confirmed = ok(send(session, null, s.path(), Map.of("documentId", document)));
        assertThat(confirmed.required("status").asText()).isEqualTo("VERIFIED");
        var v = confirmed.required("verification");
        assertThat(v.required("documentId").asText()).isEqualTo(document.toString());
        assertThat(v.required("effectiveAt").asText()).isEqualTo(effective.toString());
        assertThat(Instant.parse(v.required("verifiedAt").asText())).isAfter(effective);
        assertThat(v.required("verifierId").asText()).isEqualTo(actor.toString());
        assertThat(
                        ok(send(session, null, s.path(), Map.of("documentId", document)))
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
                Map.of("status", "VERIFIED", "version", 1, "verifiedAt", storedTime));
        var payload = mapper.readTree(auditRows.getFirst());
        assertThat(payload.required("after")).isEqualTo(expectedAfter);
        assertThat(payload.required("actorId").asText()).isEqualTo(actor.toString());
        assertThat(payload.required("targetId").asText()).isEqualTo(s.refund().toString());
        assertThat(payload.toString()).doesNotContain(method, document.toString());
        while (relay.relayBatch(500) > 0) {}
        var events = ok(read(session, "/api/v1/admin/audit-events?targetType=refund&targetId="
                + s.refund() + "&action=REFUND_CREDIT_VERIFIED")).required("items");
        assertThat(events).hasSize(1);
        var delivered = events.get(0);
        assertThat(delivered.required("after")).isEqualTo(expectedAfter);
        assertThat(delivered.required("actorId").asText()).isEqualTo(actor.toString());
        assertThat(delivered.required("targetId").asText()).isEqualTo(s.refund().toString());
        assertThat(delivered.toString()).doesNotContain(method, document.toString());
        verifyNoInteractions(gateway);
    }

    @Test
    void revokingTheOriginalDelegationClosesAnOpenPageForReadAndWrite() throws Exception {
        staff(QUEUE, "ORDER.VIEW", "ORDER.REFUND");
        var actor = account.getId();
        var session = login(true, null);
        var s = recordedRefund(actor);
        var other = recordedRefund(actor);
        delegate(actor, other);
        read(session, s.path()).andExpect(status().isForbidden());
        UUID mandate = delegate(actor, s);
        ok(read(session, s.path()));
        // A second autocommitted DB transaction changes the actual ledger while the first session
        // stays open.
        assertThat(
                        jdbc.update(
                                """
UPDATE identity.ops_delegation SET revoked_at=now(),version=2,revoker_realm='MASTER',
    revoker_id=grantor_id,revocation_basis_id=? WHERE id=?
""",
                                UUID.randomUUID(),
                                mandate))
                .isOne();
        read(session, s.path()).andExpect(status().isForbidden());
        send(session, null, s.path(), Map.of("documentId", UUID.randomUUID()))
                .andExpect(status().isForbidden());
        ok(read(session, other.path()));
        newAccount();
        staff(QUEUE, "ORDER.VIEW");
        delegate(account.getId(), s);
        var withoutBit = login(true, null);
        read(withoutBit, s.path()).andExpect(status().isForbidden());
        send(withoutBit, null, s.path(), Map.of("documentId", UUID.randomUUID()))
                .andExpect(status().isForbidden());
        verifyNoInteractions(gateway);
    }

    @Test
    void lateRejectionReopensReconciliationWithoutRepeatingPaymentOrLosingVerification()
            throws Exception {
        staff(QUEUE, "ORDER.VIEW", "ORDER.REFUND");
        var first = login(true, null);
        var s = recordedRefund(account.getId());
        delegate(account.getId(), s);
        var doc = UUID.randomUUID();
        documents.permittedVerifier.put(doc, account.getId());
        var method = "fixture-alias-" + UUID.randomUUID();
        documents.boundOriginalMethods.put(s.payment(), method);
        documents.finalCredits.put(
                doc,
                new Credit(
                        doc, Issuer.FINAL_PSP, s.payment(), s.refund(), 50_000, method, effective));
        var confirmed = ok(send(first, null, s.path(), Map.of("documentId", doc)));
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
        delegate(account.getId(), s);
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
        send(second, null, s.path(), Map.of("documentId", doc)).andExpect(status().isConflict());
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
