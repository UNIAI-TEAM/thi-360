package vn.unicom.thi360.identity.opsscope;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.identity.application.scope.OperationsScopeAdministration;
import vn.unicom.thi360.identity.application.scope.OperationsScopeAdministration.ActorRef;
import vn.unicom.thi360.identity.application.scope.OperationsScopeAdministration.MetricScope;
import vn.unicom.thi360.identity.application.scope.OperationsScopeAdministration.QueueScope;
import vn.unicom.thi360.identity.application.scope.OperationsScopeAdministration.ScopeChange;
import vn.unicom.thi360.identity.application.scope.OperationsScopeAdministration.ScopeKey;
import vn.unicom.thi360.identity.spi.OperationsAccess.MetricGroup;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.api.ConflictException;
import vn.unicom.thi360.shared.api.ForbiddenException;

class OpsScopeCommitOrderIT extends OpsScopeTestSupport {

    @Autowired private TransactionTemplate tx;

    @ParameterizedTest
    @CsvSource({
        "USER_ASSIGN,QUEUE,true",
        "USER_ASSIGN,QUEUE,false",
        "USER_ASSIGN,METRIC,true",
        "USER_ASSIGN,METRIC,false",
        "ACTOR_SCOPE,QUEUE,true",
        "ACTOR_SCOPE,QUEUE,false",
        "ACTOR_SCOPE,METRIC,true",
        "ACTOR_SCOPE,METRIC,false"
    })
    void revokeAndGrantSerializeAcrossAllCommitOrders(
            String withdrawal, String kind, boolean revokeCommitsFirst) throws Exception {
        UUID groupId = createSupportGroup("Nhóm đồng thời", "Concurrent team", true);
        UUID targetB = insertAppUser(2, false);

        boolean isQueue = "QUEUE".equals(kind);
        StaffUser actorD = createStaff(
                Permissions.USER_ASSIGN,
                isQueue ? Permissions.SUPPORT_VIEW : Permissions.REPORT_VIEW);
        String groupKey = isQueue ? groupId.toString() : MetricGroup.COMMERCE.name();
        ScopeKey key = isQueue ? new QueueScope(groupId) : new MetricScope(MetricGroup.COMMERCE);
        insertRawGrant(actorD.id(), kind, groupKey);

        Runnable revokeD = "USER_ASSIGN".equals(withdrawal)
                ? () -> assertThat(jdbc.update("""
                        DELETE FROM identity.role_permission
                        WHERE role_id = ?
                          AND permission_id = (SELECT id FROM identity.permission WHERE code = 'USER.ASSIGN')
                        """, actorD.roleId())).isOne()
                : () -> assertThat(jdbc.update("""
                        DELETE FROM identity.ops_group_grant
                        WHERE realm = 'APP' AND principal_id = ? AND kind = ? AND group_key = ?
                        """, actorD.id(), kind, groupKey)).isOne();

        long versionBefore = scopeVersion(targetB);
        var peerPid = new CompletableFuture<Integer>();

        try (var pool = Executors.newSingleThreadExecutor()) {
            var peerResult = tx.execute(status -> {
                int leaderPid = pgBackendPid();
                if (revokeCommitsFirst) {
                    revokeD.run();
                } else {
                    assertThat(scopeAdmin.grant(actorD.actorRef(), targetB, key, "Cấp trước thu hồi"))
                            .isEqualTo(ScopeChange.CHANGED);
                }

                var future = CompletableFuture.supplyAsync(() -> {
                    try {
                        tx.executeWithoutResult(other -> {
                            peerPid.complete(pgBackendPid());
                            if (revokeCommitsFirst) {
                                scopeAdmin.grant(actorD.actorRef(), targetB, key, "Cấp sau thu hồi");
                            } else {
                                revokeD.run();
                            }
                        });
                        return "COMMITTED";
                    } catch (ForbiddenException denied) {
                        return "FORBIDDEN";
                    }
                }, pool);

                awaitBlocking(leaderPid, peerPid);
                return future;
            });

            if (revokeCommitsFirst) {
                assertThat(peerResult.get(15, SECONDS)).isEqualTo("FORBIDDEN");
                assertThat(hasGrant(targetB, kind, groupKey)).isFalse();
                assertThat(scopeVersion(targetB)).isEqualTo(versionBefore);
                assertThat(auditCountForTarget(targetB)).isZero();
            } else {
                assertThat(peerResult.get(15, SECONDS)).isEqualTo("COMMITTED");
                assertThat(hasGrant(targetB, kind, groupKey)).isTrue();
                assertThat(scopeVersion(targetB)).isEqualTo(versionBefore + 1);
                assertThat(auditCountForTarget(targetB)).isEqualTo(1);
                assertThatThrownBy(() -> scopeAdmin.revoke(actorD.actorRef(), targetB, key, "Sau khi bị gỡ"))
                        .isInstanceOf(ForbiddenException.class);
            }
        }
    }

