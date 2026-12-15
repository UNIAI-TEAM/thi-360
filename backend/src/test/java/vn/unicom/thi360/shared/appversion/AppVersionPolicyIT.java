package vn.unicom.thi360.shared.appversion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MvcResult;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.mobilecontract.MobileContractSchema;
import vn.unicom.thi360.mobilecontract.MobileFixtureCertifier;
import vn.unicom.thi360.shared.security.ClientIpResolver;
import vn.unicom.thi360.shared.security.RateLimitFilter;
import vn.unicom.thi360.shared.security.SecurityProperties;

@TestPropertySource(properties = {
    "thi360.app-version.ios.minimum-build=202612141332",
    "thi360.app-version.ios.recommended-build=202612151500"
})
public class AppVersionPolicyIT extends AbstractIntegrationTest {

    public static final class Fixtures {
        public static final Set<String> SET = Set.of(
                "api/app-versions-200-empty.json",
                "api/app-versions-200-configured.json");

        private Fixtures() {}
    }

    public static final Set<String> FIXTURES = Fixtures.SET;

    private static final String POLICY_IP = "203.0.113.210";
    private static final String RATE_LIMIT_IP = "203.0.113.211";

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private StringRedisTemplate redisTemplate;

    @Autowired
    private SecurityProperties securityProperties;

    private MobileFixtureCertifier certifier;
    private MobileContractSchema mobileSchema;

    @BeforeEach
    void setUp() throws Exception {
        certifier = new MobileFixtureCertifier(objectMapper);
        mobileSchema = MobileContractSchema.load(
                MobileFixtureCertifier.contractsMobileDir().resolve("openapi-mobile.json"), objectMapper);
        cleanupRateLimits();
    }

    @AfterEach
    void cleanupRateLimits() {
        redisTemplate.delete(List.of(
                RateLimitFilter.PUBLIC_KEY_PREFIX + POLICY_IP,
                RateLimitFilter.PUBLIC_KEY_PREFIX + RATE_LIMIT_IP));
    }

    @Test
    void returnsUnconfiguredAndConfigured64BitPoliciesWithoutAuthAndCertifiesFixtures() throws Exception {
        MvcResult androidRes = mockMvc.perform(get("/api/v1/public/app-versions/ANDROID")
                        .header(ClientIpResolver.X_FORWARDED_FOR, POLICY_IP))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$.minimumBuild").doesNotExist())
                .andExpect(jsonPath("$.recommendedBuild").doesNotExist())
                .andReturn();
        certifyWithSchema("api/app-versions-200-empty.json", 200, androidRes);

        MvcResult iosRes = mockMvc.perform(get("/api/v1/public/app-versions/IOS")
                        .header(ClientIpResolver.X_FORWARDED_FOR, POLICY_IP))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$.minimumBuild").value(202612141332L))
                .andExpect(jsonPath("$.recommendedBuild").value(202612151500L))
                .andReturn();
        certifyWithSchema("api/app-versions-200-configured.json", 200, iosRes);

        certifier.assertCertifiedExactly(FIXTURES);
    }

    @Test
    void rejectsUnknownPlatformWithStandard400ApiError() throws Exception {
        for (String invalidPlatform : List.of("WEB", "android", "WINDOWS")) {
            mockMvc.perform(get("/api/v1/public/app-versions/{platform}", invalidPlatform)
                            .header(ClientIpResolver.X_FORWARDED_FOR, POLICY_IP))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                    .andExpect(jsonPath("$.message").isNotEmpty())
                    .andExpect(jsonPath("$.fieldErrors").isArray())
                    .andExpect(jsonPath("$.traceId").isNotEmpty());
        }
    }

    @Test
    void rateLimitsExcessiveRequestsPerIpWith429() throws Exception {
        int limit = securityProperties.rateLimit().publicPerIpLimit();
        for (int i = 0; i < limit; i++) {
            mockMvc.perform(get("/api/v1/public/app-versions/ANDROID")
                            .header(ClientIpResolver.X_FORWARDED_FOR, RATE_LIMIT_IP))
                    .andExpect(status().isOk());
        }
        mockMvc.perform(get("/api/v1/public/app-versions/ANDROID")
                        .header(ClientIpResolver.X_FORWARDED_FOR, RATE_LIMIT_IP))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists(HttpHeaders.RETRY_AFTER))
                .andExpect(jsonPath("$.code").value("RATE_LIMITED"));
    }

    private void certifyWithSchema(String relativePath, int expectedStatus, MvcResult result) throws Exception {
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode payload = objectMapper.readTree(body);
        List<MobileContractSchema.Violation> violations =
                mobileSchema.validateResponse("getAppVersionPolicy", expectedStatus, payload);
        assertThat(violations)
                .as("%s must conform to openapi-mobile.json (getAppVersionPolicy %d)", relativePath, expectedStatus)
                .isEmpty();
        certifier.certify(relativePath, expectedStatus, result, Set.of());
    }
}
