package vn.unicom.thi360.realtime.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import vn.unicom.thi360.AbstractKeycloakIntegrationTest;
import vn.unicom.thi360.identity.application.AuthzSnapshotService;
import vn.unicom.thi360.identity.domain.UserAccount;
import vn.unicom.thi360.identity.domain.UserSource;
import vn.unicom.thi360.identity.domain.UserStatus;
import vn.unicom.thi360.identity.infrastructure.KeycloakIdentityClient;
import vn.unicom.thi360.identity.infrastructure.UserAccountRepository;
import vn.unicom.thi360.realtime.spi.Topic;
import vn.unicom.thi360.shared.security.AuthCookieService;
import vn.unicom.thi360.shared.security.ClientIpResolver;
import vn.unicom.thi360.shared.security.RateLimitFilter;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.shared.security.TwoIssuerJwtDecoder;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
public abstract class AbstractRealtimeStreamIT extends AbstractKeycloakIntegrationTest {

    protected static final String TEST_PASSWORD = "Realtime@123";
    protected static final String TEST_IP = "203.0.113.91";

    @LocalServerPort
    protected int port;

    @Autowired
    protected KeycloakIdentityClient keycloakClient;

    @Autowired
    protected UserAccountRepository userAccountRepository;

    @Autowired
    protected JdbcTemplate jdbcTemplate;

    @Autowired
    protected StringRedisTemplate redisTemplate;

    @Autowired
    protected AuthzSnapshotService authzSnapshotService;

    @Autowired
    protected TwoIssuerJwtDecoder jwtDecoder;

    @Autowired
    protected ObjectMapper objectMapper;

    private final List<UUID> provisionedUsers = new ArrayList<>();
    private final List<RealtimeStreamClient.StreamConnection> openedStreams = new ArrayList<>();

    public record LiveSession(
            UUID userId,
            Realm realm,
            String username,
            String accessToken,
            String sid,
            Instant expiresAt) {

        public Map<String, String> cookieHeader() {
            return Map.of("Cookie", AuthCookieService.ACCESS_TOKEN_COOKIE + "=" + accessToken);
        }

        public Map<String, String> bearerHeader() {
            return Map.of("Authorization", "Bearer " + accessToken);
        }
    }

    protected RealtimeStreamClient streamClient() {
        return new RealtimeStreamClient(port);
    }

    protected RealtimeStreamClient.StreamConnection openAndAwaitReady(
            String path, Map<String, String> headers) throws IOException, InterruptedException {
        RealtimeStreamClient.StreamConnection conn = streamClient().open(path, headers);
        openedStreams.add(conn);
        RealtimeStreamClient.SseFrame first = conn.nextFrame(Duration.ofSeconds(5));
        assertThat(first).as("first frame on %s must be ready", path).isNotNull();
        assertThat(first.event()).isEqualTo("ready");
        assertThat(first.rawData()).isEqualTo("{}");
        assertThat(first.id()).isNull();
        return conn;
    }

    protected LiveSession provisionLearnerAndLogin(String prefix) throws IOException, InterruptedException {
        String username = prefix + "." + UUID.randomUUID().toString().substring(0, 8);
        UUID userId = provisionUser(username);
        assignRoleByCode(userId, "student");
        authzSnapshotService.evict(userId);
        return loginWeb(username, TEST_PASSWORD);
    }

    protected LiveSession provisionStaffAndLogin(String prefix, String... permissionCodes)
            throws IOException, InterruptedException {
        String username = prefix + "." + UUID.randomUUID().toString().substring(0, 8);
        UUID userId = provisionUser(username);
        UUID roleId = ensureManageEmptyRole();
        jdbcTemplate.update(
                "INSERT INTO identity.user_role (user_id, role_id) VALUES (?, ?) ON CONFLICT DO NOTHING",
                userId, roleId);
        if (permissionCodes != null) {
            for (String code : permissionCodes) {
                grantDirectPermission(userId, code);
            }
        }
        authzSnapshotService.evict(userId);
        return loginWeb(username, TEST_PASSWORD);
    }

    protected LiveSession loginPlatformAdmin() throws IOException, InterruptedException {
        return loginWeb("platform", TEST_PLATFORM_PASSWORD);
    }

    protected LiveSession loginWeb(String username, String password) throws IOException, InterruptedException {
        redisTemplate.delete(RateLimitFilter.KEY_PREFIX + TEST_IP);
        String body = objectMapper.writeValueAsString(Map.of("identifier", username, "password", password));
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/api/v1/auth/login"))
                .header("Content-Type", "application/json")
                .header(ClientIpResolver.X_FORWARDED_FOR, TEST_IP)
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        HttpResponse<String> resp = HttpClient.newHttpClient().send(req, HttpResponse.BodyHandlers.ofString());
        assertThat(resp.statusCode()).as("web login for %s: %s", username, resp.body()).isEqualTo(200);
        String accessToken = extractCookie(resp.headers().allValues("Set-Cookie"), AuthCookieService.ACCESS_TOKEN_COOKIE);
        assertThat(accessToken).as("access cookie for %s", username).isNotBlank();
        return decodeSession(username, accessToken);
    }

    protected LiveSession loginMobile(String username, String password) throws IOException, InterruptedException {
        redisTemplate.delete(RateLimitFilter.KEY_PREFIX + TEST_IP);
        String body = objectMapper.writeValueAsString(Map.of("identifier", username, "password", password));
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/api/v1/auth/mobile/login"))
                .header("Content-Type", "application/json")
                .header(ClientIpResolver.X_FORWARDED_FOR, TEST_IP)
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        HttpResponse<String> resp = HttpClient.newHttpClient().send(req, HttpResponse.BodyHandlers.ofString());
        assertThat(resp.statusCode()).as("mobile login for %s: %s", username, resp.body()).isEqualTo(200);
        JsonNode json = objectMapper.readTree(resp.body());
        String accessToken = json.required("accessToken").asText();
        return decodeSession(username, accessToken);
    }

