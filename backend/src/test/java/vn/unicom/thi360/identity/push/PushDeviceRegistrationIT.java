package vn.unicom.thi360.identity.push;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.identity.push.PushDeviceTestSupport.DeviceRow;
import vn.unicom.thi360.identity.push.PushDeviceTestSupport.TestStudent;
import vn.unicom.thi360.identity.spi.PushDeviceDirectory;
import vn.unicom.thi360.identity.spi.PushTarget;
import vn.unicom.thi360.shared.security.SessionStore;

class PushDeviceRegistrationIT extends AbstractIntegrationTest {

    @Autowired private JdbcTemplate jdbc;
    @Autowired private SessionStore sessionStore;
    @Autowired private PushDeviceDirectory pushDeviceDirectory;
    @Autowired private ObjectMapper objectMapper;

    private final List<UUID> createdUserIds = new ArrayList<>();

    @AfterEach
    void tearDown() {
        PushDeviceTestSupport.cleanupUsers(jdbc, sessionStore, null, createdUserIds);
    }

    @Test
    void registerIosAndAndroidDevicesStoresUserSessionAndVersion1() throws Exception {
        TestStudent student = createStudent("push-reg-ac1");
        String sid = PushDeviceTestSupport.createMobileSession(sessionStore, student.id());

        UUID iosInstall = UUID.randomUUID();
        String iosToken = PushDeviceTestSupport.mockToken();
        mockMvc.perform(put("/api/v1/me/push-devices/{installationId}", iosInstall)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(
                                objectMapper, 1L, "IOS", iosToken, "development", "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.registrationVersion").value(1));

        DeviceRow iosRow = PushDeviceTestSupport.findByInstallationId(jdbc, iosInstall).orElseThrow();
        assertThat(iosRow.userId()).isEqualTo(student.id());
        assertThat(iosRow.sessionId()).isEqualTo(sid);
        assertThat(iosRow.platform()).isEqualTo("IOS");
        assertThat(iosRow.token()).isEqualTo(iosToken);
        assertThat(iosRow.apnsEnvironment()).isEqualTo("development");
        assertThat(iosRow.appVersion()).isEqualTo("1.0.1");
        assertThat(iosRow.appLocale()).isEqualTo("vi");
        assertThat(iosRow.registrationVersion()).isEqualTo(1);
        assertThat(iosRow.clientSequence()).isEqualTo(1L);
        assertThat(iosRow.active()).isTrue();
        assertThat(iosRow.inactiveReason()).isNull();

        UUID androidInstall = UUID.randomUUID();
        String androidToken = PushDeviceTestSupport.mockToken();
        mockMvc.perform(put("/api/v1/me/push-devices/{installationId}", androidInstall)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(
                                objectMapper, 1L, "ANDROID", androidToken, null, "1.0.1", "en"))
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.registrationVersion").value(1));

        DeviceRow androidRow = PushDeviceTestSupport.findByInstallationId(jdbc, androidInstall).orElseThrow();
        assertThat(androidRow.userId()).isEqualTo(student.id());
        assertThat(androidRow.platform()).isEqualTo("ANDROID");
        assertThat(androidRow.apnsEnvironment()).isNull();
        assertThat(androidRow.registrationVersion()).isEqualTo(1);
        assertThat(androidRow.active()).isTrue();
    }

