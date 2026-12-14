package vn.unicom.thi360.realtime.emit;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.env.MockEnvironment;
import vn.unicom.thi360.identity.spi.SupportGroupDirectory;
import vn.unicom.thi360.identity.spi.VerifiedChannelProvider;
import vn.unicom.thi360.realtime.bus.RedisSignalTransport;
import vn.unicom.thi360.realtime.spi.Audience;
import vn.unicom.thi360.realtime.spi.RealtimePublisher;
import vn.unicom.thi360.realtime.spi.ResourceRef;
import vn.unicom.thi360.realtime.spi.Signal;
import vn.unicom.thi360.realtime.spi.StaffPermissionCodes;
import vn.unicom.thi360.realtime.spi.Topic;
import vn.unicom.thi360.realtime.support.AbstractRealtimeStreamIT;
import vn.unicom.thi360.realtime.support.RecordingSignalSink;
import vn.unicom.thi360.shared.config.OpsChannelPolicy;
import vn.unicom.thi360.shared.config.VerifiedIntakeChannel;
import vn.unicom.thi360.shared.security.AuthCookieService;
import vn.unicom.thi360.shared.security.ClientIpResolver;
import vn.unicom.thi360.shared.security.RateLimitFilter;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.shared.storage.ObjectStorage;
import vn.unicom.thi360.support.evidence.EvidenceInspection;

@Import(SupportSignalsIT.SupportRealtimeTestConfig.class)
class SupportSignalsIT extends AbstractRealtimeStreamIT {

    private static final String SENTINEL_PREFIX = "s6-drain-sentinel:";
    private static final byte[] PNG = Base64.getDecoder()
            .decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+X2ZkAAAAASUVORK5CYII=");

    @TestConfiguration
    static class SupportRealtimeTestConfig {

        @Bean
        @Primary
        RecordingSignalSink forwardingSignalSink(RedisSignalTransport redisSignalTransport) {
            return new RecordingSignalSink() {
                @Override
                public void publishSignal(Signal signal) {
                    super.publishSignal(signal);
                    if (signal.key() == null || !signal.key().startsWith(SENTINEL_PREFIX)) {
                        redisSignalTransport.publishSignal(signal);
                    }
                }

                @Override
                public void publishResync() {
                    super.publishResync();
                    redisSignalTransport.publishResync();
                }
            };
        }

        @Bean(name = "supportEvidenceStore", defaultCandidate = false)
        ObjectStorage supportSignalsEvidenceStore() {
            return new InMemoryObjectStorage();
        }

        @Bean
        EvidenceInspection supportSignalsInspection() {
            return (type, bytes) -> EvidenceInspection.Verdict.SAFE;
        }

        @Bean
        @Primary
        OpsChannelPolicy supportSignalsChannelPolicy(Clock clock) {
            MockEnvironment env = new MockEnvironment();
            for (VerifiedIntakeChannel channel : new VerifiedIntakeChannel[] {
                VerifiedIntakeChannel.WEB, VerifiedIntakeChannel.ANDROID, VerifiedIntakeChannel.IOS
            }) {
                String prefix = "thi360.operations.intake." + channel.name().toLowerCase(Locale.ROOT);
                env.setProperty(prefix + ".enabled", "true");
                env.setProperty(prefix + ".version", "fixture-1");
            }
            return new OpsChannelPolicy(
                    env, clock, new ClassPathResource("ops-policy/fixture-publications.json"));
        }
    }

    static final class InMemoryObjectStorage implements ObjectStorage {
        private final Map<String, byte[]> store = new ConcurrentHashMap<>();

        @Override
        public void put(String key, byte[] content, String contentType) {
            store.put(key, content.clone());
        }

        @Override
        public Optional<byte[]> get(String key) {
            return Optional.ofNullable(store.get(key)).map(byte[]::clone);
        }

        @Override
        public void delete(String key) {
            store.remove(key);
        }

        @Override
        public boolean exists(String key) {
            return store.containsKey(key);
        }
    }

    private record WebAuth(LiveSession session, String xsrf) {}

    @Autowired
    private RecordingSignalSink signalSink;

    @Autowired
    private RealtimePublisher realtimePublisher;

    @Autowired
    private SupportGroupDirectory supportGroups;

    @Value("${thi360.security.admin-origins[0]}")
    private String adminOrigin;

    private final List<UUID> grantedStaffIds = new ArrayList<>();
    private final List<UUID> createdDelegationIds = new ArrayList<>();
    private final HttpClient http = HttpClient.newHttpClient();

    @BeforeEach
    void clearSink() {
        signalSink.clear();
    }

