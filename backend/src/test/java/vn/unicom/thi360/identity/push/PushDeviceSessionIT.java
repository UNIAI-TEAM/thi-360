package vn.unicom.thi360.identity.push;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jwt.JWTParser;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import vn.unicom.thi360.AbstractKeycloakIntegrationTest;
import vn.unicom.thi360.identity.infrastructure.KeycloakIdentityClient;
import vn.unicom.thi360.identity.infrastructure.RoleRepository;
import vn.unicom.thi360.identity.infrastructure.UserAccountRepository;
import vn.unicom.thi360.identity.infrastructure.UserIdentityRepository;
import vn.unicom.thi360.identity.push.PushDeviceTestSupport.DeviceRow;
import vn.unicom.thi360.identity.push.PushDeviceTestSupport.TestStudent;
import vn.unicom.thi360.identity.push.application.PushDeviceService;
import vn.unicom.thi360.identity.push.domain.PushDeviceInactiveReason;
import vn.unicom.thi360.identity.push.infrastructure.PushDeviceJdbcRepository;
import vn.unicom.thi360.identity.push.infrastructure.PushDeviceLocks;
import vn.unicom.thi360.identity.spi.Delivery;
import vn.unicom.thi360.identity.spi.Delivery.UndeliverableReason;
import vn.unicom.thi360.identity.spi.PushDeviceDirectory;
import vn.unicom.thi360.identity.spi.RegistrationRef;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.shared.security.SessionStore;
import vn.unicom.thi360.shared.security.SessionStore.SessionData;
import vn.unicom.thi360.shared.security.SessionStore.SessionRef;
import vn.unicom.thi360.shared.security.TwoIssuerJwtDecoder;

class PushDeviceSessionIT extends AbstractKeycloakIntegrationTest {

    @Autowired private JdbcTemplate jdbc;
    @Autowired private DataSource dataSource;
    @Autowired private StringRedisTemplate redisTemplate;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private KeycloakIdentityClient keycloakClient;
    @Autowired private UserAccountRepository userAccountRepository;
    @Autowired private UserIdentityRepository userIdentityRepository;
    @Autowired private RoleRepository roleRepository;
    @Autowired private PushDeviceService pushDeviceService;
    @Autowired private PushDeviceDirectory pushDeviceDirectory;

    @MockitoSpyBean private SessionStore sessionStore;
    @MockitoSpyBean private PushDeviceLocks pushDeviceLocks;
    @MockitoSpyBean private PushDeviceJdbcRepository pushDeviceJdbcRepository;
    @MockitoSpyBean private TwoIssuerJwtDecoder twoIssuerJwtDecoder;

    private final List<UUID> createdUserIds = new ArrayList<>();

    @AfterEach
    void tearDown() {
        reset(sessionStore, pushDeviceLocks, pushDeviceJdbcRepository, twoIssuerJwtDecoder);
        PushDeviceTestSupport.cleanupUsers(jdbc, sessionStore, keycloakClient, createdUserIds);
    }

