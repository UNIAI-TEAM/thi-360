package vn.unicom.thi360.shared.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.net.URI;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import vn.unicom.thi360.AbstractIntegrationTest;

/** R-2 AC-55 (D-11): mặc định 100 lần đăng nhập mỗi phút mỗi IP, web và mobile chung một bộ đếm. */
class LoginRateLimitDefaultIT extends AbstractIntegrationTest {

    private static final String WEB_LOGIN = "/api/v1/auth/login";
    private static final String MOBILE_LOGIN = "/api/v1/auth/mobile/login";
    private static final String CLIENT_IP = "203.0.113.155";

    @Autowired
    private StringRedisTemplate redisTemplate;

    @BeforeEach
    @AfterEach
    void cleanupBucket() {
        redisTemplate.delete(RateLimitFilter.KEY_PREFIX + CLIENT_IP);
    }

    @Test
    void defaultAllowsHundredLoginsPerMinuteFromOneIpAcrossWebAndMobile_andRejectsTheHundredAndFirst()
            throws Exception {
        for (int attempt = 1; attempt <= 100; attempt++) {
            String path = attempt % 2 == 0 ? WEB_LOGIN : MOBILE_LOGIN;
            assertThat(login(path).getStatus()).as("login #%d via %s", attempt, path).isNotEqualTo(429);
        }

        assertRateLimited(login(WEB_LOGIN));
        assertRateLimited(login(MOBILE_LOGIN));
    }

    @Test
    void existingEnvironmentVariableStillOverridesTheDefault() {
        assertThat(bindFromEnvironment(Map.of()).rateLimit().loginPerIpLimit()).isEqualTo(100);
        assertThat(bindFromEnvironment(Map.of("THI360_SECURITY_RATELIMIT_LOGINPERIPLIMIT", "7"))
                        .rateLimit().loginPerIpLimit())
                .isEqualTo(7);
    }

    private static SecurityProperties bindFromEnvironment(Map<String, Object> variables) {
        var environment = new SystemEnvironmentPropertySource("systemEnvironment", variables);
        return new Binder(ConfigurationPropertySources.from(environment))
                .bindOrCreate("thi360.security", SecurityProperties.class);
    }

    private MockHttpServletResponse login(String path) throws Exception {
        return mockMvc.perform(post(URI.create(path))
                        .header(ClientIpResolver.X_FORWARDED_FOR, CLIENT_IP)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andReturn()
                .getResponse();
    }

    private static void assertRateLimited(MockHttpServletResponse response) throws Exception {
        assertThat(response.getStatus()).isEqualTo(429);
        assertThat(response.getHeader("Retry-After")).isNotBlank();
        assertThat(response.getContentAsString()).contains("RATE_LIMITED");
    }
}
