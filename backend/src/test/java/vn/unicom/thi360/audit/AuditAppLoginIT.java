package vn.unicom.thi360.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MvcResult;
import vn.unicom.thi360.AbstractKeycloakIntegrationTest;
import vn.unicom.thi360.audit.capture.LoginEvidenceAssertions;
import vn.unicom.thi360.shared.security.AuthCookieService;
import vn.unicom.thi360.identity.domain.UserAccount;
import vn.unicom.thi360.identity.domain.UserSource;
import vn.unicom.thi360.identity.domain.UserStatus;
import vn.unicom.thi360.identity.infrastructure.KeycloakIdentityClient;
import vn.unicom.thi360.identity.infrastructure.KeycloakIdentityClient.CreateUserCommand;
import vn.unicom.thi360.identity.infrastructure.UserAccountRepository;
import vn.unicom.thi360.shared.outbox.OutboxRelay;
import vn.unicom.thi360.shared.security.ClientIpResolver;
import vn.unicom.thi360.shared.security.RateLimitFilter;

/**
 * AC-01 "history is traceable" for the APP realm (UNI-2553, T16): a successful login by a regular
 * account stores an audit row that carries the actor fields and can be found again by actor id.
 * The MASTER (platform) counterpart is {@link AuditPlatformLoginIT}.
 */
class AuditAppLoginIT extends AbstractKeycloakIntegrationTest {
    @org.junit.jupiter.api.extension.RegisterExtension
    final LiveAuditListCaller liveAudit = new LiveAuditListCaller();


    private static final String TEST_IP = "203.0.113.72";
    private static final String PASSWORD = "AppLogin@123";

    @Autowired
    private KeycloakIdentityClient keycloakClient;

    @Autowired
    private UserAccountRepository userAccountRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private OutboxRelay outboxRelay;

    @Autowired
    private StringRedisTemplate redisTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    private UUID createdUserId;

    @BeforeEach
    void clearRateLimitBucket() {
        redisTemplate.delete(RateLimitFilter.KEY_PREFIX + TEST_IP);
    }

    @AfterEach
    void cleanup() {
        redisTemplate.delete(RateLimitFilter.KEY_PREFIX + TEST_IP);
        if (createdUserId == null) {
            return;
        }
        try {
            keycloakClient.deleteUser(createdUserId);
        } catch (Exception ignored) {
            // already gone
        }
        jdbcTemplate.update("DELETE FROM identity.user_identity WHERE user_id = ?", createdUserId);
        jdbcTemplate.update("DELETE FROM identity.user_permission WHERE user_id = ?", createdUserId);
        jdbcTemplate.update("DELETE FROM identity.user_role WHERE user_id = ?", createdUserId);
        jdbcTemplate.update("DELETE FROM identity.user_account WHERE id = ?", createdUserId);
        redisTemplate.delete(java.util.List.of(
                "user-sess:" + createdUserId,
                "user-sess-seq:" + createdUserId,
                "user-rev-gen:" + createdUserId));
        createdUserId = null;
    }

    private UUID provisionAccount(String username) {
        UUID userId = keycloakClient.createUser(new CreateUserCommand(
                username, null, "Audit App", "User", PASSWORD, true, false, true));
        createdUserId = userId;
        Long seq = jdbcTemplate.queryForObject("SELECT nextval('identity.user_code_seq')", Long.class);
        userAccountRepository.save(new UserAccount(
                userId,
                String.format("U%06d", seq),
                username,
                "Audit App",
                null,
                null,
                UserSource.ADMIN_CREATED,
                UserStatus.ACTIVE,
                false,
                Instant.now(),
                userId));
        return userId;
    }