    @Test
    void mobileLogoutDeactivatesSessionDevicesAndExpiredSessionResolvesThenInvalidates() throws Exception {
        TestStudent studentEn = createKeycloakStudent("push-sess-en", "en");
        TestStudent studentVi = createKeycloakStudent("push-sess-vi", "vi");

        JsonNode loginRes = mobileLogin(studentEn.username(), PushDeviceTestSupport.DEFAULT_PASSWORD);
        String accessToken = loginRes.required("accessToken").asText();
        String refreshToken = loginRes.required("refreshToken").asText();
        String sidLogin = JWTParser.parse(accessToken).getJWTClaimsSet().getStringClaim("sid");

        UUID instLogout = UUID.randomUUID();
        String tokenLogout = PushDeviceTestSupport.mockToken();
        mockMvc.perform(put("/api/v1/me/push-devices/{id}", instLogout)
                        .header("Authorization", "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 1L, "IOS", tokenLogout, "development", "1.0.1", "en")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.registrationVersion").value(1));

        DeviceRow regBeforeLogout = PushDeviceTestSupport.findByInstallationId(jdbc, instLogout).orElseThrow();
        assertThat(regBeforeLogout.sessionId()).isEqualTo(sidLogin);

        Map<RegistrationRef, Delivery> liveResolved = pushDeviceDirectory.resolveForSend(
                List.of(new RegistrationRef(regBeforeLogout.id(), 1)));
        assertThat(liveResolved.get(new RegistrationRef(regBeforeLogout.id(), 1)))
                .isEqualTo(new Delivery.Deliverable(tokenLogout, Delivery.Platform.IOS, "development", "en"));

        String sidVi = PushDeviceTestSupport.createMobileSession(sessionStore, studentVi.id());
        UUID instVi = UUID.randomUUID();
        String tokenVi = PushDeviceTestSupport.mockToken();
        mockMvc.perform(put("/api/v1/me/push-devices/{id}", instVi)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 1L, "ANDROID", tokenVi, null, "1.0.1", null))
                        .with(PushDeviceTestSupport.asMobileStudent(studentVi.id(), studentVi.username(), sidVi)))
                .andExpect(status().isOk());
        DeviceRow rowVi = PushDeviceTestSupport.findByInstallationId(jdbc, instVi).orElseThrow();
        assertThat(pushDeviceDirectory.resolveForSend(List.of(new RegistrationRef(rowVi.id(), 1)))
                .get(new RegistrationRef(rowVi.id(), 1)))
                .isEqualTo(new Delivery.Deliverable(tokenVi, Delivery.Platform.ANDROID, null, "vi"));

        mockMvc.perform(post("/api/v1/auth/mobile/logout")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("refreshToken", refreshToken))))
                .andExpect(status().isNoContent());

        DeviceRow afterLogout = PushDeviceTestSupport.findByInstallationId(jdbc, instLogout).orElseThrow();
        assertThat(afterLogout.active()).isFalse();
        assertThat(afterLogout.inactiveReason()).isEqualTo("LOGOUT");

        String sidExpire = PushDeviceTestSupport.createMobileSession(sessionStore, studentEn.id());
        UUID instExpire = UUID.randomUUID();
        mockMvc.perform(put("/api/v1/me/push-devices/{id}", instExpire)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 1L, "ANDROID", PushDeviceTestSupport.mockToken(), null, "1.0.1", "en"))
                        .with(PushDeviceTestSupport.asMobileStudent(studentEn.id(), studentEn.username(), sidExpire)))
                .andExpect(status().isOk());
        DeviceRow expireRow = PushDeviceTestSupport.findByInstallationId(jdbc, instExpire).orElseThrow();
        RegistrationRef expireRef = new RegistrationRef(expireRow.id(), 1);

        sessionStore.deleteSession(sidExpire);

        Map<RegistrationRef, Delivery> resolvedDead = pushDeviceDirectory.resolveForSend(List.of(expireRef));
        assertThat(resolvedDead.get(expireRef))
                .isEqualTo(new Delivery.Undeliverable(UndeliverableReason.SESSION_ENDED));
        assertThat(PushDeviceTestSupport.findById(jdbc, expireRow.id()).orElseThrow().active()).isTrue();

        pushDeviceDirectory.invalidateIfSessionEnded(List.of(expireRef));
        DeviceRow afterCleanup = PushDeviceTestSupport.findById(jdbc, expireRow.id()).orElseThrow();
        assertThat(afterCleanup.active()).isFalse();
        assertThat(afterCleanup.inactiveReason()).isEqualTo("SESSION_ENDED");
        Integer auditCount = jdbc.queryForObject(
                """
                SELECT COUNT(*) FROM shared.outbox_event
                WHERE topic = 'audit'
                  AND payload->>'action' = 'PUSH_DEVICE_INVALIDATED'
                  AND payload->>'targetId' = ?
                  AND payload->'after'->>'reason' = 'SESSION_ENDED'
                """,
                Integer.class,
                expireRow.id().toString());
        assertThat(auditCount).isEqualTo(1);
    }

    @Test
    void invalidateIfSessionEndedSkipsUpdatedVersionAndLiveSession() throws Exception {
        TestStudent student = createKeycloakStudent("push-sess-skip", "vi");
        String sid1 = PushDeviceTestSupport.createMobileSession(sessionStore, student.id());
        UUID inst1 = UUID.randomUUID();
        String token1 = PushDeviceTestSupport.mockToken();

        mockMvc.perform(put("/api/v1/me/push-devices/{id}", inst1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 1L, "ANDROID", token1, null, "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid1)))
                .andExpect(status().isOk());
        DeviceRow row1 = PushDeviceTestSupport.findByInstallationId(jdbc, inst1).orElseThrow();
        RegistrationRef staleRef = new RegistrationRef(row1.id(), 1);

        sessionStore.deleteSession(sid1);
        assertThat(pushDeviceDirectory.resolveForSend(List.of(staleRef)).get(staleRef))
                .isEqualTo(new Delivery.Undeliverable(UndeliverableReason.SESSION_ENDED));

        String sid2 = PushDeviceTestSupport.createMobileSession(sessionStore, student.id());
        mockMvc.perform(put("/api/v1/me/push-devices/{id}", inst1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 2L, "ANDROID", token1, null, "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid2)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.registrationVersion").value(2));

        pushDeviceDirectory.invalidateIfSessionEnded(List.of(staleRef));
        DeviceRow afterSkipVersion = PushDeviceTestSupport.findById(jdbc, row1.id()).orElseThrow();
        assertThat(afterSkipVersion.active()).isTrue();
        assertThat(afterSkipVersion.registrationVersion()).isEqualTo(2);
        assertThat(afterSkipVersion.sessionId()).isEqualTo(sid2);

        pushDeviceDirectory.invalidateIfSessionEnded(List.of(new RegistrationRef(row1.id(), 2)));
        assertThat(PushDeviceTestSupport.findById(jdbc, row1.id()).orElseThrow().active()).isTrue();
    }

    @Test
    void liveSessionsDistinguishesMissingZsetWrongUserAndLiveSession() {
        TestStudent userA = createKeycloakStudent("push-live-a", "vi");
        TestStudent userB = createKeycloakStudent("push-live-b", "vi");

        String liveSid = PushDeviceTestSupport.createMobileSession(sessionStore, userA.id());
        String orphanHashSid = PushDeviceTestSupport.createMobileSession(sessionStore, userA.id());
        String otherUserSid = PushDeviceTestSupport.createMobileSession(sessionStore, userB.id());

        redisTemplate.opsForZSet().remove("user-sess:" + userA.id(), orphanHashSid);

        SessionRef refLive = new SessionRef(liveSid, userA.id(), Realm.APP);
        SessionRef refOrphan = new SessionRef(orphanHashSid, userA.id(), Realm.APP);
        SessionRef refWrongUser = new SessionRef(otherUserSid, userA.id(), Realm.APP);

        Set<SessionRef> live = sessionStore.liveSessions(List.of(refLive, refOrphan, refWrongUser));
        assertThat(live).containsExactly(refLive);
    }

    @Test
    void mobileRefreshSameSidPreservesDeviceAndControlledSidRotationCoversCommitRollbackAndLuaFalse()
            throws Exception {
        TestStudent student = createKeycloakStudent("push-sess-rot", "vi");

        JsonNode loginRes = mobileLogin(student.username(), PushDeviceTestSupport.DEFAULT_PASSWORD);
        String accessToken = loginRes.required("accessToken").asText();
        String refreshToken = loginRes.required("refreshToken").asText();
        String initialSid = JWTParser.parse(accessToken).getJWTClaimsSet().getStringClaim("sid");

        UUID instReal = UUID.randomUUID();
        mockMvc.perform(put("/api/v1/me/push-devices/{id}", instReal)
                        .header("Authorization", "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(
                                objectMapper, 1L, "IOS", PushDeviceTestSupport.mockToken(), "development", "1.0.1", "vi")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.registrationVersion").value(1));

        DeviceRow beforeRealRefresh = PushDeviceTestSupport.findByInstallationId(jdbc, instReal).orElseThrow();

        MvcResult refreshMvc = mockMvc.perform(post("/api/v1/auth/mobile/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("refreshToken", refreshToken))))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode refreshedJson = objectMapper.readTree(refreshMvc.getResponse().getContentAsString());
        String refreshedSid = JWTParser.parse(refreshedJson.required("accessToken").asText())
                .getJWTClaimsSet().getStringClaim("sid");

        assertThat(refreshedSid)
                .as("refresh thật qua confirmActive phải giữ nguyên sid")
                .isEqualTo(initialSid);
        DeviceRow afterRealRefresh = PushDeviceTestSupport.findByInstallationId(jdbc, instReal).orElseThrow();
        assertThat(afterRealRefresh.active()).isTrue();
        assertThat(afterRealRefresh.registrationVersion()).isEqualTo(1);
        assertThat(afterRealRefresh.sessionId()).isEqualTo(initialSid);
        assertThat(afterRealRefresh.updatedAt()).isEqualTo(beforeRealRefresh.updatedAt());
        assertThat(sessionStore.existsForUser(refreshedSid, student.id(), Realm.APP)).isTrue();

        String oldSid1 = PushDeviceTestSupport.createMobileSession(sessionStore, student.id());
        String newSid1 = "mob-sid-rot1-" + UUID.randomUUID();
        UUID instRot1 = UUID.randomUUID();
        String tokenRot1 = PushDeviceTestSupport.mockToken();
        mockMvc.perform(put("/api/v1/me/push-devices/{id}", instRot1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 1L, "ANDROID", tokenRot1, null, "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), oldSid1)))
                .andExpect(status().isOk());
        DeviceRow rotRow1 = PushDeviceTestSupport.findByInstallationId(jdbc, instRot1).orElseThrow();

        SessionData data1 = sessionStore.findSession(oldSid1).orElseThrow();
        long gen1 = sessionStore.currentRevocationGeneration(student.id());
        AtomicBoolean checkedBeforeCommit = new AtomicBoolean(false);
        doAnswer(inv -> {
            boolean ok = (boolean) inv.callRealMethod();
            assertThat(ok).isTrue();
            assertThat(sessionStore.existsForUser(oldSid1, student.id(), Realm.APP)).isFalse();
            assertThat(sessionStore.existsForUser(newSid1, student.id(), Realm.APP)).isTrue();
            checkedBeforeCommit.set(true);
            return true;
        }).when(sessionStore).refreshSession(eq(data1), eq(newSid1), eq(gen1));

        boolean rotated1 = pushDeviceService.rotateSession(
                student.id(), oldSid1, newSid1, () -> sessionStore.refreshSession(data1, newSid1, gen1));
        assertThat(rotated1).isTrue();
        assertThat(checkedBeforeCommit.get()).isTrue();
        assertThat(PushDeviceTestSupport.findById(jdbc, rotRow1.id()).orElseThrow().sessionId()).isEqualTo(newSid1);
        assertThat(pushDeviceDirectory.resolveForSend(List.of(new RegistrationRef(rotRow1.id(), 1)))
                .get(new RegistrationRef(rotRow1.id(), 1)))
                .isEqualTo(new Delivery.Deliverable(tokenRot1, Delivery.Platform.ANDROID, null, "vi"));

        reset(sessionStore);
        String oldSid2 = PushDeviceTestSupport.createMobileSession(sessionStore, student.id());
        String newSid2 = "mob-sid-rot2-" + UUID.randomUUID();
        UUID instRot2 = UUID.randomUUID();
        String tokenRot2 = PushDeviceTestSupport.mockToken();
        mockMvc.perform(put("/api/v1/me/push-devices/{id}", instRot2)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 1L, "ANDROID", tokenRot2, null, "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), oldSid2)))
                .andExpect(status().isOk());
        DeviceRow rotRow2 = PushDeviceTestSupport.findByInstallationId(jdbc, instRot2).orElseThrow();

        SessionData data2 = sessionStore.findSession(oldSid2).orElseThrow();
        long gen2 = sessionStore.currentRevocationGeneration(student.id());
        doAnswer(inv -> {
            boolean ok = (boolean) inv.callRealMethod();
            assertThat(ok).isTrue();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void beforeCommit(boolean readOnly) {
                    throw new IllegalStateException("forced-commit-failure");
                }
            });
            return true;
        }).when(sessionStore).refreshSession(eq(data2), eq(newSid2), eq(gen2));

        assertThatThrownBy(() -> pushDeviceService.rotateSession(
                student.id(), oldSid2, newSid2, () -> sessionStore.refreshSession(data2, newSid2, gen2)))
                .isInstanceOf(IllegalStateException.class);

        assertThat(sessionStore.existsForUser(oldSid2, student.id(), Realm.APP)).isFalse();
        assertThat(sessionStore.existsForUser(newSid2, student.id(), Realm.APP)).isTrue();
        assertThat(PushDeviceTestSupport.findById(jdbc, rotRow2.id()).orElseThrow().sessionId()).isEqualTo(oldSid2);
        assertThat(pushDeviceDirectory.resolveForSend(List.of(new RegistrationRef(rotRow2.id(), 1)))
                .get(new RegistrationRef(rotRow2.id(), 1)))
                .isEqualTo(new Delivery.Undeliverable(UndeliverableReason.SESSION_ENDED));

        JsonNode reloginRes = mobileLogin(student.username(), PushDeviceTestSupport.DEFAULT_PASSWORD);
        String recoveredAccessToken = reloginRes.required("accessToken").asText();
        String recoveredSid = JWTParser.parse(recoveredAccessToken).getJWTClaimsSet().getStringClaim("sid");
        assertThat(recoveredSid).isNotBlank().isNotEqualTo(oldSid2).isNotEqualTo(newSid2);

        mockMvc.perform(put("/api/v1/me/push-devices/{id}", instRot2)
                        .header("Authorization", "Bearer " + recoveredAccessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 2L, "ANDROID", tokenRot2, null, "1.0.1", "vi")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.registrationVersion").value(2));
        DeviceRow recoveredRow = PushDeviceTestSupport.findById(jdbc, rotRow2.id()).orElseThrow();
        assertThat(recoveredRow.active()).isTrue();
        assertThat(recoveredRow.sessionId()).isEqualTo(recoveredSid);
        assertThat(recoveredRow.registrationVersion()).isEqualTo(2);
        assertThat(pushDeviceDirectory.resolveForSend(List.of(new RegistrationRef(rotRow2.id(), 2)))
                .get(new RegistrationRef(rotRow2.id(), 2)))
                .isEqualTo(new Delivery.Deliverable(tokenRot2, Delivery.Platform.ANDROID, null, "vi"));

        reset(sessionStore);
        String oldSid3 = PushDeviceTestSupport.createMobileSession(sessionStore, student.id());
        String newSid3 = "mob-sid-rot3-" + UUID.randomUUID();
        UUID instRot3 = UUID.randomUUID();
        mockMvc.perform(put("/api/v1/me/push-devices/{id}", instRot3)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(
                                objectMapper, 1L, "ANDROID", PushDeviceTestSupport.mockToken(), null, "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), oldSid3)))
                .andExpect(status().isOk());
        boolean rotatedFalse = pushDeviceService.rotateSession(student.id(), oldSid3, newSid3, () -> false);
        assertThat(rotatedFalse).isFalse();
        assertThat(PushDeviceTestSupport.findByInstallationId(jdbc, instRot3).orElseThrow().sessionId())
                .isEqualTo(oldSid3);
    }

    @Test
    void mobileLogoutWithTwoSidsInvalidatesAtomicallyAndRollsBackAllGroupsOnFailure() throws Exception {
        TestStudent student = createKeycloakStudent("push-sess-2sid", "vi");

        JsonNode loginFail = mobileLogin(student.username(), PushDeviceTestSupport.DEFAULT_PASSWORD);
        String oldSidFail = JWTParser.parse(loginFail.required("accessToken").asText())
                .getJWTClaimsSet().getStringClaim("sid");
        String refreshFail = loginFail.required("refreshToken").asText();
        String newSidFail = PushDeviceTestSupport.createMobileSession(sessionStore, student.id());

        UUID instFail1 = UUID.randomUUID();
        UUID instFail2 = UUID.randomUUID();
        mockMvc.perform(put("/api/v1/me/push-devices/{id}", instFail1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(
                                objectMapper, 1L, "ANDROID", PushDeviceTestSupport.mockToken(), null, "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), oldSidFail)))
                .andExpect(status().isOk());
        mockMvc.perform(put("/api/v1/me/push-devices/{id}", instFail2)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(
                                objectMapper, 1L, "IOS", PushDeviceTestSupport.mockToken(), "development", "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), newSidFail)))
                .andExpect(status().isOk());

        DeviceRow rowFail1 = PushDeviceTestSupport.findByInstallationId(jdbc, instFail1).orElseThrow();
        DeviceRow rowFail2 = PushDeviceTestSupport.findByInstallationId(jdbc, instFail2).orElseThrow();

        doAnswer(inv -> {
            Jwt realJwt = (Jwt) inv.callRealMethod();
            return Jwt.withTokenValue(realJwt.getTokenValue())
                    .headers(h -> h.putAll(realJwt.getHeaders()))
                    .claims(c -> {
                        c.putAll(realJwt.getClaims());
                        c.put("sid", newSidFail);
                    })
                    .issuedAt(realJwt.getIssuedAt())
                    .expiresAt(realJwt.getExpiresAt())
                    .build();
        }).when(twoIssuerJwtDecoder).decode(anyString());

        AtomicInteger markCalls = new AtomicInteger(0);
        doAnswer(inv -> {
            if (markCalls.incrementAndGet() == 2) {
                throw new IllegalStateException("forced-second-group-failure");
            }
            return inv.callRealMethod();
        }).when(pushDeviceJdbcRepository).markInactive(any(), eq(PushDeviceInactiveReason.LOGOUT), any());

        mockMvc.perform(post("/api/v1/auth/mobile/logout")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("refreshToken", refreshFail))))
                .andExpect(status().isInternalServerError());

        assertThat(markCalls.get()).isEqualTo(2);
        DeviceRow afterRb1 = PushDeviceTestSupport.findById(jdbc, rowFail1.id()).orElseThrow();
        DeviceRow afterRb2 = PushDeviceTestSupport.findById(jdbc, rowFail2.id()).orElseThrow();
        assertThat(afterRb1.active()).isTrue();
        assertThat(afterRb1.inactiveReason()).isNull();
        assertThat(afterRb2.active()).isTrue();
        assertThat(afterRb2.inactiveReason()).isNull();

        Integer rollbackAuditCount = jdbc.queryForObject(
                """
                SELECT COUNT(*) FROM shared.outbox_event
                WHERE topic = 'audit'
                  AND payload->>'action' = 'PUSH_DEVICE_INVALIDATED'
                  AND payload->>'targetId' IN (?, ?)
                """,
                Integer.class,
                rowFail1.id().toString(),
                rowFail2.id().toString());
        assertThat(rollbackAuditCount).isZero();

        reset(twoIssuerJwtDecoder, pushDeviceJdbcRepository);

        JsonNode loginOk = mobileLogin(student.username(), PushDeviceTestSupport.DEFAULT_PASSWORD);
        String oldSidOk = JWTParser.parse(loginOk.required("accessToken").asText())
                .getJWTClaimsSet().getStringClaim("sid");
        String refreshOk = loginOk.required("refreshToken").asText();
        String newSidOk = PushDeviceTestSupport.createMobileSession(sessionStore, student.id());

        UUID instOk1 = UUID.randomUUID();
        UUID instOk2 = UUID.randomUUID();
        mockMvc.perform(put("/api/v1/me/push-devices/{id}", instOk1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(
                                objectMapper, 1L, "ANDROID", PushDeviceTestSupport.mockToken(), null, "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), oldSidOk)))
                .andExpect(status().isOk());
        mockMvc.perform(put("/api/v1/me/push-devices/{id}", instOk2)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(
                                objectMapper, 1L, "IOS", PushDeviceTestSupport.mockToken(), "development", "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), newSidOk)))
                .andExpect(status().isOk());

        DeviceRow rowOk1 = PushDeviceTestSupport.findByInstallationId(jdbc, instOk1).orElseThrow();
        DeviceRow rowOk2 = PushDeviceTestSupport.findByInstallationId(jdbc, instOk2).orElseThrow();

        doAnswer(inv -> {
            Jwt realJwt = (Jwt) inv.callRealMethod();
            return Jwt.withTokenValue(realJwt.getTokenValue())
                    .headers(h -> h.putAll(realJwt.getHeaders()))
                    .claims(c -> {
                        c.putAll(realJwt.getClaims());
                        c.put("sid", newSidOk);
                    })
                    .issuedAt(realJwt.getIssuedAt())
                    .expiresAt(realJwt.getExpiresAt())
                    .build();
        }).when(twoIssuerJwtDecoder).decode(anyString());

        mockMvc.perform(post("/api/v1/auth/mobile/logout")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("refreshToken", refreshOk))))
                .andExpect(status().isNoContent());

        DeviceRow afterOk1 = PushDeviceTestSupport.findById(jdbc, rowOk1.id()).orElseThrow();
        DeviceRow afterOk2 = PushDeviceTestSupport.findById(jdbc, rowOk2.id()).orElseThrow();
        assertThat(afterOk1.active()).isFalse();
        assertThat(afterOk1.inactiveReason()).isEqualTo("LOGOUT");
        assertThat(afterOk2.active()).isFalse();
        assertThat(afterOk2.inactiveReason()).isEqualTo("LOGOUT");

        Integer okAuditCount = jdbc.queryForObject(
                """
                SELECT COUNT(*) FROM shared.outbox_event
                WHERE topic = 'audit'
                  AND payload->>'action' = 'PUSH_DEVICE_INVALIDATED'
                  AND payload->'after'->>'reason' = 'LOGOUT'
                  AND payload->>'targetId' IN (?, ?)
                """,
                Integer.class,
                rowOk1.id().toString(),
                rowOk2.id().toString());
        assertThat(okAuditCount).isEqualTo(2);
    }

    @Test
    void rotateSessionWaitsForPutHoldingUserLockThenUpdatesNewRow() throws Exception {
        TestStudent student = createKeycloakStudent("push-sess-wait", "vi");
        String oldSid = PushDeviceTestSupport.createMobileSession(sessionStore, student.id());
        String newSid = "mob-sid-wait-" + UUID.randomUUID();
        UUID inst = UUID.randomUUID();
        String token = PushDeviceTestSupport.mockToken();

        CountDownLatch putHoldingUserLock = new CountDownLatch(1);
        CountDownLatch releasePut = new CountDownLatch(1);
        CountDownLatch rotEnteringUserLock = new CountDownLatch(1);
        AtomicInteger putPid = new AtomicInteger(-1);
        AtomicInteger rotPid = new AtomicInteger(-1);
        AtomicInteger callSeq = new AtomicInteger(0);

        doAnswer(inv -> {
            int seq = callSeq.incrementAndGet();
            if (seq == 1) {
                inv.callRealMethod();
                putPid.set(PushDeviceTestSupport.currentBackendPid(dataSource));
                putHoldingUserLock.countDown();
                assertThat(releasePut.await(10, TimeUnit.SECONDS)).isTrue();
                return null;
            }
            if (seq == 2) {
                rotPid.set(PushDeviceTestSupport.currentBackendPid(dataSource));
                rotEnteringUserLock.countDown();
            }
            return inv.callRealMethod();
        }).when(pushDeviceLocks).lockUser(eq(student.id()));

        SessionData data = sessionStore.findSession(oldSid).orElseThrow();
        long gen = sessionStore.currentRevocationGeneration(student.id());

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> putFuture = pool.submit(() -> {
                mockMvc.perform(put("/api/v1/me/push-devices/{id}", inst)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(PushDeviceTestSupport.putBody(objectMapper, 1L, "ANDROID", token, null, "1.0.1", "vi"))
                                .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), oldSid)))
                        .andExpect(status().isOk());
                return null;
            });

            assertThat(putHoldingUserLock.await(10, TimeUnit.SECONDS)).isTrue();
            assertThat(putPid.get()).isPositive();

            Future<Boolean> rotFuture = pool.submit(() -> pushDeviceService.rotateSession(
                    student.id(), oldSid, newSid, () -> sessionStore.refreshSession(data, newSid, gen)));

            assertThat(rotEnteringUserLock.await(10, TimeUnit.SECONDS)).isTrue();
            assertThat(rotPid.get()).isPositive().isNotEqualTo(putPid.get());
            assertThat(PushDeviceTestSupport.awaitLockWait(
                            jdbc, rotPid.get(), putPid.get(), Duration.ofSeconds(10)))
                    .as("rotateSession phải đang chờ khoá user do PUT giữ")
                    .isTrue();
            assertThat(rotFuture.isDone()).isFalse();

            releasePut.countDown();
            putFuture.get(10, TimeUnit.SECONDS);
            assertThat(rotFuture.get(10, TimeUnit.SECONDS)).isTrue();

            DeviceRow row = PushDeviceTestSupport.findByInstallationId(jdbc, inst).orElseThrow();
            assertThat(row.active()).isTrue();
            assertThat(row.sessionId()).isEqualTo(newSid);
        } finally {
            releasePut.countDown();
            pool.shutdownNow();
        }
    }

    private JsonNode mobileLogin(String username, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/mobile/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "identifier", username,
                                "password", password))))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }

    private TestStudent createKeycloakStudent(String prefix, String locale) {
        TestStudent s = PushDeviceTestSupport.createStudentWithKeycloak(
                keycloakClient, userAccountRepository, userIdentityRepository, roleRepository, jdbc, prefix, locale);
        createdUserIds.add(s.id());
        return s;
    }
}
