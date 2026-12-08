package vn.unicom.thi360.audit.capture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.audit.spi.AuditEvent;
import vn.unicom.thi360.audit.spi.AuditRecorder;
import vn.unicom.thi360.shared.outbox.OutboxRelay;
import org.springframework.http.MediaType;
import vn.unicom.thi360.identity.spi.Permissions;

class OperationsEventAllowlistIT extends AbstractIntegrationTest {
    @Autowired AuditRecorder recorder;
    @Autowired TransactionTemplate tx;
    @Autowired JdbcTemplate jdbc;
    @Autowired OutboxRelay relay;

    @Test
    void failedDeliveryInsertRollsBackTheListingAndHidesPrivateTextInThePublicError() throws Exception {
        UUID exam = UUID.randomUUID();
        String marker = "private-listing-diagnostic-" + exam;
        jdbc.update("INSERT INTO exam.exam(id,code,code_normalized,name,scope,timing) VALUES (?,?,?,'Fixture','FULL','SHARED')",
                exam, exam.toString(), exam.toString());
        String filter = "event_fail_" + exam.toString().replace("-", "");
        jdbc.execute("CREATE FUNCTION shared." + filter + "() RETURNS trigger LANGUAGE plpgsql AS $$ "
                + "BEGIN RAISE EXCEPTION 'synthetic capture failure'; END $$");
        try {
            jdbc.execute("CREATE TRIGGER " + filter + " BEFORE INSERT ON shared.outbox_event FOR EACH ROW "
                    + "WHEN (NEW.topic='audit' AND NEW.payload->>'targetId'='" + exam + "') "
                    + "EXECUTE FUNCTION shared." + filter + "()");
            var failure = mockMvc.perform(put("/api/v1/admin/exams/" + exam + "/listing")
                            .with(asUser(Permissions.EXAM_MODIFY)).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"expectedRevision\":0,\"listPriceVnd\":55000,\"summary\":\"" + marker + "\"}"))
                    .andExpect(status().is5xxServerError()).andReturn().getResponse().getContentAsString();
            assertThat(failure).doesNotContain(marker, "synthetic capture failure", filter, "stackTrace");
            assertThat(jdbc.queryForObject("SELECT revision FROM exam.exam WHERE id=?", Long.class, exam)).isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM exam.exam_listing WHERE exam_id=?", Long.class, exam)).isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM audit.operation_transition WHERE target_id=?",
                    Long.class, exam)).isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM shared.outbox_event WHERE payload->>'targetId'=?",
                    Long.class, exam.toString())).isZero();
        } finally {
            jdbc.execute("DROP TRIGGER IF EXISTS " + filter + " ON shared.outbox_event");
            jdbc.execute("DROP FUNCTION shared." + filter + "()");
        }
    }

    @Test
    void publicationOnlySerializesApprovedEvidence() {
        String id = UUID.randomUUID().toString();
        String marker = "synthetic-private-content-" + UUID.randomUUID();
        tx.executeWithoutResult(s -> recorder.record(AuditEvent.builder("EXAM", "EXAM.PUBLISH")
                .target("exam", id, marker).reason(marker)
                .after(Map.of("version", 3, "diagnostic", Map.of("detail", marker))).build()));
        var outbox = jdbc.queryForObject("""
                SELECT payload::text FROM shared.outbox_event WHERE topic='audit' AND payload->>'targetId'=?
                """, String.class, id);
        assertThat(outbox).doesNotContain(marker).contains("version");
        relay.relayBatch();
        var stored = jdbc.queryForObject("""
                SELECT to_jsonb(e)::text FROM audit.audit_event e WHERE target_id=?
                """, String.class, id);
        assertThat(stored).doesNotContain(marker).contains("version");
        assertThat(jdbc.queryForObject("""
                SELECT to_jsonb(t)::text FROM audit.operation_transition t WHERE target_id=?
                """, String.class, UUID.fromString(id))).doesNotContain(marker);
    }
}
