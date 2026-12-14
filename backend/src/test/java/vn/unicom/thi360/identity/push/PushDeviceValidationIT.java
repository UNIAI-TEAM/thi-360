package vn.unicom.thi360.identity.push;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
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

class PushDeviceValidationIT extends AbstractIntegrationTest {

    @Autowired private JdbcTemplate jdbc;
    @Autowired private SessionStore sessionStore;
    @Autowired private ObjectMapper objectMapper;

    private final List<UUID> createdUserIds = new ArrayList<>();

    @AfterEach
    void tearDown() {
        PushDeviceTestSupport.cleanupUsers(jdbc, sessionStore, null, createdUserIds);
    }

    @Test
    void authRoleAndChannelPrecedenceAppliesToPutAndDeleteEvenWithInvalidInput() throws Exception {
        TestStudent student = createStudent("push-val-order");
        String webSid = PushDeviceTestSupport.createWebSession(sessionStore, student.id());
        String mobileSid = PushDeviceTestSupport.createMobileSession(sessionStore, student.id());
        String invalidBody = PushDeviceTestSupport.putBody(objectMapper, 0L, "WEB", "", null, null, null);
        List<String> putBodies = List.of(invalidBody, "", "{malformed-json");

        for (String body : putBodies) {
            mockMvc.perform(put("/api/v1/me/push-devices/not-a-uuid")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isUnauthorized());

            mockMvc.perform(put("/api/v1/me/push-devices/not-a-uuid")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body)
                            .with(asRole("system_admin")))
                    .andExpect(status().isForbidden());

            mockMvc.perform(put("/api/v1/me/push-devices/not-a-uuid")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body)
                            .with(asPlatformAdmin()))
                    .andExpect(status().isForbidden());

