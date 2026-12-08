package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.support.intake.spi.SupportCaseChanges;

class SupportPublicTimelineIT extends SupportHttpFixture {
    @Autowired TransactionTemplate tx;
    @Autowired SupportCaseChanges cases;

    @Test
    void titleUsesOnlyTheOwnersVisibleOpeningMessage() throws Exception {
        var learner = login(false, ANDROID);
        String prefix = "Cần kiểm tra " + "📝".repeat(66);
        var receipt = ok(send(learner, ANDROID, TICKETS, Map.of("requestKey", key(),
                "category", "OTHER", "description", "Cần\n  kiểm\ttra " + "📝".repeat(80) + " END")));
        UUID id = UUID.fromString(receipt.required("ticketId").asText());
        String detail = TICKETS + "/" + id;
        ok(send(learner, ANDROID, detail + "/messages", Map.of("messageKey",key(),"text","Later supplement")));
        newAccount();
        staff(QUEUE,"SUPPORT.VIEW","SUPPORT.MODIFY");
        var peer = login(true,null);
        var desk = "/api/v1/admin/support/tickets/" + id;
        ok(send(peer,null,desk + "/notes",staffText(1,"Staff-only note")));
        var row = ok(read(learner,TICKETS)).required("items").get(0);
        assertThat(row.required("shortTitle").asText()).isEqualTo(prefix + "…");
        assertThat(ok(read(learner,detail))).isEqualTo(row);
        assertThat(ok(read(peer,desk)).required("ticket").has("shortTitle")).isFalse();
        assertThat(ok(read(peer,TICKETS)).required("items")).isEmpty();
        assertThat(ok(read(learner,ROOT + "/receipts")).toString()).doesNotContain("shortTitle","Cần");
        var opening = jdbc.queryForObject("SELECT id FROM support.message WHERE ticket_id=? AND kind='INITIAL'",UUID.class,id);
        dateMessage(opening,Instant.now().minus(91,ChronoUnit.DAYS));
        assertThat(ok(read(learner,TICKETS)).at("/items/0").has("shortTitle")).isFalse();
        dateMessage(opening,Instant.now());
        tx.executeWithoutResult(s -> cases.hideMessage(id,opening));
        assertThat(ok(read(learner,detail)).has("shortTitle")).isFalse();
        assertThat(ok(read(learner,TICKETS)).at("/items/0").has("shortTitle")).isFalse();
    }

    @Test
    void listAndDetailUseOnlyCurrentlyVisiblePublicMessages() throws Exception {
        var learner = login(false, ANDROID);
        var owner = account;
        UUID a = create(learner, ANDROID), b = create(learner, ANDROID);
        var at = Instant.now().truncatedTo(ChronoUnit.SECONDS).minus(2, ChronoUnit.DAYS);
        dateCreation(a, at);
        dateCreation(b, at.plusSeconds(1));
        newAccount();
        staff(QUEUE, "SUPPORT.VIEW", "SUPPORT.MODIFY");
        var agent = login(true, null);
        var actor = account.getId();
        var desk = "/api/v1/admin/support/tickets/";
        var deskTicket = ok(read(agent, desk + a)).required("ticket");
        assertThat(deskTicket.has("latestVisibleAt") || deskTicket.has("publicDeadlineAt")).isFalse();
        ok(send(agent, null, desk + a + "/notes", staffText(0, "Private marker")));
        checkTop(learner, b, at.plusSeconds(1));

        var publicReply = ok(send(agent, null, desk + a + "/replies", staffText(1, "Visible reply")));
        UUID message = UUID.fromString(publicReply.required("messageId").asText());
        dateMessage(message, at.plusSeconds(30));
        checkTop(learner, a, at.plusSeconds(30));
        tx.executeWithoutResult(s -> cases.hideMessage(a, message));
        checkTop(learner, b, at.plusSeconds(1));
        assertTime(ok(read(learner, TICKETS + "/" + a)), at);

        account = owner;
        var supplement = ok(send(learner, ANDROID, TICKETS + "/" + a + "/messages",
                Map.of("messageKey", key(), "text", "Public supplement")));
        UUID extra = UUID.fromString(supplement.required("messageId").asText());
        dateMessage(extra, at.plusSeconds(60));
        checkTop(learner, a, at.plusSeconds(60));
        tx.executeWithoutResult(s -> cases.eraseMessage(a, extra));
        checkTop(learner, b, at.plusSeconds(1));

        tx.executeWithoutResult(s -> cases.resolve(a, 3, actor, key(), "Public conclusion"));
        UUID conclusion = jdbc.queryForObject(
                "SELECT id FROM support.message WHERE ticket_id=? AND kind='CONCLUSION'", UUID.class, a);
        dateMessage(conclusion, at.plusSeconds(90));
        checkTop(learner, a, at.plusSeconds(90));
        assertThat(ok(read(agent, TICKETS)).required("items")).isEmpty();
        read(agent, TICKETS + "/" + a).andExpect(status().isNotFound());
    }

    @Test
    void expiredMessageDoesNotAdvanceAnOldReceiptAndEqualTimesPageById() throws Exception {
        var learner = login(false, IOS);
        var at = Instant.now().minus(120, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);
        var ids = new ArrayList<String>();
        for (int i = 0; i < 3; i++) {
            UUID id = create(learner, IOS);
            dateCreation(id, at);
            var m = ok(send(learner, IOS, TICKETS + "/" + id + "/messages",
                    Map.of("messageKey", key(), "text", "Expired")));
            dateMessage(UUID.fromString(m.required("messageId").asText()), at.plus(i + 1, ChronoUnit.DAYS));
            ids.add(id.toString());
        }
        ids.sort(Comparator.reverseOrder());
        var query = TICKETS + "?size=1";
        for (int i=0; i<ids.size(); i++) {
            var page = ok(read(learner, query));
            var rows = page.required("items");
            assertThat(rows).hasSize(1);
            assertThat(rows.get(0).required("ticketId").asText()).isEqualTo(ids.get(i));
            assertTime(rows.get(0), at);
            var next = page.required("nextCursor");
            if (i == ids.size()-1) assertThat(next.isNull()).isTrue();
            else query = TICKETS + "?size=1&cursor=" + next.textValue();
        }
    }

    private Map<String,Object> staffText(long version, String text) {
        return Map.of("expectedVersion", version, "text", text, "messageKey", key());
    }

    private void dateCreation(UUID id, Instant at) {
        jdbc.update("UPDATE support.ticket SET received_at=? WHERE id=?", Timestamp.from(at), id);
        jdbc.update("UPDATE support.message SET received_at=? WHERE ticket_id=? AND kind='INITIAL'",
                Timestamp.from(at), id);
    }

    private void dateMessage(UUID id, Instant at) {
        jdbc.update("UPDATE support.message SET received_at=? WHERE id=?", Timestamp.from(at), id);
    }

    private void checkTop(Session s, UUID id, Instant expected) throws Exception {
        var row = ok(read(s, TICKETS + "?size=1")).required("items").get(0);
        assertThat(row.required("ticketId").asText()).isEqualTo(id.toString());
        assertTime(row, expected);
        assertThat(ok(read(s, TICKETS + "/" + id))).isEqualTo(row);
    }

    private static void assertTime(JsonNode row, Instant at) {
        assertThat(Instant.parse(row.required("latestVisibleAt").asText())).isEqualTo(at);
        assertThat(row.required("publicDeadlineAt").isNull()).isTrue();
    }
}
