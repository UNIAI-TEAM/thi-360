package vn.unicom.thi360.identity.push;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.identity.domain.UserStatus;
import vn.unicom.thi360.identity.push.PushDeviceTestSupport.DeviceRow;
import vn.unicom.thi360.identity.push.PushDeviceTestSupport.TestStudent;
import vn.unicom.thi360.identity.spi.Delivery;
import vn.unicom.thi360.identity.spi.Delivery.UndeliverableReason;
import vn.unicom.thi360.identity.spi.PushDeviceDirectory;
import vn.unicom.thi360.identity.spi.RegistrationRef;
import vn.unicom.thi360.shared.security.SessionStore;

class PushDeviceDirectoryIT extends AbstractIntegrationTest {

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
    void invalidateRejectedTokenOnlyDeactivatesMatchingVersion() throws Exception {
        TestStudent student = createStudent("push-dir-inv", "vi");
        String sid = PushDeviceTestSupport.createMobileSession(sessionStore, student.id());
        UUID installationId = UUID.randomUUID();
        String token1 = PushDeviceTestSupport.mockToken();
        String token2 = PushDeviceTestSupport.mockToken();

        // Register v1 then rotate token to v2
        mockMvc.perform(put("/api/v1/me/push-devices/{id}", installationId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 1L, "IOS", token1, "development", "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.registrationVersion").value(1));

        mockMvc.perform(put("/api/v1/me/push-devices/{id}", installationId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 2L, "IOS", token2, "development", "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.registrationVersion").value(2));

        DeviceRow v2 = PushDeviceTestSupport.findByInstallationId(jdbc, installationId).orElseThrow();

        // Rejecting stale v1 does not touch active v2
        pushDeviceDirectory.invalidateRejectedToken(new RegistrationRef(v2.id(), 1));
        DeviceRow afterStaleReject = PushDeviceTestSupport.findById(jdbc, v2.id()).orElseThrow();
        assertThat(afterStaleReject.active()).isTrue();
        assertThat(afterStaleReject.registrationVersion()).isEqualTo(2);

        // Rejecting matching v2 marks TOKEN_INVALID
        pushDeviceDirectory.invalidateRejectedToken(new RegistrationRef(v2.id(), 2));
        DeviceRow afterMatchReject = PushDeviceTestSupport.findById(jdbc, v2.id()).orElseThrow();
        assertThat(afterMatchReject.active()).isFalse();
        assertThat(afterMatchReject.inactiveReason()).isEqualTo("TOKEN_INVALID");
    }