    @Test
    void appRealmLogin_storesAuditRowWithActorFields_findableByActorId() throws Exception {
        String username = "audit.app." + UUID.randomUUID().toString().substring(0, 8);
        UUID userId = provisionAccount(username);
        Instant beforeLogin = Instant.now().minusSeconds(5);
        var login = mockMvc.perform(post("/api/v1/auth/login")
                        .header(ClientIpResolver.X_FORWARDED_FOR, TEST_IP)
                        .header("X-Request-Id", username)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"identifier\":\"" + username + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse();

        int relayedTotal = 0;
        int batch;
        while ((batch = outboxRelay.relayBatch()) > 0) {
            relayedTotal += batch;
        }
        assertThat(relayedTotal).isGreaterThanOrEqualTo(1);

        MvcResult auditRes = mockMvc.perform(get("/api/v1/admin/audit-events")
                        .with(liveAudit.request())
                        .param("actorId", userId.toString())
                        .param("action", "LOGIN"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(1))
                .andReturn();

        JsonNode event = objectMapper.readTree(auditRes.getResponse().getContentAsString())
                .get("items")
                .get(0);
        assertThat(event.get("id").asText()).isNotBlank();
        assertThat(Instant.parse(event.get("occurredAt").asText())).isAfterOrEqualTo(beforeLogin);
        assertThat(event.get("module").asText()).isEqualTo("identity");
        assertThat(event.get("action").asText()).isEqualTo("LOGIN");
        assertThat(event.get("actorId").asText()).isEqualTo(userId.toString());
        assertThat(event.get("actorUsername").asText()).isEqualTo(username);
        assertThat(event.get("actorType").asText()).isEqualTo("USER");
        assertThat(event.get("targetType").asText()).isEqualTo("USER");
        assertThat(event.get("targetId").asText()).isEqualTo(userId.toString());
        assertThat(event.get("targetLabel").asText()).isEqualTo(username);
        assertThat(event.get("outcome").asText()).isEqualTo("SUCCESS");
        assertThat(event.path("after").path("realm").asText()).isEqualTo("APP");
        assertThat(event.path("after").path("channel").asText()).isEqualTo("WEB");
        UUID eventId = LoginEvidenceAssertions.assertSessionEvidence(jdbcTemplate, userId, "APP", "WEB",
                login.getCookie(AuthCookieService.ACCESS_TOKEN_COOKIE).getValue(),
                login.getCookie(AuthCookieService.REFRESH_TOKEN_COOKIE).getValue(), username, PASSWORD, TEST_IP);
        assertThat(eventId.toString()).isEqualTo(event.path("id").asText());
        assertThat(jdbcTemplate.update("""
                UPDATE shared.outbox_event SET processed_at=NULL WHERE topic='audit' AND payload->>'id'=?
                """, eventId.toString())).isOne();
        outboxRelay.relayBatch();
        assertThat(jdbcTemplate.queryForList("SELECT id FROM audit.audit_event WHERE actor_id=? AND action='LOGIN'",
                UUID.class, userId)).containsExactly(eventId);
        assertThat(jdbcTemplate.queryForObject("SELECT processed_at IS NOT NULL FROM shared.outbox_event WHERE payload->>'id'=?",
                Boolean.class, eventId.toString())).isTrue();
    }

    @Test
    void distinctMobileSessionsCreateDistinctTransitionsButRefreshAndRejectionDoNot() throws Exception {
        String username = "audit.mobile." + UUID.randomUUID().toString().substring(0, 8);
        UUID user = provisionAccount(username);
        java.util.Set<UUID> events = new java.util.HashSet<>();
        String refresh = null;
        for (int i = 0; i < 2; i++) {
            var response = mockMvc.perform(post("/api/v1/auth/mobile/login")
                            .header(ClientIpResolver.X_FORWARDED_FOR, TEST_IP).contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(java.util.Map.of("identifier", username, "password", PASSWORD))))
                    .andExpect(status().isOk()).andReturn().getResponse();
            var body = objectMapper.readTree(response.getContentAsString());
            refresh = body.path("refreshToken").asText();
            outboxRelay.relayBatch();
            events.add(LoginEvidenceAssertions.assertSessionEvidence(jdbcTemplate, user, "APP", "MOBILE",
                    body.path("accessToken").asText(), refresh, username, PASSWORD, TEST_IP));
        }
        assertThat(events).hasSize(2);
        mockMvc.perform(post("/api/v1/auth/mobile/refresh").contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(java.util.Map.of("refreshToken", refresh))))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/auth/mobile/login").header(ClientIpResolver.X_FORWARDED_FOR, TEST_IP)
                        .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(
                                java.util.Map.of("identifier",username,"password","wrong"))))
                .andExpect(status().isUnauthorized());
        outboxRelay.relayBatch();
        assertThat(jdbcTemplate.queryForList("SELECT id FROM audit.audit_event WHERE actor_id=? AND action='LOGIN'",
                UUID.class, user)).containsExactlyInAnyOrderElementsOf(events);
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM audit.operation_transition WHERE target_id=? AND transition_key LIKE 'LOGIN:%'",
                Long.class, user)).isEqualTo(2L);
    }

    @Test
    void priorContactRemainsReadableWithoutCreatingATransition() throws Exception {
        UUID actor = UUID.randomUUID(), event = UUID.randomUUID();
        String contact = "legacy-" + actor + "@example.test";
        jdbcTemplate.update("""
                INSERT INTO audit.audit_event(id,actor_id,actor_username,actor_type,module,action,target_type,target_id,
                    target_label,outcome) VALUES (?,?,?,1,'identity','LOGIN','USER',?,?,1)
                """, event, actor, contact, actor.toString(), contact);
        var result = mockMvc.perform(get("/api/v1/admin/audit-events").with(liveAudit.request())
                        .param("actorId", actor.toString()).param("action", "LOGIN"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalItems").value(1)).andReturn();
        JsonNode row = objectMapper.readTree(result.getResponse().getContentAsString()).at("/items/0");
        assertThat(row.path("id").asText()).isEqualTo(event.toString());
        assertThat(row.path("actorUsername").asText()).isEqualTo(contact);
        assertThat(row.path("targetLabel").asText()).isEqualTo(contact);
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM audit.operation_transition WHERE event_id=?",
                Long.class,event)).isZero();
    }

    @Test
    void rejectedLoginDeliveryRollsBackSourceTimestampAndClaim() throws Exception {
        String username = "audit.rollback." + UUID.randomUUID().toString().substring(0, 8);
        UUID user = provisionAccount(username);
        String guard = "login_failure_" + user.toString().replace("-", "");
        jdbcTemplate.execute("CREATE FUNCTION shared." + guard + "() RETURNS trigger LANGUAGE plpgsql AS $$ "
                + "BEGIN RAISE EXCEPTION 'synthetic login delivery failure'; END $$");
        try {
            jdbcTemplate.execute("CREATE TRIGGER " + guard + " BEFORE INSERT ON shared.outbox_event FOR EACH ROW "
                    + "WHEN (NEW.topic='audit' AND NEW.payload->>'action'='LOGIN' AND NEW.payload->>'targetId'='"
                    + user + "') EXECUTE FUNCTION shared." + guard + "()");
            mockMvc.perform(post("/api/v1/auth/login").header(ClientIpResolver.X_FORWARDED_FOR, TEST_IP)
                            .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(
                                    java.util.Map.of("identifier", username, "password",PASSWORD))))
                    .andExpect(status().is5xxServerError());
            assertThat(jdbcTemplate.queryForObject("SELECT last_login_at IS NULL FROM identity.user_account WHERE id=?",
                    Boolean.class, user)).isTrue();
            assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM audit.operation_transition WHERE target_id=?",
                    Long.class, user)).isZero();
            assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM shared.outbox_event WHERE payload->>'targetId'=? AND payload->>'action'='LOGIN'",
                    Long.class, user.toString())).isZero();
        } finally {
            jdbcTemplate.execute("DROP TRIGGER IF EXISTS " + guard + " ON shared.outbox_event");
            jdbcTemplate.execute("DROP FUNCTION shared." + guard + "()");
        }
    }
}
