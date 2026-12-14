package vn.unicom.thi360.mobilecontract;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import vn.unicom.thi360.AbstractIntegrationTest;

public class RealtimeContractFixturesIT extends AbstractIntegrationTest {

    public static final class Fixtures {
        public static final Set<String> SET = Set.of(
                "api/me-events-401.json",
                "api/me-events-403.json");

        private Fixtures() {}
    }

    public static final Set<String> FIXTURES = Fixtures.SET;

    @Autowired private ObjectMapper objectMapper;

    private MobileFixtureCertifier certifier;
    private MobileContractSchema mobileSchema;

    @BeforeEach
    void setUp() throws Exception {
        certifier = new MobileFixtureCertifier(objectMapper);
        mobileSchema = MobileContractSchema.load(
                MobileFixtureCertifier.contractsMobileDir().resolve("openapi-mobile.json"), objectMapper);
    }

    @Test
    void allRealtimeContractFixturesMatchLiveResponses() throws Exception {
        MvcResult unauthenticated = mockMvc.perform(get("/api/v1/me/events")
                        .header(HttpHeaders.ACCEPT, MediaType.TEXT_EVENT_STREAM_VALUE)
                        .header(HttpHeaders.ACCEPT_LANGUAGE, "vi"))
                .andReturn();
        certifyWithSchema("api/me-events-401.json", "streamMyEvents", 401, unauthenticated, Set.of("traceId"));

        MvcResult forbiddenStaff = mockMvc.perform(get("/api/v1/me/events")
                        .header(HttpHeaders.ACCEPT, MediaType.TEXT_EVENT_STREAM_VALUE)
                        .header(HttpHeaders.ACCEPT_LANGUAGE, "vi")
                        .with(asRole("system_admin")))
                .andReturn();
        certifyWithSchema("api/me-events-403.json", "streamMyEvents", 403, forbiddenStaff, Set.of("traceId"));

        certifier.assertCertifiedExactly(FIXTURES);
    }

    private void certifyWithSchema(
            String relativePath, String operationId, int expectedStatus, MvcResult result, Set<String> dynamicFields)
            throws Exception {
        int actualStatus = result.getResponse().getStatus();
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(actualStatus).as("%s HTTP status (body=%s)", relativePath, body).isEqualTo(expectedStatus);
        JsonNode payload = objectMapper.readTree(body);
        List<MobileContractSchema.Violation> violations =
                mobileSchema.validateResponse(operationId, expectedStatus, payload);
        assertThat(violations)
                .as("%s must conform to openapi-mobile.json (%s %d)", relativePath, operationId, expectedStatus)
                .isEmpty();
        certifier.certify(relativePath, expectedStatus, result, dynamicFields);
    }
}
