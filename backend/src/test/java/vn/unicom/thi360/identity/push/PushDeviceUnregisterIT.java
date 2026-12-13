package vn.unicom.thi360.identity.push;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.identity.push.PushDeviceTestSupport.DeviceRow;
import vn.unicom.thi360.identity.push.PushDeviceTestSupport.TestStudent;
import vn.unicom.thi360.shared.security.SessionStore;

class PushDeviceUnregisterIT extends AbstractIntegrationTest {

    @Autowired private JdbcTemplate jdbc;
    @Autowired private SessionStore sessionStore;
    @Autowired private ObjectMapper objectMapper;

    private final List<UUID> createdUserIds = new ArrayList<>();

    @AfterEach
    void tearDown() {
        PushDeviceTestSupport.cleanupUsers(jdbc, sessionStore, null, createdUserIds);
    }

    @Test
    void deleteMatchingVersionDeactivates() throws Exception {
        TestStudent student = createStudent("push-unreg-match");
        String sid = PushDeviceTestSupport.createMobileSession(sessionStore, student.id());
        UUID installationId = UUID.randomUUID();
        PushDeviceTestSupport.insertDeviceRow(
                jdbc,
                installationId,
                student.id(),
                sid,
                "IOS",
                PushDeviceTestSupport.mockToken(),
                "development",
                "vi",
                "1.0.1",
                1,
                1L,
                true,
                null,
                Instant.now());

        mockMvc.perform(delete("/api/v1/me/push-devices/{installationId}", installationId)
                        .param("registrationVersion", "1")
                        .param("sequence", "2")
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid)))
                .andExpect(status().isNoContent());

        DeviceRow row = PushDeviceTestSupport.findByInstallationId(jdbc, installationId).orElseThrow();
        assertThat(row.active()).as("dòng inactive").isFalse();
        assertThat(row.inactiveReason()).isEqualTo("UNREGISTERED");
        assertThat(row.clientSequence()).isEqualTo(2L);
    }

    @Test
    void repeatedDeleteStaleVersionAndOtherOwnerReturn204WithoutSideEffects() throws Exception {
        TestStudent studentA = createStudent("push-unreg-a");
        TestStudent studentB = createStudent("push-unreg-b");
        String sidA = PushDeviceTestSupport.createMobileSession(sessionStore, studentA.id());
        String sidB = PushDeviceTestSupport.createMobileSession(sessionStore, studentB.id());
        UUID installationId = UUID.randomUUID();
        String token = PushDeviceTestSupport.mockToken();

        mockMvc.perform(put("/api/v1/me/push-devices/{installationId}", installationId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 1L, "ANDROID", token, null, "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(studentA.id(), studentA.username(), sidA)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.registrationVersion").value(1));

        // Another owner cannot deactivate A's installation
        mockMvc.perform(delete("/api/v1/me/push-devices/{installationId}", installationId)
                        .param("registrationVersion", "1")
                        .param("sequence", "2")
                        .with(PushDeviceTestSupport.asMobileStudent(studentB.id(), studentB.username(), sidB)))
                .andExpect(status().isNoContent());
        assertThat(PushDeviceTestSupport.findByInstallationId(jdbc, installationId).orElseThrow().active()).isTrue();

        // Matching delete deactivates
        mockMvc.perform(delete("/api/v1/me/push-devices/{installationId}", installationId)
                        .param("registrationVersion", "1")
                        .param("sequence", "2")
                        .with(PushDeviceTestSupport.asMobileStudent(studentA.id(), studentA.username(), sidA)))
                .andExpect(status().isNoContent());
        assertThat(PushDeviceTestSupport.findByInstallationId(jdbc, installationId).orElseThrow().active()).isFalse();

        // Repeated delete returns 204
        mockMvc.perform(delete("/api/v1/me/push-devices/{installationId}", installationId)
                        .param("registrationVersion", "1")
                        .param("sequence", "3")
                        .with(PushDeviceTestSupport.asMobileStudent(studentA.id(), studentA.username(), sidA)))
                .andExpect(status().isNoContent());

        // Re-register bumps to v2
        mockMvc.perform(put("/api/v1/me/push-devices/{installationId}", installationId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 4L, "ANDROID", token, null, "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(studentA.id(), studentA.username(), sidA)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.registrationVersion").value(2));

        // Stale version delete returns 204 and does not touch v2
        mockMvc.perform(delete("/api/v1/me/push-devices/{installationId}", installationId)
                        .param("registrationVersion", "1")
                        .param("sequence", "5")
                        .with(PushDeviceTestSupport.asMobileStudent(studentA.id(), studentA.username(), sidA)))
                .andExpect(status().isNoContent());

        DeviceRow current = PushDeviceTestSupport.findByInstallationId(jdbc, installationId).orElseThrow();
        assertThat(current.active()).isTrue();
        assertThat(current.registrationVersion()).isEqualTo(2);
        assertThat(current.clientSequence()).isEqualTo(4L);
    }

    @Test
    void delayedDeleteAfterRePutDoesNotDeactivateWhileReverseOrderBumpsVersion() throws Exception {
        TestStudent student = createStudent("push-unreg-order");
        String sid = PushDeviceTestSupport.createMobileSession(sessionStore, student.id());
        String token1 = PushDeviceTestSupport.mockToken();
        UUID inst1 = UUID.randomUUID();

        // Active v1 seq=5, then PUT(7) commits (still v1, seq=7), then delayed DELETE(v1, 6) arrives
        mockMvc.perform(put("/api/v1/me/push-devices/{installationId}", inst1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 5L, "IOS", token1, "production", "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.registrationVersion").value(1));

        mockMvc.perform(put("/api/v1/me/push-devices/{installationId}", inst1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 7L, "IOS", token1, "production", "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.registrationVersion").value(1));

        mockMvc.perform(delete("/api/v1/me/push-devices/{installationId}", inst1)
                        .param("registrationVersion", "1")
                        .param("sequence", "6")
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid)))
                .andExpect(status().isNoContent());

        DeviceRow row1 = PushDeviceTestSupport.findByInstallationId(jdbc, inst1).orElseThrow();
        assertThat(row1.active()).isTrue();
        assertThat(row1.registrationVersion()).isEqualTo(1);
        assertThat(row1.clientSequence()).isEqualTo(7L);

        // Reverse order: DELETE(v1, 6) wins first, then PUT(7) reactivates as v2
        String token2 = PushDeviceTestSupport.mockToken();
        UUID inst2 = UUID.randomUUID();
        mockMvc.perform(put("/api/v1/me/push-devices/{installationId}", inst2)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 5L, "IOS", token2, "production", "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.registrationVersion").value(1));

        mockMvc.perform(delete("/api/v1/me/push-devices/{installationId}", inst2)
                        .param("registrationVersion", "1")
                        .param("sequence", "6")
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid)))
                .andExpect(status().isNoContent());

        mockMvc.perform(put("/api/v1/me/push-devices/{installationId}", inst2)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 7L, "IOS", token2, "production", "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.registrationVersion").value(2));

        DeviceRow row2 = PushDeviceTestSupport.findByInstallationId(jdbc, inst2).orElseThrow();
        assertThat(row2.active()).isTrue();
        assertThat(row2.registrationVersion()).isEqualTo(2);
        assertThat(row2.clientSequence()).isEqualTo(7L);
    }

    @Test
    void lostResponsePutReplayThenDeleteDeactivatesNewVersion() throws Exception {
        TestStudent student = createStudent("push-unreg-lost");
        String sid = PushDeviceTestSupport.createMobileSession(sessionStore, student.id());
        UUID installationId = UUID.randomUUID();
        String token1 = PushDeviceTestSupport.mockToken();
        String token2 = PushDeviceTestSupport.mockToken();

        // Active v1 at seq 7
        mockMvc.perform(put("/api/v1/me/push-devices/{installationId}", installationId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 7L, "ANDROID", token1, null, "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.registrationVersion").value(1));

        // PUT(8, token2) commits v2 (suppose client lost HTTP response)
        String put8Body = PushDeviceTestSupport.putBody(objectMapper, 8L, "ANDROID", token2, null, "1.0.1", "vi");
        mockMvc.perform(put("/api/v1/me/push-devices/{installationId}", installationId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(put8Body)
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.registrationVersion").value(2));

        // DELETE(v1, 9): 204, v2 remains active and sequence remains 8
        mockMvc.perform(delete("/api/v1/me/push-devices/{installationId}", installationId)
                        .param("registrationVersion", "1")
                        .param("sequence", "9")
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid)))
                .andExpect(status().isNoContent());

        DeviceRow afterStaleDelete = PushDeviceTestSupport.findByInstallationId(jdbc, installationId).orElseThrow();
        assertThat(afterStaleDelete.active()).isTrue();
        assertThat(afterStaleDelete.registrationVersion()).isEqualTo(2);
        assertThat(afterStaleDelete.clientSequence()).isEqualTo(8L);

        // Exact replay of PUT(8, token2) returns 200 v2
        mockMvc.perform(put("/api/v1/me/push-devices/{installationId}", installationId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(put8Body)
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.registrationVersion").value(2));

        // DELETE(v2, 10) deactivates v2
        mockMvc.perform(delete("/api/v1/me/push-devices/{installationId}", installationId)
                        .param("registrationVersion", "2")
                        .param("sequence", "10")
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid)))
                .andExpect(status().isNoContent());

        DeviceRow finalRow = PushDeviceTestSupport.findByInstallationId(jdbc, installationId).orElseThrow();
        assertThat(finalRow.active()).isFalse();
        assertThat(finalRow.inactiveReason()).isEqualTo("UNREGISTERED");
        assertThat(finalRow.clientSequence()).isEqualTo(10L);
    }

    private TestStudent createStudent(String prefix) {
        TestStudent s = PushDeviceTestSupport.createStudentInDb(jdbc, prefix);
        createdUserIds.add(s.id());
        return s;
    }
}
