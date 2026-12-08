package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import vn.unicom.thi360.identity.spi.OperationsAccess.QueueAction;
import vn.unicom.thi360.shared.api.ForbiddenException;
import vn.unicom.thi360.support.workflow.spi.BackgroundIncidentDisclosure;
import vn.unicom.thi360.support.workflow.spi.IncidentMembershipSource;

import java.util.List;
import java.util.Set;
import java.util.UUID;

class BackgroundIncidentDisclosureIT extends OperationsAccessFixture {
    @Autowired BackgroundIncidentDisclosure reader;
    @Autowired IncidentMembershipSource history;

    @Test
    void reportOnlyTotalsUseSelectedQueuesWithoutSupportDetailRights() throws Exception {
        var worker = actor("REPORT.VIEW");
        var a = UUID.randomUUID();
        var b = UUID.randomUUID();
        group(worker, "METRIC", "SUPPORT");
        group(worker, "QUEUE", a.toString());
        group(worker, "QUEUE", b.toString());
        var selected = Set.of(a);
        var incident = incident(a, worker.id());
        var other = incident(b, worker.id());
        ticket(other, b);
        var ticket = ticket(incident, a);
        ticket(incident, b);
        var cut = history.capture(selected);
        long version = access.scopeVersion(worker.session());
        var candidates = Set.of(incident, other, UUID.randomUUID());
        assertThatThrownBy(() -> access.queues(worker.session(), QueueAction.VIEW))
                .isInstanceOf(ForbiddenException.class);
        var original =
                reader.evaluate(worker.session(), version, cut.epoch(), selected, candidates);
        assertThat(original.visibleCount()).isOne();
        assertThat(
                        reader.evaluate(
                                        worker.session(),
                                        version,
                                        cut.epoch(),
                                        selected,
                                        Set.of(other))
                                .visibleCount())
                .isZero();
        jdbc.update("UPDATE support.ticket SET queue_id=?,version=version+1 WHERE id=?", b, ticket);
        // The saved cut still has the A membership, but every linked ticket is now in B.
        assertThat(
                        reader.evaluate(
                                        worker.session(),
                                        version,
                                        cut.epoch(),
                                        selected,
                                        candidates)
                                .visibleCount())
                .isZero();
        ticket(other, a);
        var exchanged =
                reader.evaluate(worker.session(), version, cut.epoch(), selected, candidates);
        assertThat(exchanged.visibleCount()).isEqualTo(original.visibleCount());
        assertThat(exchanged).isNotEqualTo(original);
        assertThat(reader.evaluate(worker.session(), version, cut.epoch(), selected, candidates))
                .isEqualTo(exchanged);
        assertThat(history.read(cut, 0, 500).facts())
                .anyMatch(f -> f.incidentId().equals(incident) && a.equals(f.afterQueue()));
        // Simulate replacement of the producer epoch after the server has saved this real cut.
        UUID replacement = UUID.randomUUID();
        assertThat(
                        jdbc.update(
                                "UPDATE support.incident_membership_head SET epoch=? WHERE"
                                    + " singleton AND epoch=?",
                                replacement,
                                cut.epoch()))
                .isOne();
        for (Set<UUID> page : List.of(candidates, Set.<UUID>of())) {
            assertThatThrownBy(
                            () ->
                                    reader.evaluate(
                                            worker.session(), version, cut.epoch(), selected, page))
                    .isExactlyInstanceOf(BackgroundIncidentDisclosure.SavedEpochUnavailable.class);
        }
        assertThat(history.capture(selected).epoch()).isEqualTo(replacement);
    }

