package vn.unicom.thi360.shared.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MvcResult;
import vn.unicom.thi360.AbstractKeycloakIntegrationTest;
import vn.unicom.thi360.identity.application.AuthzSnapshotService;
import vn.unicom.thi360.identity.domain.UserAccount;
import vn.unicom.thi360.identity.domain.UserSource;
import vn.unicom.thi360.identity.domain.UserStatus;
import vn.unicom.thi360.identity.infrastructure.KeycloakIdentityClient;
import vn.unicom.thi360.identity.infrastructure.UserAccountRepository;

class PrincipalHeaderIT extends AbstractKeycloakIntegrationTest {

    private static final String TEST_PASSWORD = "Principal@123";
    private static final String TEST_IP = "203.0.113.192";

    @Autowired private KeycloakIdentityClient keycloakClient;
    @Autowired private UserAccountRepository userAccountRepository;
    @Autowired private AuthzSnapshotService authzSnapshotService;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private StringRedisTemplate redisTemplate;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private PrincipalKeyProperties principalKeyProperties;

    private final List<UUID> provisionedUsers = new ArrayList<>();

    @AfterEach
    void cleanup() {
        redisTemplate.delete(RateLimitFilter.KEY_PREFIX + TEST_IP);
        for (UUID userId : provisionedUsers) {
            try {
                keycloakClient.deleteUser(userId);
            } catch (Exception ignored) {
            }
            jdbcTemplate.update("DELETE FROM attempt.student_notification WHERE user_id = ?", userId);
            jdbcTemplate.update("DELETE FROM identity.user_identity WHERE user_id = ?", userId);
            jdbcTemplate.update("DELETE FROM identity.user_permission WHERE user_id = ?", userId);
            jdbcTemplate.update("DELETE FROM identity.user_role WHERE user_id = ?", userId);
            jdbcTemplate.update("DELETE FROM identity.user_account WHERE id = ?", userId);
            redisTemplate.delete(List.of(
                    "user-sess:" + userId,
                    "user-sess-seq:" + userId,
                    "user-rev-gen:" + userId,
                    "authz:" + userId,
                    "authz-ver:" + userId));
        }
        provisionedUsers.clear();
    }

