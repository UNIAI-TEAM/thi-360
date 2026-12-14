package vn.unicom.thi360.identity.realtime;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.identity.application.AuthzSnapshotService;
import vn.unicom.thi360.identity.domain.UserAccount;
import vn.unicom.thi360.identity.domain.UserSource;
import vn.unicom.thi360.identity.domain.UserStatus;
import vn.unicom.thi360.identity.infrastructure.UserAccountRepository;
import vn.unicom.thi360.realtime.spi.StaffPermissionCodes;
import vn.unicom.thi360.shared.security.LoginChannel;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.shared.security.SessionStore;

class RecipientAccessAdapterIT extends AbstractIntegrationTest {

    @Autowired
    private RecipientAccessAdapter adapter;

    @Autowired
    private UserAccountRepository userAccountRepository;

    @Autowired
    private AuthzSnapshotService authzSnapshotService;

    @Autowired
    private SessionStore sessionStore;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private StringRedisTemplate redisTemplate;

    private final List<UUID> createdUsers = new ArrayList<>();
    private final List<UUID> createdPlatformAdmins = new ArrayList<>();
    private final List<String> createdSessions = new ArrayList<>();

    @AfterEach
    void cleanup() {
        for (String sid : createdSessions) {
            sessionStore.deleteSession(sid);
        }
        createdSessions.clear();
        for (UUID userId : createdUsers) {
            jdbcTemplate.update("DELETE FROM identity.user_permission WHERE user_id = ?", userId);
            jdbcTemplate.update("DELETE FROM identity.user_role WHERE user_id = ?", userId);
            jdbcTemplate.update("DELETE FROM identity.user_account WHERE id = ?", userId);
            redisTemplate.delete(List.of(
                    "user-sess:" + userId,
                    "user-sess-seq:" + userId,
                    "user-rev-gen:" + userId,
                    "authz:" + userId,
                    "authz-ver:" + userId));
        }
        createdUsers.clear();
        for (UUID adminId : createdPlatformAdmins) {
            jdbcTemplate.update("DELETE FROM identity.platform_admin WHERE id = ?", adminId);
            redisTemplate.delete(List.of(
                    "user-sess:" + adminId,
                    "user-sess-seq:" + adminId,
                    "user-rev-gen:" + adminId));
        }
        createdPlatformAdmins.clear();
    }

    @Test
    void learnerActiveChecksSessionSnapshotAndLiveAccount() {
        UUID learnerId = createAppUser("rt.learner");
        assignRoleByCode(learnerId, "student");
        authzSnapshotService.build(learnerId);

        String sid = createSession(learnerId, Realm.APP);
        assertThat(adapter.learnerActive(learnerId, sid)).isTrue();
        assertThat(adapter.learnerActive(learnerId, "unknown-sid")).isFalse();

        jdbcTemplate.update("UPDATE identity.user_account SET status = 3 WHERE id = ?", learnerId);
        assertThat(adapter.learnerActive(learnerId, sid)).isFalse();

        jdbcTemplate.update("UPDATE identity.user_account SET status = 2, deleted_at = now() WHERE id = ?", learnerId);
        assertThat(adapter.learnerActive(learnerId, sid)).isFalse();

        jdbcTemplate.update("UPDATE identity.user_account SET deleted_at = NULL WHERE id = ?", learnerId);
        assertThat(adapter.learnerActive(learnerId, sid)).isTrue();
        UUID manageRole = ensureManageEmptyRole();
        jdbcTemplate.update(
                "INSERT INTO identity.user_role (user_id, role_id) VALUES (?, ?) ON CONFLICT DO NOTHING",
                learnerId, manageRole);
        assertThat(adapter.learnerActive(learnerId, sid)).isFalse();
    }

