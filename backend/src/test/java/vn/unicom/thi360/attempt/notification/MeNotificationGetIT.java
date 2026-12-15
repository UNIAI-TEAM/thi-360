package vn.unicom.thi360.attempt.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.mobilecontract.MobileContractSchema;
import vn.unicom.thi360.mobilecontract.MobileFixtureCertifier;
import vn.unicom.thi360.shared.ids.Ids;
import vn.unicom.thi360.shared.outbox.OutboxRelay;
import vn.unicom.thi360.shared.security.TestSecurity.SimulatedPrincipal;

class MeNotificationGetIT extends AbstractIntegrationTest {

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private OutboxRelay outboxRelay;

    private final List<UUID> createdUserIds = new ArrayList<>();

    @AfterEach
    void cleanup() {
        for (UUID userId : createdUserIds) {
            jdbc.update("DELETE FROM attempt.student_notification WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM identity.user_account WHERE id = ?", userId);
        }
        createdUserIds.clear();
    }

    @Test
    void getOwnSystemAndAnnouncementVariantsWithoutMarkingRead() throws Exception {
        Learner student = createActiveLearner("get-own");
        Instant now = Instant.parse("2026-12-13T05:00:00Z");
        UUID attemptId = Ids.newId();
        UUID announcementId = Ids.newId();
        UUID announcementNoLinkId = Ids.newId();

        UUID sysId = insertSystemRow(
                student.id(),
                "ESSAY_GRADED",
                attemptId,
                "{\"examName\":\"Đề tự luận\",\"score\":8.5,\"scaleMax\":10}",
                now);
        UUID annWithLinkId = insertAnnouncementRow(
                student.id(),
                announcementId,
                "{\"title\":\"Lịch thi thử\",\"body\":\"Bắt đầu 20h tối nay\",\"link\":{\"type\":\"BUNDLE\",\"code\":\"BO-01\"}}",
                now.plusSeconds(10));
        UUID annWithoutLinkId = insertAnnouncementRow(
                student.id(),
                announcementNoLinkId,
                "{\"title\":\"Thông báo chung\",\"body\":\"Chúc các bạn thi tốt\"}",
                now.plusSeconds(20));

        JsonNode sysJson = readJson(mockMvc.perform(get("/api/v1/me/notifications/{id}", sysId)
                        .with(asLearner(student)))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8));
        assertThat(sysJson.path("id").asText()).isEqualTo(sysId.toString());
        assertThat(sysJson.path("kind").asText()).isEqualTo("ESSAY_GRADED");
        assertThat(sysJson.path("attemptId").asText()).isEqualTo(attemptId.toString());
        assertThat(sysJson.path("payload").path("examName").asText()).isEqualTo("Đề tự luận");
        assertThat(sysJson.path("readAt").isNull()).isTrue();

