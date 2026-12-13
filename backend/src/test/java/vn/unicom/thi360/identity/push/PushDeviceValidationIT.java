package vn.unicom.thi360.identity.push;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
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
        String invalidBody = PushDeviceTestSupport.putBody(objectMapper, 0L, "WEB", "", null, null, null);

        mockMvc.perform(put("/api/v1/me/push-devices/not-a-uuid")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(invalidBody))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(delete("/api/v1/me/push-devices/not-a-uuid"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(put("/api/v1/me/push-devices/not-a-uuid")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(invalidBody)
                        .with(asRole("system_admin")))
                .andExpect(status().isForbidden());
        mockMvc.perform(delete("/api/v1/me/push-devices/not-a-uuid")
                        .with(asRole("system_admin")))
                .andExpect(status().isForbidden());

        mockMvc.perform(put("/api/v1/me/push-devices/not-a-uuid")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(invalidBody)
                        .with(asPlatformAdmin()))
                .andExpect(status().isForbidden());
        mockMvc.perform(delete("/api/v1/me/push-devices/not-a-uuid")
                        .with(asPlatformAdmin()))
                .andExpect(status().isForbidden());

        mockMvc.perform(put("/api/v1/me/push-devices/not-a-uuid")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(invalidBody)
                        .with(PushDeviceTestSupport.asWebStudent(student.id(), student.username(), webSid)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PUSH_MOBILE_ONLY"));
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

        mockMvc.perform(put("/api/v1/me/push-devices/bad-uuid")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 1L, "ANDROID", validToken, null, "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[*].field", hasItem("installationId")));

        mockMvc.perform(put("/api/v1/me/push-devices/{id}", validInst)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 1L, "ANDROID", "   ", null, "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[*].field", hasItem("token")));

        mockMvc.perform(put("/api/v1/me/push-devices/{id}", validInst)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 1L, "ANDROID", "a".repeat(4097), null, "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[*].field", hasItem("token")));

        mockMvc.perform(put("/api/v1/me/push-devices/{id}", validInst)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 1L, "WEB", validToken, null, "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[*].field", hasItem("platform")));

        mockMvc.perform(put("/api/v1/me/push-devices/{id}", validInst)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 1L, "IOS", validToken, null, "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[*].field", hasItem("apnsEnvironment")));

        mockMvc.perform(put("/api/v1/me/push-devices/{id}", validInst)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 1L, "ANDROID", validToken, "production", "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[*].field", hasItem("apnsEnvironment")));

        mockMvc.perform(put("/api/v1/me/push-devices/{id}", validInst)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 0L, "ANDROID", validToken, null, "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[*].field", hasItem("sequence")));

        mockMvc.perform(delete("/api/v1/me/push-devices/{id}", validInst)
                        .param("registrationVersion", "1")
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[*].field", hasItem("sequence")));

        mockMvc.perform(delete("/api/v1/me/push-devices/bad-uuid")
                        .param("registrationVersion", "0")
                        .param("sequence", "0")
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[*].field", hasItem("installationId")))
                .andExpect(jsonPath("$.fieldErrors[*].field", hasItem("registrationVersion")))
                .andExpect(jsonPath("$.fieldErrors[*].field", hasItem("sequence")));

        assertThat(PushDeviceTestSupport.findAllByUserId(jdbc, student.id())).isEmpty();
    }

    private TestStudent createStudent(String prefix) {
        TestStudent s = PushDeviceTestSupport.createStudentInDb(jdbc, prefix);
        createdUserIds.add(s.id());
        return s;
    }
}
