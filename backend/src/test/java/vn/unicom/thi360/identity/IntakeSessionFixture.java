package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jwt.JWTParser;
import jakarta.servlet.http.Cookie;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import vn.unicom.thi360.AbstractKeycloakIntegrationTest;
import vn.unicom.thi360.identity.domain.UserAccount;
import vn.unicom.thi360.identity.domain.UserSource;
import vn.unicom.thi360.identity.domain.UserStatus;
import vn.unicom.thi360.identity.infrastructure.KeycloakIdentityClient;
import vn.unicom.thi360.identity.infrastructure.UserAccountRepository;
import vn.unicom.thi360.identity.spi.VerifiedChannelProvider;
import vn.unicom.thi360.shared.config.OpsChannelPolicy;
import vn.unicom.thi360.shared.config.VerifiedIntakeChannel;
import vn.unicom.thi360.shared.security.AuthCookieService;

@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Import({IntakeSessionFixture.Fixtures.class, IntakeSessionFixture.Ingress.class})
abstract class IntakeSessionFixture extends AbstractKeycloakIntegrationTest {
    static final String MESSAGE = "/api/v1/fixture/intake/message";
    static final String BYTES = "/api/v1/fixture/intake/bytes";
    static final String PLATFORM_HEADER = VerifiedChannelProvider.PLATFORM_HEADER;
    static final String PASSWORD = "Fixture@360ok";
    static final VerifiedIntakeChannel WEB = VerifiedIntakeChannel.WEB;
    static final VerifiedIntakeChannel ANDROID = VerifiedIntakeChannel.ANDROID;
    static final VerifiedIntakeChannel IOS = VerifiedIntakeChannel.IOS;

    record Releases(MockEnvironment settings) {}

    @TestConfiguration
    static class Fixtures {
        @Bean Releases fixtureReleases() { return new Releases(new MockEnvironment()); }

        @Bean @Primary OpsChannelPolicy fixturePolicy(Releases releases, Clock clock) {
            return new OpsChannelPolicy(releases.settings(), clock, new ClassPathResource("ops-policy/fixture-publications.json"));
        }
    }

    @TestComponent
    @RestController
    static class Ingress {
        private final VerifiedChannelProvider channel;
        final AtomicInteger messages = new AtomicInteger();
        final AtomicInteger bytes = new AtomicInteger();

        Ingress(VerifiedChannelProvider channel) { this.channel = channel; }

        @PostMapping(path = MESSAGE, consumes = MediaType.APPLICATION_JSON_VALUE)
        ResponseEntity<Void> message(@RequestBody String content) {
            if (!channel.permitsIntake()) return ResponseEntity.status(403).build();
            messages.incrementAndGet();
            return ResponseEntity.noContent().build();
        }

        @PostMapping(path = BYTES, consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
        ResponseEntity<Void> upload(@RequestBody byte[] content) {
            if (!channel.permitsIntake()) return ResponseEntity.status(403).build();
            bytes.addAndGet(content.length);
            return ResponseEntity.noContent().build();
        }
    }

    @Autowired Ingress ingress;
    @Autowired Releases releases;
    @Autowired KeycloakIdentityClient keycloak;
    @Autowired UserAccountRepository accounts;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;
    UserAccount account;

    @BeforeEach void newAccount() {
        String name = "intake." + UUID.randomUUID().toString().substring(0, 12);
        UUID id = keycloak.createUser(new KeycloakIdentityClient.CreateUserCommand(
                name, null, "Fixture", "Student", PASSWORD, true, false, true));
        Long seq = jdbc.queryForObject("SELECT nextval('identity.user_code_seq')", Long.class);
        account = accounts.save(new UserAccount(id, String.format("U%06d", seq), name, "Fixture Student", null,
                null, UserSource.ADMIN_CREATED, UserStatus.ACTIVE, false, Instant.now(), id));
        releases(WEB, ANDROID, IOS);
    }

    void releases(VerifiedIntakeChannel... open) {
        for (var c : new VerifiedIntakeChannel[]{WEB, ANDROID, IOS}) {
            String prefix = "thi360.operations.intake." + c.name().toLowerCase(Locale.ROOT);
            releases.settings().setProperty(prefix + ".enabled", Boolean.toString(Arrays.asList(open).contains(c)));
            releases.settings().setProperty(prefix + ".version", "fixture-1");
        }
    }