        JsonNode annJson = readJson(mockMvc.perform(get("/api/v1/me/notifications/{id}", annWithLinkId)
                        .with(asLearner(student)))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8));
        assertThat(annJson.path("id").asText()).isEqualTo(annWithLinkId.toString());
        assertThat(annJson.path("kind").asText()).isEqualTo("ANNOUNCEMENT");
        assertThat(annJson.path("title").asText()).isEqualTo("Lịch thi thử");
        assertThat(annJson.path("body").asText()).isEqualTo("Bắt đầu 20h tối nay");
        assertThat(annJson.path("link").path("type").asText()).isEqualTo("BUNDLE");
        assertThat(annJson.path("link").path("code").asText()).isEqualTo("BO-01");
        assertThat(annJson.has("readAt")).isFalse();
        assertThat(annJson.has("attemptId")).isFalse();
        assertThat(annJson.has("payload")).isFalse();

        JsonNode annNoLinkJson = readJson(mockMvc.perform(get("/api/v1/me/notifications/{id}", annWithoutLinkId)
                        .with(asLearner(student)))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8));
        assertThat(annNoLinkJson.path("kind").asText()).isEqualTo("ANNOUNCEMENT");
        assertThat(annNoLinkJson.has("link")).isFalse();
        assertThat(annNoLinkJson.has("readAt")).isFalse();

        MobileContractSchema mobileSchema = MobileContractSchema.load(
                MobileFixtureCertifier.contractsMobileDir().resolve("openapi-mobile.json"), objectMapper);
        assertThat(mobileSchema.validateResponse("getMyNotification", 200, annJson)).isEmpty();
        assertThat(mobileSchema.validateResponse("getMyNotification", 200, annNoLinkJson)).isEmpty();

        assertThat(readAtOf(sysId)).isNull();
        assertThat(readAtOf(annWithLinkId)).isNull();
        assertThat(readAtOf(annWithoutLinkId)).isNull();
    }

    @Test
    void otherUsersNotificationAndMissingIdReturnIdentical404() throws Exception {
        Learner studentA = createActiveLearner("get-idor-a");
        Learner studentB = createActiveLearner("get-idor-b");
        UUID bNotifId = insertAnnouncementRow(
                studentB.id(),
                Ids.newId(),
                "{\"title\":\"Riêng tư\",\"body\":\"Chỉ cho B\"}",
                Instant.parse("2026-12-13T05:10:00Z"));

        MvcResult otherRes = mockMvc.perform(get("/api/v1/me/notifications/{id}", bNotifId)
                        .with(asLearner(studentA)))
                .andExpect(status().isNotFound())
                .andReturn();
        MvcResult missingRes = mockMvc.perform(get("/api/v1/me/notifications/{id}", Ids.newId())
                        .with(asLearner(studentA)))
                .andExpect(status().isNotFound())
                .andReturn();

        JsonNode otherBody = readJson(otherRes.getResponse().getContentAsString(StandardCharsets.UTF_8));
        JsonNode missingBody = readJson(missingRes.getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertThat(otherBody.path("code").asText()).isEqualTo("NOT_FOUND");
        assertThat(missingBody.path("code").asText()).isEqualTo("NOT_FOUND");
        assertThat(otherBody.path("message").asText()).isEqualTo(missingBody.path("message").asText());

        mockMvc.perform(get("/api/v1/me/notifications/{id}", bNotifId)
                        .with(asUser(Permissions.ANNOUNCEMENT_VIEW)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/me/notifications/{id}", bNotifId).with(asPlatformAdmin()))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/me/notifications/{id}", bNotifId))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void markReadAnnouncementTwiceWritesSingleAuditWithAnnouncementId() throws Exception {
        drainOutbox();
        Learner student = createActiveLearner("get-audit");
        UUID announcementId = Ids.newId();
        UUID notifId = insertAnnouncementRow(
                student.id(),
                announcementId,
                "{\"title\":\"Đọc thử\",\"body\":\"Kiểm audit\"}",
                Instant.parse("2026-12-13T05:20:00Z"));

        mockMvc.perform(post("/api/v1/me/notifications/{id}/read", notifId).with(asLearner(student)))
                .andExpect(status().isNoContent());
        mockMvc.perform(post("/api/v1/me/notifications/{id}/read", notifId).with(asLearner(student)))
                .andExpect(status().isNoContent());
        drainOutbox();

        List<Map<String, Object>> events = jdbc.queryForList(
                """
                SELECT after::text AS after_json
                FROM audit.audit_event
                WHERE module = ? AND action = ? AND target_id = ?
                """,
                StudentNotificationQuery.AUDIT_MODULE,
                StudentNotificationQuery.AUDIT_ACTION_READ,
                notifId.toString());
        assertThat(events).hasSize(1);
        JsonNode after = readJson((String) events.getFirst().get("after_json"));
        assertThat(after.path("announcementId").asText()).isEqualTo(announcementId.toString());
        assertThat(after.path("kind").asText()).isEqualTo("ANNOUNCEMENT");
        assertThat(after.has("attemptId")).isFalse();
        assertThat(after.path("readAt").asText()).isNotBlank();

        JsonNode readAnnJson = readJson(mockMvc.perform(get("/api/v1/me/notifications/{id}", notifId)
                        .with(asLearner(student)))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8));
        assertThat(readAnnJson.path("readAt").asText()).isNotBlank();
        assertThat(readAnnJson.has("link")).isFalse();
        MobileContractSchema mobileSchema = MobileContractSchema.load(
                MobileFixtureCertifier.contractsMobileDir().resolve("openapi-mobile.json"), objectMapper);
        assertThat(mobileSchema.validateResponse("getMyNotification", 200, readAnnJson)).isEmpty();
    }

    private UUID insertSystemRow(UUID userId, String kind, UUID attemptId, String payloadJson, Instant createdAt) {
        UUID id = Ids.newId();
        jdbc.update(
                """
                INSERT INTO attempt.student_notification
                    (id, user_id, kind, source_key, attempt_id, announcement_id, payload, created_at)
                VALUES (?, ?, ?, ?, ?, NULL, CAST(? AS jsonb), ?)
                """,
                id,
                userId,
                kind,
                kind + ":" + attemptId,
                attemptId,
                payloadJson,
                Timestamp.from(createdAt));
        return id;
    }

    private UUID insertAnnouncementRow(UUID userId, UUID announcementId, String payloadJson, Instant createdAt) {
        UUID id = Ids.newId();
        jdbc.update(
                """
                INSERT INTO attempt.student_notification
                    (id, user_id, kind, source_key, attempt_id, announcement_id, payload, created_at)
                VALUES (?, ?, 'ANNOUNCEMENT', ?, NULL, ?, CAST(? AS jsonb), ?)
                """,
                id,
                userId,
                "ANNOUNCEMENT:" + announcementId + ":" + userId,
                announcementId,
                payloadJson,
                Timestamp.from(createdAt));
        return id;
    }

    private Timestamp readAtOf(UUID notificationId) {
        return jdbc.queryForObject(
                "SELECT read_at FROM attempt.student_notification WHERE id = ?", Timestamp.class, notificationId);
    }

    private void drainOutbox() {
        while (outboxRelay.relayBatch(500) > 0) {
        }
    }

    private JsonNode readJson(String raw) throws Exception {
        return objectMapper.readTree(raw);
    }

    private Learner createActiveLearner(String prefix) {
        UUID userId = Ids.newId();
        createdUserIds.add(userId);
        Long seq = jdbc.queryForObject("SELECT nextval('identity.user_code_seq')", Long.class);
        String userCode = String.format("U%06d", seq);
        Instant now = Instant.now();
        String username = prefix + "-" + userId.toString().substring(0, 8);
        String email = username + "@test.local";
        jdbc.update(
                """
                INSERT INTO identity.user_account
                    (id, code, username, username_normalized, full_name, email, email_normalized,
                     source, status, must_change_password, created_at, created_by, updated_at, updated_by, version)
                VALUES (?, ?, ?, ?, ?, ?, ?, 1, 2, false, ?, ?, ?, ?, 0)
                """,
                userId,
                userCode,
                username,
                username.toLowerCase(),
                "Student " + prefix,
                email,
                email.toLowerCase(),
                Timestamp.from(now),
                userId,
                Timestamp.from(now),
                userId);
        return new Learner(userId, username);
    }

    private RequestPostProcessor asLearner(Learner learner) {
        return testSecuritySupport.apply(
                new SimulatedPrincipal(learner.id(), learner.username(), "STUDENT", false, List.of()));
    }

    private record Learner(UUID id, String username) {}
}
