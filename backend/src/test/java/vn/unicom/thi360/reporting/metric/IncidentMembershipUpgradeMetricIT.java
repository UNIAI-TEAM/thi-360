package vn.unicom.thi360.support.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import vn.unicom.thi360.reporting.metric.IncidentMembershipSnapshotReader;
import vn.unicom.thi360.reporting.metric.MetricEventConsumer.Dataset;

/** Uses the producer's real upgrade fixture and its committed stream. No bootstrap is synthesized by METRIC. */
@Testcontainers
class IncidentMembershipUpgradeMetricIT {
    @Container static final PostgreSQLContainer<?> PG = IncidentMembershipSourceIT.PG;

    @Test
    void preBootstrapCreationCanBelongToAnObservedBaselineAndAbsentSourceCannotCertifyZero() {
        var db = new IncidentMembershipSourceIT.Db("metric_incident_upgrade");
        db.migrations.target("202612031112").load().migrate();
        UUID a = UUID.randomUUID(), b = UUID.randomUUID(), other = UUID.randomUUID();
        var teams = Set.of(a,b);
        var incident = db.incident(a);
        var x = db.ticket(a);
        var y = db.ticket(b);
        db.link(x,incident);
        db.link(y,incident);
        Instant from = Instant.EPOCH;
        Instant until = db.jdbc.queryForObject("SELECT statement_timestamp()", java.sql.Timestamp.class).toInstant();
        var snapshots = new IncidentMembershipSnapshotReader(db.jdbc,new DataSourceTransactionManager(db.ds),
                Optional.of(db.feed),Optional.empty());
        assertThat(snapshots.capture(Dataset.OFFICIAL,teams,from,until)).isEmpty();
        db.migrations.target("latest").load().migrate();
        var cut = db.feed.capture(teams);
        assertThat(cut.coveredFrom()).isAfter(until);
        assertThat(cut.bootstrapThrough()).isEqualTo(2);
        var id = snapshots.capture(Dataset.OFFICIAL,teams,from,until).orElseThrow();
        var rows = " FROM reporting.incident_membership_snapshot_row WHERE snapshot_id=?";
        assertThat(db.jdbc.queryForList("SELECT team_id"+rows,UUID.class,id)).containsExactlyInAnyOrder(a,b);
        assertThat(db.jdbc.queryForList("SELECT DISTINCT incident_id"+rows,UUID.class,id)).containsExactly(incident);
        var empty = snapshots.capture(Dataset.OFFICIAL,Set.of(other),from,until).orElseThrow();
        assertThat(db.jdbc.queryForList("SELECT incident_id"+rows,UUID.class,empty)).isEmpty();
        for (var saved : Set.of(id,empty)) {
            var header = db.jdbc.queryForMap("SELECT epoch,source_through,bootstrap_through FROM reporting.incident_membership_snapshot WHERE id=?",saved);
            assertThat(header.get("epoch")).isEqualTo(cut.epoch());
            assertThat(header.get("source_through")).isEqualTo(2L);
            assertThat(header.get("bootstrap_through")).isEqualTo(2L);
        }
        assertThat(snapshots.capture(Dataset.OFFICIAL,teams,from,until.plusSeconds(86400))).isEmpty();
    }
}
