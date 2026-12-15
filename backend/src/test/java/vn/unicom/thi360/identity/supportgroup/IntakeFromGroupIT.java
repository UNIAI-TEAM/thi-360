package vn.unicom.thi360.identity.supportgroup;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.identity.application.supportgroup.SupportGroupAdministration;
import vn.unicom.thi360.identity.application.supportgroup.SupportGroupRecord;
import vn.unicom.thi360.identity.spi.SupportGroupDirectory;
import vn.unicom.thi360.identity.spi.VerifiedChannelProvider;
import vn.unicom.thi360.shared.config.OpsChannelPolicy;
import vn.unicom.thi360.shared.config.VerifiedIntakeChannel;
import vn.unicom.thi360.shared.ids.Ids;
import vn.unicom.thi360.shared.security.Access;
import vn.unicom.thi360.shared.security.CurrentUser;
import vn.unicom.thi360.shared.security.CurrentUserAuthenticationToken;
import vn.unicom.thi360.shared.security.LoginChannel;
import vn.unicom.thi360.shared.security.PermissionSet;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.shared.security.SessionStore;

@Import(IntakeFromGroupIT.ChannelPolicyConfig.class)
class IntakeFromGroupIT extends AbstractIntegrationTest {

    private static final String TICKETS = "/api/v1/me/support/tickets";
    private static final String INTAKE_STATE = "/api/v1/me/support/intake-state";

    record ChannelSettings(MockEnvironment env) {}

    @TestConfiguration
    static class ChannelPolicyConfig {
        @Bean
        ChannelSettings intakeGroupChannelSettings() {
            return new ChannelSettings(new MockEnvironment());
        }

        @Bean
        @Primary
        OpsChannelPolicy intakeGroupChannelPolicy(ChannelSettings settings, Clock clock) {
            return new OpsChannelPolicy(
                    settings.env(),
                    clock,
                    new ClassPathResource("ops-policy/fixture-publications.json"));
        }
    }

    @Autowired private SupportGroupAdministration administration;
    @Autowired private SupportGroupDirectory directory;
    @Autowired private SessionStore sessions;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private TransactionTemplate tx;
    @Autowired private ChannelSettings intakeGroupChannelSettings;

    private UUID originalIntakeId;

    @BeforeEach
    void setUp() {
        originalIntakeId = directory.intakeGroupId();
        setOpenChannels(VerifiedIntakeChannel.WEB, VerifiedIntakeChannel.ANDROID, VerifiedIntakeChannel.IOS);
    }

