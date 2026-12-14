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
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.shared.ids.Ids;
import vn.unicom.thi360.shared.security.TestSecurity.SimulatedPrincipal;

class MeNotificationCompatIT extends AbstractIntegrationTest {

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper objectMapper;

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
    void withoutSupportsUnreadCountsSystemOnly() throws Exception {
        Learner student = createActiveLearner("compat-red");
        Instant base = Instant.parse("2026-12-13T01:00:00Z");

        insertSystemRow(student.id(), "ESSAY_GRADED", Ids.newId(), "{\"examName\":\"Đề A\"}", base);
        insertSystemRow(student.id(), "APPEAL_APPROVED", Ids.newId(), "{\"examName\":\"Đề B\"}", base.plusSeconds(10));
        insertAnnouncementRow(
                student.id(),
                Ids.newId(),
                "{\"title\":\"Lịch bảo trì\",\"body\":\"Hệ thống bảo trì tối nay\"}",
                base.plusSeconds(20));

        JsonNode unread = readJson(mockMvc.perform(get("/api/v1/me/notifications/unread-count")
                        .with(asLearner(student)))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8));
        assertThat(unread.path("count").asLong())
                .as("unread-count without supports must count only the 2 system notifications")
                .isEqualTo(2L);
    }

    @Test
    void withoutSupportsListUnreadAndReadAllExcludeAnnouncement() throws Exception {
        Learner student = createActiveLearner("compat-legacy");
        Instant base = Instant.parse("2026-12-13T02:00:00Z");

        UUID sys1 = insertSystemRow(student.id(), "ESSAY_GRADED", Ids.newId(), "{\"examName\":\"Đề 1\"}", base);
        UUID sys2 = insertSystemRow(
                student.id(), "ESSAY_REGRADED", Ids.newId(), "{\"examName\":\"Đề 2\"}", base.plusSeconds(10));
        UUID ann = insertAnnouncementRow(
                student.id(),
                Ids.newId(),
                "{\"title\":\"Thông báo mới\",\"body\":\"Nội dung thông báo\"}",
                base.plusSeconds(20));

        JsonNode list = readJson(mockMvc.perform(get("/api/v1/me/notifications")
                        .with(asLearner(student)))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8));
        assertThat(list.path("totalItems").asLong()).isEqualTo(2L);
        assertThat(list.path("items")).hasSize(2);
        List<String> ids = new ArrayList<>();
        for (JsonNode item : list.path("items")) {
            ids.add(item.path("id").asText());
            assertThat(item.path("kind").asText()).isNotEqualTo("ANNOUNCEMENT");
            assertThat(item.path("attemptId").asText()).isNotBlank();
        }
        assertThat(ids).containsExactly(sys2.toString(), sys1.toString());

        JsonNode unknownSupports = readJson(mockMvc.perform(get("/api/v1/me/notifications")
                        .param("supports", "UNKNOWN_TYPE")
                        .with(asLearner(student)))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8));
        assertThat(unknownSupports.path("totalItems").asLong()).isEqualTo(2L);

        JsonNode unread = readJson(mockMvc.perform(get("/api/v1/me/notifications/unread-count")
                        .with(asLearner(student)))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8));
        assertThat(unread.path("count").asLong()).isEqualTo(2L);

        mockMvc.perform(post("/api/v1/me/notifications/read-all").with(asLearner(student)))
                .andExpect(status().isNoContent());

        assertThat(readAtOf(sys1)).isNotNull();
        assertThat(readAtOf(sys2)).isNotNull();
        assertThat(readAtOf(ann)).isNull();
    }

    @Test
    void withSupportsAnnouncementIncludesAnnouncementAndMarksAllRead() throws Exception {
        Learner student = createActiveLearner("compat-v2");
        Instant base = Instant.parse("2026-12-13T03:00:00Z");

        UUID sys1 = insertSystemRow(student.id(), "ESSAY_GRADED", Ids.newId(), "{\"examName\":\"Đề 1\"}", base);
        UUID sys2 = insertSystemRow(
                student.id(), "APPEAL_REJECTED", Ids.newId(), "{\"examName\":\"Đề 2\"}", base.plusSeconds(10));
        UUID ann = insertAnnouncementRow(
                student.id(),
                Ids.newId(),
                "{\"title\":\"Mở đăng ký\",\"body\":\"Đề thi thử đợt 1 đã mở\",\"link\":{\"type\":\"EXAM\",\"code\":\"DE-001\"}}",
                base.plusSeconds(20));

        JsonNode list = readJson(mockMvc.perform(get("/api/v1/me/notifications")
                        .param("supports", "ANNOUNCEMENT")
                        .param("supports", "FUTURE_KIND")
                        .with(asLearner(student)))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8));
        assertThat(list.path("totalItems").asLong()).isEqualTo(3L);
        assertThat(list.path("items")).hasSize(3);

        JsonNode first = list.path("items").get(0);
        assertThat(first.path("id").asText()).isEqualTo(ann.toString());
        assertThat(first.path("kind").asText()).isEqualTo("ANNOUNCEMENT");
        assertThat(first.path("title").asText()).isEqualTo("Mở đăng ký");
        assertThat(first.path("body").asText()).isEqualTo("Đề thi thử đợt 1 đã mở");
        assertThat(first.path("link").path("type").asText()).isEqualTo("EXAM");
        assertThat(first.path("link").path("code").asText()).isEqualTo("DE-001");
        assertThat(first.has("attemptId")).isFalse();
        assertThat(first.has("payload")).isFalse();

        JsonNode unread = readJson(mockMvc.perform(get("/api/v1/me/notifications/unread-count")
                        .param("supports", "ANNOUNCEMENT")
                        .with(asLearner(student)))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8));
        assertThat(unread.path("count").asLong()).isEqualTo(3L);

        mockMvc.perform(post("/api/v1/me/notifications/read-all")
                        .param("supports", "ANNOUNCEMENT")
                        .with(asLearner(student)))
                .andExpect(status().isNoContent());

        assertThat(readAtOf(sys1)).isNotNull();
        assertThat(readAtOf(sys2)).isNotNull();
        assertThat(readAtOf(ann)).isNotNull();
    }

    @Test
    void paginationOver25MixedNotificationsPreservesReverseChronologicalOrder() throws Exception {
        Learner student = createActiveLearner("compat-page25");
        Instant base = Instant.parse("2026-12-13T04:00:00Z");

        List<UUID> expectedAllDesc = new ArrayList<>();
        List<UUID> expectedSystemDesc = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            Instant createdAt = base.plusSeconds(i * 10L);
            UUID id;
            if (i % 3 == 0) {
                id = insertAnnouncementRow(
                        student.id(),
                        Ids.newId(),
                        "{\"title\":\"Tin " + i + "\",\"body\":\"Nội dung " + i + "\"}",
                        createdAt);
            } else {
                id = insertSystemRow(
                        student.id(), "ESSAY_GRADED", Ids.newId(), "{\"examName\":\"Đề " + i + "\"}", createdAt);
                expectedSystemDesc.addFirst(id);
            }
            expectedAllDesc.addFirst(id);
        }

        List<UUID> actualAll = new ArrayList<>();
        for (int page = 0; page < 3; page++) {
            JsonNode resp = readJson(mockMvc.perform(get("/api/v1/me/notifications")
                            .param("page", String.valueOf(page))
                            .param("size", "10")
                            .param("supports", "ANNOUNCEMENT")
                            .with(asLearner(student)))
                    .andExpect(status().isOk())
                    .andReturn()
                    .getResponse()
                    .getContentAsString(StandardCharsets.UTF_8));
            assertThat(resp.path("totalItems").asLong()).isEqualTo(25L);
            for (JsonNode item : resp.path("items")) {
                actualAll.add(UUID.fromString(item.path("id").asText()));
            }
        }
        assertThat(actualAll).containsExactlyElementsOf(expectedAllDesc);

        JsonNode legacyAll = readJson(mockMvc.perform(get("/api/v1/me/notifications")
                        .param("page", "0")
                        .param("size", "50")
                        .with(asLearner(student)))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8));
        List<UUID> actualSystem = new ArrayList<>();
        for (JsonNode item : legacyAll.path("items")) {
            actualSystem.add(UUID.fromString(item.path("id").asText()));
        }
        assertThat(actualSystem).containsExactlyElementsOf(expectedSystemDesc);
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
