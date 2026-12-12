package vn.unicom.thi360.commerce.refund;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;

public final class VerifiedRefundClaimFixture {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final MockMvc http;
    private final String origin;
    private final Set<UUID> payments = new HashSet<>();

    public VerifiedRefundClaimFixture(JdbcTemplate db, ObjectMapper json, MockMvc http, String origin) {
        this.db = db;
        this.json = json;
        this.http = http;
        this.origin = origin;
    }

    public UUID finding(UUID payment, UUID canonicalCase, long ceiling) {
        UUID document = UUID.randomUUID();
        int inserted = db.update("""
                INSERT INTO commerce.refund_source_finding
                    (document_id,canonical_case_id,payment_id,original_txn_ref,ceiling_vnd,verified_at)
                SELECT ?,?,id,txn_ref,?,now() FROM commerce.payment WHERE id=?
                """, document, canonicalCase, ceiling, payment);
        if (inserted != 1) throw new IllegalArgumentException("No such fixture payment");
        payments.add(payment);
        return document;
    }

    public UUID approve(String code, UUID payment, UUID document, long amount, UUID previous,
                        RequestPostProcessor actor) throws Exception {
        var body = new LinkedHashMap<String, Object>();
        body.put("sourceCaseId", document);
        body.put("amountVnd", amount);
        body.put("reason", "Verified source finding");
        if (previous != null) body.put("previousDecisionId", previous);
        var response = http.perform(post("/api/v1/admin/orders/{code}/payments/{id}/refund-decisions", code, payment)
                        .with(actor).header(HttpHeaders.ORIGIN, origin).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(body))).andExpect(status().isOk()).andReturn().getResponse();
        return UUID.fromString(json.readTree(response.getContentAsByteArray()).required("id").asText());
    }

    public UUID first(String code, UUID payment, long amount, RequestPostProcessor actor) throws Exception {
        return approve(code, payment, finding(payment, UUID.randomUUID(), amount), amount, null, actor);
    }

    public UUID excess(String code, UUID payment, long amount, RequestPostProcessor actor) throws Exception {
        payments.add(payment);
        return approve(code, payment, payment, amount, null, actor);
    }

    public UUID latest(UUID payment) {
        return db.queryForObject("""
                SELECT id FROM commerce.refund_decision d WHERE payment_id=? AND NOT EXISTS
                (SELECT FROM commerce.refund_decision child WHERE child.previous_id=d.id)
                """, UUID.class, payment);
    }

    public UUID next(String code, UUID payment, long amount, RequestPostProcessor actor) throws Exception {
        var prior = db.queryForList("""
                SELECT id FROM commerce.refund_decision d WHERE payment_id=? AND NOT EXISTS
                (SELECT FROM commerce.refund_decision child WHERE child.previous_id=d.id)
                """, UUID.class, payment);
        return approve(code, payment, finding(payment, UUID.randomUUID(), amount), amount,
                prior.isEmpty() ? null : prior.getFirst(), actor);
    }

    public void settlement(UUID decision, String reference, long amount) {
        db.update("""
                INSERT INTO commerce.verified_manual_settlement(external_ref,decision_id,amount_vnd,verified_at)
                VALUES (?,?,?,now())
                """, reference, decision, amount);
    }

    public void cleanup() {
        for (UUID payment : payments) {
            db.update("DELETE FROM commerce.refund_credit_verification WHERE payment_id=?", payment);
            db.update("DELETE FROM commerce.verified_manual_settlement WHERE decision_id IN "
                    + "(SELECT id FROM commerce.refund_decision WHERE payment_id=?)", payment);
            db.update("DELETE FROM commerce.refund WHERE payment_id=?", payment);
            CommerceTestFixtures.deleteRefundMoneyArtifactsForPayment(db, payment);
            db.update("DELETE FROM commerce.order_line_return WHERE decision_id IN "
                    + "(SELECT id FROM commerce.refund_decision WHERE payment_id=?) "
                    + "OR order_id IN (SELECT order_id FROM commerce.payment WHERE id=?)", payment, payment);
            db.update("DELETE FROM commerce.refund_decision_ticket WHERE decision_id IN "
                    + "(SELECT id FROM commerce.refund_decision WHERE payment_id=?)", payment);
            db.update("DELETE FROM commerce.refund_decision WHERE payment_id=?", payment);
            db.update("DELETE FROM commerce.verified_refund_claim WHERE payment_id=?", payment);
            db.update("DELETE FROM commerce.refund_source_finding WHERE payment_id=?", payment);
        }
        payments.clear();
    }
}