    protected void grantDirectPermission(UUID userId, String code) {
        UUID permId = jdbcTemplate.queryForObject(
                "SELECT id FROM identity.permission WHERE code = ?", UUID.class, code);
        jdbcTemplate.update(
                "INSERT INTO identity.user_permission (user_id, permission_id, reason) VALUES (?, ?, 'realtime-test') ON CONFLICT DO NOTHING",
                userId, permId);
    }

    protected void revokeDirectPermission(UUID userId, String code) {
        UUID permId = jdbcTemplate.queryForObject(
                "SELECT id FROM identity.permission WHERE code = ?", UUID.class, code);
        jdbcTemplate.update(
                "DELETE FROM identity.user_permission WHERE user_id = ? AND permission_id = ?",
                userId, permId);
    }

    /**
     * QC-1 common helper: runs {@code write}, asserts every {@code receiver} gets {@code (topic, key)}
     * over the real Redis pub/sub bus and no {@code nonReceiver} gets it.
     */
    protected void assertRecipients(
            Runnable write,
            Topic topic,
            String expectedKey,
            List<RealtimeStreamClient.StreamConnection> receivers,
            List<RealtimeStreamClient.StreamConnection> nonReceivers)
            throws InterruptedException {
        write.run();
        for (RealtimeStreamClient.StreamConnection receiver : receivers) {
            RealtimeStreamClient.SseFrame frame = receiver.nextNonPingFrame(Duration.ofSeconds(5));
            assertThat(frame)
                    .as("receiver must get frame for %s key=%s", topic.wireName(), expectedKey)
                    .isNotNull();
            assertThat(frame.event()).isEqualTo(topic.wireName());
            assertThat(frame.key()).isEqualTo(expectedKey);
            assertThat(frame.id()).isNull();
        }
        for (RealtimeStreamClient.StreamConnection nonReceiver : nonReceivers) {
            RealtimeStreamClient.SseFrame unexpected = nonReceiver.pollNonPingFrame(Duration.ofMillis(400));
            if (unexpected != null) {
                assertThat(unexpected.event())
                        .as("non-receiver must not receive %s key=%s", topic.wireName(), expectedKey)
                        .isNotEqualTo(topic.wireName());
            }
        }
    }

    private LiveSession decodeSession(String username, String accessToken) {
        Jwt jwt = jwtDecoder.decodeAllowingExpired(accessToken);
        UUID userId = UUID.fromString(jwt.getSubject());
        String sid = jwt.getClaimAsString("sid");
        String issuer = jwt.getIssuer() != null ? jwt.getIssuer().toString() : "";
        Realm realm = jwtDecoder.platformIssuer().equals(issuer) ? Realm.MASTER : Realm.APP;
        return new LiveSession(userId, realm, username, accessToken, sid, jwt.getExpiresAt());
    }

    private UUID provisionUser(String username) {
        UUID userId = keycloakClient.createUser(new KeycloakIdentityClient.CreateUserCommand(
                username, null, "Realtime", "User", TEST_PASSWORD, true, false, true));
        provisionedUsers.add(userId);
        Long seq = jdbcTemplate.queryForObject("SELECT nextval('identity.user_code_seq')", Long.class);
        userAccountRepository.save(new UserAccount(
                userId,
                String.format("U%06d", seq),
                username,
                "Realtime User",
                null,
                null,
                UserSource.ADMIN_CREATED,
                UserStatus.ACTIVE,
                false,
                Instant.now(),
                userId));
        return userId;
    }

    private void assignRoleByCode(UUID userId, String roleCodeNormalized) {
        UUID roleId = jdbcTemplate.queryForObject(
                "SELECT id FROM identity.role WHERE code_normalized = ?", UUID.class, roleCodeNormalized);
        jdbcTemplate.update(
                "INSERT INTO identity.user_role (user_id, role_id) VALUES (?, ?) ON CONFLICT DO NOTHING",
                userId, roleId);
    }

    private UUID ensureManageEmptyRole() {
        List<UUID> existing = jdbcTemplate.queryForList(
                "SELECT id FROM identity.role WHERE code_normalized = 'rt_manage_empty'", UUID.class);
        if (!existing.isEmpty()) {
            return existing.getFirst();
        }
        UUID id = UUID.randomUUID();
        jdbcTemplate.update(
                """
                INSERT INTO identity.role (id, code, code_normalized, name, access, status, is_system, created_at, updated_at)
                VALUES (?, 'rt_manage_empty', 'rt_manage_empty', 'Realtime Manage Empty', 1, 1, false, now(), now())
                """,
                id);
        return id;
    }

    private static String extractCookie(List<String> setCookies, String name) {
        String prefix = name + "=";
        for (String header : setCookies) {
            for (String part : header.split(";")) {
                String trimmed = part.trim();
                if (trimmed.startsWith(prefix)) {
                    return trimmed.substring(prefix.length());
                }
            }
        }
        return null;
    }

    @AfterEach
    void cleanupRealtimeTestResources() {
        for (RealtimeStreamClient.StreamConnection conn : openedStreams) {
            conn.close();
        }
        openedStreams.clear();
        redisTemplate.delete(RateLimitFilter.KEY_PREFIX + TEST_IP);
        for (UUID userId : provisionedUsers) {
            try {
                keycloakClient.deleteUser(userId);
            } catch (Exception ignored) {
            }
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
}