    @ParameterizedTest
    @CsvSource({"APP", "MASTER"})
    void concurrentGroupSuspendCommitsBeforeGrantYields409WithoutSideEffects(String actorKind) throws Exception {
        UUID groupId = createSupportGroup("Nhóm sắp tạm ngưng", "Soon suspended team", true);
        UUID targetB = insertAppUser(2, false);
        ActorRef actor;
        if ("MASTER".equals(actorKind)) {
            actor = loginPlatformAdmin();
        } else {
            StaffUser staff = createStaff(Permissions.USER_ASSIGN, Permissions.SUPPORT_VIEW);
            insertRawGrant(staff.id(), "QUEUE", groupId.toString());
            actor = staff.actorRef();
        }

        long versionBefore = scopeVersion(targetB);
        var peerPid = new CompletableFuture<Integer>();

        try (var pool = Executors.newSingleThreadExecutor()) {
            var peerResult = tx.execute(status -> {
                int leaderPid = pgBackendPid();
                assertThat(jdbc.update(
                        "UPDATE identity.support_group SET status = 'INACTIVE', version = version + 1 WHERE id = ?",
                        groupId)).isOne();

                var future = CompletableFuture.supplyAsync(() -> {
                    try {
                        tx.executeWithoutResult(other -> {
                            peerPid.complete(pgBackendPid());
                            scopeAdmin.grant(actor, targetB, new QueueScope(groupId), "Cấp khi nhóm vừa tạm ngưng");
                        });
                        return "COMMITTED";
                    } catch (ConflictException conflict) {
                        return conflict.getCode();
                    }
                }, pool);

                awaitBlocking(leaderPid, peerPid);
                return future;
            });

            assertThat(peerResult.get(15, SECONDS))
                    .isEqualTo(OperationsScopeAdministration.CODE_SUPPORT_GROUP_INACTIVE);
            assertThat(hasGrant(targetB, "QUEUE", groupId.toString())).isFalse();
            assertThat(scopeVersion(targetB)).isEqualTo(versionBefore);
            assertThat(auditCountForTarget(targetB)).isZero();
        }
    }

    @Test
    void concurrentDuplicateGrantsProduceSingleRowSingleVersionBumpAndSingleAudit() throws Exception {
        ActorRef platform = loginPlatformAdmin();
        UUID groupId = createSupportGroup("Nhóm cấp song song", "Parallel grant team", true);
        UUID targetB = insertAppUser(2, false);

        long versionBefore = scopeVersion(targetB);
        var peerPid = new CompletableFuture<Integer>();

        try (var pool = Executors.newSingleThreadExecutor()) {
            var peerChange = tx.execute(status -> {
                int leaderPid = pgBackendPid();
                ScopeChange leaderChange = scopeAdmin.grant(
                        platform, targetB, new QueueScope(groupId), "Phiên 1 cấp");
                assertThat(leaderChange).isEqualTo(ScopeChange.CHANGED);

                var future = CompletableFuture.supplyAsync(() -> tx.execute(other -> {
                    peerPid.complete(pgBackendPid());
                    return scopeAdmin.grant(platform, targetB, new QueueScope(groupId), "Phiên 2 cấp");
                }), pool);

                awaitBlocking(leaderPid, peerPid);
                return future;
            });

            assertThat(peerChange.get(15, SECONDS)).isEqualTo(ScopeChange.UNCHANGED);
            assertThat(grantCount(targetB, "QUEUE", groupId.toString())).isEqualTo(1);
            assertThat(scopeVersion(targetB)).isEqualTo(versionBefore + 1);
            assertThat(auditCountForTarget(targetB)).isEqualTo(1);
        }
    }

    private void awaitBlocking(int leaderPid, CompletableFuture<Integer> peerPid) {
        await().atMost(Duration.ofSeconds(12)).until(() -> peerPid.isDone()
                && Boolean.TRUE.equals(jdbc.queryForObject(
                        "SELECT ? = ANY(pg_blocking_pids(?))",
                        Boolean.class,
                        leaderPid,
                        peerPid.join())));
    }

    private int pgBackendPid() {
        Integer pid = jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
        assertThat(pid).isNotNull();
        return pid;
    }

    private boolean hasGrant(UUID principalId, String kind, String groupKey) {
        return grantCount(principalId, kind, groupKey) > 0;
    }

    private int grantCount(UUID principalId, String kind, String groupKey) {
        Integer count = jdbc.queryForObject("""
                SELECT COUNT(*) FROM identity.ops_group_grant
                WHERE realm = 'APP' AND principal_id = ? AND kind = ? AND group_key = ?
                """, Integer.class, principalId, kind, groupKey);
        return count == null ? 0 : count;
    }

    private int auditCountForTarget(UUID targetUserId) {
        Integer count = jdbc.queryForObject("""
                SELECT COUNT(*) FROM shared.outbox_event
                WHERE topic = 'audit'
                  AND payload->>'targetType' = 'USER'
                  AND payload->>'targetId' = ?
                  AND payload->>'action' = 'OPS_SCOPE_GRANT'
                """, Integer.class, targetUserId.toString());
        return count == null ? 0 : count;
    }

    private long scopeVersion(UUID userId) {
        Long version = jdbc.queryForObject("""
                SELECT COALESCE((SELECT version FROM identity.ops_scope_version
                                 WHERE realm = 'APP' AND principal_id = ?), 0)
                """, Long.class, userId);
        return version == null ? 0L : version;
    }
}