    @Test
    void headerOnAuthenticatedJson() throws Exception {
        ProvisionedLearner learner = provisionLearner("ph.json");
        String accessToken = loginMobile(learner.username());

        MvcResult result = mockMvc.perform(get("/api/v1/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andReturn();

        String header = result.getResponse().getHeader(PrincipalTag.HEADER_NAME);
        assertThat(header)
                .as("authenticated JSON 200 response must include %s", PrincipalTag.HEADER_NAME)
                .isNotBlank();
        String expected = PrincipalTag.of(Realm.APP, learner.id(), principalKeyProperties.keyBytes()).value();
        assertThat(header)
                .isEqualTo(expected)
                .matches("^[A-Za-z0-9_-]{43}$")
                .doesNotContainIgnoringCase(learner.id().toString())
                .doesNotContainIgnoringCase(learner.id().toString().replace("-", ""));
    }

    @Test
    void headerOn204And4xxAfterAuth() throws Exception {
        ProvisionedLearner learner = provisionLearner("ph.status");
        String accessToken = loginMobile(learner.username());
        String expected = PrincipalTag.of(Realm.APP, learner.id(), principalKeyProperties.keyBytes()).value();

        MvcResult res204 = mockMvc.perform(post("/api/v1/me/notifications/read-all")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isNoContent())
                .andReturn();
        assertThat(res204.getResponse().getHeader(PrincipalTag.HEADER_NAME)).isEqualTo(expected);

        MvcResult res404 = mockMvc.perform(get("/api/v1/me/notifications/{id}", UUID.randomUUID())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isNotFound())
                .andReturn();
        assertThat(res404.getResponse().getHeader(PrincipalTag.HEADER_NAME)).isEqualTo(expected);

        MvcResult res403 = mockMvc.perform(get("/api/v1/admin/users")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isForbidden())
                .andReturn();
        assertThat(res403.getResponse().getHeader(PrincipalTag.HEADER_NAME)).isEqualTo(expected);
    }

    @Test
    void sameAccountAcrossTwoSessionsAndTwoInstancesDiffersByAccountOrRealm() throws Exception {
        ProvisionedLearner learnerA = provisionLearner("ph.a");
        ProvisionedLearner learnerB = provisionLearner("ph.b");

        String session1Token = loginMobile(learnerA.username());
        String session2Token = loginMobile(learnerA.username());
        assertThat(session1Token).isNotEqualTo(session2Token);

        String tagSession1 = mockMvc.perform(get("/api/v1/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + session1Token))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getHeader(PrincipalTag.HEADER_NAME);
        String tagSession2 = mockMvc.perform(get("/api/v1/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + session2Token))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getHeader(PrincipalTag.HEADER_NAME);
        assertThat(tagSession1).isNotBlank().isEqualTo(tagSession2);

        String learnerBToken = loginMobile(learnerB.username());
        String tagB = mockMvc.perform(get("/api/v1/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + learnerBToken))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getHeader(PrincipalTag.HEADER_NAME);
        assertThat(tagB).isNotBlank().isNotEqualTo(tagSession1);

        String platformAccessCookie = loginWeb("platform", TEST_PLATFORM_PASSWORD);
        MvcResult platformRes = mockMvc.perform(get("/api/v1/me")
                        .cookie(new Cookie(AuthCookieService.ACCESS_TOKEN_COOKIE, platformAccessCookie)))
                .andExpect(status().isOk())
                .andReturn();
        String platformTag = platformRes.getResponse().getHeader(PrincipalTag.HEADER_NAME);
        UUID platformUserId = UUID.fromString(
                objectMapper.readTree(platformRes.getResponse().getContentAsString(StandardCharsets.UTF_8))
                        .required("id")
                        .asText());
        assertThat(platformTag)
                .isNotBlank()
                .isEqualTo(PrincipalTag.of(Realm.MASTER, platformUserId, principalKeyProperties.keyBytes()).value())
                .isNotEqualTo(PrincipalTag.of(Realm.APP, platformUserId, principalKeyProperties.keyBytes()).value())
                .doesNotContainIgnoringCase(platformUserId.toString());

        String sharedKey = "shared-node-principal-key-at-least-32-bytes!";
        PrincipalHeaderFilter node1 = new PrincipalHeaderFilter(new PrincipalKeyProperties(sharedKey));
        PrincipalHeaderFilter node2 = new PrincipalHeaderFilter(new PrincipalKeyProperties(sharedKey));
        CurrentUser user = new CurrentUser(learnerA.id(), learnerA.username(), Realm.APP, Access.EXAM, PermissionSet.empty());
        String node1Tag = invokeFilter(node1, user, "sid-node-1");
        String node2Tag = invokeFilter(node2, user, "sid-node-2");
        assertThat(node1Tag)
                .isNotBlank()
                .isEqualTo(node2Tag)
                .isEqualTo(PrincipalTag.of(Realm.APP, learnerA.id(), sharedKey.getBytes(StandardCharsets.UTF_8)).value());

        PrincipalTag appSameId = PrincipalTag.of(Realm.APP, learnerA.id(), sharedKey.getBytes(StandardCharsets.UTF_8));
        PrincipalTag masterSameId = PrincipalTag.of(Realm.MASTER, learnerA.id(), sharedKey.getBytes(StandardCharsets.UTF_8));
        assertThat(appSameId.value()).isNotEqualTo(masterSameId.value());
    }

    @Test
    void publicCachedNoHeader() throws Exception {
        ProvisionedLearner learner = provisionLearner("ph.pub");
        String accessToken = loginMobile(learner.username());

        MvcResult unauthProtected = mockMvc.perform(get("/api/v1/me"))
                .andExpect(status().isUnauthorized())
                .andReturn();
        assertThat(unauthProtected.getResponse().getHeader(PrincipalTag.HEADER_NAME)).isNull();

        MvcResult anonAppearance = mockMvc.perform(get("/api/v1/appearance"))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(anonAppearance.getResponse().getHeader(HttpHeaders.CACHE_CONTROL))
                .contains("public")
                .contains("max-age=60");
        assertThat(anonAppearance.getResponse().getHeader(PrincipalTag.HEADER_NAME)).isNull();

        MvcResult bearerAppearance = mockMvc.perform(get("/api/v1/appearance")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(bearerAppearance.getResponse().getHeader(HttpHeaders.CACHE_CONTROL))
                .contains("public")
                .contains("max-age=60");
        assertThat(bearerAppearance.getResponse().getHeader(PrincipalTag.HEADER_NAME)).isNull();

        MvcResult anonStorefrontFilters = mockMvc.perform(get("/api/v1/public/storefront/filters"))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(anonStorefrontFilters.getResponse().getHeader(HttpHeaders.CACHE_CONTROL))
                .contains("public")
                .contains("max-age=60");
        assertThat(anonStorefrontFilters.getResponse().getHeader(PrincipalTag.HEADER_NAME)).isNull();

        MvcResult bearerStorefrontFilters = mockMvc.perform(get("/api/v1/public/storefront/filters")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(bearerStorefrontFilters.getResponse().getHeader(HttpHeaders.CACHE_CONTROL))
                .contains("public")
                .contains("max-age=60");
        assertThat(bearerStorefrontFilters.getResponse().getHeader(PrincipalTag.HEADER_NAME)).isNull();

        MvcResult bearerStorefrontProducts = mockMvc.perform(get("/api/v1/public/storefront/products")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(bearerStorefrontProducts.getResponse().getHeader(HttpHeaders.CACHE_CONTROL))
                .contains("public")
                .contains("max-age=60");
        assertThat(bearerStorefrontProducts.getResponse().getHeader(PrincipalTag.HEADER_NAME)).isNull();
    }

    private String invokeFilter(PrincipalHeaderFilter filter, CurrentUser user, String sid) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/me");
        MockHttpServletResponse response = new MockHttpServletResponse();
        SecurityContextHolder.getContext()
                .setAuthentication(new CurrentUserAuthenticationToken(user, sid, LoginChannel.WEB));
        try {
            filter.doFilter(request, response, new MockFilterChain());
            return response.getHeader(PrincipalTag.HEADER_NAME);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private ProvisionedLearner provisionLearner(String prefix) {
        String username = prefix + "." + UUID.randomUUID().toString().substring(0, 8);
        UUID userId = keycloakClient.createUser(new KeycloakIdentityClient.CreateUserCommand(
                username, null, "Principal", "Learner", TEST_PASSWORD, true, false, true));
        provisionedUsers.add(userId);
        Long seq = jdbcTemplate.queryForObject("SELECT nextval('identity.user_code_seq')", Long.class);
        userAccountRepository.save(new UserAccount(
                userId,
                String.format("U%06d", seq),
                username,
                "Principal Learner",
                null,
                null,
                UserSource.ADMIN_CREATED,
                UserStatus.ACTIVE,
                false,
                Instant.now(),
                userId));
        UUID roleId = jdbcTemplate.queryForObject(
                "SELECT id FROM identity.role WHERE code_normalized = 'student'", UUID.class);
        jdbcTemplate.update(
                "INSERT INTO identity.user_role (user_id, role_id) VALUES (?, ?) ON CONFLICT DO NOTHING",
                userId, roleId);
        authzSnapshotService.evict(userId);
        return new ProvisionedLearner(userId, username);
    }

    private String loginMobile(String username) throws Exception {
        redisTemplate.delete(RateLimitFilter.KEY_PREFIX + TEST_IP);
        MvcResult res = mockMvc.perform(post("/api/v1/auth/mobile/login")
                        .header(ClientIpResolver.X_FORWARDED_FOR, TEST_IP)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("identifier", username, "password", TEST_PASSWORD))))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode json = objectMapper.readTree(res.getResponse().getContentAsString(StandardCharsets.UTF_8));
        return json.required("accessToken").asText();
    }

    private String loginWeb(String username, String password) throws Exception {
        redisTemplate.delete(RateLimitFilter.KEY_PREFIX + TEST_IP);
        MvcResult res = mockMvc.perform(post("/api/v1/auth/login")
                        .header(ClientIpResolver.X_FORWARDED_FOR, TEST_IP)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("identifier", username, "password", password))))
                .andExpect(status().isOk())
                .andReturn();
        for (String header : res.getResponse().getHeaders(HttpHeaders.SET_COOKIE)) {
            for (String part : header.split(";")) {
                String trimmed = part.trim();
                String prefix = AuthCookieService.ACCESS_TOKEN_COOKIE + "=";
                if (trimmed.startsWith(prefix)) {
                    return trimmed.substring(prefix.length());
                }
            }
        }
        throw new AssertionError("Missing access token cookie from web login");
    }

    private record ProvisionedLearner(UUID id, String username) {}
}
