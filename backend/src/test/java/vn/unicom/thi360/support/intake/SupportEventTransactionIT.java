package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

import vn.unicom.thi360.audit.spi.AuditEvent;
import vn.unicom.thi360.audit.spi.AuditRecorder;

import java.util.*;

class SupportEventTransactionIT extends SupportHttpFixture {
    @Autowired AuditRecorder audit;
    @Autowired TransactionTemplate tx;

    @Test
    void failedFileBindingRollsBackTicketAndFirstLinkBeforeSameIntentRecovers() throws Exception {
        var session = login(false, ANDROID);
        String key = key();
        var a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        if (a.compareTo(b) > 0) {
            var tmp = a;
            a = b;
            b = tmp;
        }
        uploads.available.put(a, new FileFixture.Upload(account.getId(), key, "first.pdf"));
        var body = new HashMap<>(createBody(key));
        body.put("fileIds", List.of(a, b));
        var before = counts();
        send(session, ANDROID, TICKETS, body).andExpect(status().isNotFound());
        assertThat(counts()).isEqualTo(before);
        assertThat(ok(read(session, ROOT + "/receipts/" + key)).required("result").asText())
                .isEqualTo("NOT_RECORDED");
        uploads.available.put(b, new FileFixture.Upload(account.getId(), key, "second.pdf"));
        var receipt = ok(send(session, ANDROID, TICKETS, body));
        assertThat(ok(send(session, ANDROID, TICKETS, body))).isEqualTo(receipt);
        var after = counts();
        assertThat(after)
                .containsExactly(
                        before.get(0) + 1, before.get(1) + 1, before.get(2) + 2, before.get(3) + 1);
        UUID id = UUID.fromString(receipt.required("ticketId").asText());
        assertEvent(id, AuditEvent.Operation.TICKET_RECEIVED);
    }

    @Test
    void outboxFailureRollsBackMessageReceiptVersionAndTransitionClaim() throws Exception {
        var session = login(false, ANDROID);
        UUID id = create(session, ANDROID);
        var path = TICKETS + "/" + id + "/messages";
        var key = key();
        var cmd =
                Map.of(
                        "messageKey",
                        key,
                        "text",
                        "Private fixture",
                        "fileIds",
                        List.of(uploads.upload(account.getId(), key, "private.pdf")));
        var before = counts();
        String constraint = "sup_fixture_" + id.toString().replace("-", "");
        jdbc.execute(
                "ALTER TABLE shared.outbox_event ADD CONSTRAINT "
                        + constraint
                        + " CHECK (NOT (payload->>'targetId'='"
                        + id
                        + "' AND payload->>'action'='TICKET_SUPPLEMENTED')) NOT VALID");
        try {
            send(session, ANDROID, path, cmd).andExpect(status().is5xxServerError());
        } finally {
            jdbc.execute("ALTER TABLE shared.outbox_event DROP CONSTRAINT " + constraint);
        }
        assertThat(counts()).isEqualTo(before);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT version FROM support.ticket WHERE id=?", Long.class, id))
                .isZero();
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM audit.operation_transition WHERE target_id=?",
                                Long.class,
                                id))
                .isOne();
        assertThat(
                        ok(read(session, TICKETS + "/" + id + "/receipts/" + key))
                                .required("result")
                                .asText())
                .isEqualTo("NOT_RECORDED");
        var receipt = ok(send(session, ANDROID, path, cmd));
        assertThat(ok(send(session, ANDROID, path, cmd))).isEqualTo(receipt);
        assertEvent(id, AuditEvent.Operation.TICKET_SUPPLEMENTED);
    }

    private void assertEvent(UUID id, AuditEvent.Operation op) {
        var message =
                jdbc.queryForObject(
                        "SELECT id FROM support.message WHERE ticket_id=? AND kind=?",
                        UUID.class,
                        id,
                        op == AuditEvent.Operation.TICKET_RECEIVED ? "INITIAL" : "SUPPLEMENT");
        var transition = op.name() + ":" + message;
        var event =
                jdbc.queryForObject(
                        """
                        SELECT event_id FROM audit.operation_transition WHERE module='support'
                        AND target_id=? AND transition_key=?
                        """,
                        UUID.class,
                        id,
                        transition);
        var cmd = op.on(id, message).build();
        tx.executeWithoutResult(ignored -> audit.record(cmd));
        long n =
                jdbc.queryForObject(
                        """
SELECT count(*) FROM shared.outbox_event WHERE payload->>'id'=? AND id<>? AND payload->>'action'=?
AND payload->>'targetId'=? AND payload->'after'->>'ticketId'=? AND payload->>'actorId'=?
""",
                        Long.class,
                        event.toString(),
                        event,
                        op.name(),
                        id.toString(),
                        id.toString(),
                        account.getId().toString());
        assertThat(n).isOne();
    }
}