    @AfterEach
    void tearDown() {
        try {
            if (!directory.intakeGroupId().equals(originalIntakeId)) {
                setPlatformActor();
                int v = versionOf(originalIntakeId);
                administration.makeIntake(originalIntakeId, v, null);
            }
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void learnerTicketsRouteToCurrentIntakeGroupAndSwitchWithoutMovingOlderTickets() throws Exception {
        var learner = createLearner();

        UUID webTicket = submitTicket(learner, VerifiedIntakeChannel.WEB, "web-initial-" + UUID.randomUUID());
        UUID androidTicket = submitTicket(learner, VerifiedIntakeChannel.ANDROID, "android-initial-" + UUID.randomUUID());
        UUID iosTicket = submitTicket(learner, VerifiedIntakeChannel.IOS, "ios-initial-" + UUID.randomUUID());

        assertThat(queueOf(webTicket)).isEqualTo(originalIntakeId);
        assertThat(queueOf(androidTicket)).isEqualTo(originalIntakeId);
        assertThat(queueOf(iosTicket)).isEqualTo(originalIntakeId);

        setPlatformActor();
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        SupportGroupRecord nextGroup = administration.create("Hỗ trợ thanh toán " + suffix, "Payment support " + suffix);
        administration.makeIntake(nextGroup.id(), nextGroup.version(), null);
        SecurityContextHolder.clearContext();

        UUID ticketAfterSwitch = submitTicket(learner, VerifiedIntakeChannel.ANDROID, "android-next-" + UUID.randomUUID());

        assertThat(queueOf(ticketAfterSwitch)).isEqualTo(nextGroup.id());
        assertThat(queueOf(webTicket)).isEqualTo(originalIntakeId);
        assertThat(queueOf(androidTicket)).isEqualTo(originalIntakeId);
        assertThat(queueOf(iosTicket)).isEqualTo(originalIntakeId);
    }

    @Test
    void closedChannelRejectsTicketEvenWithActiveIntakeGroup() throws Exception {
        var learner = createLearner();
        setOpenChannels();

        long ticketsBefore = countTicketsByOwner(learner.id());
        mockMvc.perform(get(INTAKE_STATE)
                        .with(asLearner(learner, LoginChannel.MOBILE))
                        .header(VerifiedChannelProvider.PLATFORM_HEADER, "ANDROID"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.intakeAllowed").value(false));

        mockMvc.perform(post(TICKETS)
                        .with(asLearner(learner, LoginChannel.MOBILE))
                        .header(VerifiedChannelProvider.PLATFORM_HEADER, "ANDROID")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of(
                                "requestKey", UUID.randomUUID().toString(),
                                "category", "OTHER",
                                "description", "Channel closed test"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        assertThat(countTicketsByOwner(learner.id())).isEqualTo(ticketsBefore);
    }

    @Test
    void learnerTicketCreationWaitsForInFlightIntakeSwitchAndDoesNotBlockReplay() throws Exception {
        setPlatformActor();
        String suffix = shortSuffix();
        SupportGroupRecord groupA = administration.create("Nhóm học viên A " + suffix, "Learner race A " + suffix);
        SupportGroupRecord groupB = administration.create("Nhóm học viên B " + suffix, "Learner race B " + suffix);
        groupA = administration.makeIntake(groupA.id(), groupA.version(), null);
        SecurityContextHolder.clearContext();

        var learner = createLearner();
        String replayKey = "replay-" + UUID.randomUUID();
        UUID replayTicketId = submitTicket(learner, VerifiedIntakeChannel.ANDROID, replayKey);
        assertThat(queueOf(replayTicketId)).isEqualTo(groupA.id());

        var switchHoldingLock = new CountDownLatch(1);
        UUID groupAId = groupA.id();
        UUID groupBId = groupB.id();
        int groupBVersion = groupB.version();
        String newKey = "new-after-switch-" + UUID.randomUUID();

        try (var pool = Executors.newFixedThreadPool(2)) {
            CompletableFuture<UUID> newTicketFuture = tx.execute(status -> {
                int leaderPid = pid();
                setPlatformActor();
                try {
                    administration.makeIntake(groupBId, groupBVersion, null);
                } finally {
                    SecurityContextHolder.clearContext();
                }
                switchHoldingLock.countDown();

                try {
                    CompletableFuture.runAsync(() -> {
                        awaitLatch(switchHoldingLock);
                        try {
                            UUID replayed = submitTicket(learner, VerifiedIntakeChannel.ANDROID, replayKey);
                            assertThat(replayed).isEqualTo(replayTicketId);
                            assertThat(directory.intakeGroupId()).isEqualTo(groupAId);
                        } catch (Exception ex) {
                            throw new RuntimeException(ex);
                        }
                    }, pool).get(10, SECONDS);
                } catch (Exception ex) {
                    throw new RuntimeException(ex);
                }

                var submitted = CompletableFuture.supplyAsync(() -> {
                    awaitLatch(switchHoldingLock);
                    try {
                        return submitTicket(learner, VerifiedIntakeChannel.ANDROID, newKey);
                    } catch (Exception ex) {
                        throw new RuntimeException(ex);
                    }
                }, pool);

                await().atMost(Duration.ofSeconds(12))
                        .until(() -> submitted.isDone() || hasBlockedPeer(leaderPid));
                return submitted;
            });

            UUID createdTicketId = newTicketFuture.get(15, SECONDS);
            assertThat(queueOf(createdTicketId)).isEqualTo(groupBId);
        }

        setPlatformActor();
        administration.suspend(groupAId, versionOf(groupAId), null);
        SecurityContextHolder.clearContext();
        assertThat(directory.find(groupAId).orElseThrow().active()).isFalse();
    }

    @Test
    void intakeSwitchWaitsForInFlightLearnerTicketWriteBeforeSwitchingAndSuspendingOldGroup() throws Exception {
        setPlatformActor();
        String suffix = shortSuffix();
        SupportGroupRecord groupA = administration.create("Nhóm ghi trước A " + suffix, "Write-first A " + suffix);
        SupportGroupRecord groupB = administration.create("Nhóm ghi trước B " + suffix, "Write-first B " + suffix);
        groupA = administration.makeIntake(groupA.id(), groupA.version(), null);
        SecurityContextHolder.clearContext();

        var learner = createLearner();
        String requestKey = "write-first-" + UUID.randomUUID();
        var blockerReady = new CountDownLatch(1);
        var switchPid = new CompletableFuture<Integer>();
        UUID groupAId = groupA.id();
        UUID groupBId = groupB.id();
        int groupBVersion = groupB.version();

        try (var pool = Executors.newFixedThreadPool(2)) {
            Order2Outcome outcome = tx.execute(status -> {
                int blockerPid = pid();
                jdbc.update("""
                        INSERT INTO support.ticket(id, owner_id, request_key, fingerprint, queue_id,
                            category, channel, received_at)
                        VALUES (?, ?, ?, ?, ?, 'OTHER', 'WEB', ?)
                        """,
                        Ids.newId(),
                        learner.id(),
                        requestKey,
                        new byte[] {1, 2, 3},
                        groupAId,
                        Timestamp.from(Instant.now()));
                blockerReady.countDown();

                var writer = CompletableFuture.supplyAsync(() -> {
                    awaitLatch(blockerReady);
                    try {
                        return submitTicket(learner, VerifiedIntakeChannel.WEB, requestKey);
                    } catch (Exception ex) {
                        throw new RuntimeException(ex);
                    }
                }, pool);

                await().atMost(Duration.ofSeconds(12)).until(() -> firstBlockedPeer(blockerPid).isPresent());
                int writerPid = firstBlockedPeer(blockerPid).orElseThrow();

                var switcher = CompletableFuture.runAsync(() -> {
                    setPlatformActor();
                    try {
                        tx.executeWithoutResult(other -> {
                            switchPid.complete(pid());
                            administration.makeIntake(groupBId, groupBVersion, null);
                        });
                    } finally {
                        SecurityContextHolder.clearContext();
                    }
                }, pool);

                await().atMost(Duration.ofSeconds(12))
                        .until(() -> switcher.isDone() || (switchPid.isDone() && isBlockedBy(writerPid, switchPid.join())));
                boolean switchedBeforeCommit = switcher.isDone();
                status.setRollbackOnly();
                return new Order2Outcome(writer, switcher, switchedBeforeCommit);
            });

            UUID inFlightTicketId = outcome.writerFuture().get(15, SECONDS);
            outcome.switchFuture().get(15, SECONDS);
            assertThat(outcome.switchedBeforeCommit())
                    .as("makeIntake must wait for in-flight learner ticket creation")
                    .isFalse();
            assertThat(queueOf(inFlightTicketId)).isEqualTo(groupAId);
        }

        setPlatformActor();
        administration.suspend(groupAId, versionOf(groupAId), null);
        SecurityContextHolder.clearContext();
        assertThat(directory.intakeGroupId()).isEqualTo(groupBId);
        assertThat(directory.find(groupAId).orElseThrow().active()).isFalse();

        UUID postSwitchTicketId = submitTicket(learner, VerifiedIntakeChannel.IOS, "post-switch-" + UUID.randomUUID());
        assertThat(queueOf(postSwitchTicketId)).isEqualTo(groupBId);
    }

    private UUID submitTicket(LearnerSession learner, VerifiedIntakeChannel channel, String requestKey) throws Exception {
        LoginChannel loginChannel = channel == VerifiedIntakeChannel.WEB ? LoginChannel.WEB : LoginChannel.MOBILE;
        var req = post(TICKETS)
                .with(asLearner(learner, loginChannel))
                .contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsBytes(Map.of(
                        "requestKey", requestKey,
                        "category", "OTHER",
                        "description", "Ticket via " + channel.name())));
        if (channel != VerifiedIntakeChannel.WEB) {
            req.header(VerifiedChannelProvider.PLATFORM_HEADER, channel.name());
        }
        var response = mockMvc.perform(req).andExpect(status().isOk()).andReturn().getResponse();
        JsonNode json = mapper.readTree(response.getContentAsByteArray());
        assertThat(json.required("result").asText()).isEqualTo("RECORDED");
        assertThat(json.required("requestKey").asText()).isEqualTo(requestKey);
        assertThat(json.required("receivedAt").asText()).isNotBlank();
        return UUID.fromString(json.required("ticketId").asText());
    }

    private LearnerSession createLearner() {
        UUID id = Ids.newId();
        String name = "sg.learner." + UUID.randomUUID().toString().substring(0, 8);
        jdbc.update("""
                INSERT INTO identity.user_account(id, code, username, username_normalized, full_name, source, status)
                VALUES (?, ?, ?, ?, 'Learner Intake', 1, 2)
                """, id, name, name, name);
        String sid = "sg-learner-" + UUID.randomUUID();
        sessions.createSession(sid, id, Realm.APP, LoginChannel.MOBILE);
        return new LearnerSession(id, name, sid);
    }

    private static RequestPostProcessor asLearner(LearnerSession learner, LoginChannel channel) {
        var token = new CurrentUserAuthenticationToken(
                new CurrentUser(learner.id(), learner.username(), Realm.APP, Access.EXAM, PermissionSet.empty()),
                learner.sid(),
                channel);
        RequestPostProcessor auth = authentication(token);
        return request -> {
            request.setAttribute(CurrentUserAuthenticationToken.class.getName(), token);
            return auth.postProcessRequest(request);
        };
    }

    private void setOpenChannels(VerifiedIntakeChannel... open) {
        var openSet = Arrays.asList(open);
        for (var channel : new VerifiedIntakeChannel[] {
            VerifiedIntakeChannel.WEB, VerifiedIntakeChannel.ANDROID, VerifiedIntakeChannel.IOS
        }) {
            String prefix = "thi360.operations.intake." + channel.name().toLowerCase(Locale.ROOT);
            intakeGroupChannelSettings.env().setProperty(prefix + ".enabled", Boolean.toString(openSet.contains(channel)));
            intakeGroupChannelSettings.env().setProperty(prefix + ".version", "fixture-1");
        }
    }

    private UUID queueOf(UUID ticketId) {
        return jdbc.queryForObject("SELECT queue_id FROM support.ticket WHERE id = ?", UUID.class, ticketId);
    }

    private long countTicketsByOwner(UUID ownerId) {
        Long count = jdbc.queryForObject(
                "SELECT count(*) FROM support.ticket WHERE owner_id = ?", Long.class, ownerId);
        return count == null ? 0L : count;
    }

    private int versionOf(UUID id) {
        Integer v = jdbc.queryForObject("SELECT version FROM identity.support_group WHERE id = ?", Integer.class, id);
        return v == null ? 0 : v;
    }

    private void setPlatformActor() {
        var ctx = SecurityContextHolder.createEmptyContext();
        ctx.setAuthentication(new CurrentUserAuthenticationToken(
                new CurrentUser(UUID.randomUUID(), "platform", Realm.MASTER, Access.MANAGE, PermissionSet.all()),
                "sg-intake-sid"));
        SecurityContextHolder.setContext(ctx);
    }

    private int pid() {
        return jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
    }

    private boolean hasBlockedPeer(int leaderPid) {
        return firstBlockedPeer(leaderPid).isPresent();
    }

    private Optional<Integer> firstBlockedPeer(int leaderPid) {
        var pids = jdbc.queryForList(
                "SELECT pid FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid))",
                Integer.class,
                leaderPid);
        return pids.isEmpty() ? Optional.empty() : Optional.of(pids.getFirst());
    }

    private boolean isBlockedBy(int leaderPid, int blockedPid) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT ? = ANY(pg_blocking_pids(?))", Boolean.class, leaderPid, blockedPid));
    }

    private static void awaitLatch(CountDownLatch latch) {
        try {
            if (!latch.await(15, SECONDS)) {
                throw new IllegalStateException("Timed out waiting on latch");
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new RuntimeException(ex);
        }
    }

    private static String shortSuffix() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private record LearnerSession(UUID id, String username, String sid) {}

    private record Order2Outcome(
            CompletableFuture<UUID> writerFuture,
            CompletableFuture<Void> switchFuture,
            boolean switchedBeforeCommit) {}
}
