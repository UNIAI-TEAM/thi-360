package vn.unicom.thi360.notification.push;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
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
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.attempt.notification.StudentNotificationWriter;
import vn.unicom.thi360.attempt.notification.StudentNotificationWriter.Kind;
import vn.unicom.thi360.attempt.spi.InsertedNotification;
import vn.unicom.thi360.attempt.spi.StudentNotificationListener;
import vn.unicom.thi360.identity.push.domain.PushDeviceTokens;
import vn.unicom.thi360.notification.push.application.PushChannelRegistry;
import vn.unicom.thi360.notification.push.infrastructure.PushJobStore;
import vn.unicom.thi360.notification.push.infrastructure.PushJobStore.NewPushJob;
import vn.unicom.thi360.shared.ids.Ids;
import vn.unicom.thi360.shared.push.PushChannel;
import vn.unicom.thi360.shared.security.LoginChannel;
import vn.unicom.thi360.shared.security.Realm;

@Tag("perf")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Import(PushThroughputPerfIT.PerfConfig.class)
@TestPropertySource(
        properties = {
            "thi360.push.worker.scheduling-enabled=true",
            "thi360.push.worker.poll-delay=PT0.2S",
            "spring.datasource.hikari.maximum-pool-size=12"
        })
class PushThroughputPerfIT extends AbstractIntegrationTest {

    private static final Logger log = LoggerFactory.getLogger(PushThroughputPerfIT.class);

    @TestConfiguration(proxyBeanMethods = false)
    static class PerfConfig {

        @Bean
        FakePushChannel perfIosChannel() {
            return new FakePushChannel(PushChannel.Platform.IOS);
        }

        @Bean
        FakePushChannel perfAndroidChannel() {
            return new FakePushChannel(PushChannel.Platform.ANDROID);
        }

        @Bean
        @Primary
        PushChannelRegistry perfChannelRegistry(
                FakePushChannel perfIosChannel, FakePushChannel perfAndroidChannel) {
            return PushChannelRegistry.of(Map.of(
                    PushChannel.Platform.IOS, perfIosChannel,
                    PushChannel.Platform.ANDROID, perfAndroidChannel));
        }

        @Bean
        CommitTimestampRecorder commitTimestampRecorder() {
            return new CommitTimestampRecorder();
        }
    }

    static class CommitTimestampRecorder implements StudentNotificationListener {
        final ConcurrentHashMap<UUID, Instant> committedAtByNotification = new ConcurrentHashMap<>();

        void clear() {
            committedAtByNotification.clear();
        }

