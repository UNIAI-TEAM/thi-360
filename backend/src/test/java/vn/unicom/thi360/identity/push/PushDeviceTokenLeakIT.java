package vn.unicom.thi360.identity.push;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MvcResult;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.identity.push.PushDeviceTestSupport.DeviceRow;
import vn.unicom.thi360.identity.push.PushDeviceTestSupport.TestStudent;
import vn.unicom.thi360.identity.push.domain.PushDeviceTokens;
import vn.unicom.thi360.identity.spi.PushDeviceDirectory;
import vn.unicom.thi360.identity.spi.RegistrationRef;
import vn.unicom.thi360.shared.outbox.OutboxRelay;
import vn.unicom.thi360.shared.security.SessionStore;

@ExtendWith(OutputCaptureExtension.class)
class PushDeviceTokenLeakIT extends AbstractIntegrationTest {

    @Autowired private JdbcTemplate jdbc;
    @Autowired private SessionStore sessionStore;
    @Autowired private PushDeviceDirectory pushDeviceDirectory;
    @Autowired private OutboxRelay outboxRelay;
    @Autowired private ObjectMapper objectMapper;

    private final List<UUID> createdUserIds = new ArrayList<>();

    @AfterEach
    void tearDown() {
        PushDeviceTestSupport.cleanupUsers(jdbc, sessionStore, null, createdUserIds);
    }

    @Test
    void tokenAndDigestNeverAppearInLogsOutboxAuditOrHttpResponses(CapturedOutput output) throws Exception {
        TestStudent studentA = createStudent("push-leak-a");
        TestStudent studentB = createStudent("push-leak-b");
        String sidA = PushDeviceTestSupport.createMobileSession(sessionStore, studentA.id());
        String sidB = PushDeviceTestSupport.createMobileSession(sessionStore, studentB.id());

        String tokenSecret = PushDeviceTestSupport.mockToken();
        String invalidLongToken = "test-token-" + UUID.randomUUID() + "-" + "x".repeat(4090);
        byte[] digest = PushDeviceTokens.sha256(tokenSecret);
        String digestHex = HexFormat.of().formatHex(digest);
        String digestBase64 = Base64.getEncoder().encodeToString(digest);

        UUID i1 = UUID.randomUUID();
        UUID i2 = UUID.randomUUID();
        List<String> responses = new ArrayList<>();

        // 200 register
        MvcResult r1 = mockMvc.perform(put("/api/v1/me/push-devices/{id}", i1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 1L, "IOS", tokenSecret, "development", "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(studentA.id(), studentA.username(), sidA)))
                .andExpect(status().isOk())
                .andReturn();
        responses.add(r1.getResponse().getContentAsString());

        // 409 stale
        MvcResult r2 = mockMvc.perform(put("/api/v1/me/push-devices/{id}", i1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 1L, "IOS", tokenSecret, "production", "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(studentA.id(), studentA.username(), sidA)))
                .andExpect(status().isConflict())
                .andReturn();
        responses.add(r2.getResponse().getContentAsString());

        // 400 validation error with oversized token
        MvcResult r3 = mockMvc.perform(put("/api/v1/me/push-devices/{id}", i1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 2L, "ANDROID", invalidLongToken, null, "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(studentA.id(), studentA.username(), sidA)))
                .andExpect(status().isBadRequest())
                .andReturn();
        responses.add(r3.getResponse().getContentAsString());

        // Move token to I2 (TOKEN_MOVED audit)
        MvcResult r4 = mockMvc.perform(put("/api/v1/me/push-devices/{id}", i2)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 1L, "IOS", tokenSecret, "development", "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(studentB.id(), studentB.username(), sidB)))
                .andExpect(status().isOk())
                .andReturn();
        responses.add(r4.getResponse().getContentAsString());

        DeviceRow row2 = PushDeviceTestSupport.findByInstallationId(jdbc, i2).orElseThrow();

        // Invalidate rejected token
        pushDeviceDirectory.invalidateRejectedToken(new RegistrationRef(row2.id(), 1));

        // Unregister
        MvcResult r5 = mockMvc.perform(delete("/api/v1/me/push-devices/{id}", i2)
                        .param("registrationVersion", "1")
                        .param("sequence", "2")
                        .with(PushDeviceTestSupport.asMobileStudent(studentB.id(), studentB.username(), sidB)))
                .andExpect(status().isNoContent())
                .andReturn();
        responses.add(r5.getResponse().getContentAsString());

        // Relay audit events to audit.audit_event
        outboxRelay.relayBatch();

        List<String> outboxPayloads = jdbc.queryForList(
                "SELECT payload::text FROM shared.outbox_event WHERE topic = 'audit'",
                String.class);
        List<String> auditPayloads = jdbc.queryForList(
                """
                SELECT COALESCE(target_label, '') || ' ' || COALESCE(before::text, '') || ' '
                       || COALESCE(after::text, '') || ' ' || COALESCE(reason, '')
                FROM audit.audit_event
                WHERE action LIKE 'PUSH_DEVICE_%'
                """,
                String.class);

        String logs = output.getAll();
        for (String sensitive : List.of(tokenSecret, invalidLongToken, digestHex, digestBase64)) {
            assertThat(logs).doesNotContain(sensitive);
            for (String body : responses) {
                assertThat(body).doesNotContain(sensitive);
            }
            for (String payload : outboxPayloads) {
                assertThat(payload).doesNotContain(sensitive);
            }
            for (String audit : auditPayloads) {
                assertThat(audit).doesNotContain(sensitive);
            }
        }
    }

    private TestStudent createStudent(String prefix) {
        TestStudent s = PushDeviceTestSupport.createStudentInDb(jdbc, prefix);
        createdUserIds.add(s.id());
        return s;
    }
}
