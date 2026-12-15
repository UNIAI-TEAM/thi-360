package vn.unicom.thi360.notification.announcement.dispatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.attempt.spi.InsertedNotification;
import vn.unicom.thi360.attempt.spi.StudentNotificationListener;
import vn.unicom.thi360.identity.push.PushDeviceTestSupport;
import vn.unicom.thi360.identity.push.domain.PushDeviceTokens;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.notification.announcement.AnnouncementTestSupport;
import vn.unicom.thi360.notification.push.FakePushChannel;
import vn.unicom.thi360.notification.push.PushJobTestSupport;
import vn.unicom.thi360.notification.push.application.PushChannelRegistry;
import vn.unicom.thi360.shared.ids.Ids;
import vn.unicom.thi360.shared.push.PushChannel;
import vn.unicom.thi360.shared.security.LoginChannel;
import vn.unicom.thi360.shared.security.Realm;

@Tag("perf")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Import(AnnouncementFanOutPerfIT.PerfConfig.class)
@TestPropertySource(
        properties = {
            "thi360.announcement.scheduling-enabled=true",
            "thi360.announcement.poll-delay=PT0.5S",
            "thi360.push.worker.scheduling-enabled=true",
            "thi360.push.worker.poll-delay=PT0.2S",
            "spring.datasource.hikari.maximum-pool-size=12"
        })
class AnnouncementFanOutPerfIT extends AbstractIntegrationTest {

    private static final Logger log = LoggerFactory.getLogger(AnnouncementFanOutPerfIT.class);

    @TestConfiguration(proxyBeanMethods = false)
    static class PerfConfig {

        @Bean
        FakePushChannel perfAnnouncementIosChannel() {
            return new FakePushChannel(PushChannel.Platform.IOS);
        }

        @Bean
        FakePushChannel perfAnnouncementAndroidChannel() {
            return new FakePushChannel(PushChannel.Platform.ANDROID);
        }

        @Bean
        @Primary
        PushChannelRegistry perfAnnouncementChannelRegistry(
                FakePushChannel perfAnnouncementIosChannel,
                FakePushChannel perfAnnouncementAndroidChannel) {
            return PushChannelRegistry.of(Map.of(
                    PushChannel.Platform.IOS, perfAnnouncementIosChannel,
                    PushChannel.Platform.ANDROID, perfAnnouncementAndroidChannel));
        }

        @Bean
        AnnouncementCommitRecorder announcementCommitRecorder() {
            return new AnnouncementCommitRecorder();
        }
    }

    static class AnnouncementCommitRecorder implements StudentNotificationListener {

        final ConcurrentHashMap<UUID, Instant> committedAtByNotification = new ConcurrentHashMap<>();
        final ConcurrentHashMap<UUID, UUID> announcementByNotification = new ConcurrentHashMap<>();

        void clear() {
            committedAtByNotification.clear();
            announcementByNotification.clear();
        }

