package vn.unicom.thi360.audit.capture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.UUID;
import java.util.Map;
import java.util.BitSet;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.identity.spi.Permission;
import vn.unicom.thi360.audit.application.capture.AiTaskCapture;
import vn.unicom.thi360.audit.spi.AiTask;
import vn.unicom.thi360.audit.spi.AuditEvent;
import vn.unicom.thi360.audit.spi.AuditRecorder;
import vn.unicom.thi360.attempt.domain.AttemptEvent;
import vn.unicom.thi360.attempt.domain.AttemptEventType;
import vn.unicom.thi360.attempt.infrastructure.AttemptEventRepository;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.questionbank.application.QuestionAssetCleanupJob;
import vn.unicom.thi360.questionbank.infrastructure.QuestionContentRevisions;
import vn.unicom.thi360.questionbank.application.QuestionService;
import vn.unicom.thi360.questionbank.domain.QuestionSnapshot;
import vn.unicom.thi360.shared.security.CurrentUser;
import vn.unicom.thi360.shared.security.CurrentUserAuthenticationToken;
import vn.unicom.thi360.shared.security.PermissionSet;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.shared.security.Access;
import vn.unicom.thi360.shared.api.ForbiddenException;
import org.springframework.security.core.context.SecurityContextHolder;
import vn.unicom.thi360.shared.outbox.OutboxRelay;

class OperationsEventProducerIT extends AbstractIntegrationTest {
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired OutboxRelay relay;
    @Autowired QuestionAssetCleanupJob cleanup;
    @Autowired AiTaskCapture ai;
    @Autowired TransactionTemplate tx;
    @Autowired AuditRecorder recorder;
    @Autowired QuestionContentRevisions revisions;
    @Autowired QuestionService questions;
    @Autowired AttemptEventRepository attempts;