    @Test
    void staffHasIntersectsSnapshotAndLiveWhileChannelEligibleUsesLiveOnly() {
        UUID staffId = createAppUser("rt.staff");
        UUID manageRole = ensureManageEmptyRole();
        jdbcTemplate.update(
                "INSERT INTO identity.user_role (user_id, role_id) VALUES (?, ?)",
                staffId, manageRole);
        grantPermission(staffId, StaffPermissionCodes.ORDER_VIEW);

        authzSnapshotService.build(staffId);
        String sid = createSession(staffId, Realm.APP);

        assertThat(adapter.staffHas(staffId, sid, StaffPermissionCodes.ORDER_VIEW)).isTrue();
        assertThat(adapter.staffHas(staffId, sid, StaffPermissionCodes.USER_MODIFY)).isFalse();
        assertThat(adapter.staffChannelEligible(staffId)).isTrue();

        grantPermission(staffId, StaffPermissionCodes.USER_MODIFY);
        assertThat(adapter.staffHas(staffId, sid, StaffPermissionCodes.USER_MODIFY)).isFalse();

        authzSnapshotService.build(staffId);
        assertThat(adapter.staffHas(staffId, sid, StaffPermissionCodes.USER_MODIFY)).isTrue();

        revokePermission(staffId, StaffPermissionCodes.USER_MODIFY);
        assertThat(adapter.staffHas(staffId, sid, StaffPermissionCodes.USER_MODIFY)).isFalse();

        authzSnapshotService.build(staffId);
        assertThat(adapter.staffHas(staffId, sid, StaffPermissionCodes.ORDER_VIEW)).isTrue();
        revokePermission(staffId, StaffPermissionCodes.ORDER_VIEW);
        grantPermission(staffId, StaffPermissionCodes.USER_MODIFY);
        assertThat(adapter.staffHas(staffId, sid, StaffPermissionCodes.ORDER_VIEW)).isFalse();
        assertThat(adapter.staffHas(staffId, sid, StaffPermissionCodes.USER_MODIFY)).isFalse();
        assertThat(adapter.staffChannelEligible(staffId)).isTrue();

        revokePermission(staffId, StaffPermissionCodes.USER_MODIFY);
        assertThat(adapter.staffChannelEligible(staffId)).isFalse();
    }

    @Test
    void platformAdminPassesEveryStaffCheckAndNeverLearnerActive() {
        UUID adminId = UUID.randomUUID();
        createdPlatformAdmins.add(adminId);
        jdbcTemplate.update(
                "INSERT INTO identity.platform_admin (id, username, full_name, created_at) VALUES (?, ?, ?, now())",
                adminId, "rt.platform." + adminId.toString().substring(0, 8), "Platform Admin");
        String sid = createSession(adminId, Realm.MASTER);

        for (String code : StaffPermissionCodes.ALL) {
            assertThat(adapter.staffHas(adminId, sid, code))
                    .as("platform admin staffHas(%s)", code)
                    .isTrue();
        }
        assertThat(adapter.staffChannelEligible(adminId)).isTrue();
        assertThat(adapter.learnerActive(adminId, sid)).isFalse();
    }

    private UUID createAppUser(String prefix) {
        UUID userId = UUID.randomUUID();
        createdUsers.add(userId);
        String username = prefix + "." + userId.toString().substring(0, 8);
        Long seq = jdbcTemplate.queryForObject("SELECT nextval('identity.user_code_seq')", Long.class);
        userAccountRepository.save(new UserAccount(
                userId,
                String.format("U%06d", seq),
                username,
                "Test User",
                null,
                null,
                UserSource.ADMIN_CREATED,
                UserStatus.ACTIVE,
                false,
                Instant.now(),
                userId));
        return userId;
    }

    private String createSession(UUID userId, Realm realm) {
        String sid = "sid-" + UUID.randomUUID();
        sessionStore.createSession(sid, userId, realm, LoginChannel.WEB);
        createdSessions.add(sid);
        return sid;
    }

    private void assignRoleByCode(UUID userId, String code) {
        UUID roleId = jdbcTemplate.queryForObject(
                "SELECT id FROM identity.role WHERE code_normalized = ?", UUID.class, code);
        jdbcTemplate.update(
                "INSERT INTO identity.user_role (user_id, role_id) VALUES (?, ?) ON CONFLICT DO NOTHING",
                userId, roleId);
    }

    private UUID ensureManageEmptyRole() {
        List<UUID> existing = jdbcTemplate.queryForList(
                "SELECT id FROM identity.role WHERE code_normalized = 'rt_manage_empty'", UUID.class);
        if (!existing.isEmpty()) {
            return existing.getFirst();
        }
        UUID id = UUID.randomUUID();
        jdbcTemplate.update(
                """
                INSERT INTO identity.role (id, code, code_normalized, name, access, status, is_system, created_at, updated_at)
                VALUES (?, 'rt_manage_empty', 'rt_manage_empty', 'Realtime Manage Empty', 1, 1, false, now(), now())
                """,
                id);
        return id;
    }

    private void grantPermission(UUID userId, String code) {
        UUID permId = jdbcTemplate.queryForObject(
                "SELECT id FROM identity.permission WHERE code = ?", UUID.class, code);
        jdbcTemplate.update(
                "INSERT INTO identity.user_permission (user_id, permission_id, reason) VALUES (?, ?, 'realtime-test') ON CONFLICT DO NOTHING",
                userId, permId);
    }

    private void revokePermission(UUID userId, String code) {
        UUID permId = jdbcTemplate.queryForObject(
                "SELECT id FROM identity.permission WHERE code = ?", UUID.class, code);
        jdbcTemplate.update(
                "DELETE FROM identity.user_permission WHERE user_id = ? AND permission_id = ?",
                userId, permId);
    }
}
