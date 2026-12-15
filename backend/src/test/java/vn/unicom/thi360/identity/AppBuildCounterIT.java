package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicLong;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import vn.unicom.thi360.AbstractKeycloakIntegrationTest;
import vn.unicom.thi360.identity.api.MobileAuthController;
import vn.unicom.thi360.identity.api.MobileLoginRequest;
import vn.unicom.thi360.identity.api.MobileRefreshRequest;
import vn.unicom.thi360.identity.api.MobileTokenResponse;
import vn.unicom.thi360.identity.api.RegisterVerifyRequest;
import vn.unicom.thi360.identity.application.AppBuildCounter;
import vn.unicom.thi360.identity.application.AuthService;
import vn.unicom.thi360.identity.application.SelfRegistrationService;
import vn.unicom.thi360.identity.domain.UserAccount;
import vn.unicom.thi360.identity.domain.UserSource;
import vn.unicom.thi360.identity.domain.UserStatus;
import vn.unicom.thi360.identity.infrastructure.KeycloakIdentityClient;
import vn.unicom.thi360.identity.infrastructure.KeycloakIdentityClient.CreateUserCommand;
import vn.unicom.thi360.identity.infrastructure.UserAccountRepository;
import vn.unicom.thi360.shared.appversion.AppBuild;
import vn.unicom.thi360.shared.appversion.AppBuildHeaderParser;
import vn.unicom.thi360.shared.security.ClientIpResolver;
import vn.unicom.thi360.shared.security.RateLimitFilter;
import vn.unicom.thi360.shared.testapi.MutableClock;

@ExtendWith(OutputCaptureExtension.class)
@Import(AppBuildCounterIT.TestClockConfig.class)
class AppBuildCounterIT extends AbstractKeycloakIntegrationTest {

    private static final String PASSWORD = "Valid@1234";
    private static final Pattern ALLOWED_REDIS_KEY = Pattern.compile(
            "^thi360:app-build:\\d{4}-\\d{2}-\\d{2}(:(android|ios|unknown):([1-9]\\d*|unknown))?$");

    record TestClockHolder(MutableClock clock) {}

    @TestConfiguration
    static class TestClockConfig {

        @Bean
        TestClockHolder appBuildTestClockHolder() {
            return new TestClockHolder(new MutableClock());
        }

        @Bean
        @Primary
        AppBuildCounter testAppBuildCounter(
                AppBuildCounter.Store store,
                TestClockHolder clockHolder) {
            return new AppBuildCounter(store, clockHolder.clock());
        }
    }

    @Autowired
    private KeycloakIdentityClient keycloakClient;

    @Autowired
    private UserAccountRepository userAccountRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private StringRedisTemplate redisTemplate;

    @Autowired
    private AppBuildCounter appBuildCounter;

    @Autowired
    private TestClockHolder appBuildTestClockHolder;

    @MockitoSpyBean
    private AppBuildCounter.Store appBuildStore;

    private SelfRegistrationSupport regSupport;
    private final List<String> usedLoginIps = new ArrayList<>();
    private final List<String> createdDates = new ArrayList<>();

    @BeforeEach
    void setUp() {
        regSupport = new SelfRegistrationSupport(mockMvc, jdbcTemplate, keycloakClient, redisTemplate, objectMapper);
        appBuildTestClockHolder.clock().reset();
    }

    @AfterEach
    void tearDown() {
        Mockito.reset(appBuildStore);
        appBuildTestClockHolder.clock().reset();
        regSupport.cleanup();
        for (String ip : usedLoginIps) {
            redisTemplate.delete(RateLimitFilter.KEY_PREFIX + ip);
        }
        usedLoginIps.clear();
        for (String day : createdDates) {
            Set<String> keys = redisTemplate.keys(AppBuildCounter.KEY_PREFIX + day + "*");
            if (keys != null && !keys.isEmpty()) {
                redisTemplate.delete(keys);
            }
        }
        createdDates.clear();
    }

