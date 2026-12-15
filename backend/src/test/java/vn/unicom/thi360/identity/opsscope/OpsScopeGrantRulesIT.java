package vn.unicom.thi360.identity.opsscope;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.identity.application.scope.OperationsScopeAdministration;
import vn.unicom.thi360.identity.application.scope.OperationsScopeAdministration.ActorRef;
import vn.unicom.thi360.identity.application.scope.OperationsScopeAdministration.MetricScope;
import vn.unicom.thi360.identity.application.scope.OperationsScopeAdministration.QueueScope;
import vn.unicom.thi360.identity.application.scope.OperationsScopeAdministration.ScopeChange;
import vn.unicom.thi360.identity.spi.OperationsAccess.MetricGroup;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.identity.spi.SupportGroupInactiveException;
import vn.unicom.thi360.shared.api.ConflictException;
import vn.unicom.thi360.shared.api.ForbiddenException;
import vn.unicom.thi360.shared.api.ValidationException;

class OpsScopeGrantRulesIT extends OpsScopeTestSupport {

    @Test
    void platformAdminGrantsWithoutConfig() throws Exception {
        ActorRef platform = loginPlatformAdmin();
        UUID targetUserId = insertAppUser(2, false);
        UUID groupId = createSupportGroup("Hỗ trợ thanh toán", "Payment support", true);

        ScopeChange[] queueChange = new ScopeChange[1];
        assertThatCode(() -> queueChange[0] = scopeAdmin.grant(
                platform, targetUserId, new QueueScope(groupId), "Phân công ca thanh toán"))
                .doesNotThrowAnyException();
        assertThat(queueChange[0]).isEqualTo(ScopeChange.CHANGED);

        ScopeChange[] metricChange = new ScopeChange[1];
        assertThatCode(() -> metricChange[0] = scopeAdmin.grant(
                platform, targetUserId, new MetricScope(MetricGroup.COMMERCE), "Theo dõi doanh thu"))
                .doesNotThrowAnyException();
        assertThat(metricChange[0]).isEqualTo(ScopeChange.CHANGED);

        assertThat(jdbc.queryForList("""
                SELECT payload->>'actorType'
                FROM shared.outbox_event
                WHERE topic = 'audit'
                  AND payload->>'targetType' = 'USER'
                  AND payload->>'targetId' = ?
                  AND payload->>'action' = 'OPS_SCOPE_GRANT'
                """, String.class, targetUserId.toString()))
                .containsExactly("PLATFORM", "PLATFORM");
    }

    @Test
    void appAssignerRequiresAssignViewAndOwnedScopeAndCannotSelfAssign() throws Exception {
        ActorRef platform = loginPlatformAdmin();
        UUID ownedGroup = createSupportGroup("Tiếp nhận chung", "General intake", true);
        UUID otherGroup = createSupportGroup("Hỗ trợ thanh toán", "Payment support", true);
        UUID targetB = insertAppUser(2, false);

        StaffUser assignerD = createStaff(Permissions.USER_ASSIGN, Permissions.SUPPORT_VIEW);
        insertRawGrant(assignerD.id(), "QUEUE", ownedGroup.toString());

        assertThat(scopeAdmin.grant(assignerD.actorRef(), targetB, new QueueScope(ownedGroup), "Cấp nhóm sở hữu"))
                .isEqualTo(ScopeChange.CHANGED);
        assertThat(hasGrant(targetB, "QUEUE", ownedGroup.toString())).isTrue();

        assertThatThrownBy(() -> scopeAdmin.grant(
                assignerD.actorRef(), targetB, new QueueScope(otherGroup), "Nhóm không sở hữu"))
                .isInstanceOf(ForbiddenException.class);
        assertThat(hasGrant(targetB, "QUEUE", otherGroup.toString())).isFalse();

        scopeAdmin.grant(platform, targetB, new QueueScope(otherGroup), "Platform cấp trước");
        assertThatThrownBy(() -> scopeAdmin.revoke(
                assignerD.actorRef(), targetB, new QueueScope(otherGroup), "Thu hồi nhóm không sở hữu"))
                .isInstanceOf(ForbiddenException.class);
        assertThat(hasGrant(targetB, "QUEUE", otherGroup.toString())).isTrue();

        assertThatThrownBy(() -> scopeAdmin.grant(
                assignerD.actorRef(), assignerD.id(), new QueueScope(ownedGroup), "Tự gán"))
                .isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> scopeAdmin.revoke(
                assignerD.actorRef(), assignerD.id(), new QueueScope(ownedGroup), "Tự gỡ"))
                .isInstanceOf(ForbiddenException.class);