            mockMvc.perform(put("/api/v1/me/push-devices/not-a-uuid")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body)
                            .with(PushDeviceTestSupport.asWebStudent(student.id(), student.username(), webSid)))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("PUSH_MOBILE_ONLY"));

            mockMvc.perform(put("/api/v1/me/push-devices/not-a-uuid")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body)
                            .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), mobileSid)))
                    .andExpect(status().isBadRequest());
        }

        mockMvc.perform(delete("/api/v1/me/push-devices/not-a-uuid"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(delete("/api/v1/me/push-devices/not-a-uuid")
                        .with(asRole("system_admin")))
                .andExpect(status().isForbidden());
        mockMvc.perform(delete("/api/v1/me/push-devices/not-a-uuid")
                        .with(asPlatformAdmin()))
                .andExpect(status().isForbidden());
        mockMvc.perform(delete("/api/v1/me/push-devices/not-a-uuid")
                        .with(PushDeviceTestSupport.asWebStudent(student.id(), student.username(), webSid)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PUSH_MOBILE_ONLY"));

        assertThat(PushDeviceTestSupport.findAllByUserId(jdbc, student.id())).isEmpty();
    }

    @Test
    void validationReturnsExactFieldErrorsAndPersistsNothing() throws Exception {
        TestStudent student = createStudent("push-val-fields");
        String sid = PushDeviceTestSupport.createMobileSession(sessionStore, student.id());
        UUID validInst = UUID.randomUUID();
        String validToken = PushDeviceTestSupport.mockToken();

        UUID existingInst = UUID.randomUUID();
        PushDeviceTestSupport.insertDeviceRow(
                jdbc, existingInst, student.id(), sid, "ANDROID",
                PushDeviceTestSupport.mockToken(), null, "vi", "1.0.1", 1, 1L, true, null, Instant.now());

        mockMvc.perform(put("/api/v1/me/push-devices/bad-uuid")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 1L, "ANDROID", validToken, null, "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[*].field", containsInAnyOrder("installationId")));

        mockMvc.perform(put("/api/v1/me/push-devices/1-1-1-1-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 1L, "ANDROID", validToken, null, "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[*].field", containsInAnyOrder("installationId")));

        mockMvc.perform(put("/api/v1/me/push-devices/{id}", " " + validInst + " ")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 1L, "ANDROID", validToken, null, "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[*].field", containsInAnyOrder("installationId")));

        mockMvc.perform(put("/api/v1/me/push-devices/{id}", validInst)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 1L, "ANDROID", "   ", null, "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[*].field", containsInAnyOrder("token")));

        mockMvc.perform(put("/api/v1/me/push-devices/{id}", validInst)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 1L, "ANDROID", "a".repeat(4097), null, "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[*].field", containsInAnyOrder("token")));

        mockMvc.perform(put("/api/v1/me/push-devices/{id}", validInst)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 1L, "WEB", validToken, null, "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[*].field", containsInAnyOrder("platform")));

        mockMvc.perform(put("/api/v1/me/push-devices/{id}", validInst)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 1L, "IOS", validToken, null, "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[*].field", containsInAnyOrder("apnsEnvironment")));

        mockMvc.perform(put("/api/v1/me/push-devices/{id}", validInst)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 1L, "ANDROID", validToken, "production", "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[*].field", containsInAnyOrder("apnsEnvironment")));

        mockMvc.perform(put("/api/v1/me/push-devices/{id}", validInst)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, null, "ANDROID", validToken, null, "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[*].field", containsInAnyOrder("sequence")));

        mockMvc.perform(put("/api/v1/me/push-devices/{id}", validInst)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 0L, "ANDROID", validToken, null, "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[*].field", containsInAnyOrder("sequence")));

        mockMvc.perform(put("/api/v1/me/push-devices/{id}", validInst)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 1L, "ANDROID", validToken, null, " ".repeat(33), "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[*].field", containsInAnyOrder("appVersion")));

        mockMvc.perform(put("/api/v1/me/push-devices/{id}", validInst)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 1L, "ANDROID", validToken, null, "v".repeat(33), "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[*].field", containsInAnyOrder("appVersion")));

        mockMvc.perform(put("/api/v1/me/push-devices/{id}", validInst)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 1L, "ANDROID", validToken, null, "1.0.1", " ".repeat(33)))
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[*].field", containsInAnyOrder("appLocale")));

        mockMvc.perform(delete("/api/v1/me/push-devices/1-1-1-1-1")
                        .param("registrationVersion", "1")
                        .param("sequence", "2")
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[*].field", containsInAnyOrder("installationId")));

        mockMvc.perform(delete("/api/v1/me/push-devices/{id}", " " + existingInst + " ")
                        .param("registrationVersion", "1")
                        .param("sequence", "2")
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[*].field", containsInAnyOrder("installationId")));

        mockMvc.perform(delete("/api/v1/me/push-devices/{id}", existingInst)
                        .param("registrationVersion", "1")
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[*].field", containsInAnyOrder("sequence")));

        mockMvc.perform(delete("/api/v1/me/push-devices/{id}", existingInst)
                        .param("sequence", "2")
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[*].field", containsInAnyOrder("registrationVersion")));

        mockMvc.perform(delete("/api/v1/me/push-devices/bad-uuid")
                        .param("registrationVersion", "0")
                        .param("sequence", "0")
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[*].field",
                        containsInAnyOrder("installationId", "registrationVersion", "sequence")));

        List<DeviceRow> rows = PushDeviceTestSupport.findAllByUserId(jdbc, student.id());
        assertThat(rows).hasSize(1);
        assertThat(rows.getFirst().installationId()).isEqualTo(existingInst);
        assertThat(rows.getFirst().active()).isTrue();
        assertThat(rows.getFirst().clientSequence()).isEqualTo(1L);
    }

    private TestStudent createStudent(String prefix) {
        TestStudent s = PushDeviceTestSupport.createStudentInDb(jdbc, prefix);
        createdUserIds.add(s.id());
        return s;
    }
}
