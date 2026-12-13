package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.identity.spi.GraderCandidate;
import vn.unicom.thi360.identity.spi.GraderDirectory;
import vn.unicom.thi360.identity.spi.MaskIdentity;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.ids.Ids;

class GraderDirectoryIT extends AbstractIntegrationTest {

    @Autowired private JdbcTemplate jdbc;
    @Autowired private GraderDirectory graderDirectory;

    private final List<UUID> createdUserIds = new ArrayList<>();
    private final List<UUID> createdRoleIds = new ArrayList<>();
    private final List<UUID> createdPlatformAdminIds = new ArrayList<>();

    @AfterEach
    void cleanup() {
        for (UUID userId : createdUserIds) {
            jdbc.update("DELETE FROM identity.user_permission WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM identity.user_role WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM identity.user_account WHERE id = ?", userId);
        }
        createdUserIds.clear();
        for (UUID roleId : createdRoleIds) {
            jdbc.update("DELETE FROM identity.role_permission WHERE role_id = ?", roleId);
            jdbc.update("DELETE FROM identity.role WHERE id = ?", roleId);
        }
        createdRoleIds.clear();
        for (UUID adminId : createdPlatformAdminIds) {
            jdbc.update("DELETE FROM identity.platform_admin WHERE id = ?", adminId);
        }
        createdPlatformAdminIds.clear();
    }

    @Test
    void searchAndEligibilityIncludeActiveRoleAndDirectModifyOnly() {
        String tag = UUID.randomUUID().toString().substring(0, 8);
        UUID roleWithModify = createRole("gr-mod-" + tag, 1, 1, Permissions.GRADING_MODIFY);
        UUID roleManageNoModify = createRole("gr-view-" + tag, 1, 1, Permissions.GRADING_VIEW);
        UUID inactiveRoleWithModify = createRole("gr-inact-" + tag, 1, 2, Permissions.GRADING_MODIFY);
        UUID examRole = createRole("gr-exam-" + tag, 2, 1, null);

        UUID viaRole = createUser("Nguyen Role " + tag, "nguyen.role." + tag + "@grader.local", 2, false);
        assignRole(viaRole, roleWithModify);

        UUID viaDirect = createUser("Tran Direct " + tag, "nguyen.direct." + tag + "@grader.local", 2, false);
        assignRole(viaDirect, roleManageNoModify);
        grantDirectPermission(viaDirect, Permissions.GRADING_MODIFY);

        UUID inactiveUser = createUser("Nguyen Inactive " + tag, "nguyen.inact." + tag + "@grader.local", 3, false);
        assignRole(inactiveUser, roleWithModify);

        UUID deletedUser = createUser("Nguyen Deleted " + tag, "nguyen.del." + tag + "@grader.local", 2, true);
        assignRole(deletedUser, roleWithModify);

        UUID noPermUser = createUser("Nguyen ViewOnly " + tag, "nguyen.view." + tag + "@grader.local", 2, false);
        assignRole(noPermUser, roleManageNoModify);

        UUID inactiveRoleUser = createUser("Nguyen InactRole " + tag, "nguyen.inactrole." + tag + "@grader.local", 2, false);
        assignRole(inactiveRoleUser, inactiveRoleWithModify);

        UUID examOnlyDirectUser = createUser("Nguyen ExamOnly " + tag, "nguyen.examonly." + tag + "@grader.local", 2, false);
        assignRole(examOnlyDirectUser, examRole);
        grantDirectPermission(examOnlyDirectUser, Permissions.GRADING_MODIFY);

        List<GraderCandidate> matches = graderDirectory.search("nguyen", 50);
        List<UUID> matchIds = matches.stream().map(GraderCandidate::userId).toList();

        assertThat(matchIds).contains(viaRole, viaDirect);
        assertThat(matchIds).doesNotContain(
                inactiveUser, deletedUser, noPermUser, inactiveRoleUser, examOnlyDirectUser);

        assertThat(graderDirectory.isEligible(viaRole)).isTrue();
        assertThat(graderDirectory.isEligible(viaDirect)).isTrue();
        assertThat(graderDirectory.isEligible(inactiveUser)).isFalse();
        assertThat(graderDirectory.isEligible(deletedUser)).isFalse();
        assertThat(graderDirectory.isEligible(noPermUser)).isFalse();
        assertThat(graderDirectory.isEligible(inactiveRoleUser)).isFalse();
        assertThat(graderDirectory.isEligible(examOnlyDirectUser)).isFalse();
        assertThat(graderDirectory.isEligible(Ids.newId())).isFalse();

        List<GraderCandidate> limited = graderDirectory.search(tag, 1);
        assertThat(limited).hasSize(1);
    }