    @AfterEach
    void cleanupSupportGrants() {
        for (UUID delegationId : createdDelegationIds) {
            jdbcTemplate.update("DELETE FROM identity.ops_delegation WHERE id = ?", delegationId);
        }
        createdDelegationIds.clear();
        for (UUID staffId : grantedStaffIds) {
            jdbcTemplate.update(
                    "DELETE FROM identity.ops_group_grant WHERE realm = 'APP' AND principal_id = ?", staffId);
        }
        grantedStaffIds.clear();
    }

    @Test
    void noteStillSignalsDesk() throws Exception {
        LiveSession learner = provisionLearnerMobile("s6.red.note.l");
        WebAuth staff = provisionDeskStaff("s6.red.note.s", supportGroups.intakeGroupId());

        UUID ticketId = createTicket(learner, "req-" + UUID.randomUUID(), "Learner initial question", List.of());

        signalSink.clear();
        postAdmin(
                staff,
                "/api/v1/admin/support/tickets/" + ticketId + "/notes",
                Map.of(
                        "messageKey", "note-" + UUID.randomUUID(),
                        "expectedVersion", 0,
                        "text", "Internal staff note",
                        "fileIds", List.of()),
                200);

        List<Signal> signals = drainEmittedSignals();
        long deskCount = signals.stream()
                .filter(s -> s.topic() == Topic.DESK_TICKETS
                        && s.key() == null
                        && s.audience() instanceof Audience.Staff staffAudience
                        && staffAudience.anyOfPermissionCodes().equals(Set.of(StaffPermissionCodes.SUPPORT_VIEW))
                        && staffAudience.resource() == null)
                .count();
        assertThat(deskCount).as("desk.tickets signal count after adding NOTE").isEqualTo(1);
    }

    @Test
    void heldFileStillSignalsOwner() throws Exception {
        LiveSession learner = provisionLearnerMobile("s6.red.hold.l");
        WebAuth staff = provisionDeskStaff("s6.red.hold.s", supportGroups.intakeGroupId());

        String intentKey = "intent-" + UUID.randomUUID();
        UUID fileId = uploadDraft(learner, intentKey, "file-" + UUID.randomUUID(), PNG);
        UUID ticketId = createTicket(learner, intentKey, "Ticket with attachment", List.of(fileId));

        UUID caseId = UUID.randomUUID();
        grantEvidenceDelegation(staff.session().userId(), "MANAGE_EVIDENCE_HOLD", caseId, ticketId, fileId);

        signalSink.clear();
        postAdmin(
                staff,
                "/api/v1/admin/support/files/" + fileId + "/holds",
                Map.of(
                        "caseId", caseId.toString(),
                        "basis", "LEGAL_REVIEW",
                        "reviewAt", Instant.now().plusSeconds(3600).toString()),
                204);

        List<Signal> signals = drainEmittedSignals();
        ResourceRef expectedRef = new ResourceRef("ticket", ticketId.toString());
        long ownerUploadCount = signals.stream()
                .filter(s -> s.topic() == Topic.SUPPORT_UPLOAD
                        && ticketId.toString().equals(s.key())
                        && s.audience() instanceof Audience.Owner owner
                        && owner.accountId().equals(learner.userId())
                        && owner.realm() == Realm.APP
                        && expectedRef.equals(owner.resource()))
                .count();
        assertThat(ownerUploadCount)
                .as("support.upload signal count to ticket owner after holding bound file")
                .isEqualTo(1);
    }

    private List<Signal> drainEmittedSignals() throws InterruptedException {
        String sentinelKey = SENTINEL_PREFIX + UUID.randomUUID();
        Signal sentinel = new Signal(
                Topic.AUDIT_FEED,
                sentinelKey,
                new Audience.Staff(Set.of(StaffPermissionCodes.AUDIT_VIEW), null));
        realtimePublisher.afterCommit(sentinel);
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (System.nanoTime() < deadline) {
            Signal next = signalSink.awaitNext(Duration.ofSeconds(5));
            if (sentinelKey.equals(next.key())) {
                break;
            }
        }
        return signalSink.recorded().stream()
                .filter(s -> s.key() == null || !s.key().startsWith(SENTINEL_PREFIX))
                .toList();
    }

    private LiveSession provisionLearnerMobile(String prefix) throws IOException, InterruptedException {
        LiveSession webSession = provisionLearnerAndLogin(prefix);
        return loginMobile(webSession.username(), TEST_PASSWORD);
    }

    private WebAuth provisionDeskStaff(String prefix, UUID queueId) throws IOException, InterruptedException {
        LiveSession session = provisionStaffAndLogin(
                prefix, StaffPermissionCodes.SUPPORT_VIEW, "SUPPORT.MODIFY");
        grantedStaffIds.add(session.userId());
        jdbcTemplate.update(
                """
                INSERT INTO identity.ops_group_grant(realm, principal_id, kind, group_key)
                VALUES ('APP', ?, 'QUEUE', ?)
                ON CONFLICT DO NOTHING
                """,
                session.userId(),
                queueId.toString());
        return loginWebWithXsrf(session.username(), TEST_PASSWORD);
    }

