package vn.unicom.thi360.mobilecontract;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MvcResult;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.identity.push.PushDeviceTestSupport;
import vn.unicom.thi360.identity.push.PushDeviceTestSupport.TestStudent;
import vn.unicom.thi360.shared.security.SessionStore;

public class MobilePushDeviceFixturesIT extends AbstractIntegrationTest {

    public static final class Fixtures {
        public static final Set<String> SET = Set.of(
                "api/me-push-devices-put-200.json",
                "api/me-push-devices-put-400-token.json",
                "api/me-push-devices-put-400-apns-environment.json",
                "api/me-push-devices-put-403-not-student.json",
                "api/me-push-devices-put-409-stale.json",
                "api/me-push-devices-delete-204.json");

        private Fixtures() {}
    }

    public static final Set<String> FIXTURES = Fixtures.SET;

    @Autowired private JdbcTemplate jdbc;
    @Autowired private SessionStore sessionStore;
    @Autowired private ObjectMapper objectMapper;

    private final List<UUID> createdUserIds = new ArrayList<>();
    private MobileFixtureCertifier certifier;
    private MobileContractSchema mobileSchema;

    @BeforeEach
    void setUp() throws Exception {
        certifier = new MobileFixtureCertifier(objectMapper);
        mobileSchema = MobileContractSchema.load(
                MobileFixtureCertifier.contractsMobileDir().resolve("openapi-mobile.json"), objectMapper);
    }

    @AfterEach
    void tearDown() {
        PushDeviceTestSupport.cleanupUsers(jdbc, sessionStore, null, createdUserIds);
    }

    @Test
    void allPushDeviceContractFixturesMatchLiveResponses() throws Exception {
        TestStudent student = PushDeviceTestSupport.createStudentInDb(jdbc, "mc-push-device");
        createdUserIds.add(student.id());
        String sid = PushDeviceTestSupport.createMobileSession(sessionStore, student.id());
        UUID installationId = UUID.randomUUID();
        String token = PushDeviceTestSupport.mockToken();

        MvcResult putOk = mockMvc.perform(put("/api/v1/me/push-devices/{installationId}", installationId)
                        .header(HttpHeaders.ACCEPT_LANGUAGE, "vi")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(
                                objectMapper, 2L, "IOS", token, "development", "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid)))
                .andReturn();
        certifyWithSchema("api/me-push-devices-put-200.json", "registerMyPushDevice", 200, putOk, Set.of());

        MvcResult putBadToken = mockMvc.perform(put("/api/v1/me/push-devices/{installationId}", installationId)
                        .header(HttpHeaders.ACCEPT_LANGUAGE, "vi")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(
                                objectMapper, 3L, "ANDROID", "", null, "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid)))
                .andReturn();
        certifyWithSchema(
                "api/me-push-devices-put-400-token.json",
                "registerMyPushDevice",
                400,
                putBadToken,
                Set.of("traceId"));

        MvcResult putBadApns = mockMvc.perform(put("/api/v1/me/push-devices/{installationId}", installationId)
                        .header(HttpHeaders.ACCEPT_LANGUAGE, "vi")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(
                                objectMapper, 3L, "IOS", token, null, "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid)))
                .andReturn();
        certifyWithSchema(
                "api/me-push-devices-put-400-apns-environment.json",
                "registerMyPushDevice",
                400,
                putBadApns,
                Set.of("traceId"));

        MvcResult putNotStudent = mockMvc.perform(put("/api/v1/me/push-devices/{installationId}", installationId)
                        .header(HttpHeaders.ACCEPT_LANGUAGE, "vi")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(
                                objectMapper, 3L, "ANDROID", token, null, "1.0.1", "vi"))
                        .with(asRole("system_admin")))
                .andReturn();
        certifyWithSchema(
                "api/me-push-devices-put-403-not-student.json",
                "registerMyPushDevice",
                403,
                putNotStudent,
                Set.of("traceId"));

        MvcResult putStale = mockMvc.perform(put("/api/v1/me/push-devices/{installationId}", installationId)
                        .header(HttpHeaders.ACCEPT_LANGUAGE, "vi")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(
                                objectMapper, 1L, "IOS", token, "development", "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid)))
                .andReturn();
        certifyWithSchema(
                "api/me-push-devices-put-409-stale.json",
                "registerMyPushDevice",
                409,
                putStale,
                Set.of("traceId"));

        MvcResult deleteOk = mockMvc.perform(delete("/api/v1/me/push-devices/{installationId}", installationId)
                        .param("registrationVersion", "1")
                        .param("sequence", "3")
                        .header(HttpHeaders.ACCEPT_LANGUAGE, "vi")
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid)))
                .andExpect(content().bytes(new byte[0]))
                .andReturn();
        certifyWithSchema("api/me-push-devices-delete-204.json", "unregisterMyPushDevice", 204, deleteOk, Set.of());

        certifier.assertCertifiedExactly(FIXTURES);
    }

    private void certifyWithSchema(
            String relativePath, String operationId, int expectedStatus, MvcResult result, Set<String> dynamicFields)
            throws Exception {
        int actualStatus = result.getResponse().getStatus();
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(actualStatus).as("%s HTTP status (body=%s)", relativePath, body).isEqualTo(expectedStatus);
        if (expectedStatus != 204) {
            JsonNode payload = objectMapper.readTree(body);
            List<MobileContractSchema.Violation> violations =
                    mobileSchema.validateResponse(operationId, expectedStatus, payload);
            assertThat(violations)
                    .as("%s must conform to openapi-mobile.json (%s %d)", relativePath, operationId, expectedStatus)
                    .isEmpty();
        }
        certifier.certify(relativePath, expectedStatus, result, dynamicFields);
    }
}