    @Test
    void stalledRedisDoesNotBlockMobileSessionEndpoints() throws Exception {
        setVietnamTime("2031-05-01", "10:00:00");
        String suffix = SelfRegistrationSupport.suffix();
        UserAccount existing = createStudent("cnt.stall." + suffix);

        PendingRegistrationData pending = startPendingRegistration("cnt.regstall." + suffix);

        ExecutorService caller = Executors.newSingleThreadExecutor();
        try {
            JsonNode loginBody = assertDoesNotWaitForStalledStore(caller, "mobileLogin", () -> mockMvc.perform(
                    withValidAndroidHeaders(post("/api/v1/auth/mobile/login")
                            .header(ClientIpResolver.X_FORWARDED_FOR, nextLoginIp())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(json(Map.of("identifier", existing.getUsername(), "password", PASSWORD)))))
                    .andExpect(status().isOk())
                    .andReturn());
            String refreshToken = loginBody.path("refreshToken").asText();
            assertThat(refreshToken).isNotBlank();

            assertDoesNotWaitForStalledStore(caller, "mobileRefresh", () -> mockMvc.perform(
                    withValidAndroidHeaders(post("/api/v1/auth/mobile/refresh")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(json(Map.of("refreshToken", refreshToken)))))
                    .andExpect(status().isOk())
                    .andReturn());

            assertDoesNotWaitForStalledStore(caller, "mobileVerifyRegistration", () -> mockMvc.perform(
                    withValidAndroidHeaders(post("/api/v1/auth/mobile/register/verify")
                            .header(ClientIpResolver.X_FORWARDED_FOR, SelfRegistrationSupport.freshIp())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(json(Map.of(
                                    "registrationId", pending.registrationId(),
                                    "code", pending.otp())))))
                    .andExpect(status().isCreated())
                    .andReturn());
        } finally {
            caller.shutdownNow();
        }
    }