    @Test
    void replayRefreshMetadataUpdateNewSessionAndReactivationFollowAc2() throws Exception {
        TestStudent student = createStudent("push-reg-ac2");
        String sid1 = PushDeviceTestSupport.createMobileSession(sessionStore, student.id());
        UUID installationId = UUID.randomUUID();
        String token = PushDeviceTestSupport.mockToken();

        String body1 = PushDeviceTestSupport.putBody(
                objectMapper, 1L, "IOS", token, "production", "1.0.1", "vi");
        mockMvc.perform(put("/api/v1/me/push-devices/{installationId}", installationId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body1)
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.registrationVersion").value(1));

        DeviceRow initial = PushDeviceTestSupport.findByInstallationId(jdbc, installationId).orElseThrow();
        Instant initialLastSeen = initial.lastSeenAt();
        Instant initialUpdatedAt = initial.updatedAt();

        mockMvc.perform(put("/api/v1/me/push-devices/{installationId}", installationId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body1)
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.registrationVersion").value(1));

        DeviceRow afterReplay = PushDeviceTestSupport.findByInstallationId(jdbc, installationId).orElseThrow();
        assertThat(afterReplay.lastSeenAt()).isEqualTo(initialLastSeen);
        assertThat(afterReplay.updatedAt()).isEqualTo(initialUpdatedAt);

        Thread.sleep(15);
        mockMvc.perform(put("/api/v1/me/push-devices/{installationId}", installationId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(
                                objectMapper, 2L, "IOS", token, "production", "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.registrationVersion").value(1));

        DeviceRow afterRefresh = PushDeviceTestSupport.findByInstallationId(jdbc, installationId).orElseThrow();
        assertThat(afterRefresh.registrationVersion()).isEqualTo(1);
        assertThat(afterRefresh.clientSequence()).isEqualTo(2L);
        assertThat(afterRefresh.lastSeenAt()).isAfter(initialLastSeen);

        String body3 = PushDeviceTestSupport.putBody(
                objectMapper, 3L, "IOS", token, "production", "1.0.2", "en");
        mockMvc.perform(put("/api/v1/me/push-devices/{installationId}", installationId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body3)
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.registrationVersion").value(1));

        DeviceRow afterMeta = PushDeviceTestSupport.findByInstallationId(jdbc, installationId).orElseThrow();
        assertThat(afterMeta.registrationVersion()).isEqualTo(1);
        assertThat(afterMeta.appVersion()).isEqualTo("1.0.2");
        assertThat(afterMeta.appLocale()).isEqualTo("en");

        mockMvc.perform(put("/api/v1/me/push-devices/{installationId}", installationId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body3)
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.registrationVersion").value(1));

        mockMvc.perform(put("/api/v1/me/push-devices/{installationId}", installationId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(
                                objectMapper, 3L, "IOS", token, "production", "1.0.3", "en"))
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid1)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PUSH_DEVICE_STALE"));

        mockMvc.perform(delete("/api/v1/me/push-devices/{installationId}", installationId)
                        .param("registrationVersion", "1")
                        .param("sequence", "4")
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid1)))
                .andExpect(status().isNoContent());
        assertThat(PushDeviceTestSupport.findByInstallationId(jdbc, installationId).orElseThrow().active()).isFalse();

        mockMvc.perform(put("/api/v1/me/push-devices/{installationId}", installationId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(
                                objectMapper, 5L, "IOS", token, "production", "1.0.2", "en"))
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.registrationVersion").value(2));

        String sid2 = PushDeviceTestSupport.createMobileSession(sessionStore, student.id());
        mockMvc.perform(put("/api/v1/me/push-devices/{installationId}", installationId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(
                                objectMapper, 6L, "IOS", token, "production", "1.0.2", "en"))
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid2)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.registrationVersion").value(3));

        DeviceRow afterNewSid = PushDeviceTestSupport.findByInstallationId(jdbc, installationId).orElseThrow();
        assertThat(afterNewSid.sessionId()).isEqualTo(sid2);
        assertThat(afterNewSid.registrationVersion()).isEqualTo(3);
        assertThat(afterNewSid.active()).isTrue();
    }

    @Test
    void accountSwitchAndTokenRotationPreserveOtherDevice() throws Exception {
        TestStudent studentA = createStudent("push-reg-ac3-a");
        TestStudent studentB = createStudent("push-reg-ac3-b");
        String sidA = PushDeviceTestSupport.createMobileSession(sessionStore, studentA.id());
        String sidB = PushDeviceTestSupport.createMobileSession(sessionStore, studentB.id());

        UUID device1 = UUID.randomUUID();
        UUID device2 = UUID.randomUUID();
        String token1 = PushDeviceTestSupport.mockToken();
        String token2 = PushDeviceTestSupport.mockToken();
        String token1New = PushDeviceTestSupport.mockToken();

        mockMvc.perform(put("/api/v1/me/push-devices/{installationId}", device1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 1L, "ANDROID", token1, null, "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(studentA.id(), studentA.username(), sidA)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.registrationVersion").value(1));

        mockMvc.perform(put("/api/v1/me/push-devices/{installationId}", device2)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 1L, "IOS", token2, "development", "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(studentA.id(), studentA.username(), sidA)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.registrationVersion").value(1));

        mockMvc.perform(put("/api/v1/me/push-devices/{installationId}", device1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 2L, "ANDROID", token1New, null, "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(studentA.id(), studentA.username(), sidA)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.registrationVersion").value(2));

        assertThat(PushDeviceTestSupport.findByInstallationId(jdbc, device1).orElseThrow().token()).isEqualTo(token1New);
        DeviceRow device2Row = PushDeviceTestSupport.findByInstallationId(jdbc, device2).orElseThrow();
        assertThat(device2Row.registrationVersion()).isEqualTo(1);
        assertThat(device2Row.active()).isTrue();
        assertThat(device2Row.token()).isEqualTo(token2);

        mockMvc.perform(put("/api/v1/me/push-devices/{installationId}", device1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 3L, "ANDROID", token1New, null, "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(studentB.id(), studentB.username(), sidB)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.registrationVersion").value(3));

        DeviceRow switched = PushDeviceTestSupport.findByInstallationId(jdbc, device1).orElseThrow();
        assertThat(switched.userId()).isEqualTo(studentB.id());
        assertThat(switched.sessionId()).isEqualTo(sidB);
        assertThat(switched.registrationVersion()).isEqualTo(3);

        List<PushTarget> targetsA = pushDeviceDirectory.activeTargets(List.of(studentA.id()));
        assertThat(targetsA).hasSize(1);
        assertThat(targetsA.getFirst().registrationId()).isEqualTo(device2Row.id());

        List<PushTarget> targetsB = pushDeviceDirectory.activeTargets(List.of(studentB.id()));
        assertThat(targetsB).hasSize(1);
        assertThat(targetsB.getFirst().registrationId()).isEqualTo(switched.id());
        assertThat(targetsB.getFirst().registrationVersion()).isEqualTo(3);
    }

    @Test
    void newInstallationTakingExistingTokenMarksOldTokenMovedAndMaxLengthTokenWorks() throws Exception {
        TestStudent studentA = createStudent("push-reg-ac4-a");
        TestStudent studentB = createStudent("push-reg-ac4-b");
        String sidA = PushDeviceTestSupport.createMobileSession(sessionStore, studentA.id());
        String sidB = PushDeviceTestSupport.createMobileSession(sessionStore, studentB.id());

        UUID i1 = UUID.randomUUID();
        UUID i2 = UUID.randomUUID();
        String tokenX = PushDeviceTestSupport.mockToken();

        mockMvc.perform(put("/api/v1/me/push-devices/{installationId}", i1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 1L, "ANDROID", tokenX, null, "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(studentA.id(), studentA.username(), sidA)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.registrationVersion").value(1));

        mockMvc.perform(put("/api/v1/me/push-devices/{installationId}", i2)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 1L, "ANDROID", tokenX, null, "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(studentB.id(), studentB.username(), sidB)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.registrationVersion").value(1));

        DeviceRow row1 = PushDeviceTestSupport.findByInstallationId(jdbc, i1).orElseThrow();
        DeviceRow row2 = PushDeviceTestSupport.findByInstallationId(jdbc, i2).orElseThrow();
        assertThat(row1.active()).isFalse();
        assertThat(row1.inactiveReason()).isEqualTo("TOKEN_MOVED");
        assertThat(row2.active()).isTrue();
        assertThat(row2.registrationVersion()).isEqualTo(1);

        String token4096 = randomIncompressibleToken(4096);
        UUID i3 = UUID.randomUUID();
        mockMvc.perform(put("/api/v1/me/push-devices/{installationId}", i3)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 1L, "ANDROID", token4096, null, "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(studentA.id(), studentA.username(), sidA)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.registrationVersion").value(1));
        assertThat(PushDeviceTestSupport.findByInstallationId(jdbc, i3).orElseThrow().token()).isEqualTo(token4096);

        String token4097 = token4096 + "Z";
        mockMvc.perform(put("/api/v1/me/push-devices/{installationId}", UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 1L, "ANDROID", token4097, null, "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(studentA.id(), studentA.username(), sidA)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[0].field").value("token"));

        UUID upperInst = UUID.randomUUID();
        String upperInstStr = upperInst.toString().toUpperCase(Locale.ROOT);
        String version32 = "v".repeat(32);
        mockMvc.perform(put("/api/v1/me/push-devices/{installationId}", upperInstStr)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(
                                objectMapper, 1L, "ANDROID", PushDeviceTestSupport.mockToken(), null, version32, "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(studentA.id(), studentA.username(), sidA)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.registrationVersion").value(1));
        DeviceRow upperRow = PushDeviceTestSupport.findByInstallationId(jdbc, upperInst).orElseThrow();
        assertThat(upperRow.appVersion()).isEqualTo(version32);

        mockMvc.perform(put("/api/v1/me/push-devices/{installationId}", upperInstStr)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(
                                objectMapper, 2L, "ANDROID", upperRow.token(), null, " ".repeat(32), "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(studentA.id(), studentA.username(), sidA)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.registrationVersion").value(1));
        assertThat(PushDeviceTestSupport.findByInstallationId(jdbc, upperInst).orElseThrow().appVersion()).isNull();

        mockMvc.perform(delete("/api/v1/me/push-devices/{installationId}", upperInstStr)
                        .param("registrationVersion", "1")
                        .param("sequence", "3")
                        .with(PushDeviceTestSupport.asMobileStudent(studentA.id(), studentA.username(), sidA)))
                .andExpect(status().isNoContent());
        assertThat(PushDeviceTestSupport.findByInstallationId(jdbc, upperInst).orElseThrow().active()).isFalse();
    }

    private static String randomIncompressibleToken(int length) {
        String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";
        SecureRandom rng = new SecureRandom();
        String prefix = "test-token-";
        StringBuilder sb = new StringBuilder(length);
        sb.append(prefix);
        while (sb.length() < length) {
            sb.append(alphabet.charAt(rng.nextInt(alphabet.length())));
        }
        return sb.toString();
    }

    private TestStudent createStudent(String prefix) {
        TestStudent s = PushDeviceTestSupport.createStudentInDb(jdbc, prefix);
        createdUserIds.add(s.id());
        return s;
    }
}