        @Override
        public void onInserted(List<InsertedNotification> rows) {
            List<InsertedNotification> announcementRows = rows.stream()
                    .filter(r -> r.announcementId() != null)
                    .toList();
            if (announcementRows.isEmpty()) {
                return;
            }
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    Instant commitTime = Instant.now();
                    for (InsertedNotification row : announcementRows) {
                        committedAtByNotification.putIfAbsent(row.notificationId(), commitTime);
                        announcementByNotification.putIfAbsent(row.notificationId(), row.announcementId());
                    }
                }
            });
        }
    }

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private StringRedisTemplate redisTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private FakePushChannel perfAnnouncementIosChannel;

    @Autowired
    private FakePushChannel perfAnnouncementAndroidChannel;

    @Autowired
    private AnnouncementCommitRecorder commitRecorder;

    private final List<UUID> createdAnnouncements = new ArrayList<>();
    private final List<UUID> createdUsers = new ArrayList<>();
    private final List<String> createdSids = new ArrayList<>();

    @BeforeEach
    void setUp() {
        perfAnnouncementIosChannel.reset();
        perfAnnouncementAndroidChannel.reset();
        perfAnnouncementIosChannel.setDelayedAccept(Duration.ofMillis(20));
        perfAnnouncementAndroidChannel.setDelayedAccept(Duration.ofMillis(20));
        commitRecorder.clear();
        PushJobTestSupport.deleteAllPushJobs(jdbc);
    }

    @AfterEach
    void tearDown() {
        perfAnnouncementIosChannel.shutdown();
        perfAnnouncementAndroidChannel.shutdown();
        PushJobTestSupport.deleteAllPushJobs(jdbc);
        for (UUID id : new ArrayList<>(createdAnnouncements)) {
            jdbc.update("DELETE FROM attempt.student_notification WHERE announcement_id = ?", id);
        }
        AnnouncementTestSupport.cleanupAnnouncements(jdbc, createdAnnouncements);
        createdAnnouncements.clear();
        if (!createdSids.isEmpty() || !createdUsers.isEmpty()) {
            List<String> keys = new ArrayList<>(createdSids.size() + createdUsers.size());
            for (String sid : createdSids) {
                keys.add("sess:" + sid);
            }
            for (UUID uid : createdUsers) {
                keys.add("user-sess:" + uid);
            }
            for (int i = 0; i < keys.size(); i += 1000) {
                redisTemplate.delete(keys.subList(i, Math.min(i + 1000, keys.size())));
            }
            createdSids.clear();
        }
        AnnouncementDispatchTestSupport.cleanupOrdersAndUsersBulk(jdbc, transactionManager, createdUsers);
    }

    @Test
    void overlappingNowAndScheduled10000RecipientsMeetAllLatencyAndReadabilityBudgets() throws Exception {
        final int studentCount = 10_000;
        Instant seedNow = Instant.now();

        List<UUID> userIds = AnnouncementDispatchTestSupport.bulkInsertStudents(jdbc, studentCount, "pfann", seedNow);
        createdUsers.addAll(userIds);

        List<String> usernames = jdbc.query(
                con -> {
                    var ps = con.prepareStatement(
                            "SELECT id, username FROM identity.user_account WHERE id = ANY(?)");
                    ps.setArray(1, con.createArrayOf("uuid", userIds.toArray(UUID[]::new)));
                    return ps;
                },
                (rs, rowNum) -> rs.getObject("id", UUID.class) + "|" + rs.getString("username"));
        Map<UUID, String> usernameById = new ConcurrentHashMap<>(studentCount);
        for (String entry : usernames) {
            int sep = entry.indexOf('|');
            usernameById.put(UUID.fromString(entry.substring(0, sep)), entry.substring(sep + 1));
        }

        List<String> sids = new ArrayList<>(studentCount);
        for (int i = 0; i < studentCount; i++) {
            sids.add("pfann-sid-" + i + "-" + UUID.randomUUID().toString().substring(0, 8));
        }
        createdSids.addAll(sids);

        long nowEpoch = seedNow.getEpochSecond();
        long expEpoch = seedNow.plus(Duration.ofHours(2)).getEpochSecond();
        int redisBatchSize = 1000;
        for (int start = 0; start < studentCount; start += redisBatchSize) {
            int batchStart = start;
            int batchEnd = Math.min(start + redisBatchSize, studentCount);
            redisTemplate.executePipelined((RedisCallback<Object>) connection -> {
                for (int i = batchStart; i < batchEnd; i++) {
                    String sid = sids.get(i);
                    UUID uid = userIds.get(i);
                    byte[] sessKey = ("sess:" + sid).getBytes();
                    byte[] zsetKey = ("user-sess:" + uid).getBytes();
                    connection.hashCommands().hSet(sessKey, "userId".getBytes(), uid.toString().getBytes());
                    connection.hashCommands().hSet(sessKey, "realm".getBytes(), Realm.APP.name().getBytes());
                    connection.hashCommands().hSet(sessKey, "channel".getBytes(), LoginChannel.MOBILE.name().getBytes());
                    connection.hashCommands().hSet(sessKey, "createdAt".getBytes(), String.valueOf(nowEpoch).getBytes());
                    connection.keyCommands().expire(sessKey, 7200);
                    connection.zSetCommands().zAdd(zsetKey, expEpoch, sid.getBytes());
                    connection.keyCommands().expire(zsetKey, 7200);
                }
                return null;
            });
        }

        record DeviceSpec(UUID id, UUID userId, String sid, String platform, String apnsEnv) {}
        List<DeviceSpec> devices = new ArrayList<>(studentCount);
        for (int i = 0; i < studentCount; i++) {
            boolean ios = (i % 2 == 0);
            devices.add(new DeviceSpec(
                    Ids.newId(), userIds.get(i), sids.get(i), ios ? "IOS" : "ANDROID", ios ? "development" : null));
        }

        jdbc.batchUpdate(
                """
                INSERT INTO identity.push_device (
                    id, installation_id, user_id, session_id, platform, token, token_digest,
                    apns_environment, app_locale, app_version, registration_version, client_sequence,
                    active, inactive_reason, created_at, last_seen_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'vi', '1.0.1', 1, 1, true, NULL, ?, ?, ?)
                """,
                devices,
                1000,
                (ps, d) -> {
                    String token = "test-token-" + d.id();
                    Timestamp ts = Timestamp.from(seedNow);
                    ps.setObject(1, d.id());
                    ps.setObject(2, UUID.randomUUID());
                    ps.setObject(3, d.userId());
                    ps.setString(4, d.sid());
                    ps.setString(5, d.platform());
                    ps.setString(6, token);
                    ps.setBytes(7, PushDeviceTokens.sha256(token));
                    ps.setString(8, d.apnsEnv());
                    ps.setTimestamp(9, ts);
                    ps.setTimestamp(10, ts);
                    ps.setTimestamp(11, ts);
                });

        // Announcement 1: NOW
        Instant nowCreatedAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
        UUID nowAnnId = AnnouncementDispatchTestSupport.insertAnnouncementSql(
                jdbc, "Perf NOW 10k", "Noi dung gui ngay 10000 hoc vien",
                null, null, null, null,
                "ALL_STUDENTS", null, null,
                "NOW", nowCreatedAt, studentCount, null);
        createdAnnouncements.add(nowAnnId);

        // Wait for Announcement 1 to enter SENDING, then insert Announcement 2 (SCHEDULED due ~500ms later while 1 is SENDING)
        Awaitility.await()
                .atMost(Duration.ofSeconds(30))
                .pollInterval(Duration.ofMillis(20))
                .until(() -> "SENDING".equals(AnnouncementDispatchTestSupport.readStatus(jdbc, nowAnnId)));

        Instant scheduledDueAt = Instant.now().plusMillis(500).truncatedTo(ChronoUnit.MICROS);
        UUID scheduledAnnId = AnnouncementDispatchTestSupport.insertAnnouncementSql(
                jdbc, "Perf SCHEDULED 10k", "Noi dung hen gio 10000 hoc vien",
                null, null, null, null,
                "ALL_STUDENTS", null, null,
                "SCHEDULED", scheduledDueAt, studentCount, null);
        createdAnnouncements.add(scheduledAnnId);

        // Measure 50x GET /api/v1/admin/announcements and 50x GET /api/v1/admin/announcements/{id} during SENDING
        final int adminCalls = 50;
        long[] listLatenciesMs = new long[adminCalls];
        long[] detailLatenciesMs = new long[adminCalls];
        AtomicInteger sendingObservedOnDetail = new AtomicInteger();

        for (int i = 0; i < adminCalls; i++) {
            long t0 = System.nanoTime();
            mockMvc.perform(get("/api/v1/admin/announcements")
                            .with(asUser(Permissions.ANNOUNCEMENT_VIEW))
                            .param("page", "0")
                            .param("size", "20"))
                    .andExpect(status().isOk());
            listLatenciesMs[i] = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0);

            long t1 = System.nanoTime();
            String detailBody = mockMvc.perform(get("/api/v1/admin/announcements/" + nowAnnId)
                            .with(asUser(Permissions.ANNOUNCEMENT_VIEW)))
                    .andExpect(status().isOk())
                    .andReturn()
                    .getResponse()
                    .getContentAsString();
            detailLatenciesMs[i] = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t1);
            if ("SENDING".equals(objectMapper.readTree(detailBody).path("status").asText())) {
                sendingObservedOnDetail.incrementAndGet();
            }
        }

        Arrays.sort(listLatenciesMs);
        Arrays.sort(detailLatenciesMs);
        long listP95 = percentile(listLatenciesMs, 0.95);
        long detailP95 = percentile(detailLatenciesMs, 0.95);
        assertThat(sendingObservedOnDetail.get())
                .as("admin detail queries must overlap SENDING window")
                .isGreaterThan(0);
        assertThat(listP95).as("admin list p95 <= 1000ms during SENDING").isLessThanOrEqualTo(1000L);
        assertThat(detailP95).as("admin detail p95 <= 1000ms during SENDING").isLessThanOrEqualTo(1000L);

        // Wait for BOTH announcements to finish SENT and ALL push jobs (20,000) to reach ACCEPTED
        final int expectedPushJobs = studentCount * 2;
        Awaitility.await()
                .atMost(Duration.ofSeconds(180))
                .pollInterval(Duration.ofMillis(250))
                .untilAsserted(() -> {
                    assertThat(AnnouncementDispatchTestSupport.readStatus(jdbc, nowAnnId)).isEqualTo("SENT");
                    assertThat(AnnouncementDispatchTestSupport.readStatus(jdbc, scheduledAnnId)).isEqualTo("SENT");
                    Integer accepted = jdbc.queryForObject(
                            "SELECT COUNT(*) FROM notification.push_job WHERE announcement_id IN (?, ?) AND status = 'ACCEPTED'",
                            Integer.class,
                            nowAnnId,
                            scheduledAnnId);
                    assertThat(accepted).isEqualTo(expectedPushJobs);
                });

        // Verify start timing budgets for both NOW and SCHEDULED
        Instant nowStartedAt = readTimestamp(nowAnnId, "started_at");
        Instant scheduledStartedAt = readTimestamp(scheduledAnnId, "started_at");
        long nowStartDelayMs = Duration.between(nowCreatedAt, nowStartedAt).toMillis();
        long scheduledStartDelayMs = Duration.between(scheduledDueAt, scheduledStartedAt).toMillis();

        assertThat(nowStartedAt).isAfterOrEqualTo(nowCreatedAt);
        assertThat(nowStartDelayMs).as("NOW announcement start <= 60s").isLessThanOrEqualTo(60_000L);
        assertThat(scheduledStartedAt)
                .as("SCHEDULED announcement must not start before scheduled_at")
                .isAfterOrEqualTo(scheduledDueAt);
        assertThat(scheduledStartDelayMs).as("SCHEDULED announcement start <= 60s").isLessThanOrEqualTo(60_000L);

        // Verify every notification with a target got its first push request <= 60s after commit
        List<Map<String, Object>> notifTargets = jdbc.queryForList("""
                SELECT DISTINCT pj.notification_id, pj.announcement_id, pj.platform
                FROM notification.push_job pj
                WHERE pj.announcement_id IN (?, ?)
                """, nowAnnId, scheduledAnnId);
        assertThat(notifTargets).hasSize(expectedPushJobs);

        long maxNowPushMs = 0L;
        long maxScheduledPushMs = 0L;
        long maxIosPushMs = 0L;
        long maxAndroidPushMs = 0L;

        for (Map<String, Object> row : notifTargets) {
            UUID notifId = (UUID) row.get("notification_id");
            UUID annId = (UUID) row.get("announcement_id");
            String platform = (String) row.get("platform");

            Instant committedAt = commitRecorder.committedAtByNotification.get(notifId);
            assertThat(committedAt).as("afterCommit timestamp for %s", notifId).isNotNull();

            Instant firstRequest = "IOS".equals(platform)
                    ? perfAnnouncementIosChannel.firstSeenAt(notifId)
                    : perfAnnouncementAndroidChannel.firstSeenAt(notifId);
            assertThat(firstRequest).as("first push request for %s", notifId).isNotNull();

            long latencyMs = Math.max(0L, Duration.between(committedAt, firstRequest).toMillis());
            assertThat(latencyMs)
                    .as("first push <= 60s after commit for notification %s", notifId)
                    .isLessThanOrEqualTo(60_000L);

            if (nowAnnId.equals(annId)) {
                maxNowPushMs = Math.max(maxNowPushMs, latencyMs);
            } else {
                maxScheduledPushMs = Math.max(maxScheduledPushMs, latencyMs);
            }
            if ("IOS".equals(platform)) {
                maxIosPushMs = Math.max(maxIosPushMs, latencyMs);
            } else {
                maxAndroidPushMs = Math.max(maxAndroidPushMs, latencyMs);
            }
        }

        // Verify EVERY SINGLE ONE of the 10,000 owners can read BOTH announcements via GET /me/notifications?supports=ANNOUNCEMENT within 5 minutes
        ExecutorService readerPool = Executors.newFixedThreadPool(4);
        List<Future<?>> readerFutures = new ArrayList<>(4);
        int chunkSize = studentCount / 4;
        try {
            for (int t = 0; t < 4; t++) {
                int from = t * chunkSize;
                int to = (t == 3) ? studentCount : (t + 1) * chunkSize;
                readerFutures.add(readerPool.submit(() -> {
                    for (int i = from; i < to; i++) {
                        UUID uid = userIds.get(i);
                        String uname = usernameById.get(uid);
                        String sid = sids.get(i);
                        String raw = mockMvc.perform(get("/api/v1/me/notifications")
                                        .param("supports", "ANNOUNCEMENT")
                                        .param("size", "20")
                                        .with(PushDeviceTestSupport.asMobileStudent(uid, uname, sid)))
                                .andExpect(status().isOk())
                                .andReturn()
                                .getResponse()
                                .getContentAsString();
                        JsonNode items = objectMapper.readTree(raw).path("items");
                        Set<String> titles = new java.util.HashSet<>();
                        for (JsonNode item : items) {
                            titles.add(item.path("title").asText());
                        }
                        assertThat(titles)
                                .as("owner %s must read both announcements", uid)
                                .contains("Perf NOW 10k", "Perf SCHEDULED 10k");
                    }
                    return null;
                }));
            }
            for (Future<?> f : readerFutures) {
                f.get(4, TimeUnit.MINUTES);
            }
        } finally {
            readerPool.shutdownNow();
        }

        Instant allReadableAt = Instant.now();
        long nowReadableElapsedMs = Duration.between(nowStartedAt, allReadableAt).toMillis();
        long scheduledReadableElapsedMs = Duration.between(scheduledStartedAt, allReadableAt).toMillis();
        assertThat(nowReadableElapsedMs)
                .as("all 10,000 NOW rows readable via GET /me/notifications within 5 min")
                .isLessThanOrEqualTo(300_000L);
        assertThat(scheduledReadableElapsedMs)
                .as("all 10,000 SCHEDULED rows readable via GET /me/notifications within 5 min")
                .isLessThanOrEqualTo(300_000L);

        log.info(
                "AnnouncementFanOutPerfIT results (students={} announcements=2 pushJobs={}): "
                        + "startDelayMs[NOW={} SCHEDULED={}] "
                        + "maxPushLatencyMs[NOW={} SCHEDULED={} IOS={} ANDROID={}] "
                        + "adminSending[sendingSeen={}/50 listP95={}ms listMax={}ms detailP95={}ms detailMax={}ms] "
                        + "all20kReadableElapsedMs[fromNowStart={} fromScheduledStart={}]",
                studentCount,
                expectedPushJobs,
                nowStartDelayMs,
                scheduledStartDelayMs,
                maxNowPushMs,
                maxScheduledPushMs,
                maxIosPushMs,
                maxAndroidPushMs,
                sendingObservedOnDetail.get(),
                listP95,
                listLatenciesMs[adminCalls - 1],
                detailP95,
                detailLatenciesMs[adminCalls - 1],
                nowReadableElapsedMs,
                scheduledReadableElapsedMs);
    }

    private Instant readTimestamp(UUID announcementId, String column) {
        Timestamp ts = jdbc.queryForObject(
                "SELECT " + column + " FROM notification.announcement WHERE id = ?",
                Timestamp.class,
                announcementId);
        assertThat(ts).as(column + " for " + announcementId).isNotNull();
        return ts.toInstant();
    }

    private static long percentile(long[] sorted, double p) {
        if (sorted.length == 0) {
            return 0L;
        }
        int idx = Math.min(sorted.length - 1, (int) Math.ceil(p * sorted.length) - 1);
        return sorted[Math.max(0, idx)];
    }
}
