package vn.unicom.thi360.identity.supportgroup;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.identity.application.supportgroup.SupportGroupAdministration;
import vn.unicom.thi360.identity.application.supportgroup.SupportGroupRecord;
import vn.unicom.thi360.identity.application.supportgroup.SupportGroupStatus;
import vn.unicom.thi360.identity.spi.SupportGroupDirectory;
import vn.unicom.thi360.shared.api.ConflictException;
import vn.unicom.thi360.shared.security.Access;
import vn.unicom.thi360.shared.security.CurrentUser;
import vn.unicom.thi360.shared.security.CurrentUserAuthenticationToken;
import vn.unicom.thi360.shared.security.PermissionSet;
import vn.unicom.thi360.shared.security.Realm;

class SupportGroupIntakeConcurrencyIT extends AbstractIntegrationTest {

    @Autowired private SupportGroupAdministration administration;
    @Autowired private SupportGroupDirectory directory;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private TransactionTemplate tx;

    private UUID originalIntakeId;

    @BeforeEach
    void rememberIntake() {
        originalIntakeId = directory.intakeGroupId();
    }

    @AfterEach
    void restoreIntake() {
        try {
            if (!directory.intakeGroupId().equals(originalIntakeId)) {
                setPlatformActor();
                int v = versionOf(originalIntakeId);
                administration.makeIntake(originalIntakeId, v, null);
            }
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void suspendIntakeIsRejected() {
        setPlatformActor();
        UUID intakeId = directory.intakeGroupId();
        int version = versionOf(intakeId);

        assertThatThrownBy(() -> administration.suspend(intakeId, version, null))
                .isInstanceOf(ConflictException.class)
                .extracting(ex -> ((ConflictException) ex).getCode())
                .isEqualTo("SUPPORT_GROUP_INTAKE_CONFLICT");

        var current = directory.find(intakeId).orElseThrow();
        assertThat(current.active()).isTrue();
        assertThat(current.intake()).isTrue();
        assertThat(intakeCount()).isEqualTo(1);
    }

    @Test
    void makeIntakeOnSuspendedGroupIsRejected() {
        setPlatformActor();
        String suffix = shortSuffix();
        SupportGroupRecord group = administration.create("Nhóm tạm " + suffix, "Temp team " + suffix);
        SupportGroupRecord suspended = administration.suspend(group.id(), group.version(), null);

        assertThatThrownBy(() -> administration.makeIntake(suspended.id(), suspended.version(), null))
                .isInstanceOf(ConflictException.class)
                .extracting(ex -> ((ConflictException) ex).getCode())
                .isEqualTo("SUPPORT_GROUP_INTAKE_CONFLICT");

        assertThat(directory.intakeGroupId()).isEqualTo(originalIntakeId);
        assertThat(intakeCount()).isEqualTo(1);
    }

    @Test
    void makeIntakeRejectedWhenConcurrentSuspendCommitsFirst() throws Exception {
        setPlatformActor();
        String suffix = shortSuffix();
        SupportGroupRecord groupA = administration.create("Nhóm đua A " + suffix, "Race group A " + suffix);
        int initialVersion = groupA.version();

        var peerPid = new CompletableFuture<Integer>();
        try (var pool = Executors.newSingleThreadExecutor()) {
            var makeIntakeResult = tx.execute(status -> {
                int leaderPid = pid();
                administration.suspend(groupA.id(), initialVersion, null);

                var peer = CompletableFuture.supplyAsync(() -> {
                    setPlatformActor();
                    try {
                        tx.executeWithoutResult(other -> {
                            peerPid.complete(pid());
                            administration.makeIntake(groupA.id(), initialVersion, null);
                        });
                        return "OK";
                    } catch (ConflictException ex) {
                        return ex.getCode();
                    } finally {
                        SecurityContextHolder.clearContext();
                    }
                }, pool);

                await().atMost(Duration.ofSeconds(12)).until(() -> peerPid.isDone()
                        && isBlockedBy(leaderPid, peerPid.join()));
                return peer;
            });

            assertThat(makeIntakeResult.get(15, SECONDS)).isEqualTo("SUPPORT_GROUP_INTAKE_CONFLICT");
        }

        var reloaded = directory.find(groupA.id()).orElseThrow();
        assertThat(reloaded.active()).isFalse();
        assertThat(reloaded.intake()).isFalse();
        assertThat(directory.intakeGroupId()).isEqualTo(originalIntakeId);
        assertThat(intakeCount()).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void concurrentMakeIntakeFromSameInitialIntakeSerializesBothCommitOrders(boolean bCommitsFirst) throws Exception {
        setPlatformActor();
        String suffix = shortSuffix();
        SupportGroupRecord groupB = administration.create("Nhóm tiếp nhận B " + suffix, "Intake B " + suffix);
        SupportGroupRecord groupC = administration.create("Nhóm tiếp nhận C " + suffix, "Intake C " + suffix);

        SupportGroupRecord first = bCommitsFirst ? groupB : groupC;
        SupportGroupRecord second = bCommitsFirst ? groupC : groupB;

        var peerPid = new CompletableFuture<Integer>();
        try (var pool = Executors.newSingleThreadExecutor()) {
            var secondFuture = tx.execute(status -> {
                int leaderPid = pid();
                SupportGroupRecord updatedFirst = administration.makeIntake(first.id(), first.version(), null);
                assertThat(updatedFirst.intake()).isTrue();
                assertThat(updatedFirst.status()).isEqualTo(SupportGroupStatus.ACTIVE);

                var peer = CompletableFuture.supplyAsync(() -> {
                    setPlatformActor();
                    try {
                        return tx.execute(other -> {
                            peerPid.complete(pid());
                            return administration.makeIntake(second.id(), second.version(), null);
                        });
                    } finally {
                        SecurityContextHolder.clearContext();
                    }
                }, pool);

                await().atMost(Duration.ofSeconds(12)).until(() -> peerPid.isDone()
                        && isBlockedBy(leaderPid, peerPid.join()));
                return peer;
            });

            SupportGroupRecord winner = secondFuture.get(15, SECONDS);
            assertThat(winner.id()).isEqualTo(second.id());
            assertThat(winner.intake()).isTrue();
        }

        assertThat(directory.intakeGroupId()).isEqualTo(second.id());
        assertThat(directory.find(first.id()).orElseThrow().intake()).isFalse();
        assertThat(directory.find(originalIntakeId).orElseThrow().intake()).isFalse();
        assertThat(intakeCount()).isEqualTo(1);
    }

    private int versionOf(UUID id) {
        Integer v = jdbc.queryForObject("SELECT version FROM identity.support_group WHERE id = ?", Integer.class, id);
        return v == null ? 0 : v;
    }

    private int intakeCount() {
        Integer c = jdbc.queryForObject("SELECT count(*) FROM identity.support_group WHERE intake = true", Integer.class);
        return c == null ? 0 : c;
    }

    private int pid() {
        return jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
    }

    private boolean isBlockedBy(int leaderPid, int blockedPid) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT ? = ANY(pg_blocking_pids(?))", Boolean.class, leaderPid, blockedPid));
    }

    private void setPlatformActor() {
        var ctx = SecurityContextHolder.createEmptyContext();
        ctx.setAuthentication(new CurrentUserAuthenticationToken(
                new CurrentUser(UUID.randomUUID(), "platform", Realm.MASTER, Access.MANAGE, PermissionSet.all()),
                "sg-conc-sid"));
        SecurityContextHolder.setContext(ctx);
    }

    private static String shortSuffix() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