    private WebAuth loginWebWithXsrf(String username, String password) throws IOException, InterruptedException {
        redisTemplate.delete(RateLimitFilter.KEY_PREFIX + TEST_IP);
        String body = objectMapper.writeValueAsString(Map.of("identifier", username, "password", password));
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/api/v1/auth/login"))
                .header("Content-Type", "application/json")
                .header(ClientIpResolver.X_FORWARDED_FOR, TEST_IP)
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
        assertThat(resp.statusCode()).as("web login for %s: %s", username, resp.body()).isEqualTo(200);
        List<String> cookies = resp.headers().allValues("Set-Cookie");
        String access = extractCookieValue(cookies, AuthCookieService.ACCESS_TOKEN_COOKIE);
        String xsrf = extractCookieValue(cookies, AuthCookieService.XSRF_COOKIE);
        assertThat(access).isNotBlank();
        assertThat(xsrf).isNotBlank();
        var jwt = jwtDecoder.decodeAllowingExpired(access);
        UUID userId = UUID.fromString(jwt.getSubject());
        Realm realm = jwtDecoder.platformIssuer().equals(jwt.getIssuer().toString()) ? Realm.MASTER : Realm.APP;
        LiveSession live = new LiveSession(userId, realm, username, access, jwt.getClaimAsString("sid"), jwt.getExpiresAt());
        return new WebAuth(live, xsrf);
    }

    private UUID uploadDraft(LiveSession learner, String messageKey, String fileKey, byte[] bytes)
            throws IOException, InterruptedException {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/api/v1/me/support/uploads/" + messageKey + "/" + fileKey))
                .header("Authorization", "Bearer " + learner.accessToken())
                .header(VerifiedChannelProvider.PLATFORM_HEADER, VerifiedIntakeChannel.ANDROID.name())
                .header("Content-Type", "image/png")
                .PUT(HttpRequest.BodyPublishers.ofByteArray(bytes))
                .build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
        assertThat(resp.statusCode()).as("upload draft: %s", resp.body()).isEqualTo(200);
        JsonNode json = objectMapper.readTree(resp.body());
        assertThat(json.required("state").asText()).isEqualTo("READY");
        return UUID.fromString(json.required("fileId").asText());
    }

    private UUID createTicket(LiveSession learner, String requestKey, String description, List<UUID> fileIds)
            throws IOException, InterruptedException {
        String body = objectMapper.writeValueAsString(Map.of(
                "requestKey", requestKey,
                "category", "OTHER",
                "description", description,
                "fileIds", fileIds));
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/api/v1/me/support/tickets"))
                .header("Authorization", "Bearer " + learner.accessToken())
                .header(VerifiedChannelProvider.PLATFORM_HEADER, VerifiedIntakeChannel.ANDROID.name())
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
        assertThat(resp.statusCode()).as("create ticket: %s", resp.body()).isEqualTo(200);
        return UUID.fromString(objectMapper.readTree(resp.body()).required("ticketId").asText());
    }

    private HttpResponse<String> postAdmin(WebAuth auth, String path, Object body, int expectedStatus)
            throws IOException, InterruptedException {
        String cookie = AuthCookieService.ACCESS_TOKEN_COOKIE + "=" + auth.session().accessToken()
                + "; " + AuthCookieService.XSRF_COOKIE + "=" + auth.xsrf();
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .header("Cookie", cookie)
                .header(AuthCookieService.XSRF_HEADER, auth.xsrf())
                .header("Origin", adminOrigin)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
                .build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
        assertThat(resp.statusCode()).as("POST %s: %s", path, resp.body()).isEqualTo(expectedStatus);
        return resp;
    }

    private void grantEvidenceDelegation(UUID custodian, String action, UUID caseId, UUID ticketId, UUID fileId) {
        UUID grantId = UUID.randomUUID();
        createdDelegationIds.add(grantId);
        jdbcTemplate.update(
                """
                INSERT INTO identity.ops_delegation(
                    id, owner_realm, owner_id, action, case_id, source_id, source_revision, item_ids,
                    valid_from, valid_until, grantor_realm, grantor_id, basis_id)
                SELECT ?, 'APP', ?, ?, ?, ?, version, ARRAY[id],
                       now() - interval '1 minute', now() + interval '1 hour', 'MASTER', ?, ?
                FROM support.evidence
                WHERE id = ?
                """,
                grantId,
                custodian,
                action,
                caseId,
                ticketId,
                UUID.randomUUID(),
                UUID.randomUUID(),
                fileId);
    }

    private static String extractCookieValue(List<String> setCookies, String name) {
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
}
