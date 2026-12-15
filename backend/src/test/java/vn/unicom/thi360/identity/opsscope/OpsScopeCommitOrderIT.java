package vn.unicom.thi360.identity.opsscope;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.identity.application.scope.OperationsScopeAdministration.ActorRef;
import vn.unicom.thi360.identity.application.scope.OperationsScopeAdministration.MetricScope;
import vn.unicom.thi360.identity.application.scope.OperationsScopeAdministration.QueueScope;
import vn.unicom.thi360.identity.application.scope.OperationsScopeAdministration.ScopeChange;
import vn.unicom.thi360.identity.application.scope.OperationsScopeAdministration.ScopeKey;
import vn.unicom.thi360.identity.application.supportgroup.SupportGroupRecord;
import vn.unicom.thi360.identity.spi.OperationsAccess.MetricGroup;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.identity.spi.SupportGroupInactiveException;
import vn.unicom.thi360.shared.api.ForbiddenException;

class OpsScopeCommitOrderIT extends OpsScopeTestSupport {

    @Autowired private TransactionTemplate tx;
    @Autowired private ObjectMapper objectMapper;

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
    @CsvSource({
        "SUPPORT.MANAGE,QUEUE,true",
        "SUPPORT.MANAGE,QUEUE,false",
        "REPORT.MANAGE,METRIC,true",
        "REPORT.MANAGE,METRIC,false"
    })
    void managePermissionRevocationSerializesWithGrant(
            String managePermission, String kind, boolean revokeCommitsFirst) throws Exception {
        UUID groupId = createSupportGroup("Nhóm đồng thời quyền quản lý", "Concurrent manage team", true);
        UUID targetB = insertAppUser(2, false);

        boolean isQueue = "QUEUE".equals(kind);
        StaffUser actorS = createStaff(
                Permissions.USER_ASSIGN,
                isQueue ? Permissions.SUPPORT_VIEW : Permissions.REPORT_VIEW,
                managePermission);
        String groupKey = isQueue ? groupId.toString() : MetricGroup.COMMERCE.name();
        ScopeKey key = isQueue ? new QueueScope(groupId) : new MetricScope(MetricGroup.COMMERCE);

        Runnable revokeManage = () -> assertThat(jdbc.update("""
                DELETE FROM identity.role_permission
                WHERE role_id = ?
                  AND permission_id = (SELECT id FROM identity.permission WHERE code = ?)
                """, actorS.roleId(), managePermission)).isOne();

        long versionBefore = scopeVersion(targetB);
        var peerPid = new CompletableFuture<Integer>();

        try (var pool = Executors.newSingleThreadExecutor()) {
            var peerResult = tx.execute(status -> {
                int leaderPid = pgBackendPid();
                if (revokeCommitsFirst) {
                    revokeManage.run();
                } else {
                    assertThat(scopeAdmin.grant(actorS.actorRef(), targetB, key, "Cấp trước khi mất quyền quản lý"))
                            .isEqualTo(ScopeChange.CHANGED);
                }

                var future = CompletableFuture.supplyAsync(() -> {
                    try {
                        tx.executeWithoutResult(other -> {
                            peerPid.complete(pgBackendPid());
                            if (revokeCommitsFirst) {
                                scopeAdmin.grant(actorS.actorRef(), targetB, key, "Cấp sau khi mất quyền quản lý");
                            } else {
                                revokeManage.run();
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
                assertThatThrownBy(() -> scopeAdmin.revoke(actorS.actorRef(), targetB, key, "Sau khi mất quyền quản lý"))
                        .isInstanceOf(ForbiddenException.class);
            }
        }
    }

    @ParameterizedTest
    @CsvSource({
        "SUPPORT.MANAGE,QUEUE",
        "REPORT.MANAGE,METRIC"
    })
    void directManagePermissionRevocationCommitsBeforeGrantYields403(String managePermission, String kind)
            throws Exception {
        UUID groupId = createSupportGroup("Nhóm đồng thời quyền trực tiếp", "Direct manage perm team", true);
        UUID targetB = insertAppUser(2, false);

        boolean isQueue = "QUEUE".equals(kind);
        StaffUser actorS = createStaff(
                Permissions.USER_ASSIGN,
                isQueue ? Permissions.SUPPORT_VIEW : Permissions.REPORT_VIEW);
        assertThat(jdbc.update("""
                INSERT INTO identity.user_permission (user_id, permission_id, reason)
                SELECT ?, id, 'Cấp trực tiếp quyền quản lý'
                FROM identity.permission WHERE code = ?
                """, actorS.id(), managePermission)).isOne();

        String groupKey = isQueue ? groupId.toString() : MetricGroup.COMMERCE.name();
        ScopeKey key = isQueue ? new QueueScope(groupId) : new MetricScope(MetricGroup.COMMERCE);
        long versionBefore = scopeVersion(targetB);
        var peerPid = new CompletableFuture<Integer>();

        try (var pool = Executors.newSingleThreadExecutor()) {
            var peerResult = tx.execute(status -> {
                int leaderPid = pgBackendPid();
                assertThat(jdbc.update("""
                        DELETE FROM identity.user_permission
                        WHERE user_id = ?
                          AND permission_id = (SELECT id FROM identity.permission WHERE code = ?)
                        """, actorS.id(), managePermission)).isOne();

                var future = CompletableFuture.supplyAsync(() -> {
                    try {
                        tx.executeWithoutResult(other -> {
                            peerPid.complete(pgBackendPid());
                            scopeAdmin.grant(actorS.actorRef(), targetB, key, "Cấp sau thu hồi quyền trực tiếp");
                        });
                        return "COMMITTED";
                    } catch (ForbiddenException denied) {
                        return "FORBIDDEN";
                    }
                }, pool);

                awaitBlocking(leaderPid, peerPid);
                return future;
            });

            assertThat(peerResult.get(15, SECONDS)).isEqualTo("FORBIDDEN");
            assertThat(hasGrant(targetB, kind, groupKey)).isFalse();
            assertThat(scopeVersion(targetB)).isEqualTo(versionBefore);
            assertThat(auditCountForTarget(targetB)).isZero();
        }
    }

    @ParameterizedTest
    @CsvSource({"APP", "MASTER"})
    void concurrentGroupSuspendCommitsBeforeGrantYields409WithoutSideEffects(String actorKind) throws Exception {
        SupportGroupRecord group = createSupportGroupRecord("Nhóm sắp tạm ngưng", "Soon suspended team", true);
        UUID groupId = group.id();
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
                supportGroups.suspend(groupId, group.version(), null);

                var future = CompletableFuture.supplyAsync(() -> {
                    try {
                        tx.executeWithoutResult(other -> {
                            peerPid.complete(pgBackendPid());
                            scopeAdmin.grant(actor, targetB, new QueueScope(groupId), "Cấp khi nhóm vừa tạm ngưng");
                        });
                        return "COMMITTED";
                    } catch (SupportGroupInactiveException conflict) {
                        return conflict.getCode();
                    }
                }, pool);

                awaitBlocking(leaderPid, peerPid);
                return future;
            });

            assertThat(peerResult.get(15, SECONDS))
                    .isEqualTo(SupportGroupInactiveException.CODE);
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

    @Test
    void concurrentGroupRenameCommitsBeforeRevokeRecordsRenamedNamesInAudit() throws Exception {
        ActorRef platform = loginPlatformAdmin();
        SupportGroupRecord group = createSupportGroupRecord("Nhóm đổi tên trước gỡ", "Renamed before revoke", true);
        UUID groupId = group.id();
        UUID targetB = insertAppUser(2, false);
        insertRawGrant(targetB, "QUEUE", groupId.toString());

        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String renamedVi = "Nhóm tên mới " + suffix;
        String renamedEn = "Renamed team " + suffix;

        long versionBefore = scopeVersion(targetB);
        var peerPid = new CompletableFuture<Integer>();
        var revokeWaitedForRename = new AtomicBoolean(false);

        try (var pool = Executors.newSingleThreadExecutor()) {
            var peerResult = tx.execute(status -> {
                int leaderPid = pgBackendPid();
                supportGroups.rename(groupId, renamedVi, renamedEn, group.version());

                var future = CompletableFuture.supplyAsync(() -> tx.execute(other -> {
                    peerPid.complete(pgBackendPid());
                    return scopeAdmin.revoke(platform, targetB, new QueueScope(groupId), "Gỡ khi nhóm đổi tên");
                }), pool);

                revokeWaitedForRename.set(awaitBlockingOrDone(leaderPid, peerPid, future));
                return future;
            });

            assertThat(peerResult.get(15, SECONDS)).isEqualTo(ScopeChange.CHANGED);
            assertThat(hasGrant(targetB, "QUEUE", groupId.toString())).isFalse();
            assertThat(scopeVersion(targetB)).isEqualTo(versionBefore + 1);

            List<String> payloads = revokeAuditPayloadsForTarget(targetB);
            assertThat(payloads).hasSize(1);
            JsonNode audit = objectMapper.readTree(payloads.getFirst());
            assertThat(audit.path("before").path("groupNameVi").asText()).isEqualTo(renamedVi);
            assertThat(audit.path("before").path("groupNameEn").asText()).isEqualTo(renamedEn);
            assertThat(audit.path("after").path("groupNameVi").asText()).isEqualTo(renamedVi);
            assertThat(audit.path("after").path("groupNameEn").asText()).isEqualTo(renamedEn);
            assertThat(revokeWaitedForRename.get()).isTrue();
        }
    }

    @Test
    void concurrentRevokeCommitsBeforeGroupRenameBlocksRenameAndKeepsOriginalAuditNames() throws Exception {
        ActorRef platform = loginPlatformAdmin();
        SupportGroupRecord group = createSupportGroupRecord("Nhóm gỡ trước đổi tên", "Revoked before rename", true);
        UUID groupId = group.id();
        UUID targetB = insertAppUser(2, false);
        insertRawGrant(targetB, "QUEUE", groupId.toString());

        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String renamedVi = "Nhóm đổi sau gỡ " + suffix;
        String renamedEn = "Renamed after revoke " + suffix;

        long versionBefore = scopeVersion(targetB);
        var peerPid = new CompletableFuture<Integer>();
        var renameWaitedForRevoke = new AtomicBoolean(false);

        try (var pool = Executors.newSingleThreadExecutor()) {
            var peerResult = tx.execute(status -> {
                int leaderPid = pgBackendPid();
                assertThat(scopeAdmin.revoke(platform, targetB, new QueueScope(groupId), "Gỡ trước khi đổi tên"))
                        .isEqualTo(ScopeChange.CHANGED);

                var future = CompletableFuture.supplyAsync(() -> tx.execute(other -> {
                    peerPid.complete(pgBackendPid());
                    return supportGroups.rename(groupId, renamedVi, renamedEn, group.version());
                }), pool);

                renameWaitedForRevoke.set(awaitBlockingOrDone(leaderPid, peerPid, future));
                return future;
            });

            SupportGroupRecord renamed = peerResult.get(15, SECONDS);
            assertThat(renamed.nameVi()).isEqualTo(renamedVi);
            assertThat(renamed.nameEn()).isEqualTo(renamedEn);
            assertThat(renameWaitedForRevoke.get()).isTrue();
            assertThat(hasGrant(targetB, "QUEUE", groupId.toString())).isFalse();
            assertThat(scopeVersion(targetB)).isEqualTo(versionBefore + 1);

            List<String> payloads = revokeAuditPayloadsForTarget(targetB);
            assertThat(payloads).hasSize(1);
            JsonNode audit = objectMapper.readTree(payloads.getFirst());
            assertThat(audit.path("before").path("groupNameVi").asText()).isEqualTo(group.nameVi());
            assertThat(audit.path("before").path("groupNameEn").asText()).isEqualTo(group.nameEn());
            assertThat(audit.path("after").path("groupNameVi").asText()).isEqualTo(group.nameVi());
            assertThat(audit.path("after").path("groupNameEn").asText()).isEqualTo(group.nameEn());
        }
    }

    private void awaitBlocking(int leaderPid, CompletableFuture<Integer> peerPid) {
        await().atMost(Duration.ofSeconds(12)).until(() -> peerPid.isDone() && isBlockedBy(leaderPid, peerPid.join()));
    }

    private boolean awaitBlockingOrDone(
            int leaderPid, CompletableFuture<Integer> peerPid, CompletableFuture<?> peerFuture) {
        var blocked = new AtomicBoolean(false);
        await().atMost(Duration.ofSeconds(12)).until(() -> {
            if (peerPid.isDone() && isBlockedBy(leaderPid, peerPid.join())) {
                blocked.set(true);
                return true;
            }
            return peerFuture.isDone();
        });
        return blocked.get();
    }

    private boolean isBlockedBy(int leaderPid, int peerPid) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT ? = ANY(pg_blocking_pids(?))",
                Boolean.class,
                leaderPid,
                peerPid));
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

    private List<String> revokeAuditPayloadsForTarget(UUID targetUserId) {
        return jdbc.queryForList("""
                SELECT payload::text FROM shared.outbox_event
                WHERE topic = 'audit'
                  AND payload->>'targetType' = 'USER'
                  AND payload->>'targetId' = ?
                  AND payload->>'action' = 'OPS_SCOPE_REVOKE'
                """, String.class, targetUserId.toString());
    }

    private long scopeVersion(UUID userId) {
        Long version = jdbc.queryForObject("""
                SELECT COALESCE((SELECT version FROM identity.ops_scope_version
                                 WHERE realm = 'APP' AND principal_id = ?), 0)
                """, Long.class, userId);
        return version == null ? 0L : version;
    }
}
