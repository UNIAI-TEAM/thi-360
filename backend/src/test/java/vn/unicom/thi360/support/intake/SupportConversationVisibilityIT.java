package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

import vn.unicom.thi360.support.intake.spi.SupportCaseChanges;

import java.util.*;

class SupportConversationVisibilityIT extends SupportHttpFixture {
    @Autowired SupportCaseChanges cases;
    @Autowired TransactionTemplate tx;

    @Test
    void twoFilesReplayWithoutDuplicationAndDisappearOnWithdrawal() throws Exception {
        var learner = login(false, ANDROID);
        UUID ticket = create(learner, ANDROID);
        String key = key(), path = TICKETS + "/" + ticket + "/messages";
        UUID a = uploads.upload(account.getId(), key, "a.pdf"),
                b = uploads.upload(account.getId(), key, "b.png");
        var body = Map.of("messageKey", key, "text", "Supplement", "fileIds", List.of(a, b));
        var receipt = ok(send(learner, ANDROID, path, body));
        assertThat(receipt.required("fileIds")).hasSize(2);
        var before = counts();
        var second = login(false, IOS);
        assertThat(ok(send(second, IOS, path, body))).isEqualTo(receipt);
        assertThat(ok(read(second, TICKETS + "/" + ticket + "/receipts/" + key)))
                .isEqualTo(receipt);
        send(
                        second,
                        IOS,
                        path,
                        Map.of("messageKey", key, "text", "Supplement", "fileIds", List.of(a)))
                .andExpect(status().isConflict());
        assertThat(counts()).isEqualTo(before);
        assertThat(
                        jdbc.queryForObject(
                                "select count(*) from support.message_file where"
                                        + " message_id=?::uuid",
                                Long.class,
                                receipt.required("messageId").asText()))
                .isEqualTo(2);
        uploads.available.remove(a);
        assertThat(ok(read(second, path)).toString())
                .contains("b.png")
                .doesNotContain("a.pdf", a.toString());
        assertThat(ok(send(second, IOS, path, body)).required("fileIds")).hasSize(1);
        tx.executeWithoutResult(
                s ->
                        cases.hideMessage(
                                ticket, UUID.fromString(receipt.required("messageId").asText())));
        assertThat(ok(read(second, path)).toString())
                .doesNotContain("Supplement", "b.png", b.toString());
        assertThat(
                        ok(read(second, TICKETS + "/" + ticket + "/receipts/" + key))
                                .required("fileIds")
                                .isEmpty())
                .isTrue();
    }

    @Test
    void internalContentNeverEntersLearnerReadsOrAuditAndGroupRevocationStopsReplay()
            throws Exception {
        var learner = login(false, ANDROID);
        UUID id = create(learner, ANDROID);
        newAccount();
        staff(QUEUE, "SUPPORT.VIEW", "SUPPORT.MODIFY");
        var agent = login(true, null);
        String path = "/api/v1/admin/support/tickets/" + id;
        String key = key(), marker = "staff-only-" + key, name = marker + ".pdf";
        UUID file = uploads.upload(account.getId(), key, name);
        var note =
                Map.of(
                        "expectedVersion",
                        0,
                        "messageKey",
                        key,
                        "text",
                        marker,
                        "fileIds",
                        List.of(file));
        var receipt = ok(send(agent, null, path + "/notes", note));
        assertThat(ok(send(agent, null, path + "/notes", note))).isEqualTo(receipt);
        assertThat(ok(read(agent, path + "/messages")).toString()).contains(marker, name);
        String replyKey = key();
        ok(
                send(
                        agent,
                        null,
                        path + "/replies",
                        Map.of(
                                "expectedVersion",
                                1,
                                "messageKey",
                                replyKey,
                                "text",
                                "Public reply")));
        assertThat(ok(read(learner, TICKETS + "/" + id + "/messages")).toString())
                .contains("Public reply")
                .doesNotContain(marker, name, file.toString(), "NOTE", "visibility");
        assertThat(ok(read(learner, TICKETS + "/" + id + "/receipts/" + key)).toString())
                .contains("NOT_RECORDED")
                .doesNotContain(file.toString(), marker);
        assertThat(ok(read(learner, ROOT + "/receipts")).toString())
                .doesNotContain(marker, file.toString(), "Public reply");
        assertThat(
                        jdbc.queryForList(
                                "select payload::text from shared.outbox_event where"
                                        + " payload->>'targetId'=?",
                                String.class,
                                id.toString()))
                .hasSize(3)
                .noneMatch(
                        v ->
                                v.contains(marker)
                                        || v.contains(file.toString())
                                        || v.contains("Public reply"));
        jdbc.update(
                "delete from identity.ops_group_grant where principal_id=? and kind='QUEUE'",
                account.getId());
        var beforeDenials = counts();
        read(agent, path).andExpect(status().isNotFound());
        send(agent, null, path + "/notes", note)
                .andExpect(status().isNotFound())
                .andExpect(
                        org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath(
                                        "$.code")
                                .value("NOT_FOUND"));
        newAccount();
        staff(QUEUE, "SUPPORT.VIEW");
        var view = login(true, null);
        ok(read(view, path));
        send(
                        view,
                        null,
                        path + "/replies",
                        Map.of("expectedVersion", 2, "messageKey", key(), "text", "Denied"))
                .andExpect(status().isForbidden())
                .andExpect(
                        org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath(
                                        "$.code")
                                .value("FORBIDDEN"));
        assertThat(counts()).isEqualTo(beforeDenials);
        newAccount();
        staff(UUID.randomUUID(), "SUPPORT.VIEW", "SUPPORT.MODIFY");
        var foreign = login(true, null);
        read(foreign, path).andExpect(status().isNotFound());
        assertThat(ok(read(foreign, "/api/v1/admin/support/tickets")).required("items").isEmpty())
                .isTrue();
    }

    @Test
    void closureOnlyAllowsANewRelatedIntentAndLogoutInvalidatesOldReceipt() throws Exception {
        var learner = login(false, ANDROID);
        UUID ticket = create(learner, ANDROID), actor = UUID.randomUUID();
        String key = key();
        var msg = Map.of("messageKey", key, "text", "Recorded before close");
        String path = TICKETS + "/" + ticket + "/messages";
        var receipt = ok(send(learner, ANDROID, path, msg));
        tx.executeWithoutResult(s -> cases.resolve(ticket, 1, actor, key(), "Resolution"));
        assertThat(ok(send(learner, ANDROID, path, msg))).isEqualTo(receipt);
        send(learner, ANDROID, path, Map.of("messageKey", key(), "text", "New message"))
                .andExpect(status().isConflict());
        String relatedKey = key();
        var body = new HashMap<>(createBody(relatedKey));
        body.put("relatedTicketId", ticket);
        var related = ok(send(learner, ANDROID, TICKETS, body));
        assertThat(related.required("ticketId").asText()).isNotEqualTo(ticket.toString());
        assertThat(
                        ok(read(learner, TICKETS + "/" + related.required("ticketId").asText()))
                                .required("relatedTicketId")
                                .asText())
                .isEqualTo(ticket.toString());
        assertThat(ok(read(learner, TICKETS + "/" + ticket)).required("state").asText())
                .isEqualTo("RESOLVED");
        mockMvc.perform(tokenRequest(learner, "logout")).andExpect(status().is2xxSuccessful());
        read(learner, ROOT + "/receipts/" + relatedKey).andExpect(status().isUnauthorized());
    }
}
