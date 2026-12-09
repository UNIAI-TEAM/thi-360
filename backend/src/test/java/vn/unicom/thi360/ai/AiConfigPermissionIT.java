package vn.unicom.thi360.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.ai.support.FakeAiProvider;
import vn.unicom.thi360.identity.domain.PermissionEntity;
import vn.unicom.thi360.identity.domain.Role;
import vn.unicom.thi360.identity.domain.RolePermission;
import vn.unicom.thi360.identity.domain.RoleStatus;
import vn.unicom.thi360.identity.infrastructure.PermissionRepository;
import vn.unicom.thi360.identity.infrastructure.RolePermissionRepository;
import vn.unicom.thi360.identity.infrastructure.RoleRepository;
import vn.unicom.thi360.identity.spi.Permission;
import vn.unicom.thi360.shared.ids.Ids;
import vn.unicom.thi360.shared.security.Access;

class AiConfigPermissionIT extends AbstractIntegrationTest {

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private RoleRepository roleRepository;

    @Autowired
    private PermissionRepository permissionRepository;

    @Autowired
    private RolePermissionRepository rolePermissionRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private UUID createdRoleId;

    @AfterEach
    void cleanup() {
        if (createdRoleId != null) {
            jdbcTemplate.update("DELETE FROM identity.role_permission WHERE role_id = ?", createdRoleId);
            jdbcTemplate.update("DELETE FROM identity.role WHERE id = ?", createdRoleId);
            createdRoleId = null;
        }
        jdbcTemplate.update("DELETE FROM ai.model_call");
        jdbcTemplate.update("UPDATE ai.config SET enabled = false, version = 0, updated_by = NULL WHERE id = 1");
        jdbcTemplate.update(
                """
                UPDATE ai.connection
                SET enabled = false,
                    mode = CASE WHEN role = 'MAIN' THEN 'OWN' ELSE 'SHARED' END,
                    provider = NULL,
                    api_style = NULL,
                    base_url = NULL,
                    key_enc = NULL,
                    key_last4 = NULL,
                    model = NULL,
                    models = '[]'::jsonb,
                    models_loaded_at = NULL
                """);
    }

    @Test
    void appUserWithAllAssignablePermissionsGets403WithZeroProviderRequests_unauthenticatedGets401_platformAdminGets200()
            throws Exception {
        String roleCode = "ALL_ASSIGNABLE_" + UUID.randomUUID().toString().substring(0, 8);
        Role allAssignableRole = new Role(
                Ids.newId(), roleCode, "All Assignable", null, Access.MANAGE, false, RoleStatus.ACTIVE, Instant.now(), null);
        roleRepository.save(allAssignableRole);
        createdRoleId = allAssignableRole.getId();

        List<String> assignableCodes = Arrays.stream(Permission.values())
                .filter(Permission::assignable)
                .map(Permission::code)
                .toList();
        for (PermissionEntity pe : permissionRepository.findAll()) {
            if (assignableCodes.contains(pe.getCode())) {
                rolePermissionRepository.save(new RolePermission(createdRoleId, pe.getId(), null, Instant.now()));
            }
        }

        String rawKey = "sk-test-perm-" + UUID.randomUUID();
        try (FakeAiProvider fakeProvider = new FakeAiProvider()) {
            fakeProvider.expectKey(rawKey).models(List.of("gpt-6.1-terra"));

            long versionBefore = jdbcTemplate.queryForObject(
                    "SELECT version FROM ai.config WHERE id = 1", Long.class);
            Map<String, Object> mainConn = Map.of(
                    "enabled", true,
                    "mode", "OWN",
                    "provider", "CUSTOM",
                    "apiStyle", "CHAT_COMPLETIONS",
                    "baseUrl", fakeProvider.baseUrl(),
                    "apiKey", rawKey,
                    "model", "gpt-6.1-terra");
            String updateBody = objectMapper.writeValueAsString(Map.of(
                    "version", versionBefore,
                    "enabled", true,
                    "connections", Map.of("MAIN", mainConn)));
            String probeBody = objectMapper.writeValueAsString(Map.of(
                    "role", "MAIN",
                    "connections", Map.of("MAIN", mainConn)));

            mockMvc.perform(get("/api/v1/admin/ai/config")).andExpect(status().isUnauthorized());
            mockMvc.perform(put("/api/v1/admin/ai/config")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(updateBody))
                    .andExpect(status().isUnauthorized());
            mockMvc.perform(post("/api/v1/admin/ai/config/models")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(probeBody))
                    .andExpect(status().isUnauthorized());
            mockMvc.perform(post("/api/v1/admin/ai/config/test")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(probeBody))
                    .andExpect(status().isUnauthorized());
            mockMvc.perform(get("/api/v1/admin/ai/usage").param("period", "TODAY"))
                    .andExpect(status().isUnauthorized());

            mockMvc.perform(get("/api/v1/admin/ai/config").with(asRole(roleCode)))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"));
            mockMvc.perform(put("/api/v1/admin/ai/config")
                            .with(asRole(roleCode))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(updateBody))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"));
            mockMvc.perform(post("/api/v1/admin/ai/config/models")
                            .with(asRole(roleCode))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(probeBody))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"));
            mockMvc.perform(post("/api/v1/admin/ai/config/test")
                            .with(asRole(roleCode))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(probeBody))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"));
            mockMvc.perform(get("/api/v1/admin/ai/usage").param("period", "TODAY").with(asRole(roleCode)))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"));

            assertThat(fakeProvider.requestCount()).isZero();
            assertThat(jdbcTemplate.queryForObject("SELECT version FROM ai.config WHERE id = 1", Long.class))
                    .isEqualTo(versionBefore);
            assertThat(jdbcTemplate.queryForObject("SELECT enabled FROM ai.config WHERE id = 1", Boolean.class))
                    .isFalse();
            assertThat(jdbcTemplate.queryForObject("SELECT key_enc FROM ai.connection WHERE role = 'MAIN'", String.class))
                    .isNull();

            mockMvc.perform(get("/api/v1/admin/ai/config").with(asPlatformAdmin()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.version").value(versionBefore));
            mockMvc.perform(put("/api/v1/admin/ai/config")
                            .with(asPlatformAdmin())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(updateBody))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.version").value(versionBefore + 1))
                    .andExpect(jsonPath("$.enabled").value(true));
            mockMvc.perform(post("/api/v1/admin/ai/config/models")
                            .with(asPlatformAdmin())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.models[0]").value("gpt-6.1-terra"));
            mockMvc.perform(post("/api/v1/admin/ai/config/test")
                            .with(asPlatformAdmin())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.ok").value(true));
            mockMvc.perform(get("/api/v1/admin/ai/usage").param("period", "TODAY").with(asPlatformAdmin()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.period").value("TODAY"))
                    .andExpect(jsonPath("$.rows[0].usageFeature").value("CONNECTION_TEST"));
        }
    }
}
