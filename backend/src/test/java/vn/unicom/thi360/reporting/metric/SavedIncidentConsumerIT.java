package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.sql.Timestamp;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import vn.unicom.thi360.identity.spi.OperationsAccess.MetricGroup;
import vn.unicom.thi360.identity.spi.OperationsAccess.ReportDetail;
import vn.unicom.thi360.reporting.metric.IncidentExportEvidence;
import vn.unicom.thi360.reporting.metric.IncidentExportEvidence.*;
import vn.unicom.thi360.reporting.metric.IncidentMembershipSnapshotReader;
import vn.unicom.thi360.reporting.metric.MetricEventConsumer.Dataset;
import vn.unicom.thi360.reporting.metric.OperationalMetricProjection.Availability;

class SavedIncidentConsumerIT extends OperationsAccessFixture {
    @Autowired IncidentExportEvidence evidence;
    @Autowired IncidentMembershipSnapshotReader snapshots;

    @Test
    void unchangedCutIgnoresLateImportsAndEqualCountLastPageReplacementIsWithheld() throws Exception {
        var f = new Fixture();
        for (int i=1;i<=101;i++) f.insert(i);
        var job = f.capture();
        var saved = (Receipt)evidence.pin(job);
        assertThat(saved.pages()).hasSize(2);
        assertThat(evidence.read(job,saved).counts().orElseThrow().distinctIds()).isEqualTo(101);
        assertThat(evidence.recheck(job,saved)).isEqualTo(saved);
        f.insert(102);
        assertThat(evidence.recheck(job,saved)).isEqualTo(saved);
        f.move(101,f.other);
        assertThat(evidence.read(job,saved).counts()).isEmpty();
        assertThat(evidence.pin(job)).isEqualTo(Refusal.DENIED);
        // Simulate damaged historical storage: different final candidate with the same page count.
        assertThat(jdbc.update("UPDATE reporting.incident_membership_snapshot_row SET incident_id=? WHERE snapshot_id=? AND incident_id=?",
                f.id(102),job.snapshotId(),f.id(101))).isOne();
        assertThat(evidence.recheck(job,saved)).isEqualTo(Refusal.CHANGED);
        assertThat(evidence.read(job,saved).counts()).isEmpty();
        // Diagnostic only: the real provider assigns different receipts at identical visible counts.
        var diagnostic = (Receipt)evidence.pin(job);
        assertThat(diagnostic.pages().getLast().visibleCount()).isEqualTo(saved.pages().getLast().visibleCount());
        assertThat(diagnostic.pages().getLast().comparisonDigest()).isNotEqualTo(saved.pages().getLast().comparisonDigest());
    }

    @Test
    void missingLastHistoricalPageWithholdsWholeNumber() throws Exception {
        var f = new Fixture();
        for (int i=1;i<=101;i++) f.insert(i);
        var job = f.capture();
        var saved = (Receipt)evidence.pin(job);
        jdbc.update("DELETE FROM reporting.incident_membership_snapshot_row WHERE snapshot_id=? AND incident_id=?",job.snapshotId(),f.id(101));
        assertThat(evidence.recheck(job,saved)).isEqualTo(Refusal.CHANGED);
        assertThat(evidence.read(job,saved).counts()).isEmpty();
    }

    @Test
    void emptyCutRequiresLiveTeamAndSession() throws Exception {
        var f = new Fixture();
        var job = f.capture();
        var saved = (Receipt)evidence.pin(job);
        assertThat(evidence.read(job,saved).availability()).isEqualTo(Availability.CONFIRMED_ZERO);
        jdbc.update("DELETE FROM identity.ops_group_grant WHERE principal_id=? AND kind='QUEUE'",f.actor.id());
        assertThat(evidence.read(job,saved).counts()).isEmpty();
        var g = new Fixture();
        var second = g.capture();
        var empty = (Receipt)evidence.pin(second);
        sessions.deleteSession(g.actor.session().sessionId());
        assertThat(evidence.recheck(second,empty)).isEqualTo(Refusal.DENIED);
    }

    @Test
    void replacedProducerEpochRefusesEvenVerifiedEmptyReceipt() throws Exception {
        var f = new Fixture();
        var job = f.capture();
        var saved = (Receipt)evidence.pin(job);
        var epoch = UUID.randomUUID();
        try {
            assertThat(jdbc.update("UPDATE support.incident_membership_head SET epoch=? WHERE singleton AND epoch=?",epoch,saved.epoch())).isOne();
            assertThat(evidence.recheck(job,saved)).isEqualTo(Refusal.UNAVAILABLE);
            assertThat(evidence.read(job,saved).counts()).isEmpty();
        } finally {
            jdbc.update("UPDATE support.incident_membership_head SET epoch=? WHERE singleton AND epoch=?",saved.epoch(),epoch);
        }
    }

    private class Fixture {
        final Actor actor;
        final UUID team=UUID.randomUUID(), other=UUID.randomUUID();
        final long prefix=UUID.randomUUID().getMostSignificantBits();
        Fixture() throws Exception {
            actor=actor("REPORT.VIEW","REPORT.EXPORT");
            group(actor,"METRIC","SUPPORT");
            group(actor,"QUEUE",team.toString());
        }
        UUID id(int i) { return new UUID(prefix,i); }
        void insert(int i) {
            jdbc.update("INSERT INTO support.incident(id,queue_id,created_by,creator_realm,created_at,title) VALUES(?,?,?,'APP',now(),'Fixture')",id(i),team,actor.id());
            jdbc.update("INSERT INTO support.ticket(id,owner_id,request_key,fingerprint,queue_id,category,channel,version,received_at,incident_id) VALUES(?,?,?,decode('00','hex'),?,'OTHER','WEB',0,now(),?)",
                    UUID.randomUUID(),actor.id(),UUID.randomUUID().toString(),team,id(i));
        }
        void move(int i,UUID dest) { jdbc.update("UPDATE support.ticket SET queue_id=?, version=version+1 WHERE incident_id=?",dest,id(i)); }
        Binding capture() {
            var until=jdbc.queryForObject("SELECT statement_timestamp()",Timestamp.class).toInstant();
            var teams=Set.of(team);
            var snapshot=snapshots.capture(Dataset.OFFICIAL,teams,Instant.EPOCH,until).orElseThrow();
            return new Binding(access.authorizeExport(actor.session(),Set.of(MetricGroup.SUPPORT),ReportDetail.TOTALS),teams,Dataset.OFFICIAL,snapshot);
        }
    }
}