    @Test
    void platformAdminIsSearchableAndEligibleWithoutUserAccount() {
        String tag = UUID.randomUUID().toString().substring(0, 8);
        UUID adminWithName = createPlatformAdmin("padmin.named." + tag, "Nguyen Admin " + tag);
        UUID adminFallback = createPlatformAdmin("nguyen.fallback." + tag, "   ");

        List<GraderCandidate> byQuery = graderDirectory.search("nguyen", 50);
        assertThat(byQuery)
                .anySatisfy(c -> {
                    assertThat(c.userId()).isEqualTo(adminWithName);
                    assertThat(c.fullName()).isEqualTo("Nguyen Admin " + tag);
                    assertThat(c.email()).isNull();
                })
                .anySatisfy(c -> {
                    assertThat(c.userId()).isEqualTo(adminFallback);
                    assertThat(c.fullName()).isEqualTo("nguyen.fallback." + tag);
                    assertThat(c.email()).isNull();
                });

        List<GraderCandidate> byTag = graderDirectory.search(tag, 50);
        assertThat(byTag).extracting(GraderCandidate::userId)
                .containsExactly(adminWithName, adminFallback);
        assertThat(graderDirectory.search(tag, 1))
                .extracting(GraderCandidate::userId)
                .containsExactly(adminWithName);

        assertThat(graderDirectory.search(null, 100))
                .extracting(GraderCandidate::userId)
                .contains(adminWithName, adminFallback);

        assertThat(graderDirectory.isEligible(adminWithName)).isTrue();
        assertThat(graderDirectory.isEligible(adminFallback)).isTrue();
        assertThat(graderDirectory.isEligible(Ids.newId())).isFalse();

        Optional<MaskIdentity> adminMask = graderDirectory.maskIdentity(adminWithName);
        assertThat(adminMask).isPresent();
        assertThat(adminMask.get().fullName()).isEqualTo("Nguyen Admin " + tag);
        assertThat(adminMask.get().email()).isNull();
        assertThat(adminMask.get().username()).isEqualTo("padmin.named." + tag);
    }

    @Test
    void maskIdentityReturnsFullNameEmailAndUsername() {
        String tag = UUID.randomUUID().toString().substring(0, 8);
        String email = "mask." + tag + "@student.local";
        UUID userId = createUser("Nguyễn Văn An " + tag, email, 2, false);

        Optional<MaskIdentity> found = graderDirectory.maskIdentity(userId);
        assertThat(found).isPresent();
        assertThat(found.get().fullName()).isEqualTo("Nguyễn Văn An " + tag);
        assertThat(found.get().email()).isEqualTo(email);
        assertThat(found.get().username()).isNotBlank();
        assertThat(graderDirectory.maskIdentity(Ids.newId())).isEmpty();
    }

    private UUID createPlatformAdmin(String username, String fullName) {
        UUID adminId = Ids.newId();
        createdPlatformAdminIds.add(adminId);
        jdbc.update("""
                INSERT INTO identity.platform_admin (id, username, full_name)
                VALUES (?, ?, ?)
                """, adminId, username, fullName);
        return adminId;
    }

    private UUID createRole(String code, int access, int status, String permissionCode) {
        UUID roleId = Ids.newId();
        createdRoleIds.add(roleId);
        jdbc.update("""
                INSERT INTO identity.role (id, code, code_normalized, name, access, status, is_system)
                VALUES (?, ?, ?, ?, ?, ?, false)
                """, roleId, code, code.toLowerCase(), code, access, status);
        if (permissionCode != null) {
            int inserted = jdbc.update("""
                    INSERT INTO identity.role_permission (role_id, permission_id)
                    SELECT ?, id FROM identity.permission WHERE code = ?
                    """, roleId, permissionCode);
            assertThat(inserted).isEqualTo(1);
        }
        return roleId;
    }

    private UUID createUser(String fullName, String email, int status, boolean deleted) {
        UUID userId = Ids.newId();
        createdUserIds.add(userId);
        Long seq = jdbc.queryForObject("SELECT nextval('identity.user_code_seq')", Long.class);
        String username = "u.grader." + seq;
        Timestamp now = Timestamp.from(Instant.now());
        jdbc.update("""
                INSERT INTO identity.user_account
                    (id, code, username, username_normalized, full_name, email, email_normalized,
                     source, status, must_change_password, deleted_at, created_at, created_by, updated_at, updated_by, version)
                VALUES (?, ?, ?, ?, ?, ?, ?, 1, ?, false, ?, ?, ?, ?, ?, 0)
                """,
                userId,
                String.format("U%06d", seq),
                username,
                username.toLowerCase(),
                fullName,
                email,
                email.toLowerCase(),
                status,
                deleted ? now : null,
                now,
                userId,
                now,
                userId);
        return userId;
    }

    private void assignRole(UUID userId, UUID roleId) {
        jdbc.update("INSERT INTO identity.user_role (user_id, role_id) VALUES (?, ?)", userId, roleId);
    }

    private void grantDirectPermission(UUID userId, String permissionCode) {
        int inserted = jdbc.update("""
                INSERT INTO identity.user_permission (user_id, permission_id, granted_by, granted_at, reason)
                SELECT ?, id, ?, now(), 'test-grant' FROM identity.permission WHERE code = ?
                """, userId, userId, permissionCode);
        assertThat(inserted).isEqualTo(1);
    }
}