        @Override
        public void onInserted(List<InsertedNotification> rows) {
            List<UUID> ids = rows.stream().map(InsertedNotification::notificationId).toList();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    Instant commitTime = Instant.now();
                    for (UUID id : ids) {
                        committedAtByNotification.putIfAbsent(id, commitTime);
                    }
                }
            });
        }
    }

    @Autowired private JdbcTemplate jdbc;
    @Autowired private StringRedisTemplate redisTemplate;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private StudentNotificationWriter notificationWriter;
    @Autowired private PushJobStore pushJobStore;
    @Autowired private FakePushChannel perfIosChannel;
    @Autowired private FakePushChannel perfAndroidChannel;
    @Autowired private CommitTimestampRecorder commitRecorder;

    private final List<UUID> createdUsers = new ArrayList<>();

    @BeforeEach
    void setUp() {
        perfIosChannel.reset();
        perfAndroidChannel.reset();
        perfIosChannel.setDelayedAccept(Duration.ofMillis(20));
        perfAndroidChannel.setDelayedAccept(Duration.ofMillis(20));
        commitRecorder.clear();
        PushJobTestSupport.deleteAllPushJobs(jdbc);
    }

    @AfterEach
    void tearDown() {
        perfIosChannel.shutdown();
        perfAndroidChannel.shutdown();
        PushJobTestSupport.deleteAllPushJobs(jdbc);
        if (!createdUsers.isEmpty()) {
            UUID[] arr = createdUsers.toArray(UUID[]::new);
            jdbc.update(con -> {
                PreparedStatement ps = con.prepareStatement("DELETE FROM attempt.student_notification WHERE user_id = ANY(?)");
                ps.setArray(1, con.createArrayOf("uuid", arr));
                return ps;
            });
            jdbc.update(con -> {
                PreparedStatement ps = con.prepareStatement("DELETE FROM identity.push_device WHERE user_id = ANY(?)");
                ps.setArray(1, con.createArrayOf("uuid", arr));
                return ps;
            });
            jdbc.update(con -> {
                PreparedStatement ps = con.prepareStatement("DELETE FROM identity.user_account WHERE id = ANY(?)");
                ps.setArray(1, con.createArrayOf("uuid", arr));
                return ps;
            });
            createdUsers.clear();
        }
    }

    @Test
    void delivers10000NotificationsAcross12000DevicesPlus500RetriesWithin60SecondsP100() {
        final int notificationCount = 10_000;
        final int deviceCount = 12_000;
        final int retryCount = 500;

        Instant seedNow = Instant.now();
        List<UUID> userIds = new ArrayList<>(notificationCount);
        List<String> sids = new ArrayList<>(notificationCount);
        for (int i = 0; i < notificationCount; i++) {
            userIds.add(Ids.newId());
            sids.add("perf-sid-" + i + "-" + UUID.randomUUID().toString().substring(0, 8));
        }
        createdUsers.addAll(userIds);

        // Bulk-insert 10,000 active student accounts
        String runTag = UUID.randomUUID().toString().replace("-", "").substring(0, 6);
        List<Integer> indices = new ArrayList<>(notificationCount);
        for (int i = 0; i < notificationCount; i++) {
            indices.add(i);
        }
        jdbc.batchUpdate(
                """
                INSERT INTO identity.user_account (
                    id, code, username, username_normalized, full_name,
                    email, email_normalized, source, status, must_change_password,
                    preferred_locale, created_at, updated_at, version
                ) VALUES (?, ?, ?, ?, ?, ?, ?, 1, 2, false, 'vi', ?, ?, 0)
                """,
                indices,
                1000,
                (ps, idx) -> {
                    UUID userId = userIds.get(idx);
                    String uniqueKey = runTag + String.format("%05d", idx);
                    String uname = "perf." + uniqueKey;
                    String email = uname + "@thi360.test";
                    Timestamp ts = Timestamp.from(seedNow);
                    ps.setObject(1, userId);
                    ps.setString(2, "PF" + uniqueKey.toUpperCase());
                    ps.setString(3, uname);
                    ps.setString(4, uname.toLowerCase());
                    ps.setString(5, "Perf " + uniqueKey);
                    ps.setString(6, email);
                    ps.setString(7, email.toLowerCase());
                    ps.setTimestamp(8, ts);
                    ps.setTimestamp(9, ts);
                });

        // Bulk-seed 10,000 live mobile sessions in Redis via pipeline
        long nowEpoch = seedNow.getEpochSecond();
        long expEpoch = seedNow.plus(Duration.ofHours(2)).getEpochSecond();
        int redisBatchSize = 1000;
        for (int start = 0; start < notificationCount; start += redisBatchSize) {
            int batchStart = start;
            int batchEnd = Math.min(start + redisBatchSize, notificationCount);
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

        // Bulk-insert 12,000 active devices (6,000 IOS + 6,000 ANDROID):
        // Users 0..9,999 each have 1 device (even=IOS, odd=ANDROID), and users 0..1,999 get a second device on the opposite platform.
        record DeviceSpec(UUID id, UUID userId, String sid, String platform, String apnsEnv) {}
        List<DeviceSpec> devices = new ArrayList<>(deviceCount);
        for (int i = 0; i < notificationCount; i++) {
            boolean ios = (i % 2 == 0);
            devices.add(new DeviceSpec(
                    Ids.newId(), userIds.get(i), sids.get(i), ios ? "IOS" : "ANDROID", ios ? "development" : null));
        }
        for (int i = 0; i < 2000; i++) {
            boolean ios = (i % 2 != 0);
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

        // Pre-seed 500 retry jobs that become due mid-run (created 3s ago, next_attempt_at = now + 2s, attempts = 1)
        Instant retryDueAt = Instant.now().plusSeconds(2);
        List<NewPushJob> retryJobs = new ArrayList<>(retryCount);
        for (int i = 0; i < retryCount; i++) {
            DeviceSpec d = devices.get(i);
            UUID retryNotifId = Ids.newId();
            jdbc.update(
                    """
                    INSERT INTO attempt.student_notification
                        (id, user_id, kind, source_key, attempt_id, announcement_id, payload, created_at)
                    VALUES (?, ?, 'ESSAY_GRADED', ?, ?, NULL, '{"examName":"Đề retry"}'::jsonb, ?)
                    """,
                    retryNotifId,
                    d.userId(),
                    "PERF_RETRY:" + retryNotifId,
                    UUID.randomUUID(),
                    Timestamp.from(seedNow));
            retryJobs.add(new NewPushJob(
                    Ids.newId(),
                    retryNotifId,
                    d.userId(),
                    null,
                    d.id(),
                    1,
                    PushChannel.Platform.valueOf(d.platform()),
                    seedNow,
                    seedNow.plus(Duration.ofHours(1)),
                    retryDueAt));
        }
        pushJobStore.insertBatch(retryJobs);
        jdbc.update(
                "UPDATE notification.push_job SET attempts = 1 WHERE next_attempt_at = ?",
                Timestamp.from(retryDueAt));

        // Insert 10,000 system bell notifications through real StudentNotificationWriter (in batches of 200 per tx)
        // -> triggers PushJobEnqueuer + CommitTimestampRecorder.afterCommit!
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        List<UUID> recordedNotifIds = new ArrayList<>(notificationCount);

        int txBatchSize = 200;
        for (int start = 0; start < notificationCount; start += txBatchSize) {
            int batchStart = start;
            int batchEnd = Math.min(start + txBatchSize, notificationCount);
            tx.executeWithoutResult(status -> {
                for (int i = batchStart; i < batchEnd; i++) {
                    UUID uid = userIds.get(i);
                    UUID attemptId = UUID.randomUUID();
                    UUID notifId = notificationWriter
                            .record(
                                    uid,
                                    Kind.ESSAY_GRADED,
                                    "PERF_GRADED:" + attemptId,
                                    attemptId,
                                    Map.of("examName", "Đề hiệu năng " + i))
                            .orElseThrow();
                    recordedNotifIds.add(notifId);
                }
            });
        }

        int expectedTotalJobs = deviceCount + retryCount;
        Awaitility.await()
                .atMost(Duration.ofSeconds(90))
                .pollInterval(Duration.ofMillis(250))
                .untilAsserted(() -> {
                    Integer accepted = jdbc.queryForObject(
                            "SELECT COUNT(*) FROM notification.push_job WHERE status = 'ACCEPTED'", Integer.class);
                    assertThat(accepted).isEqualTo(expectedTotalJobs);
                });

        assertThat(commitRecorder.committedAtByNotification).hasSize(notificationCount);

        long[] iosLatenciesMs = new long[notificationCount];
        long[] androidLatenciesMs = new long[notificationCount];
        int iosCount = 0;
        int androidCount = 0;
        long maxAllMs = 0L;

        for (UUID notifId : recordedNotifIds) {
            Instant committedAt = commitRecorder.committedAtByNotification.get(notifId);
            assertThat(committedAt).as("commit timestamp for %s", notifId).isNotNull();

            Instant firstIos = perfIosChannel.firstSeenAt(notifId);
            Instant firstAndroid = perfAndroidChannel.firstSeenAt(notifId);
            Instant firstRequest = earliest(firstIos, firstAndroid);
            assertThat(firstRequest).as("first push request for %s", notifId).isNotNull();

            long latencyMs = Math.max(0L, Duration.between(committedAt, firstRequest).toMillis());
            maxAllMs = Math.max(maxAllMs, latencyMs);
            assertThat(latencyMs)
                    .as("p100 latency <= 60s for notification %s", notifId)
                    .isLessThanOrEqualTo(60_000L);

            if (firstIos != null) {
                iosLatenciesMs[iosCount++] = Math.max(0L, Duration.between(committedAt, firstIos).toMillis());
            }
            if (firstAndroid != null) {
                androidLatenciesMs[androidCount++] =
                        Math.max(0L, Duration.between(committedAt, firstAndroid).toMillis());
            }
        }

        assertThat(iosCount).isEqualTo(6000);
        assertThat(androidCount).isEqualTo(6000);

        long[] iosSorted = Arrays.copyOf(iosLatenciesMs, iosCount);
        long[] androidSorted = Arrays.copyOf(androidLatenciesMs, androidCount);
        Arrays.sort(iosSorted);
        Arrays.sort(androidSorted);

        log.info(
                "PushThroughputPerfIT results (jobs={} notifications={} devices={} retries={}): "
                        + "IOS[n={} p50={}ms p95={}ms max={}ms] "
                        + "ANDROID[n={} p50={}ms p95={}ms max={}ms] overallP100={}ms",
                expectedTotalJobs,
                notificationCount,
                deviceCount,
                retryCount,
                iosCount,
                percentile(iosSorted, 0.50),
                percentile(iosSorted, 0.95),
                iosSorted[iosCount - 1],
                androidCount,
                percentile(androidSorted, 0.50),
                percentile(androidSorted, 0.95),
                androidSorted[androidCount - 1],
                maxAllMs);
    }

    private static Instant earliest(Instant a, Instant b) {
        if (a == null) {
            return b;
        }
        if (b == null) {
            return a;
        }
        return a.isBefore(b) ? a : b;
    }

    private static long percentile(long[] sorted, double p) {
        if (sorted.length == 0) {
            return 0L;
        }
        int idx = Math.min(sorted.length - 1, (int) Math.ceil(p * sorted.length) - 1);
        return sorted[Math.max(0, idx)];
    }
}
