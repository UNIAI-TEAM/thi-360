package vn.unicom.thi360.support.workflow;

import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import vn.unicom.thi360.support.PublishedExamSetSupport;
import vn.unicom.thi360.support.workflow.spi.IncidentMembershipSource.*;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;

@Testcontainers
class IncidentMembershipSourceIT {
    @Container
    static final PostgreSQLContainer<?> PG = new PostgreSQLContainer<>("postgres:16-alpine");

    static class Db {
        final DriverManagerDataSource ds;
        final JdbcTemplate jdbc;
        final TransactionTemplate tx;
        final IncidentMembershipFeed feed;
        final FluentConfiguration migrations;

        Db(String name) {
            ds =
                    new DriverManagerDataSource(
                            PublishedExamSetSupport.createDatabase(PG, name),
                            PG.getUsername(),
                            PG.getPassword());
            jdbc = new JdbcTemplate(ds);
            tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
            feed = new IncidentMembershipFeed(JdbcClient.create(ds));
            migrations =
                    Flyway.configure()
                            .dataSource(ds)
                            .outOfOrder(false)
                            .defaultSchema("shared")
                            .schemas(
                                    "shared",
                                    "identity",
                                    "catalog",
                                    "audit",
                                    "classroom",
                                    "questionbank",
                                    "exam",
                                    "commerce",
                                    "attempt",
                                    "support",
                                    "reporting")
                            .placeholders(Map.of("auditAppRole", PG.getUsername()));
        }

        UUID incident(UUID queue) {
            var i = UUID.randomUUID();
            jdbc.update(
                    "INSERT INTO"
                        + " support.incident(id,queue_id,created_by,creator_realm,created_at,title)"
                        + " VALUES(?,?,?,'APP',now(),'Fixture')",
                    i,
                    queue,
                    UUID.randomUUID());
            return i;
        }

        UUID ticket(UUID team) {
            var t = UUID.randomUUID();
            jdbc.update(
                    "INSERT INTO"
                        + " support.ticket(id,owner_id,request_key,fingerprint,queue_id,category,channel,received_at)"
                        + " VALUES(?,?,?,decode('00','hex'),?,'OTHER','WEB',now())",
                    t,
                    UUID.randomUUID(),
                    t.toString(),
                    team);
            return t;
        }

        void link(UUID ticket, UUID incident) {
            jdbc.update(
                    "UPDATE support.ticket SET incident_id=?,version=version+1 WHERE id=?",
                    incident,
                    ticket);
        }

        void transfer(UUID ticket, UUID team) {
            jdbc.update(
                    "UPDATE support.ticket SET queue_id=?,version=version+1 WHERE id=?",
                    team,
                    ticket);
        }

        int pid() {
            return jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
        }

        List<Fact> all(Cut cut) {
            List<Fact> facts = new ArrayList<>();
            long pos = 0;
            do {
                var page = feed.read(cut, pos, 1);
                facts.addAll(page.facts());
                if (page.scannedThrough() == cut.through()) break;
                assertThat(page.scannedThrough()).isGreaterThan(pos);
                pos = page.scannedThrough();
            } while (true);
            return facts;
        }
    }

