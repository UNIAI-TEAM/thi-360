package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.shared.api.ForbiddenException;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.support.workflow.TicketFacts;
import vn.unicom.thi360.support.workflow.spi.SupportWorkflowSource;
import vn.unicom.thi360.support.workflow.spi.TicketDetailDisclosure;
import vn.unicom.thi360.support.workflow.spi.TicketDetailDisclosure.Receipt;

class TicketDetailDisclosureIT extends SupportHttpFixture {
    @Autowired TicketDetailDisclosure detail;
    @Autowired OperationsAccess access;
    @Autowired SupportWorkflowSource facts;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbcTemplate;

    private final List<UUID> createdGroups = new ArrayList<>();

    @AfterEach
    void cleanupCreatedGroups() {
        for (UUID groupId : createdGroups) {
            jdbc.update("DELETE FROM identity.support_group WHERE id = ? AND NOT intake", groupId);
        }
        createdGroups.clear();
    }

    // Example of the row gate AFTER the consumer's owner, report and export gates.
    private <T> T guardedRead(Receipt saved, Set<UUID> originalIds, Supplier<T> load) {
        detail.requireCurrent(saved, originalIds);
        return load.get();
    }

    @Test void roundTripInvalidatesOriginalReceiptBeforeAnyMetadataOrBytesAreRead() throws Exception {
        var learner = login(false, ANDROID);
        UUID ticket = create(learner, ANDROID), b = UUID.randomUUID();
        var ids = Set.of(ticket);
        newAccount();
        staff(QUEUE, "SUPPORT.VIEW", "SUPPORT.MODIFY");
        String shortId = b.toString().substring(0, 8);
        String nameVi = "Nhóm fixture " + shortId;
        String nameEn = "Fixture team " + shortId;
        int inserted =
                jdbc.update(
                        """
INSERT INTO identity.support_group(id,name_vi,name_en,name_vi_norm,name_en_norm,status,intake)
VALUES (?,?,?,?,?,'ACTIVE',false) ON CONFLICT (id) DO NOTHING
""",
                        b,
                        nameVi,
                        nameEn,
                        nameVi.toLowerCase(Locale.ROOT),
                        nameEn.toLowerCase(Locale.ROOT));
        if (inserted > 0) {
            createdGroups.add(b);
        }
        jdbc.update("INSERT INTO identity.ops_group_grant(realm,principal_id,kind,group_key) VALUES('APP',?,'QUEUE',?)",
                account.getId(), b.toString());
        var http = login(true, null);
        var owner = new OperationsAccess.Session(account.getId(), Realm.APP, http.sid());
        long roleScope = access.scopeVersion(owner);
        var old = detail.capture(owner, roleScope, Set.of(QUEUE), ids);
        var initial = TicketFacts.of(jdbcTemplate, ticket);
        assertThat(old.rows().get(ticket).scopeVersion()).isEqualTo(initial.scopeVersion());
        var moves = "/api/v1/admin/support/tickets/" + ticket + "/transfers";
        var out = ok(send(http, null, moves, Map.of("expectedVersion",initial.ticketVersion(),
                "destinationQueueId",b,"reason","Controlled transfer")));
        UUID first = UUID.fromString(out.required("transitionId").asText());
        assertThatThrownBy(() -> detail.requireCurrent(old, ids)).isInstanceOf(ForbiddenException.class);
        var back = ok(send(http, null, moves, Map.of("expectedVersion",initial.ticketVersion()+1,
                "destinationQueueId",QUEUE,"reason","Controlled return")));
        UUID second = UUID.fromString(back.required("transitionId").asText());
        var changes = facts.changes(Set.of(first,second));
        assertThat(changes.get(first).scopeVersion()).isEqualTo(initial.scopeVersion()+1);
        assertThat(changes.get(second).scopeVersion()).isEqualTo(initial.scopeVersion()+2);
        assertThat(changes.get(first).queueId()).isEqualTo(b);
        assertThat(changes.get(second).queueId()).isEqualTo(QUEUE);
        assertThat(access.scopeVersion(owner)).isEqualTo(roleScope);
        AtomicInteger reads = new AtomicInteger();
        Supplier<Integer> metadata = reads::incrementAndGet;
        Supplier<byte[]> bytes = () -> { reads.incrementAndGet(); return new byte[]{42}; };
        assertThatThrownBy(() -> guardedRead(old, ids, metadata)).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> guardedRead(old, ids, bytes)).isInstanceOf(ForbiddenException.class);
        assertThat(reads.get()).isZero();
        var fresh = detail.capture(owner, roleScope, Set.of(QUEUE), ids);
        assertThat(fresh.rows().get(ticket).scopeVersion()).isEqualTo(initial.scopeVersion()+2);
        assertThatThrownBy(() -> detail.requireCurrent(fresh, Set.of())).isInstanceOf(ForbiddenException.class);
        assertThat(guardedRead(fresh,ids,metadata)).isEqualTo(1);
        assertThat(guardedRead(fresh,ids,bytes)).containsExactly((byte)42);
        assertThat(reads.get()).isEqualTo(2);
    }
}