    @Test
    void firstDraftEditStillIdentifiesBothVersionsAfterAnotherEdit() throws Exception {
        String url = "/api/v1/admin/questions";
        ObjectNode body = (ObjectNode) mapper.readTree("""
                {"type":"SINGLE_CHOICE","subjectCode":"TOAN","gradeCode":"G10","content":"first",
                 "body":{"type":"SINGLE_CHOICE","options":[{"id":"a","content":"A","correct":true},
                 {"id":"b","content":"B","correct":false}]}}
                """);
        UUID attachment = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO questionbank.question_asset(id,kind,object_key,file_name,mime,size,sha256,created_at)
                VALUES (?,'ATTACHMENT',?,'test.txt','text/plain',1,decode('00','hex'),now()-interval '3 days')
                """, attachment, "test/revision/" + attachment);
        body.putArray("attachmentIds").add(attachment.toString());
        var result = mockMvc.perform(post(url).with(asUser(Permissions.QUESTION_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content(body.toString()))
                .andExpect(status().isCreated()).andReturn();
        UUID id = UUID.fromString(mapper.readTree(result.getResponse().getContentAsString()).at("/summary/id").asText());
        body.remove("attachmentIds");
        for (String content : new String[]{"second", "third"}) {
            long revision = jdbc.queryForObject("SELECT revision FROM questionbank.question WHERE id=?", Long.class, id);
            body.put("expectedRevision", revision).put("content", content);
            mockMvc.perform(put(url + "/" + id).with(asUser(Permissions.QUESTION_MODIFY))
                            .contentType(MediaType.APPLICATION_JSON).content(body.toString()))
                    .andExpect(status().isOk());
        }
        relay.relayBatch();
        var edits = jdbc.queryForList("""
                SELECT before->>'versionId' AS previous, after->>'versionId' AS current
                FROM audit.audit_event WHERE target_id=? AND action='QUESTION.UPDATE' ORDER BY occurred_at,id
                """, id.toString());
        assertThat(edits).hasSize(2);
        String original = (String) edits.getFirst().get("previous");
        String changed = (String) edits.getFirst().get("current");
        assertThat(original).isNotBlank();
        assertThat(changed).isNotBlank().isNotEqualTo(original);
        assertThat(edits.getLast()).containsEntry("previous", changed);
        assertThat(edits.getLast().get("current")).isNotEqualTo(changed);
        try {
            asOperator(PermissionSet.empty());
            assertThatThrownBy(() -> questions.contentRevision(id, UUID.fromString(original)))
                    .isInstanceOf(ForbiddenException.class);
            var bits = new BitSet();
            bits.set(Permission.QUESTION_VIEW.bitIndex());
            asOperator(PermissionSet.ofBitsAndCodes(bits, java.util.Set.of(Permissions.QUESTION_VIEW)));
            assertThat(questions.contentRevision(id, UUID.fromString(original)).content()).contains("first");
            assertThat(questions.contentRevision(id, UUID.fromString(changed)).content()).contains("second");
            assertThat(questions.contentRevision(id, UUID.fromString((String) edits.getLast().get("current")))
                    .content()).contains("third");
        } finally {
            SecurityContextHolder.clearContext();
        }
        cleanup.run();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM questionbank.question_content_revision_asset h
                JOIN questionbank.question_asset a ON a.id=h.asset_id
                WHERE h.revision_id=? AND a.id=?
                """, Long.class, UUID.fromString(original), attachment)).isOne();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM questionbank.question_asset_ref WHERE question_id=? AND asset_id=?
                """, Long.class, id, attachment)).isZero();
        assertThat(jdbc.queryForList("""
                SELECT payload::text FROM shared.outbox_event WHERE topic='audit' AND payload->>'targetId'=?
                """, String.class, id.toString())).allSatisfy(json -> assertThat(json)
                .doesNotContain("first", "second", "third", "options", "snapshotSha256"));
        var originalSnapshot = (ObjectNode) mapper.readTree(jdbc.queryForObject("""
                SELECT snapshot::text FROM questionbank.question_content_revision WHERE id=?
                """, String.class, UUID.fromString(original)));
        QuestionSnapshot rolledBack = mapper.treeToValue(originalSnapshot.put("content", "rollback-only"),
                QuestionSnapshot.class);
        UUID rolledBackId = tx.execute(s -> {
            var revision = revisions.capture(id, rolledBack);
            assertThat(revisions.capture(id, rolledBack)).isEqualTo(revision);
            recorder.record(AuditEvent.builder("QUESTION", "QUESTION.UPDATE").target("QUESTION", id.toString(), null)
                    .transition(revision.id()).after(Map.of("versionId", revision.id())).build());
            s.setRollbackOnly();
            return revision.id();
        });
        assertThat(jdbc.queryForObject("SELECT count(*) FROM questionbank.question_content_revision WHERE id=?",
                Long.class, rolledBackId)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM shared.outbox_event WHERE payload->'after'->>'versionId'=?",
                Long.class, rolledBackId.toString())).isZero();
    }

    private static void asOperator(PermissionSet permissions) {
        var user = new CurrentUser(UUID.randomUUID(), "revision-reader", Realm.APP, Access.MANAGE, permissions);
        SecurityContextHolder.getContext().setAuthentication(new CurrentUserAuthenticationToken(user, "fixture"));
    }

    @Test
    void restoreAuditRevisionsStillOpenAfterTheNextDraftEdit() throws Exception {
        String base = "/api/v1/admin/questions";
        ObjectNode body = (ObjectNode) mapper.readTree("""
                {"type":"SINGLE_CHOICE","subjectCode":"TOAN","gradeCode":"G10","difficultyCode":"NB",
                 "content":"published-original","body":{"type":"SINGLE_CHOICE","options":[
                 {"id":"o1","content":"A","correct":true},{"id":"o2","content":"B","correct":false}]}}
                """);
        var editor = asUser(Permissions.QUESTION_MODIFY);
        var create = mockMvc.perform(post(base).with(editor).header("Idempotency-Key", UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON).content(body.toString()))
                .andExpect(status().isCreated()).andReturn();
        UUID id = UUID.fromString(mapper.readTree(create.getResponse().getContentAsString()).at("/summary/id").asText());
        String path = base + "/" + id;
        changeQuestion(id, post(path + "/ready"), mapper.createObjectNode());
        changeQuestion(id, put(path), body.put("content", "draft-before-restore"));
        changeQuestion(id, post(path + "/versions/1/restore"), mapper.createObjectNode());
        changeQuestion(id, put(path), body.put("content", "later-draft"));
        relay.relayBatch();
        var row = jdbc.queryForMap("""
                SELECT (before->>'versionId')::uuid AS previous,(after->>'versionId')::uuid AS restored,
                       to_jsonb(e)::text AS evidence
                FROM audit.audit_event e WHERE action='QUESTION.RESTORE' AND target_id=?
                """, id.toString());
        assertThat(row.get("previous")).isNotEqualTo(row.get("restored"));
        assertThat((String) row.get("evidence")).doesNotContain("published-original","draft-before-restore","later-draft");
        var bits = new BitSet();
        bits.set(Permission.QUESTION_VIEW.bitIndex());
        try {
            asOperator(PermissionSet.ofBitsAndCodes(bits, java.util.Set.of(Permissions.QUESTION_VIEW)));
            assertThat(questions.contentRevision(id, (UUID) row.get("previous")).content()).contains("draft-before-restore");
            assertThat(questions.contentRevision(id, (UUID) row.get("restored")).content()).contains("published-original");
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private void changeQuestion(UUID question, MockHttpServletRequestBuilder request,
            ObjectNode body) throws Exception {
        long revision = jdbc.queryForObject("SELECT revision FROM questionbank.question WHERE id=?", Long.class, question);
        mockMvc.perform(request.with(asUser(Permissions.QUESTION_MODIFY)).contentType(MediaType.APPLICATION_JSON)
                .content(body.put("expectedRevision", revision).toString())).andExpect(status().isOk());
    }

    @Test
    void removingAChildImageFromADraftPreservesItsFirstRevisionReference() throws Exception {
        UUID image = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO questionbank.question_asset(id,kind,object_key,file_name,mime,size,sha256,created_at)
                VALUES (?,'IMAGE',?,'test.png','image/png',1,decode('00','hex'),now()-interval '3 days')
                """, image, "test/set-history/" + image);
        String url = "/api/v1/admin/questions";
        ObjectNode request = (ObjectNode) mapper.readTree("""
                {"type":"QUESTION_SET","subjectCode":"TOAN","gradeCode":"G10","difficultyCode":"NB","taskTypeCode":"SINGLE",
                 "body":{"type":"QUESTION_SET","passage":"Passage","children":[
                  {"type":"SHORT_ANSWER","content":"First child","body":{"type":"SHORT_ANSWER","answers":["42"]}},
                  {"type":"SHORT_ANSWER","content":"Second child","body":{"type":"SHORT_ANSWER","answers":["10"]}}]}}
                """);
        ObjectNode first = (ObjectNode) request.at("/body/children/0");
        first.put("content", "<p>First child<img data-asset-id='" + image + "'></p>");
        var created = mapper.readTree(mockMvc.perform(post(url).with(asUser(Permissions.QUESTION_MODIFY))
                .header("Idempotency-Key", UUID.randomUUID()).contentType(MediaType.APPLICATION_JSON)
                .content(request.toString())).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        UUID question = UUID.fromString(created.at("/summary/id").asText());
        for (int i=0; i<2; i++) {
            ((ObjectNode) request.at("/body/children/" + i)).put("id", created.at("/body/children/" + i + "/id").asText());
        }
        request.put("expectedRevision", jdbc.queryForObject("SELECT revision FROM questionbank.question WHERE id=?",
                Long.class, question));
        first.put("content", "First child without an image");
        mockMvc.perform(put(url + "/" + question).with(asUser(Permissions.QUESTION_MODIFY))
                .contentType(MediaType.APPLICATION_JSON).content(request.toString())).andExpect(status().isOk());
        relay.relayBatch();
        UUID previous = jdbc.queryForObject("""
                SELECT (before->>'versionId')::uuid FROM audit.audit_event WHERE action='QUESTION.UPDATE' AND target_id=?
                """, UUID.class, question.toString());
        cleanup.run();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM questionbank.question_content_revision_asset h
                JOIN questionbank.question_asset a ON a.id=h.asset_id WHERE h.revision_id=? AND a.id=?
                """, Long.class, previous, image)).isOne();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM questionbank.question_asset_ref WHERE asset_id=?",
                Long.class, image)).isZero();
    }

    @Test
    void syntheticAiSourceSeparatesQueuedWorkFromConfirmedFailure() {
        UUID task = UUID.randomUUID(), requested = UUID.randomUUID(), failed = UUID.randomUUID();
        tx.executeWithoutResult(s -> {
            ai.record(task, requested, AiTask.Feature.EXPLANATION, AiTask.State.REQUESTED, 1, null);
            ai.record(task, failed, AiTask.Feature.EXPLANATION, AiTask.State.FAILED, 1,
                    AiTask.Failure.TIMEOUT);
            ai.record(task, failed, AiTask.Feature.EXPLANATION, AiTask.State.FAILED, 1,
                    AiTask.Failure.TIMEOUT);
        });
        relay.relayBatch();
        assertThat(jdbc.queryForList("SELECT action FROM audit.audit_event WHERE target_id=?", String.class,
                task.toString())).containsExactlyInAnyOrder("AI_TASK_REQUESTED", "AI_TASK_FAILED");
        assertThat(jdbc.queryForObject("""
                SELECT error_code FROM audit.audit_event WHERE target_id=? AND action='AI_TASK_FAILED'
                """, String.class, task.toString())).isEqualTo("TIMEOUT");
    }

    @Test
    void batchStartAndAutomaticGradeWriteOneEventEachAndOmitHumanGradeDuplicates() {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO attempt.attempt(id,user_id,exam_id,entitlement_id,grant_id,exam_kind_code,exam_name,
                    exam_version_no,scope,timing,navigation_mode,seed,generation_token,state,result_view)
                VALUES (?,?,?,?,?,'SYN','Synthetic',1,'FULL','SHARED','FREE',1,?,'STARTING','SCORE')
                """, id, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        Instant at = Instant.now();
        var started = new AttemptEvent(UUID.randomUUID(), id, AttemptEventType.STARTED, null, null, at,
                Map.of("versionNo", 1, "unsafe", "attempt-private-marker"));
        var graded = new AttemptEvent(UUID.randomUUID(), id, AttemptEventType.GRADED, null, null, at,
                Map.of("pendingReview", false));
        tx.executeWithoutResult(s -> {
            attempts.saveAll(List.of(started, graded));
            attempts.save(graded);
            attempts.save(new AttemptEvent(UUID.randomUUID(), id, AttemptEventType.GRADED, null, null, at,
                    Map.of("essayGradeId", UUID.randomUUID().toString())));
        });
        relay.relayBatch();
        assertThat(jdbc.queryForList("SELECT action FROM audit.audit_event WHERE target_id=?", String.class,
                id.toString())).containsExactlyInAnyOrder("ATTEMPT_STARTED", "ATTEMPT_GRADED");
        assertThat(jdbc.queryForObject("""
                SELECT to_jsonb(e)::text FROM audit.audit_event e WHERE target_id=? AND action='ATTEMPT_STARTED'
                """, String.class, id.toString())).doesNotContain("attempt-private-marker").contains("versionNo");
    }

    @ParameterizedTest
    @EnumSource(AuditEvent.Operation.class)
    void producerContractPreservesOnlyTheSourceReference(AuditEvent.Operation operation) {
        UUID source = UUID.randomUUID(), change = UUID.randomUUID(), result = UUID.randomUUID();
        var event = operation.on(source, change).reason("VERIFIED_RECEIPT").after(Map.of("sourceResultId", result,
                "messages", Map.of("private", "synthetic-conversation"))).build();
        tx.executeWithoutResult(s -> {
            recorder.record(event);
            recorder.record(event);
        });
        relay.relayBatch();
        assertThat(jdbc.queryForList("""
                SELECT after::text FROM audit.audit_event WHERE action=? AND target_id=? AND reason='VERIFIED_RECEIPT'
                """, String.class, operation.name(), source.toString())).singleElement().asString()
                .contains(result.toString()).doesNotContain("messages", "synthetic-conversation");
    }

    @Test
    void changingTheListingWritesBothPricesButNoMarketingCopy() throws Exception {
        UUID exam = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO exam.exam(id,code,code_normalized,name,scope,timing)
                VALUES (?,?,?,'Event price fixture','FULL','SHARED')
                """, exam, exam.toString(), exam.toString());
        var original = jdbc.queryForObject("SELECT revision FROM exam.exam WHERE id=?", Long.class, exam);
        UUID editor = UUID.randomUUID();
        var body = mapper.createObjectNode().put("expectedRevision", original).put("listPriceVnd", 45000)
                .put("summary", "private-copy-marker");
        String url = "/api/v1/admin/exams/" + exam + "/listing";
        mockMvc.perform(put(url).with(asUser(editor, "price-editor", Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON).content(body.toString())).andExpect(status().isOk());
        body.put("expectedRevision", jdbc.queryForObject("SELECT revision FROM exam.exam WHERE id=?", Long.class, exam))
                .put("listPriceVnd", 55000);
        mockMvc.perform(put(url).with(asUser(editor, "price-editor", Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON).content(body.toString())).andExpect(status().isOk());
        relay.relayBatch();
        var prices = jdbc.queryForObject("""
                SELECT to_jsonb(e)::text FROM audit.audit_event e WHERE action='EXAM_LISTING_UPDATED'
                AND target_id=? AND before->>'listPriceVnd'='45000' AND after->>'listPriceVnd'='55000'
                """, String.class, exam.toString());
        assertThat(prices).doesNotContain("private-copy-marker");
        var priceEvent = mapper.readTree(prices);
        assertThat(priceEvent.get("actor_type").asInt()).isEqualTo(1);
        assertThat(priceEvent.get("actor_id").asText()).isEqualTo(editor.toString());
    }
}
