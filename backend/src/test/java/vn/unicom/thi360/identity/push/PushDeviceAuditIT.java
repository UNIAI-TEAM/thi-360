package vn.unicom.thi360.identity.push;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.identity.push.PushDeviceTestSupport.DeviceRow;
import vn.unicom.thi360.identity.push.PushDeviceTestSupport.TestStudent;
import vn.unicom.thi360.identity.push.application.PushDeviceService;
import vn.unicom.thi360.identity.push.domain.PushDeviceInactiveReason;
import vn.unicom.thi360.identity.spi.PushDeviceDirectory;
import vn.unicom.thi360.identity.spi.RegistrationRef;
import vn.unicom.thi360.shared.security.SessionStore;

class PushDeviceAuditIT extends AbstractIntegrationTest {

    @Autowired private JdbcTemplate jdbc;
    @Autowired private SessionStore sessionStore;
    @Autowired private PushDeviceService pushDeviceService;
    @Autowired private PushDeviceDirectory pushDeviceDirectory;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private ObjectMapper objectMapper;

    private final List<UUID> createdUserIds = new ArrayList<>();

    @AfterEach
    void tearDown() {
        PushDeviceTestSupport.cleanupUsers(jdbc, sessionStore, null, createdUserIds);
    }

    @Test
    void recordsThreeAuditTypesWithExpectedFieldsAndNoAuditOnNoOpOrRollback() throws Exception {
        TestStudent student = createStudent("push-audit");
        String sid = PushDeviceTestSupport.createMobileSession(sessionStore, student.id());
        UUID installationId = UUID.randomUUID();
        String token1 = PushDeviceTestSupport.mockToken();
        String token2 = PushDeviceTestSupport.mockToken();

        // 1. Register v1 -> PUSH_DEVICE_REGISTERED
        mockMvc.perform(put("/api/v1/me/push-devices/{id}", installationId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 1L, "IOS", token1, "development", "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid)))
                .andExpect(status().isOk());

        DeviceRow v1 = PushDeviceTestSupport.findByInstallationId(jdbc, installationId).orElseThrow();
        List<JsonNode> audits1 = findAuditPayloadsForTarget(v1.id());
        assertThat(audits1).hasSize(1);
        assertThat(audits1.getFirst().path("action").asText()).isEqualTo("PUSH_DEVICE_REGISTERED");
        assertThat(audits1.getFirst().path("after").path("registrationId").asText()).isEqualTo(v1.id().toString());
        assertThat(audits1.getFirst().path("after").path("installationId").asText()).isEqualTo(installationId.toString());
        assertThat(audits1.getFirst().path("after").path("platform").asText()).isEqualTo("IOS");
        assertThat(audits1.getFirst().path("after").path("registrationVersion").asInt()).isEqualTo(1);

        // Same-registration metadata refresh (version unchanged) -> NO extra PUSH_DEVICE_REGISTERED audit
        mockMvc.perform(put("/api/v1/me/push-devices/{id}", installationId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 2L, "IOS", token1, "development", "1.0.2", "en"))
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid)))
                .andExpect(status().isOk());
        assertThat(findAuditPayloadsForTarget(v1.id())).hasSize(1);

        // 2. Unregister -> PUSH_DEVICE_UNREGISTERED
        mockMvc.perform(delete("/api/v1/me/push-devices/{id}", installationId)
                        .param("registrationVersion", "1")
                        .param("sequence", "3")
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid)))
                .andExpect(status().isNoContent());

        List<JsonNode> audits2 = findAuditPayloadsForTarget(v1.id());
        assertThat(audits2).hasSize(2);
        assertThat(audits2.get(1).path("action").asText()).isEqualTo("PUSH_DEVICE_UNREGISTERED");
        assertThat(audits2.get(1).path("after").path("reason").asText()).isEqualTo("UNREGISTERED");

        // 3. Re-register v2 with token2 -> PUSH_DEVICE_REGISTERED
        mockMvc.perform(put("/api/v1/me/push-devices/{id}", installationId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 4L, "IOS", token2, "development", "1.0.2", "en"))
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid)))
                .andExpect(status().isOk());

        // 4. Rollback during invalidateAllForUser leaves NO audit and keeps row active
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
            pushDeviceService.invalidateAllForUser(student.id(), PushDeviceInactiveReason.ACCOUNT_LOCKED);
            throw new IllegalStateException("forced-rollback");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(PushDeviceTestSupport.findById(jdbc, v1.id()).orElseThrow().active()).isTrue();
        assertThat(findAuditPayloadsForTarget(v1.id())).hasSize(3);

        // 5. Token invalidation -> PUSH_DEVICE_INVALIDATED
        pushDeviceDirectory.invalidateRejectedToken(new RegistrationRef(v1.id(), 2));
        List<JsonNode> audits4 = findAuditPayloadsForTarget(v1.id());
        assertThat(audits4).hasSize(4);
        assertThat(audits4.get(3).path("action").asText()).isEqualTo("PUSH_DEVICE_INVALIDATED");
        assertThat(audits4.get(3).path("after").path("reason").asText()).isEqualTo("TOKEN_INVALID");
        assertThat(audits4.get(3).path("after").path("registrationVersion").asInt()).isEqualTo(2);
    }

    private List<JsonNode> findAuditPayloadsForTarget(UUID registrationId) {
        return jdbc.query(
                """
                SELECT payload::text
                FROM shared.outbox_event
                WHERE topic = 'audit'
                  AND payload->>'targetId' = ?
                ORDER BY created_at ASC, id ASC
                """,
                (rs, rowNum) -> {
                    try {
                        return objectMapper.readTree(rs.getString(1));
                    } catch (Exception ex) {
                        throw new RuntimeException(ex);
                    }
                },
                registrationId.toString());
    }

    private TestStudent createStudent(String prefix) {
        TestStudent s = PushDeviceTestSupport.createStudentInDb(jdbc, prefix);
        createdUserIds.add(s.id());
        return s;
    }
}