        StaffUser missingAssign = createStaff(Permissions.SUPPORT_VIEW);
        insertRawGrant(missingAssign.id(), "QUEUE", ownedGroup.toString());
        assertThatThrownBy(() -> scopeAdmin.grant(
                missingAssign.actorRef(), targetB, new QueueScope(ownedGroup), "Thiếu USER.ASSIGN"))
                .isInstanceOf(ForbiddenException.class);

        StaffUser missingSupportView = createStaff(Permissions.USER_ASSIGN);
        insertRawGrant(missingSupportView.id(), "QUEUE", ownedGroup.toString());
        assertThatThrownBy(() -> scopeAdmin.grant(
                missingSupportView.actorRef(), targetB, new QueueScope(ownedGroup), "Thiếu SUPPORT.VIEW"))
                .isInstanceOf(ForbiddenException.class);

        StaffUser metricAssigner = createStaff(Permissions.USER_ASSIGN, Permissions.REPORT_VIEW);
        insertRawGrant(metricAssigner.id(), "METRIC", MetricGroup.COMMERCE.name());
        assertThat(scopeAdmin.grant(
                metricAssigner.actorRef(), targetB, new MetricScope(MetricGroup.COMMERCE), "Cấp báo cáo"))
                .isEqualTo(ScopeChange.CHANGED);
        assertThatThrownBy(() -> scopeAdmin.grant(
                metricAssigner.actorRef(), targetB, new MetricScope(MetricGroup.AI), "Không có nhóm AI"))
                .isInstanceOf(ForbiddenException.class);
        assertThat(scopeAdmin.revoke(
                metricAssigner.actorRef(), targetB, new MetricScope(MetricGroup.COMMERCE), "Gỡ báo cáo"))
                .isEqualTo(ScopeChange.CHANGED);

        StaffUser missingReportView = createStaff(Permissions.USER_ASSIGN);
        insertRawGrant(missingReportView.id(), "METRIC", MetricGroup.COMMERCE.name());
        assertThatThrownBy(() -> scopeAdmin.grant(
                missingReportView.actorRef(), targetB, new MetricScope(MetricGroup.COMMERCE), "Thiếu REPORT.VIEW"))
                .isInstanceOf(ForbiddenException.class);

