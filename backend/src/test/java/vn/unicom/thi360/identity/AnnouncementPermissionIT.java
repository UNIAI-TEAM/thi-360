package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.identity.application.PermissionCatalogSync;
import vn.unicom.thi360.identity.application.PermissionSetNormalizer;
import vn.unicom.thi360.identity.domain.PermissionEntity;
import vn.unicom.thi360.identity.domain.Role;
import vn.unicom.thi360.identity.infrastructure.PermissionRepository;
import vn.unicom.thi360.identity.infrastructure.RolePermissionRepository;
import vn.unicom.thi360.identity.infrastructure.RoleRepository;
import vn.unicom.thi360.identity.spi.Permission;
import vn.unicom.thi360.identity.spi.Permissions;

class AnnouncementPermissionIT extends AbstractIntegrationTest {

    @Autowired private PermissionRepository permissionRepository;
    @Autowired private RoleRepository roleRepository;
    @Autowired private RolePermissionRepository rolePermissionRepository;
    @Autowired private PermissionCatalogSync permissionCatalogSync;
    @Autowired private PermissionSetNormalizer permissionSetNormalizer;
    @Autowired private JdbcTemplate jdbcTemplate;

    @Test
    void freshDatabaseGrantsDefaults() throws Exception {
        assertThat(codesOfRole("operations"))
                .as("operations role must have ANNOUNCEMENT.MODIFY and ANNOUNCEMENT.VIEW by default")
                .contains(Permissions.ANNOUNCEMENT_MODIFY, Permissions.ANNOUNCEMENT_VIEW);
        assertThat(codesOfRole("system_admin"))
                .as("system_admin role must have ANNOUNCEMENT.MODIFY and ANNOUNCEMENT.VIEW by default")
                .contains(Permissions.ANNOUNCEMENT_MODIFY, Permissions.ANNOUNCEMENT_VIEW);
        assertThat(codesOfRole("content_admin"))
                .doesNotContain(Permissions.ANNOUNCEMENT_VIEW, Permissions.ANNOUNCEMENT_MODIFY);
        assertThat(codesOfRole("grader"))
                .doesNotContain(Permissions.ANNOUNCEMENT_VIEW, Permissions.ANNOUNCEMENT_MODIFY);
        assertThat(codesOfRole("student"))
                .doesNotContain(Permissions.ANNOUNCEMENT_VIEW, Permissions.ANNOUNCEMENT_MODIFY);

        PermissionEntity view = permissionRepository.findByCode(Permissions.ANNOUNCEMENT_VIEW).orElseThrow();
        PermissionEntity modify = permissionRepository.findByCode(Permissions.ANNOUNCEMENT_MODIFY).orElseThrow();
        assertThat(view.getBitIndex()).isEqualTo(33);
        assertThat(view.getGroupCode()).isEqualTo("ANNOUNCEMENT");
        assertThat(modify.getBitIndex()).isEqualTo(34);
        assertThat(modify.getGroupCode()).isEqualTo("ANNOUNCEMENT");

        for (String language : List.of("vi", "en")) {
            boolean english = "en".equals(language);
            mockMvc.perform(get("/api/v1/admin/permissions")
                            .param("q", Permissions.ANNOUNCEMENT_VIEW)
                            .header("Accept-Language", language)
                            .with(asUser(Permissions.PERMISSION_VIEW)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].groupName").value(english ? "Announcements" : "Thông báo"))
                    .andExpect(jsonPath("$[0].name").value(english ? "View sent announcements" : "Xem thông báo đã gửi"));

            mockMvc.perform(get("/api/v1/admin/permissions")
                            .param("q", Permissions.ANNOUNCEMENT_MODIFY)
                            .header("Accept-Language", language)
                            .with(asUser(Permissions.PERMISSION_VIEW)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].groupName").value(english ? "Announcements" : "Thông báo"))
                    .andExpect(jsonPath("$[0].name").value(english ? "Send announcements" : "Gửi thông báo"));
        }
    }

    @Test
    void removingModifyFromOperationsIsNotRestoredOnSync() {
        Role operations = roleRepository.findByCodeNormalized("operations").orElseThrow();
        UUID modifyId = permissionRepository.findByCode(Permissions.ANNOUNCEMENT_MODIFY).orElseThrow().getId();
        try {
            jdbcTemplate.update(
                    "DELETE FROM identity.role_permission WHERE role_id = ? AND permission_id = ?",
                    operations.getId(),
                    modifyId);
            assertThat(codesOfRole("operations")).doesNotContain(Permissions.ANNOUNCEMENT_MODIFY);

            permissionCatalogSync.sync();

            assertThat(codesOfRole("operations")).doesNotContain(Permissions.ANNOUNCEMENT_MODIFY);
        } finally {
            jdbcTemplate.update(
                    """
                    INSERT INTO identity.role_permission (role_id, permission_id, granted_at)
                    SELECT ?, ?, now()
                    WHERE NOT EXISTS (
                        SELECT 1 FROM identity.role_permission WHERE role_id = ? AND permission_id = ?
                    )
                    """,
                    operations.getId(),
                    modifyId,
                    operations.getId(),
                    modifyId);
        }
    }

    @Test
    void assigningModifyAloneNormalizesToIncludeView() {
        Set<Permission> normalized = permissionSetNormalizer.normalize(EnumSet.of(Permission.ANNOUNCEMENT_MODIFY));
        assertThat(normalized).containsExactlyInAnyOrder(Permission.ANNOUNCEMENT_VIEW, Permission.ANNOUNCEMENT_MODIFY);
    }

    private Set<String> codesOfRole(String normalizedRoleCode) {
        Role role = roleRepository.findByCodeNormalized(normalizedRoleCode).orElseThrow();
        Set<UUID> permissionIds = rolePermissionRepository.findAllByIdRoleId(role.getId()).stream()
                .map(rp -> rp.getId().getPermissionId())
                .collect(Collectors.toSet());
        return permissionRepository.findAllById(permissionIds).stream()
                .map(PermissionEntity::getCode)
                .collect(Collectors.toSet());
    }
}