    @Test
    void resolveForSendFollowsUndeliverablePriorityOrder() {
        TestStudent activeUser = createStudent("push-dir-ok", "en");
        TestStudent inactiveUser = createStudent("push-dir-inact", "vi");
        String liveSid = PushDeviceTestSupport.createMobileSession(sessionStore, activeUser.id());
        Instant now = Instant.now();

        UUID missingId = UUID.randomUUID();
        UUID versionMismatchId = PushDeviceTestSupport.insertDeviceRow(
                jdbc, UUID.randomUUID(), activeUser.id(), liveSid, "ANDROID",
                PushDeviceTestSupport.mockToken(), null, "en", "1.0.1", 2, 2L, true, null, now);
        UUID lockedRowId = PushDeviceTestSupport.insertDeviceRow(
                jdbc, UUID.randomUUID(), activeUser.id(), liveSid, "ANDROID",
                PushDeviceTestSupport.mockToken(), null, "en", "1.0.1", 1, 1L, false, "ACCOUNT_LOCKED", now);
        UUID logoutRowId = PushDeviceTestSupport.insertDeviceRow(
                jdbc, UUID.randomUUID(), activeUser.id(), liveSid, "ANDROID",
                PushDeviceTestSupport.mockToken(), null, "en", "1.0.1", 1, 1L, false, "LOGOUT", now);
        UUID unregRowId = PushDeviceTestSupport.insertDeviceRow(
                jdbc, UUID.randomUUID(), activeUser.id(), liveSid, "ANDROID",
                PushDeviceTestSupport.mockToken(), null, "en", "1.0.1", 1, 1L, false, "UNREGISTERED", now);
        UUID inactiveAccountRowId = PushDeviceTestSupport.insertDeviceRow(
                jdbc, UUID.randomUUID(), inactiveUser.id(),
                PushDeviceTestSupport.createMobileSession(sessionStore, inactiveUser.id()),
                "ANDROID", PushDeviceTestSupport.mockToken(), null, "vi", "1.0.1", 1, 1L, true, null, now);
        jdbc.update("UPDATE identity.user_account SET status = ? WHERE id = ?",
                UserStatus.INACTIVE.code(), inactiveUser.id());
        UUID deadSessionRowId = PushDeviceTestSupport.insertDeviceRow(
                jdbc, UUID.randomUUID(), activeUser.id(), "dead-sid-" + UUID.randomUUID(), "ANDROID",
                PushDeviceTestSupport.mockToken(), null, "en", "1.0.1", 1, 1L, true, null, now);
        String goodToken = PushDeviceTestSupport.mockToken();
        UUID deliverableId = PushDeviceTestSupport.insertDeviceRow(
                jdbc, UUID.randomUUID(), activeUser.id(), liveSid, "IOS",
                goodToken, "production", "en", "1.0.1", 1, 1L, true, null, now);

        RegistrationRef refMissing = new RegistrationRef(missingId, 1);
        RegistrationRef refMismatch = new RegistrationRef(versionMismatchId, 1);
        RegistrationRef refLocked = new RegistrationRef(lockedRowId, 1);
        RegistrationRef refLogout = new RegistrationRef(logoutRowId, 1);
        RegistrationRef refUnreg = new RegistrationRef(unregRowId, 1);
        RegistrationRef refInactiveAcc = new RegistrationRef(inactiveAccountRowId, 1);
        RegistrationRef refDeadSess = new RegistrationRef(deadSessionRowId, 1);
        RegistrationRef refGood = new RegistrationRef(deliverableId, 1);

        Map<RegistrationRef, Delivery> resolved = pushDeviceDirectory.resolveForSend(List.of(
                refMissing, refMismatch, refLocked, refLogout, refUnreg, refInactiveAcc, refDeadSess, refGood));

        assertThat(resolved.get(refMissing)).isEqualTo(new Delivery.Undeliverable(UndeliverableReason.REGISTRATION_CHANGED));
        assertThat(resolved.get(refMismatch)).isEqualTo(new Delivery.Undeliverable(UndeliverableReason.REGISTRATION_CHANGED));
        assertThat(resolved.get(refLocked)).isEqualTo(new Delivery.Undeliverable(UndeliverableReason.ACCOUNT_INACTIVE));
        assertThat(resolved.get(refLogout)).isEqualTo(new Delivery.Undeliverable(UndeliverableReason.SESSION_ENDED));
        assertThat(resolved.get(refUnreg)).isEqualTo(new Delivery.Undeliverable(UndeliverableReason.REGISTRATION_INACTIVE));
        assertThat(resolved.get(refInactiveAcc)).isEqualTo(new Delivery.Undeliverable(UndeliverableReason.ACCOUNT_INACTIVE));
        assertThat(resolved.get(refDeadSess)).isEqualTo(new Delivery.Undeliverable(UndeliverableReason.SESSION_ENDED));
        assertThat(resolved.get(refGood)).isEqualTo(new Delivery.Deliverable(
                goodToken, Delivery.Platform.IOS, "production", "en"));

        // resolveForSend is read-only: dead session row remains active until invalidateIfSessionEnded
        assertThat(PushDeviceTestSupport.findById(jdbc, deadSessionRowId).orElseThrow().active()).isTrue();
    }

    private TestStudent createStudent(String prefix, String locale) {
        TestStudent s = PushDeviceTestSupport.createStudentInDb(jdbc, prefix, locale);
        createdUserIds.add(s.id());
        return s;
    }
}