    @Test
    void recountingDoesNotExtendKeyTtl() throws Exception {
        String day = "2031-05-02";
        setVietnamTime(day, "09:30:00");
        UserAccount student = createStudent("cnt.ttl." + SelfRegistrationSupport.suffix());

        CountDownLatch firstWrite = latchNextStoreCalls(1);
        MvcResult loginRes = mockMvc.perform(withValidAndroidHeaders(post("/api/v1/auth/mobile/login")
                        .header(ClientIpResolver.X_FORWARDED_FOR, nextLoginIp())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("identifier", student.getUsername(), "password", PASSWORD)))))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(firstWrite.await(5, TimeUnit.SECONDS)).isTrue();

        String dayKey = AppBuildCounter.KEY_PREFIX + day;
        String hllKey = dayKey + ":android:26121501";
        Long initialDayTtl = redisTemplate.getExpire(dayKey, TimeUnit.SECONDS);
        Long initialHllTtl = redisTemplate.getExpire(hllKey, TimeUnit.SECONDS);
        long expectedDayPlus90Ttl = AppBuildCounter.RETENTION_SECONDS
                - Duration.ofHours(9).plusMinutes(30).toSeconds();
        assertThat(initialDayTtl)
                .as("initial day key TTL must expire at day + 90 days (00:00+07:00), not now + 90 days")
                .isNotNull()
                .isBetween(expectedDayPlus90Ttl - 60L, expectedDayPlus90Ttl);
        assertThat(initialHllTtl)
                .as("initial HLL key TTL must expire at day + 90 days (00:00+07:00), not now + 90 days")
                .isNotNull()
                .isBetween(expectedDayPlus90Ttl - 60L, expectedDayPlus90Ttl);

        long shortenedSeconds = 3600L;
        redisTemplate.expire(dayKey, Duration.ofSeconds(shortenedSeconds));
        redisTemplate.expire(hllKey, Duration.ofSeconds(shortenedSeconds));

        String refreshToken = objectMapper.readTree(
                loginRes.getResponse().getContentAsString(StandardCharsets.UTF_8)).path("refreshToken").asText();
        CountDownLatch secondWrite = latchNextStoreCalls(1);
        mockMvc.perform(withValidAndroidHeaders(post("/api/v1/auth/mobile/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("refreshToken", refreshToken)))))
                .andExpect(status().isOk());
        assertThat(secondWrite.await(5, TimeUnit.SECONDS)).isTrue();

        Long afterDayTtl = redisTemplate.getExpire(dayKey, TimeUnit.SECONDS);
        Long afterHllTtl = redisTemplate.getExpire(hllKey, TimeUnit.SECONDS);
        assertThat(afterDayTtl)
                .as("day set key TTL must not be extended on subsequent counts")
                .isNotNull()
                .isPositive()
                .isLessThanOrEqualTo(shortenedSeconds);
        assertThat(afterHllTtl)
                .as("HLL key TTL must not be extended on subsequent counts")
                .isNotNull()
                .isPositive()
                .isLessThanOrEqualTo(shortenedSeconds);
    }

    @Test
    void redisErrorDoesNotBreakMobileSessionEndpoints(CapturedOutput output) throws Exception {
        setVietnamTime("2031-05-03", "10:00:00");
        String suffix = SelfRegistrationSupport.suffix();
        UserAccount existing = createStudent("cnt.err." + suffix);
        PendingRegistrationData pending = startPendingRegistration("cnt.regerr." + suffix);

        CountDownLatch failedCalls = new CountDownLatch(3);
        doAnswer(inv -> {
            failedCalls.countDown();
            throw new RedisConnectionFailureException("simulated counter redis failure");
        }).when(appBuildStore).record(any(), any(), any(), any(), anyLong());

        MvcResult loginRes = mockMvc.perform(withValidAndroidHeaders(post("/api/v1/auth/mobile/login")
                        .header(ClientIpResolver.X_FORWARDED_FOR, nextLoginIp())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("identifier", existing.getUsername(), "password", PASSWORD)))))
                .andExpect(status().isOk())
                .andReturn();
        String refreshToken = objectMapper.readTree(
                loginRes.getResponse().getContentAsString(StandardCharsets.UTF_8)).path("refreshToken").asText();

        mockMvc.perform(withValidAndroidHeaders(post("/api/v1/auth/mobile/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("refreshToken", refreshToken)))))
                .andExpect(status().isOk());

        mockMvc.perform(withValidAndroidHeaders(post("/api/v1/auth/mobile/register/verify")
                        .header(ClientIpResolver.X_FORWARDED_FOR, SelfRegistrationSupport.freshIp())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "registrationId", pending.registrationId(),
                                "code", pending.otp())))))
                .andExpect(status().isCreated());

        assertThat(failedCalls.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(output.getOut() + output.getErr())
                .as("counter failure logs must never include userId")
                .doesNotContain(existing.getId().toString());
    }

    @Test
    void missingInvalidOrDuplicateHeadersFallIntoUnknownWithoutBreakingSessions() throws Exception {
        String day = "2031-05-04";
        setVietnamTime(day, "11:00:00");
        String suffix = SelfRegistrationSupport.suffix();
        UserAccount s1 = createStudent("cnt.hdr1." + suffix);
        UserAccount s2 = createStudent("cnt.hdr2." + suffix);
        UserAccount s3 = createStudent("cnt.hdr3." + suffix);
        PendingRegistrationData pending = startPendingRegistration("cnt.hdrreg." + suffix);

        List<HeaderVariant> variants = List.of(
                new HeaderVariant(null, List.of("26121501"), List.of("1.0.2")),
                new HeaderVariant(List.of("WEB"), List.of("26121501"), List.of("1.0.2")),
                new HeaderVariant(List.of("ANDROID", "IOS"), List.of("26121501"), List.of("1.0.2")),
                new HeaderVariant(List.of("ANDROID"), null, List.of("1.0.2")),
                new HeaderVariant(List.of("ANDROID"), List.of("not-a-number"), List.of("1.0.2")),
                new HeaderVariant(List.of("ANDROID"), List.of("26121501", "26121502"), List.of("1.0.2")),
                new HeaderVariant(List.of("IOS"), List.of("202612151500"), null),
                new HeaderVariant(List.of("IOS"), List.of("202612151500"), List.of("1.0.2 bad space")),
                new HeaderVariant(List.of("IOS"), List.of("202612151500"), List.of("1.0.2", "1.0.3")));

        CountDownLatch writes = latchNextStoreCalls(variants.size() + 2);
        String lastRefreshToken = null;
        for (int i = 0; i < variants.size(); i++) {
            HeaderVariant v = variants.get(i);
            UserAccount account = (i % 3 == 0) ? s1 : (i % 3 == 1 ? s2 : s3);
            MockHttpServletRequestBuilder req = post("/api/v1/auth/mobile/login")
                    .header(ClientIpResolver.X_FORWARDED_FOR, nextLoginIp())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(json(Map.of("identifier", account.getUsername(), "password", PASSWORD)));
            applyHeaders(req, v);
            MvcResult res = mockMvc.perform(req).andExpect(status().isOk()).andReturn();
            JsonNode body = objectMapper.readTree(res.getResponse().getContentAsString(StandardCharsets.UTF_8));
            assertThat(body.path("accessToken").asText()).isNotBlank();
            assertThat(body.path("refreshToken").asText()).isNotBlank();
            lastRefreshToken = body.path("refreshToken").asText();
        }

        MockHttpServletRequestBuilder refreshReq = post("/api/v1/auth/mobile/refresh")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json(Map.of("refreshToken", lastRefreshToken)));
        applyHeaders(refreshReq, variants.get(4));
        mockMvc.perform(refreshReq).andExpect(status().isOk());

        MockHttpServletRequestBuilder verifyReq = post("/api/v1/auth/mobile/register/verify")
                .header(ClientIpResolver.X_FORWARDED_FOR, SelfRegistrationSupport.freshIp())
                .contentType(MediaType.APPLICATION_JSON)
                .content(json(Map.of("registrationId", pending.registrationId(), "code", pending.otp())));
        applyHeaders(verifyReq, variants.get(0));
        mockMvc.perform(verifyReq).andExpect(status().isCreated());

        assertThat(writes.await(5, TimeUnit.SECONDS)).isTrue();

        String dayKey = AppBuildCounter.KEY_PREFIX + day;
        Set<String> members = redisTemplate.opsForSet().members(dayKey);
        assertThat(members)
                .containsExactlyInAnyOrder("unknown:unknown", "android:unknown", "ios:unknown");
        assertThat(redisTemplate.opsForHyperLogLog().size(dayKey + ":unknown:unknown")).isGreaterThanOrEqualTo(3L);
        assertThat(redisTemplate.opsForHyperLogLog().size(dayKey + ":android:unknown")).isEqualTo(3L);
        assertThat(redisTemplate.opsForHyperLogLog().size(dayKey + ":ios:unknown")).isEqualTo(3L);
    }

    @Test
    void deduplicatesPerStudentPerDayIgnoresFailuresAndUsesVietnamMidnight() throws Exception {
        String dayBefore = "2031-05-05";
        String dayAfter = "2031-05-06";
        String dayFailed = "2031-05-07";

        String suffix = SelfRegistrationSupport.suffix();
        UserAccount student = createStudent("cnt.dedup." + suffix);

        setVietnamTime(dayBefore, "23:59:50");
        CountDownLatch dayBeforeWrites = latchNextStoreCalls(3);
        MvcResult login1 = mockMvc.perform(withValidAndroidHeaders(post("/api/v1/auth/mobile/login")
                        .header(ClientIpResolver.X_FORWARDED_FOR, nextLoginIp())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("identifier", student.getUsername(), "password", PASSWORD)))))
                .andExpect(status().isOk())
                .andReturn();
        String refreshToken = objectMapper.readTree(
                login1.getResponse().getContentAsString(StandardCharsets.UTF_8)).path("refreshToken").asText();

        mockMvc.perform(withValidAndroidHeaders(post("/api/v1/auth/mobile/login")
                        .header(ClientIpResolver.X_FORWARDED_FOR, nextLoginIp())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("identifier", student.getUsername(), "password", PASSWORD)))))
                .andExpect(status().isOk());

        mockMvc.perform(withValidAndroidHeaders(post("/api/v1/auth/mobile/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("refreshToken", refreshToken)))))
                .andExpect(status().isOk());
        assertThat(dayBeforeWrites.await(5, TimeUnit.SECONDS)).isTrue();

        assertThat(redisTemplate.opsForHyperLogLog().size(AppBuildCounter.KEY_PREFIX + dayBefore + ":android:26121501"))
                .isEqualTo(1L);

        setVietnamTime(dayAfter, "00:00:05");
        CountDownLatch dayAfterWrite = latchNextStoreCalls(1);
        mockMvc.perform(withValidAndroidHeaders(post("/api/v1/auth/mobile/login")
                        .header(ClientIpResolver.X_FORWARDED_FOR, nextLoginIp())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("identifier", student.getUsername(), "password", PASSWORD)))))
                .andExpect(status().isOk());
        assertThat(dayAfterWrite.await(5, TimeUnit.SECONDS)).isTrue();

        assertThat(redisTemplate.opsForHyperLogLog().size(AppBuildCounter.KEY_PREFIX + dayAfter + ":android:26121501"))
                .isEqualTo(1L);

        setVietnamTime(dayFailed, "12:00:00");
        AtomicInteger unexpectedCalls = new AtomicInteger();
        doAnswer(inv -> {
            unexpectedCalls.incrementAndGet();
            return inv.callRealMethod();
        }).when(appBuildStore).record(any(), any(), any(), any(), anyLong());

        mockMvc.perform(withValidAndroidHeaders(post("/api/v1/auth/mobile/login")
                        .header(ClientIpResolver.X_FORWARDED_FOR, nextLoginIp())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("identifier", student.getUsername(), "password", "Wrong@9999")))))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(withValidAndroidHeaders(post("/api/v1/auth/mobile/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("refreshToken", "invalid.refresh.token")))))
                .andExpect(status().isUnauthorized());

        PendingRegistrationData failedReg = startPendingRegistration("cnt.badotp." + suffix);
        String wrongOtp = "000000".equals(failedReg.otp()) ? "999999" : "000000";
        mockMvc.perform(withValidAndroidHeaders(post("/api/v1/auth/mobile/register/verify")
                        .header(ClientIpResolver.X_FORWARDED_FOR, SelfRegistrationSupport.freshIp())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("registrationId", failedReg.registrationId(), "code", wrongOtp)))))
                .andExpect(status().isUnprocessableEntity());

        assertThat(unexpectedCalls.get()).isZero();
        assertThat(redisTemplate.keys(AppBuildCounter.KEY_PREFIX + dayFailed + "*")).isEmpty();
    }

    @Test
    void keysContainOnlyDatePlatformBuildAndCapAt200BuildsPerPlatform() throws Exception {
        String day = "2031-05-08";
        setVietnamTime(day, "14:00:00");
        UUID trackedUserId = UUID.randomUUID();

        CountDownLatch writes = latchNextStoreCalls(201);
        for (int i = 1; i <= 201; i++) {
            appBuildCounter.record(trackedUserId, AppBuild.of(AppBuild.Platform.ANDROID, 1000L + i));
        }
        assertThat(writes.await(10, TimeUnit.SECONDS)).isTrue();

        String dayKey = AppBuildCounter.KEY_PREFIX + day;
        Set<String> members = redisTemplate.opsForSet().members(dayKey);
        assertThat(members).isNotNull().hasSize(201);
        assertThat(members).contains("android:unknown");
        assertThat(members.stream().filter(m -> m.startsWith("android:") && !m.equals("android:unknown")).count())
                .isEqualTo(200L);
        assertThat(redisTemplate.opsForHyperLogLog().size(dayKey + ":android:unknown")).isEqualTo(1L);

        Set<String> allKeys = redisTemplate.keys(AppBuildCounter.KEY_PREFIX + day + "*");
        assertThat(allKeys).isNotNull().isNotEmpty();
        for (String key : allKeys) {
            assertThat(key).matches(ALLOWED_REDIS_KEY);
            assertThat(key).doesNotContain(trackedUserId.toString());
            Long ttl = redisTemplate.getExpire(key, TimeUnit.SECONDS);
            assertThat(ttl).isNotNull().isPositive().isLessThanOrEqualTo(AppBuildCounter.RETENTION_SECONDS);
        }
    }

    @Test
    void fullQueueDropsCountWithoutThrowingOrLoggingUserId(CapturedOutput output) throws Exception {
        CountDownLatch blocker = new CountDownLatch(1);
        CountDownLatch workerStarted = new CountDownLatch(1);
        var tinyPool = new java.util.concurrent.ThreadPoolExecutor(
                1,
                1,
                0L,
                TimeUnit.MILLISECONDS,
                new java.util.concurrent.ArrayBlockingQueue<>(1),
                new java.util.concurrent.ThreadPoolExecutor.AbortPolicy());
        AppBuildCounter tinyCounter = new AppBuildCounter(
                (day, platform, build, userId, ttl) -> {
                    workerStarted.countDown();
                    try {
                        blocker.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                    }
                },
                appBuildTestClockHolder.clock(),
                tinyPool);
        UUID droppedUserId = UUID.randomUUID();
        try {
            tinyCounter.record(UUID.randomUUID(), AppBuild.of(AppBuild.Platform.ANDROID, 100L));
            assertThat(workerStarted.await(5, TimeUnit.SECONDS)).isTrue();
            tinyCounter.record(UUID.randomUUID(), AppBuild.of(AppBuild.Platform.ANDROID, 101L));
            tinyCounter.record(droppedUserId, AppBuild.of(AppBuild.Platform.ANDROID, 102L));
        } finally {
            blocker.countDown();
            tinyPool.shutdownNow();
        }
        assertThat(output.getOut() + output.getErr())
                .as("queue-full log must not contain userId")
                .doesNotContain(droppedUserId.toString());
    }

    @Test
    void headerReadAndCounterFailuresNeverBreakMobileSessionEndpoints(CapturedOutput output) throws Exception {
        setVietnamTime("2031-05-09", "10:00:00");
        String suffix = SelfRegistrationSupport.suffix();
        UserAccount existing = createStudent("cnt.hdrerr." + suffix);
        PendingRegistrationData pending = startPendingRegistration("cnt.reghdrerr." + suffix);

        String[] refreshTokenHolder = new String[1];
        assertThatCode(() -> {
                    MvcResult loginRes = mockMvc.perform(withThrowingAppBuildHeader(
                                    post("/api/v1/auth/mobile/login")
                                            .header(ClientIpResolver.X_FORWARDED_FOR, nextLoginIp())
                                            .contentType(MediaType.APPLICATION_JSON)
                                            .content(json(Map.of(
                                                    "identifier", existing.getUsername(),
                                                    "password", PASSWORD))),
                                    AppBuildHeaderParser.PLATFORM_HEADER))
                            .andExpect(status().isOk())
                            .andReturn();
                    refreshTokenHolder[0] = objectMapper.readTree(
                                    loginRes.getResponse().getContentAsString(StandardCharsets.UTF_8))
                            .path("refreshToken")
                            .asText();
                })
                .as("mobileLogin must succeed even when reading app build headers throws")
                .doesNotThrowAnyException();

        assertThat(refreshTokenHolder[0]).isNotBlank();

        assertThatCode(() -> mockMvc.perform(withThrowingAppBuildHeader(
                                post("/api/v1/auth/mobile/refresh")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(json(Map.of("refreshToken", refreshTokenHolder[0]))),
                                AppBuildHeaderParser.PLATFORM_HEADER))
                        .andExpect(status().isOk()))
                .as("mobileRefresh must succeed even when reading app build headers throws")
                .doesNotThrowAnyException();

        assertThatCode(() -> mockMvc.perform(withThrowingAppBuildHeader(
                                post("/api/v1/auth/mobile/register/verify")
                                        .header(ClientIpResolver.X_FORWARDED_FOR, SelfRegistrationSupport.freshIp())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(json(Map.of(
                                                "registrationId", pending.registrationId(),
                                                "code", pending.otp()))),
                                AppBuildHeaderParser.PLATFORM_HEADER))
                        .andExpect(status().isCreated()))
                .as("mobileVerifyRegistration must succeed even when reading app build headers throws")
                .doesNotThrowAnyException();

        UUID sensitiveUserId = UUID.randomUUID();
        ExecutorService throwingExecutor = new AbstractExecutorService() {
            @Override
            public void shutdown() {}

            @Override
            public List<Runnable> shutdownNow() {
                return List.of();
            }

            @Override
            public boolean isShutdown() {
                return false;
            }

            @Override
            public boolean isTerminated() {
                return false;
            }

            @Override
            public boolean awaitTermination(long timeout, TimeUnit unit) {
                return true;
            }

            @Override
            public void execute(Runnable command) {
                throw new IllegalStateException("unexpected executor error for " + sensitiveUserId);
            }
        };
        AppBuildCounter brokenCounter = new AppBuildCounter(
                (day, platform, build, userId, ttl) -> {},
                appBuildTestClockHolder.clock(),
                throwingExecutor);
        assertThatCode(() -> brokenCounter.record(sensitiveUserId, AppBuild.of(AppBuild.Platform.ANDROID, 100L)))
                .as("AppBuildCounter.record must swallow unexpected RuntimeException from executor")
                .doesNotThrowAnyException();

        AuthService mockAuthService = mock(AuthService.class);
        SelfRegistrationService mockSelfRegService = mock(SelfRegistrationService.class);
        AppBuildCounter throwingCounter = mock(AppBuildCounter.class);
        AuthService.MobileLoginResult fakeResult =
                new AuthService.MobileLoginResult(sensitiveUserId, "acc", "ref", 900, 3600, false);
        when(mockAuthService.loginMobile(any(), any(), any())).thenReturn(fakeResult);
        when(mockAuthService.refreshMobile(any())).thenReturn(fakeResult);
        when(mockSelfRegService.verifyAndRegisterMobile(any(), any())).thenReturn(fakeResult);
        doThrow(new IllegalStateException("counter boom for " + sensitiveUserId))
                .when(throwingCounter)
                .record(any(), any());
        MobileAuthController controller =
                new MobileAuthController(mockAuthService, mockSelfRegService, throwingCounter);

        MockHttpServletRequest req = new MockHttpServletRequest();
        assertThatCode(() -> {
                    MobileTokenResponse loginResp =
                            controller.login(new MobileLoginRequest("u", "p"), req);
                    MobileTokenResponse refreshResp =
                            controller.refresh(new MobileRefreshRequest("ref"), req);
                    MobileTokenResponse verifyResp = controller.verifyRegistration(
                            new RegisterVerifyRequest(UUID.randomUUID(), "123456"), req);
                    assertThat(loginResp.accessToken()).isEqualTo("acc");
                    assertThat(refreshResp.accessToken()).isEqualTo("acc");
                    assertThat(verifyResp.accessToken()).isEqualTo("acc");
                })
                .as("MobileAuthController must still return tokens when AppBuildCounter throws")
                .doesNotThrowAnyException();

        String logs = output.getOut() + output.getErr();
        assertThat(logs)
                .as("counter failure logs must never include userId")
                .doesNotContain(existing.getId().toString())
                .doesNotContain(sensitiveUserId.toString());
    }

    @Test
    void computesTtlRelativeToVietnamDayBoundaryAcrossTimestamps() {
        ExecutorService directExecutor = new AbstractExecutorService() {
            @Override
            public void shutdown() {}

            @Override
            public List<Runnable> shutdownNow() {
                return List.of();
            }

            @Override
            public boolean isShutdown() {
                return false;
            }

            @Override
            public boolean isTerminated() {
                return false;
            }

            @Override
            public boolean awaitTermination(long timeout, TimeUnit unit) {
                return true;
            }

            @Override
            public void execute(Runnable command) {
                command.run();
            }
        };

        assertTtlAt("2031-05-10T00:00:00+07:00", AppBuildCounter.RETENTION_SECONDS, directExecutor);
        assertTtlAt(
                "2031-05-10T09:30:00+07:00",
                AppBuildCounter.RETENTION_SECONDS - Duration.ofHours(9).plusMinutes(30).toSeconds(),
                directExecutor);
        assertTtlAt(
                "2031-05-10T23:59:59+07:00",
                AppBuildCounter.RETENTION_SECONDS - Duration.ofHours(23).plusMinutes(59).plusSeconds(59).toSeconds(),
                directExecutor);
    }

    private void assertTtlAt(String isoVietnamTime, long expectedSeconds, ExecutorService executor) {
        AtomicLong capturedTtl = new AtomicLong(-1L);
        Clock fixedClock = Clock.fixed(Instant.parse(isoVietnamTime), AppBuildCounter.VIETNAM_ZONE);
        AppBuildCounter counter = new AppBuildCounter(
                (day, platform, build, userId, ttlSeconds) -> capturedTtl.set(ttlSeconds),
                fixedClock,
                executor);
        counter.record(UUID.randomUUID(), AppBuild.of(AppBuild.Platform.ANDROID, 100L));
        assertThat(capturedTtl.get())
                .as("TTL at %s must equal remaining seconds until day + 90 days", isoVietnamTime)
                .isEqualTo(expectedSeconds);
    }

    private JsonNode assertDoesNotWaitForStalledStore(
            ExecutorService caller, String label, ThrowingMvcCall call) throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        doAnswer(inv -> {
            entered.countDown();
            release.await(10, TimeUnit.SECONDS);
            return inv.callRealMethod();
        }).when(appBuildStore).record(any(), any(), any(), any(), anyLong());

        Future<MvcResult> future = caller.submit(call::execute);
        boolean completedWhileRedisStalled = false;
        MvcResult result = null;
        try {
            assertThat(entered.await(5, TimeUnit.SECONDS))
                    .as("%s must invoke AppBuildCounter.Store", label)
                    .isTrue();
            try {
                result = future.get(500, TimeUnit.MILLISECONDS);
                completedWhileRedisStalled = true;
            } catch (TimeoutException ignored) {
                completedWhileRedisStalled = false;
            }
        } finally {
            release.countDown();
            if (result == null) {
                result = future.get(15, TimeUnit.SECONDS);
            }
        }
        assertThat(completedWhileRedisStalled)
                .as("%s must return session without waiting for stalled counter Redis call", label)
                .isTrue();
        return objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private CountDownLatch latchNextStoreCalls(int expectedCalls) {
        CountDownLatch latch = new CountDownLatch(expectedCalls);
        doAnswer(inv -> {
            try {
                return inv.callRealMethod();
            } finally {
                latch.countDown();
            }
        }).when(appBuildStore).record(any(), any(), any(), any(), anyLong());
        return latch;
    }

    private void setVietnamTime(String date, String time) {
        createdDates.add(date);
        Instant instant = Instant.parse(date + "T" + time + "+07:00");
        appBuildTestClockHolder.clock().setAt(instant);
    }

    private static MockHttpServletRequestBuilder withValidAndroidHeaders(MockHttpServletRequestBuilder builder) {
        return builder
                .header(AppBuildHeaderParser.PLATFORM_HEADER, "ANDROID")
                .header(AppBuildHeaderParser.BUILD_HEADER, "26121501")
                .header(AppBuildHeaderParser.VERSION_HEADER, "1.0.2");
    }

    private static RequestBuilder withThrowingAppBuildHeader(
            MockHttpServletRequestBuilder delegate, String headerName) {
        return servletContext -> {
            MockHttpServletRequest built = delegate.buildRequest(servletContext);
            MockHttpServletRequest throwing =
                    new MockHttpServletRequest(servletContext, built.getMethod(), built.getRequestURI()) {
                        @Override
                        public Enumeration<String> getHeaders(String name) {
                            if (headerName.equalsIgnoreCase(name)) {
                                throw new IllegalStateException("simulated header read failure");
                            }
                            return super.getHeaders(name);
                        }
                    };
            throwing.setRemoteAddr(built.getRemoteAddr());
            throwing.setContentType(built.getContentType());
            throwing.setContent(built.getContentAsByteArray());
            throwing.setCharacterEncoding(built.getCharacterEncoding());
            Collections.list(built.getHeaderNames()).forEach(h ->
                    Collections.list(built.getHeaders(h)).forEach(v -> throwing.addHeader(h, v)));
            return throwing;
        };
    }

    private static void applyHeaders(MockHttpServletRequestBuilder req, HeaderVariant v) {
        if (v.platforms() != null) {
            for (String p : v.platforms()) {
                req.header(AppBuildHeaderParser.PLATFORM_HEADER, p);
            }
        }
        if (v.builds() != null) {
            for (String b : v.builds()) {
                req.header(AppBuildHeaderParser.BUILD_HEADER, b);
            }
        }
        if (v.versions() != null) {
            for (String ver : v.versions()) {
                req.header(AppBuildHeaderParser.VERSION_HEADER, ver);
            }
        }
    }

    private UserAccount createStudent(String username) {
        String email = username + "@thi360.vn";
        regSupport.track(username, email);
        UUID userId = keycloakClient.createUser(new CreateUserCommand(
                username, email, "Học Viên", "Test", PASSWORD, true, false, true));
        Long seq = jdbcTemplate.queryForObject("SELECT nextval('identity.user_code_seq')", Long.class);
        UserAccount account = new UserAccount(
                userId,
                String.format("U%06d", seq),
                username,
                "Học Viên Test",
                email,
                null,
                UserSource.ADMIN_CREATED,
                UserStatus.ACTIVE,
                false,
                Instant.now(),
                userId);
        return userAccountRepository.save(account);
    }

    private PendingRegistrationData startPendingRegistration(String username) throws Exception {
        String email = username + "@thi360.vn";
        MvcResult startRes = regSupport.startRegistration(
                        regSupport.body(username, email), SelfRegistrationSupport.freshIp())
                .andExpect(status().isOk())
                .andReturn();
        UUID registrationId = UUID.fromString(objectMapper.readTree(
                startRes.getResponse().getContentAsString(StandardCharsets.UTF_8)).path("registrationId").asText());
        String otp = regSupport.latestVerifyCode(email);
        return new PendingRegistrationData(registrationId, otp);
    }

    private String nextLoginIp() {
        String ip = "203.0.113." + (10 + usedLoginIps.size());
        usedLoginIps.add(ip);
        return ip;
    }

    private String json(Object value) throws Exception {
        return objectMapper.writeValueAsString(value);
    }

    private record PendingRegistrationData(UUID registrationId, String otp) {}

    private record HeaderVariant(
            List<String> platforms,
            List<String> builds,
            List<String> versions) {}

    @FunctionalInterface
    private interface ThrowingMvcCall {
        MvcResult execute() throws Exception;
    }
}
