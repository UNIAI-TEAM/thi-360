package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static vn.unicom.thi360.support.spi.TicketDestinationReader.Surface.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;
import vn.unicom.thi360.shared.security.*;
import vn.unicom.thi360.support.spi.TicketDestinationReader;

class TicketDestinationReaderIT extends SupportHttpFixture {
    @Autowired TicketDestinationReader reader;

    private void as(UUID id, Session session, Access mode, Runnable check) {
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new CurrentUserAuthenticationToken(new CurrentUser(id, "fixture",
                Realm.APP, mode, mode == Access.MANAGE ? PermissionSet.all() : PermissionSet.empty()),
                session.sid()));
        var previous = SecurityContextHolder.getContext();
        try {
            SecurityContextHolder.setContext(context);
            check.run();
        } finally {
            SecurityContextHolder.setContext(previous);
        }
    }

    @Test
    void exactMessageOwnershipVisibilityAndQueueAreReadLive() throws Exception {
        var learner = login(false, ANDROID);
        UUID owner = account.getId(), ticket = create(learner, ANDROID), other = create(learner, ANDROID);
        String key = key();
        UUID file = uploads.upload(owner, key, "receipt.pdf");
        var added = ok(send(learner, ANDROID, TICKETS + "/" + ticket + "/messages",
                Map.of("messageKey", key, "text", "Public", "fileIds", List.of(file))));
        UUID message = UUID.fromString(added.required("messageId").asText());
        newAccount();
        UUID agent = account.getId();
        staff(QUEUE, "SUPPORT.VIEW", "SUPPORT.MODIFY");
        var desk = login(true, null);
        long version = jdbc.queryForObject("select version from support.ticket where id=?", Long.class, ticket);
        var note = ok(send(desk, null, "/api/v1/admin/support/tickets/" + ticket + "/notes",
                Map.of("messageKey", key(), "text", "Private", "expectedVersion", version)));
        UUID internal = UUID.fromString(note.required("messageId").asText());
        as(owner, learner, Access.EXAM, () -> {
            assertThat(reader.visible(LEARNER, ticket, null)).isPresent();
            assertThat(reader.visible(LEARNER, ticket, message).orElseThrow().candidateFileIds()).containsExactly(file);
            assertThat(reader.visible(LEARNER, other, message)).isEmpty();
            assertThat(reader.visible(LEARNER, ticket, internal)).isEmpty();
            assertThat(reader.visible(DESK, ticket, internal)).isEmpty();
        });
        as(agent, desk, Access.MANAGE, () -> {
            assertThat(reader.visible(LEARNER, ticket, null)).isEmpty();
            assertThat(reader.visible(DESK, ticket, internal)).isPresent();
            jdbc.update("update support.message set hidden=true where id=?", internal);
            assertThat(reader.visible(DESK, ticket, internal)).isEmpty();
            jdbc.update("update support.message set received_at=now()-interval '91 days' where id=?", message);
            assertThat(reader.visible(DESK, ticket, message)).isEmpty();
            jdbc.update("delete from identity.ops_group_grant where principal_id=? and kind='QUEUE'", agent);
            assertThat(reader.visible(DESK, ticket, null)).isEmpty();
        });
        assertThat(reader.visible(DESK, ticket, null)).isEmpty();
    }
}