        sessions.deleteSession(assignerD.actorRef().sessionId());
        assertThatThrownBy(() -> scopeAdmin.revoke(
                assignerD.actorRef(), targetB, new QueueScope(ownedGroup), "Phiên đã thu hồi"))
                .isInstanceOf(ForbiddenException.class);
    }

    @Test
    void reasonValidationRejectsBlankAndTooLongAndTrimsValidReason() throws Exception {
        ActorRef platform = loginPlatformAdmin();
        UUID target = insertAppUser(2, false);
        UUID groupId = createSupportGroup("Nhóm lý do", "Reason team", true);

        for (String invalid : new String[] {null, "", "   \t\n  ", "a".repeat(501)}) {
            assertThatThrownBy(() -> scopeAdmin.grant(platform, target, new QueueScope(groupId), invalid))
                    .isInstanceOf(ValidationException.class)
                    .satisfies(ex -> {
                        ValidationException ve = (ValidationException) ex;
                        assertThat(ve.getFieldErrors()).anySatisfy(fe -> assertThat(fe.field()).isEqualTo("reason"));
                    });
        }
        assertThat(hasGrant(target, "QUEUE", groupId.toString())).isFalse();
        assertThat(auditCountForTarget(target)).isZero();

        String maxReason = "a".repeat(500);
        assertThat(scopeAdmin.grant(platform, target, new QueueScope(groupId), "  " + maxReason + "  "))
                .isEqualTo(ScopeChange.CHANGED);
        assertThat(auditCountForTarget(target)).isEqualTo(1);
    }

    @Test
    void inactiveAndSoftDeletedTargetsRejectGrantWith409AndAllowRevoke() throws Exception {
        ActorRef platform = loginPlatformAdmin();
        UUID existingGroup = createSupportGroup("Nhóm hiện tại", "Current team", true);
        UUID newGroup = createSupportGroup("Nhóm mới", "New team", true);

        UUID inactiveF = insertAppUser(3, false);
        UUID deletedG = insertAppUser(2, true);
        insertRawGrant(inactiveF, "QUEUE", existingGroup.toString());
        insertRawGrant(inactiveF, "METRIC", MetricGroup.COMMERCE.name());
        insertRawGrant(deletedG, "QUEUE", existingGroup.toString());
        insertRawGrant(deletedG, "METRIC", MetricGroup.COMMERCE.name());

        for (UUID target : new UUID[] {inactiveF, deletedG}) {
            assertThatThrownBy(() -> scopeAdmin.grant(platform, target, new QueueScope(newGroup), "Cấp mới"))
                    .isInstanceOf(ConflictException.class)
                    .extracting(ex -> ((ConflictException) ex).getCode())
                    .isEqualTo(OperationsScopeAdministration.CODE_TARGET_INACTIVE);
            assertThatThrownBy(() -> scopeAdmin.grant(platform, target, new MetricScope(MetricGroup.AI), "Cấp báo cáo"))
                    .isInstanceOf(ConflictException.class)
                    .extracting(ex -> ((ConflictException) ex).getCode())
                    .isEqualTo(OperationsScopeAdministration.CODE_TARGET_INACTIVE);
            assertThat(hasGrant(target, "QUEUE", newGroup.toString())).isFalse();
            assertThat(auditCountForTarget(target)).isZero();

            assertThat(scopeAdmin.revoke(platform, target, new QueueScope(existingGroup), "Gỡ khỏi nhóm cũ"))
                    .isEqualTo(ScopeChange.CHANGED);
            assertThat(scopeAdmin.revoke(platform, target, new MetricScope(MetricGroup.COMMERCE), "Tắt báo cáo cũ"))
                    .isEqualTo(ScopeChange.CHANGED);
            assertThat(hasGrant(target, "QUEUE", existingGroup.toString())).isFalse();
            assertThat(hasGrant(target, "METRIC", MetricGroup.COMMERCE.name())).isFalse();
            assertThat(auditCountForTarget(target)).isEqualTo(2);
        }
    }

    @Test
    void suspendedGroupRejectsGrantForAppAndPlatformAdminButAllowsRevoke() throws Exception {
        ActorRef platform = loginPlatformAdmin();
        UUID suspendedGroup = createSupportGroup("Nhóm tạm ngưng", "Suspended team", false);
        UUID target = insertAppUser(2, false);

        StaffUser appAssigner = createStaff(Permissions.USER_ASSIGN, Permissions.SUPPORT_VIEW);
        insertRawGrant(appAssigner.id(), "QUEUE", suspendedGroup.toString());

        for (ActorRef actor : new ActorRef[] {platform, appAssigner.actorRef()}) {
            assertThatThrownBy(() -> scopeAdmin.grant(actor, target, new QueueScope(suspendedGroup), "Cấp nhóm tạm ngưng"))
                    .isInstanceOf(SupportGroupInactiveException.class)
                    .extracting(ex -> ((ConflictException) ex).getCode())
                    .isEqualTo(SupportGroupInactiveException.CODE);
        }
        assertThat(hasGrant(target, "QUEUE", suspendedGroup.toString())).isFalse();
        assertThat(auditCountForTarget(target)).isZero();

        insertRawGrant(target, "QUEUE", suspendedGroup.toString());
        assertThat(scopeAdmin.revoke(appAssigner.actorRef(), target, new QueueScope(suspendedGroup), "Gỡ nhóm tạm ngưng"))
                .isEqualTo(ScopeChange.CHANGED);
        assertThat(hasGrant(target, "QUEUE", suspendedGroup.toString())).isFalse();
        assertThat(auditCountForTarget(target)).isEqualTo(1);
    }

    @Test
    void missingGroupRejectsGrantWith409AndAllowsRevokeWithoutGroupNames() throws Exception {
        ActorRef platform = loginPlatformAdmin();
        UUID missingGroup = UUID.randomUUID();
        UUID target = insertAppUser(2, false);

        assertThatThrownBy(() -> scopeAdmin.grant(platform, target, new QueueScope(missingGroup), "Cấp nhóm không tồn tại"))
                .isInstanceOf(SupportGroupInactiveException.class)
                .extracting(ex -> ((ConflictException) ex).getCode())
                .isEqualTo(SupportGroupInactiveException.CODE);
        assertThat(hasGrant(target, "QUEUE", missingGroup.toString())).isFalse();
        assertThat(auditCountForTarget(target)).isZero();

        insertRawGrant(target, "QUEUE", missingGroup.toString());
        assertThat(scopeAdmin.revoke(platform, target, new QueueScope(missingGroup), "Gỡ nhóm đã xoá"))
                .isEqualTo(ScopeChange.CHANGED);
        assertThat(hasGrant(target, "QUEUE", missingGroup.toString())).isFalse();
        assertThat(auditCountForTarget(target)).isEqualTo(1);
    }

    @Test
    void idempotentGrantAndRevokeReturnUnchangedWithoutExtraAuditOrVersionBump() throws Exception {
        ActorRef platform = loginPlatformAdmin();
        UUID target = insertAppUser(2, false);
        UUID groupId = createSupportGroup("Nhóm lặp", "Repeat team", true);

        assertThat(scopeAdmin.grant(platform, target, new QueueScope(groupId), "Lần đầu"))
                .isEqualTo(ScopeChange.CHANGED);
        long versionAfterFirst = scopeVersion(target);
        assertThat(scopeAdmin.grant(platform, target, new QueueScope(groupId), "Lần hai"))
                .isEqualTo(ScopeChange.UNCHANGED);
        assertThat(scopeVersion(target)).isEqualTo(versionAfterFirst);
        assertThat(auditCountForTarget(target)).isEqualTo(1);

        assertThat(scopeAdmin.revoke(platform, target, new QueueScope(groupId), "Gỡ lần đầu"))
                .isEqualTo(ScopeChange.CHANGED);
        long versionAfterRevoke = scopeVersion(target);
        assertThat(versionAfterRevoke).isGreaterThan(versionAfterFirst);
        assertThat(scopeAdmin.revoke(platform, target, new QueueScope(groupId), "Gỡ lần hai"))
                .isEqualTo(ScopeChange.UNCHANGED);
        assertThat(scopeVersion(target)).isEqualTo(versionAfterRevoke);
        assertThat(auditCountForTarget(target)).isEqualTo(2);
    }

    @Test
    void managePermissionsAllowGrantingAndRevokingAnyGroupWithoutOwningIt() throws Exception {
        UUID freshGroup = createSupportGroup("Nhóm mới chưa có ai", "Brand new empty team", true);
        UUID suspendedGroup = createSupportGroup("Nhóm đang tạm ngưng", "Suspended team", false);
        UUID targetB = insertAppUser(2, false);

        StaffUser supportManager = createStaff(
                Permissions.USER_ASSIGN, Permissions.SUPPORT_VIEW, Permissions.SUPPORT_MANAGE);
        assertThat(scopeAdmin.grant(supportManager.actorRef(), targetB, new QueueScope(freshGroup), "Cấp nhóm mới"))
                .isEqualTo(ScopeChange.CHANGED);
        assertThat(hasGrant(targetB, "QUEUE", freshGroup.toString())).isTrue();
        assertThat(scopeAdmin.revoke(supportManager.actorRef(), targetB, new QueueScope(freshGroup), "Gỡ nhóm mới"))
                .isEqualTo(ScopeChange.CHANGED);
        assertThat(hasGrant(targetB, "QUEUE", freshGroup.toString())).isFalse();

        assertThatThrownBy(() -> scopeAdmin.grant(
                supportManager.actorRef(), targetB, new QueueScope(suspendedGroup), "Nhóm tạm ngưng"))
                .isInstanceOf(SupportGroupInactiveException.class);
        assertThatThrownBy(() -> scopeAdmin.grant(
                supportManager.actorRef(), supportManager.id(), new QueueScope(freshGroup), "Tự gán nhóm hỗ trợ"))
                .isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> scopeAdmin.grant(
                supportManager.actorRef(), targetB, new MetricScope(MetricGroup.COMMERCE), "Không có quyền báo cáo"))
                .isInstanceOf(ForbiddenException.class);

        StaffUser supportManageNoView = createStaff(Permissions.USER_ASSIGN, Permissions.SUPPORT_MANAGE);
        assertThatThrownBy(() -> scopeAdmin.grant(
                supportManageNoView.actorRef(), targetB, new QueueScope(freshGroup), "Thiếu SUPPORT.VIEW"))
                .isInstanceOf(ForbiddenException.class);

        StaffUser supportManageNoAssign = createStaff(Permissions.SUPPORT_VIEW, Permissions.SUPPORT_MANAGE);
        assertThatThrownBy(() -> scopeAdmin.grant(
                supportManageNoAssign.actorRef(), targetB, new QueueScope(freshGroup), "Thiếu USER.ASSIGN"))
                .isInstanceOf(ForbiddenException.class);

        StaffUser reportManager = createStaff(
                Permissions.USER_ASSIGN, Permissions.REPORT_VIEW, Permissions.REPORT_MANAGE);
        for (MetricGroup metric : MetricGroup.values()) {
            assertThat(scopeAdmin.grant(
                    reportManager.actorRef(), targetB, new MetricScope(metric), "Cấp báo cáo " + metric))
                    .isEqualTo(ScopeChange.CHANGED);
            assertThat(hasGrant(targetB, "METRIC", metric.name())).isTrue();
            assertThat(scopeAdmin.revoke(
                    reportManager.actorRef(), targetB, new MetricScope(metric), "Gỡ báo cáo " + metric))
                    .isEqualTo(ScopeChange.CHANGED);
            assertThat(hasGrant(targetB, "METRIC", metric.name())).isFalse();
        }
        assertThatThrownBy(() -> scopeAdmin.grant(
                reportManager.actorRef(), reportManager.id(), new MetricScope(MetricGroup.COMMERCE), "Tự gán báo cáo"))
                .isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> scopeAdmin.grant(
                reportManager.actorRef(), targetB, new QueueScope(freshGroup), "Không có quyền nhóm hỗ trợ"))
                .isInstanceOf(ForbiddenException.class);

        StaffUser reportManageNoView = createStaff(Permissions.USER_ASSIGN, Permissions.REPORT_MANAGE);
        assertThatThrownBy(() -> scopeAdmin.grant(
                reportManageNoView.actorRef(), targetB, new MetricScope(MetricGroup.AI), "Thiếu REPORT.VIEW"))
                .isInstanceOf(ForbiddenException.class);

        StaffUser reportManageNoAssign = createStaff(Permissions.REPORT_VIEW, Permissions.REPORT_MANAGE);
        assertThatThrownBy(() -> scopeAdmin.grant(
                reportManageNoAssign.actorRef(), targetB, new MetricScope(MetricGroup.AI), "Thiếu USER.ASSIGN"))
                .isInstanceOf(ForbiddenException.class);
    }

    private boolean hasGrant(UUID principalId, String kind, String groupKey) {
        Integer count = jdbc.queryForObject("""
                SELECT COUNT(*) FROM identity.ops_group_grant
                WHERE realm = 'APP' AND principal_id = ? AND kind = ? AND group_key = ?
                """, Integer.class, principalId, kind, groupKey);
        return count != null && count > 0;
    }

    private int auditCountForTarget(UUID targetUserId) {
        Integer count = jdbc.queryForObject("""
                SELECT COUNT(*) FROM shared.outbox_event
                WHERE topic = 'audit'
                  AND payload->>'targetType' = 'USER'
                  AND payload->>'targetId' = ?
                  AND payload->>'action' LIKE 'OPS_SCOPE_%'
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