    record Session(boolean web, String access, String refresh, String xsrf, String sid) {
        MockHttpServletRequestBuilder authorize(MockHttpServletRequestBuilder req) {
            return web ? req.cookie(new Cookie(AuthCookieService.ACCESS_TOKEN_COOKIE, access),
                                    new Cookie(AuthCookieService.XSRF_COOKIE, xsrf)).header(AuthCookieService.XSRF_HEADER, xsrf)
                    : req.header("Authorization", "Bearer " + access);
        }
    }

    Session login(boolean web) throws Exception {
        String path = web ? "/api/v1/auth/login" : "/api/v1/auth/mobile/login";
        var req = post(path).contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsBytes(Map.of("identifier", account.getUsername(), "password", PASSWORD)));
        return session(web, mockMvc.perform(req).andExpect(status().isOk()).andReturn().getResponse());
    }

    Session login(boolean web, VerifiedIntakeChannel ignored) throws Exception {
        return login(web);
    }

    Session refresh(Session old) throws Exception {
        var req = tokenRequest(old, "refresh");
        return session(old.web(), mockMvc.perform(req).andExpect(status().isOk()).andReturn().getResponse());
    }

    Session refresh(Session old, VerifiedIntakeChannel ignored) throws Exception {
        return refresh(old);
    }

    MockHttpServletRequestBuilder tokenRequest(Session s, String operation) throws Exception {
        var req = post(path(s, operation));
        return s.web() ? s.authorize(req).cookie(new Cookie(AuthCookieService.REFRESH_TOKEN_COOKIE, s.refresh()))
                : req.contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsBytes(Map.of("refreshToken", s.refresh())));
    }

    private String path(Session s, String operation) {
        return (s.web() ? "/api/v1/auth/" : "/api/v1/auth/mobile/") + operation;
    }

    private Session session(boolean web, MockHttpServletResponse response) throws Exception {
        var body = mapper.readTree(response.getContentAsByteArray());
        String access = web ? response.getCookie(AuthCookieService.ACCESS_TOKEN_COOKIE).getValue() : body.get("accessToken").asText();
        String refresh = web ? response.getCookie(AuthCookieService.REFRESH_TOKEN_COOKIE).getValue() : body.get("refreshToken").asText();
        return new Session(web, access, refresh, web ? response.getCookie(AuthCookieService.XSRF_COOKIE).getValue() : null,
                JWTParser.parse(access).getJWTClaimsSet().getStringClaim("sid"));
    }

    void attach(MockHttpServletRequestBuilder req, VerifiedIntakeChannel channel) {
        if (channel != null && channel != VerifiedIntakeChannel.UNKNOWN) {
            req.header(PLATFORM_HEADER, channel.name());
        }
    }

    void readProfile(Session s) throws Exception {
        mockMvc.perform(s.authorize(get("/api/v1/me"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(account.getId().toString()));
    }

    void writes(Session s, VerifiedIntakeChannel platform, int expected) throws Exception {
        for (String path : new String[]{MESSAGE, BYTES}) {
            var req = s.authorize(ingressRequest(path));
            attach(req, platform);
            checkWrite(req, path, expected);
        }
    }

    MockHttpServletRequestBuilder ingressRequest(String path) {
        return path.equals(MESSAGE) ? post(path).contentType(MediaType.APPLICATION_JSON).content("{\"message\":\"fixture\"}")
                : post(path).contentType(MediaType.APPLICATION_OCTET_STREAM).content(new byte[]{1,2,3});
    }

    void checkWrite(MockHttpServletRequestBuilder req, String path, int expected) throws Exception {
        var counter = path.equals(MESSAGE) ? ingress.messages : ingress.bytes;
        int before = counter.get();
        mockMvc.perform(req).andExpect(status().is(expected));
        int delta = counter.get() - before;
        assertThat(delta).isEqualTo(expected == 204 ? (path.equals(MESSAGE) ? 1 : 3) : 0);
        org.slf4j.LoggerFactory.getLogger(IntakeSessionFixture.class)
                .info("Fixture ingress path={} status={} persistedDelta={}", path, expected, delta);
    }
}
