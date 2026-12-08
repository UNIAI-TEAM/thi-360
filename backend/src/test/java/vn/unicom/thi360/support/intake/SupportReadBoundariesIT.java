package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;

import vn.unicom.thi360.shared.api.VersionConflictException;
import vn.unicom.thi360.support.intake.spi.SupportCaseChanges;

import java.sql.Timestamp;
import java.time.*;
import java.util.*;

class SupportReadBoundariesIT extends SupportHttpFixture {
    @MockitoSpyBean Clock clock;
    @Autowired TransactionTemplate tx;
    @Autowired SupportCaseChanges cases;

    @Test
    void deadlineAndErasureApplyToEveryReaderWithoutResurrectingContent() throws Exception {
        var student = login(false, ANDROID);
        var owner = account;
        UUID id = create(student, ANDROID);
        String key = key(),
                path = TICKETS + "/" + id + "/messages",
                desk = "/api/v1/admin/support/tickets/" + id + "/messages";
        UUID file = uploads.upload(account.getId(), key, "expiry.pdf");
        var cmd = Map.of("messageKey", key, "text", "Expiry marker", "fileIds", List.of(file));
        var receipt = ok(send(student, ANDROID, path, cmd));
        UUID message = UUID.fromString(receipt.required("messageId").asText());
        newAccount();
        staff(QUEUE, "SUPPORT.VIEW", "SUPPORT.MODIFY");
        var agent = login(true, null);
        account = owner;
        Instant now = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        org.mockito.Mockito.doReturn(now).when(clock).instant();
        Duration life = Duration.ofDays(90);
        for (int micros : List.of(1, 0, -1)) {
            setTime(message, now.minus(life).plusNanos(micros * 1000L));
            checkReads(student, agent, id, key, path, desk, cmd, file, micros > 0);
        }
        setTime(message, now.minus(life).minusSeconds(5));
        tx.executeWithoutResult(s -> cases.resolve(id, 1, UUID.randomUUID(), key(), "Resolved"));
        checkReads(student, agent, id, key, path, desk, cmd, file, false);
        setTime(message, now.minus(life).minusSeconds(50));
        for (int micros : List.of(1, 0, -1)) {
            jdbc.update(
                    "UPDATE support.ticket SET closed_at=? WHERE id=?",
                    Timestamp.from(now.minus(life).plusNanos(micros * 1000L)),
                    id);
            checkReads(student, agent, id, key, path, desk, cmd, file, micros > 0);
        }
        setTime(message, now.minusSeconds(100));
        jdbc.update(
                "UPDATE support.ticket SET closed_at=? WHERE id=?",
                Timestamp.from(now.minusSeconds(1)),
                id);
        tx.executeWithoutResult(s -> cases.eraseMessage(id, message));
        checkReads(student, agent, id, key, path, desk, cmd, file, false);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT body IS NULL FROM support.message WHERE id=?",
                                Boolean.class,
                                message))
                .isTrue();
    }

    private void setTime(UUID message, Instant at) {
        jdbc.update(
                "UPDATE support.message SET received_at=? WHERE id=?", Timestamp.from(at), message);
    }

    private void checkReads(
            Session student,
            Session agent,
            UUID id,
            String key,
            String path,
            String desk,
            Object cmd,
            UUID file,
            boolean visible)
            throws Exception {
        for (var json : List.of(ok(read(student, path)), ok(read(agent, desk)))) {
            for (String token : List.of("Expiry marker", "expiry.pdf", file.toString()))
                assertThat(json.toString().contains(token)).isEqualTo(visible);
        }
        for (var json :
                List.of(
                        ok(read(student, TICKETS + "/" + id + "/receipts/" + key)),
                        ok(send(student, ANDROID, path, cmd)))) {
            assertThat(json.required("result").asText()).isEqualTo("RECORDED");
            assertThat(json.required("fileIds").toString().contains(file.toString()))
                    .isEqualTo(visible);
            assertThat(json.toString()).doesNotContain("Expiry marker", "expiry.pdf");
        }
    }

    @Test
    void tiedRowsPaginateOnceAndCursorsAreBoundToOwnerGroupAndTicket() throws Exception {
        var student = login(false, ANDROID);
        UUID id = create(student, ANDROID),
                second = create(student, ANDROID),
                third = create(student, ANDROID);
        var ids = Set.of(id.toString(), second.toString(), third.toString());
        String path = TICKETS + "/" + id + "/messages";
        for (int i = 0; i < 2; i++)
            ok(send(student, ANDROID, path, Map.of("messageKey", key(), "text", "Body " + i)));
        jdbc.update(
                "UPDATE support.ticket SET received_at=date_trunc('day',now()) WHERE owner_id=?",
                account.getId());
        jdbc.update(
                "UPDATE support.message SET received_at=date_trunc('day',now()) WHERE ticket_id=?",
                id);
        var owner = account;
        String ticketCursor = pages(student, TICKETS, "ticketId", ids);
        pages(student, ROOT + "/receipts", "ticketId", ids);
        var messages =
                new HashSet<>(
                        jdbc.queryForList(
                                "SELECT id::text FROM support.message WHERE ticket_id=?",
                                String.class,
                                id));
        String messageCursor = pages(student, path, "messageId", messages);
        for (String bad :
                List.of(
                        TICKETS + "?size=0",
                        TICKETS + "?size=101",
                        TICKETS + "?cursor=bad",
                        ROOT + "/receipts?cursor=" + ticketCursor,
                        TICKETS + "/" + second + "/messages?cursor=" + messageCursor)) {
            read(student, bad)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
        newAccount();
        staff(QUEUE, "SUPPORT.VIEW", "SUPPORT.MODIFY");
        var agent = login(true, null);
        read(agent, TICKETS + "?cursor=" + ticketCursor).andExpect(status().isBadRequest());
        String desk = "/api/v1/admin/support/tickets";
        var page = ok(read(agent, desk + "?size=1"));
        String token = page.required("nextCursor").asText();
        UUID other = UUID.randomUUID();
        jdbc.update(
                "UPDATE identity.ops_group_grant SET group_key=? WHERE principal_id=? AND"
                    + " kind='QUEUE'",
                other.toString(),
                account.getId());
        read(agent, desk + "?cursor=" + token).andExpect(status().isBadRequest());
        jdbc.update(
                "UPDATE identity.ops_group_grant SET group_key=? WHERE principal_id=? AND"
                    + " kind='QUEUE'",
                QUEUE.toString(),
                account.getId());
        var before = counts();
        for (String endpoint : List.of("replies", "notes")) {
            send(agent, null, desk + "/" + id + "/" + endpoint,
                            Map.of("messageKey", key(), "text", "Stale", "expectedVersion", 1))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));
        }
        assertThat(counts()).isEqualTo(before);
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> cases.startOrTransfer(id, 1, other)))
                .isInstanceOf(VersionConflictException.class);
        assertThatThrownBy(
                        () ->
                                tx.executeWithoutResult(
                                        s -> cases.resolve(id, 1, owner.getId(), key(), "Stale")))
                .isInstanceOf(VersionConflictException.class);
        assertThat(ok(read(agent, desk + "/" + id)).required("version").asLong()).isEqualTo(2);
    }

    @Test
    void learnerStateFilterPrecedesPageLimitAndKeepsOwnerAndCursorScope() throws Exception {
        var a = login(false, ANDROID);
        UUID first = create(a, ANDROID), second = create(a, ANDROID);
        for (UUID id : List.of(first, second)) {
            resolveCurrent(id);
        }
        UUID newest = create(a, ANDROID);
        assertThat(ok(read(a, TICKETS + "?size=1")).at("/items/0/ticketId").asText()).isEqualTo(newest.toString());
        newAccount();
        var b = login(false, ANDROID);
        UUID foreign = create(b, ANDROID);
        resolveCurrent(foreign);
        String filtered = TICKETS + "?state=RESOLVED&size=1";
        var page = ok(read(a, filtered));
        assertThat(page.at("/items/0/state").asText()).isEqualTo("RESOLVED");
        String cursor = page.required("nextCursor").textValue();
        assertThat(cursor).isNotBlank();
        var next = ok(read(a, filtered + "&cursor=" + cursor));
        assertThat(List.of(page.at("/items/0/ticketId").asText(), next.at("/items/0/ticketId").asText()))
                .containsExactlyInAnyOrder(first.toString(), second.toString());
        assertThat(next.required("nextCursor").isNull()).isTrue();
        assertThat(ok(read(b, filtered)).at("/items/0/ticketId").asText()).isEqualTo(foreign.toString());
        assertThat(ok(read(a, TICKETS + "?state=IN_PROGRESS")).required("items")).isEmpty();
        read(a, TICKETS + "?state=NEW&cursor=" + cursor).andExpect(status().isBadRequest());
        read(b, filtered + "&cursor=" + cursor).andExpect(status().isBadRequest());
        read(a, TICKETS + "?state=NOT_A_STATE").andExpect(status().isBadRequest());
    }

    private void resolveCurrent(UUID id) {
        tx.executeWithoutResult(s -> cases.resolve(id, cases.lock(id).version(), UUID.randomUUID(), key(), "Complete"));
    }

    private String pages(Session s, String path, String field, Set<String> ids) throws Exception {
        Set<String> seen = new HashSet<>();
        String cursor = "", first = null;
        do {
            JsonNode page = ok(read(s, path + "?size=1" + cursor)), items = page.required("items");
            assertThat(items).hasSize(1);
            assertThat(seen.add(items.get(0).required(field).asText())).isTrue();
            String next = page.required("nextCursor").asText(null);
            if (first == null) first = next;
            cursor = next == null ? "" : "&cursor=" + next;
        } while (!cursor.isEmpty());
        assertThat(seen).isEqualTo(ids);
        return first;
    }
}