    @Test
    void bootstrapObservesExistingLinksWithoutInventingTheirOriginalTime() {
        var db = new Db("flow_feed_upgrade");
        db.migrations.target("202612031112").load().migrate();
        var a = UUID.randomUUID();
        var b = UUID.randomUUID();
        UUID i = db.incident(a), t1 = db.ticket(a), t2 = db.ticket(b);
        db.link(t1, i);
        db.link(t2, i);
        assertThatThrownBy(() -> db.feed.capture(Set.of(a)))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
        var flyway = db.migrations.target("latest").load();
        flyway.migrate();
        flyway.validate();
        var cut = db.feed.capture(Set.of(a, b));
        assertThat(cut.bootstrapThrough()).isEqualTo(2);
        assertThat(cut.through()).isEqualTo(2);
        var facts = db.all(cut);
        assertThat(facts).extracting(Fact::ticketId).containsExactlyInAnyOrder(t1, t2);
        assertThat(facts)
                .allMatch(
                        f ->
                                f.kind() == Kind.BASELINE
                                        && f.incidentId().equals(i)
                                        && f.effectiveAt().equals(cut.coveredFrom())
                                        && f.recordedAt().equals(cut.coveredFrom()));
        assertThat(flyway.migrate().migrationsExecuted).isZero();
        assertThat(db.all(cut)).isEqualTo(facts);
        var empty = db.feed.capture(Set.of(UUID.randomUUID()));
        var page = db.feed.read(empty, 0, 1);
        assertThat(page.facts()).isEmpty();
        assertThat(page.scannedThrough()).isEqualTo(empty.through());
        var wrongEpoch =
                new Cut(
                        UUID.randomUUID(),
                        cut.coveredFrom(),
                        cut.bootstrapThrough(),
                        cut.through(),
                        cut.capturedAt(),
                        cut.teams());
        assertThatThrownBy(() -> db.feed.read(wrongEpoch, 0, 1))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void linkedTicketsDeduplicateByIncidentAcrossTeamsAtEachFixedCut() {
        var db = new Db("flow_feed_teams");
        db.migrations.load().migrate();
        var a = UUID.randomUUID();
        var b = UUID.randomUUID();
        UUID i = db.incident(a), t1 = db.ticket(a), t2 = db.ticket(b);
        var empty = db.feed.capture(Set.of(a, b));
        assertThat(empty.through()).isZero();
        assertThat(db.all(empty)).isEmpty();
        db.link(t1, i);
        db.link(t2, i);
        var both = db.feed.capture(Set.of(a, b));
        var onlyA = db.feed.capture(Set.of(a));
        assertThat(db.all(both)).extracting(Fact::kind).containsExactly(Kind.LINK, Kind.LINK);
        assertThat(activeIncidents(db.all(both))).containsExactly(i);
        db.transfer(t1, b);
        var aAfter = db.feed.capture(Set.of(a));
        var bAfter = db.feed.capture(Set.of(b));
        var moves = db.all(aAfter);
        assertThat(moves.get(1).kind()).isEqualTo(Kind.MOVE);
        assertThat(moves.get(1).beforeQueue()).isEqualTo(a);
        assertThat(moves.get(1).afterQueue()).isNull();
        assertThat(activeIncidents(moves)).isEmpty();
        assertThat(db.all(bAfter)).allMatch(f -> f.beforeQueue() == null);
        assertThat(activeIncidents(db.all(bAfter))).containsExactly(i);
        db.transfer(t1, b);
        assertThat(db.feed.capture(Set.of(b)).through()).isEqualTo(bAfter.through());
        db.link(t2, null);
        assertThat(activeIncidents(db.all(db.feed.capture(Set.of(b))))).containsExactly(i);
        db.link(t1, null);
        assertThat(activeIncidents(db.all(db.feed.capture(Set.of(b))))).isEmpty();
        assertThat(db.all(onlyA)).hasSize(1);
        assertThat(db.all(both)).hasSize(2);
        assertThat(db.all(empty)).isEmpty();
    }

    private static Set<UUID> activeIncidents(List<Fact> facts) {
        Map<UUID, UUID> active = new HashMap<>();
        for (var f : facts) {
            if (f.afterQueue() == null) active.remove(f.ticketId());
            else active.put(f.ticketId(), f.incidentId());
        }
        return Set.copyOf(active.values());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void interleavedWritersPublishOnlyACommittedPrefix(boolean rollback) throws Exception {
        var db = new Db("flow_feed_order_" + rollback);
        db.migrations.load().migrate();
        UUID a = UUID.randomUUID(),
                b = UUID.randomUUID(),
                i = db.incident(a),
                j = db.incident(b),
                first = db.ticket(a),
                second = db.ticket(b);
        var peerPid = new CompletableFuture<Integer>();
        try (var exec = Executors.newFixedThreadPool(2)) {
            var peer =
                    db.tx.execute(
                            s -> {
                                int leadPid = db.pid();
                                db.link(first, i);
                                var other =
                                        CompletableFuture.runAsync(
                                                () ->
                                                        db.tx.executeWithoutResult(
                                                                ignored -> {
                                                                    peerPid.complete(db.pid());
                                                                    db.link(second, j);
                                                                }),
                                                exec);
                                await().atMost(Duration.ofSeconds(15))
                                        .until(
                                                () ->
                                                        peerPid.isDone()
                                                                && Boolean.TRUE.equals(
                                                                        db.jdbc.queryForObject(
                                                                                "SELECT"
                                                                                    + " ?=ANY(pg_blocking_pids(?))",
                                                                                Boolean.class,
                                                                                leadPid,
                                                                                peerPid.join())));
                                var during =
                                        CompletableFuture.supplyAsync(
                                                        () -> db.feed.capture(Set.of(a, b)), exec)
                                                .join();
                                assertThat(during.through()).isZero();
                                if (rollback) s.setRollbackOnly();
                                return other;
                            });
            peer.get(15, TimeUnit.SECONDS);
        }
        var done = db.feed.capture(Set.of(a, b));
        var rows = db.all(done);
        if (rollback) {
            assertThat(rows).extracting(Fact::ticketId).containsExactly(second);
            assertThat(rows).extracting(Fact::position).containsExactly(1L);
        } else {
            assertThat(rows).extracting(Fact::ticketId).containsExactly(first, second);
            assertThat(rows).extracting(Fact::position).containsExactly(1L, 2L);
        }
        assertThat(done.through()).isEqualTo(rows.size());
    }
}