    @Test
    void onlySameCreatorInTheSameRealmAndSelectedQueueCanCountAnEmptyIncident() throws Exception {
        var worker = actor("REPORT.VIEW");
        var a = UUID.randomUUID();
        var b = UUID.randomUUID();
        group(worker, "METRIC", "SUPPORT");
        group(worker, "QUEUE", a.toString());
        group(worker, "QUEUE", b.toString());
        var selected = Set.of(a);
        var epoch = history.capture(selected).epoch();
        long version = access.scopeVersion(worker.session());
        var own = incident(a, worker.id());
        var otherRealm = incident(a, worker.id(), "MASTER");
        var peer = incident(a, UUID.randomUUID());
        var unselected = incident(b, worker.id());
        assertThat(
                        reader.evaluate(worker.session(), version, epoch, selected, Set.of(own))
                                .visibleCount())
                .isOne();
        assertThat(
                        reader.evaluate(
                                        worker.session(),
                                        version,
                                        epoch,
                                        selected,
                                        Set.of(otherRealm, peer, unselected))
                                .visibleCount())
                .isZero();
        ticket(own, b);
        assertThat(
                        reader.evaluate(worker.session(), version, epoch, selected, Set.of(own))
                                .visibleCount())
                .isZero();
    }

    @Test
    void lossOfAnyOriginalTeamDeniesEvenAnEmptyCandidatePage() throws Exception {
        var worker = actor("REPORT.VIEW");
        var a = UUID.randomUUID();
        var b = UUID.randomUUID();
        group(worker, "METRIC", "SUPPORT");
        group(worker, "QUEUE", a.toString());
        group(worker, "QUEUE", b.toString());
        var selected = Set.of(a, b);
        var epoch = history.capture(selected).epoch();
        long version = access.scopeVersion(worker.session());
        assertThat(
                        reader.evaluate(worker.session(), version, epoch, selected, Set.of())
                                .visibleCount())
                .isZero();
        jdbc.update(
                "DELETE FROM identity.ops_group_grant WHERE realm='APP' AND principal_id=? AND"
                        + " kind='QUEUE' AND group_key=?",
                worker.id(),
                a.toString());
        assertThatThrownBy(
                        () -> reader.evaluate(worker.session(), version, epoch, selected, Set.of()))
                .isInstanceOf(ForbiddenException.class);
        long changedVersion = access.scopeVersion(worker.session());
        assertThatThrownBy(
                        () ->
                                reader.evaluate(
                                        worker.session(),
                                        changedVersion,
                                        epoch,
                                        selected,
                                        Set.of()))
                .isInstanceOf(ForbiddenException.class);
        group(worker, "QUEUE", a.toString());
        assertThatThrownBy(
                        () -> reader.evaluate(worker.session(), version, epoch, selected, Set.of()))
                .isInstanceOf(ForbiddenException.class);
    }

    @Test
    void endedOriginalSessionCannotReadEvenAnEmptyPage() throws Exception {
        var owner = actor("REPORT.VIEW");
        var queue = UUID.randomUUID();
        group(owner, "METRIC", "SUPPORT");
        group(owner, "QUEUE", queue.toString());
        var selected = Set.of(queue);
        var cut = history.capture(selected);
        long version = access.scopeVersion(owner.session());
        assertThat(
                        reader.evaluate(owner.session(), version, cut.epoch(), selected, Set.of())
                                .visibleCount())
                .isZero();
        sessions.deleteSession(owner.session().sessionId());
        assertThatThrownBy(
                        () ->
                                reader.evaluate(
                                        owner.session(), version, cut.epoch(), selected, Set.of()))
                .isInstanceOf(ForbiddenException.class);
    }

    private UUID incident(UUID queue, UUID creator) {
        return incident(queue, creator, "APP");
    }

    private UUID incident(UUID queue, UUID creator, String realm) {
        var id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO"
                        + " support.incident(id,queue_id,created_by,creator_realm,created_at,title)"
                        + " VALUES(?,?,?,?,now(),'Fixture')",
                id,
                queue,
                creator,
                realm);
        return id;
    }

    private UUID ticket(UUID incident, UUID queue) {
        var id = UUID.randomUUID();
        jdbc.update(
                """
INSERT INTO support.ticket(id,owner_id,request_key,fingerprint,queue_id,category,channel,version,received_at,incident_id)
VALUES(?,?,?,decode('00','hex'),?,'OTHER','WEB',0,now(),?)
""",
                id,
                UUID.randomUUID(),
                id.toString(),
                queue,
                incident);
        return id;
    }
}
