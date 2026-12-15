package vn.unicom.thi360.mobilecontract;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.attempt.AttemptTestFixtures;
import vn.unicom.thi360.attempt.notification.StudentNotificationWriter;
import vn.unicom.thi360.attempt.notification.StudentNotificationWriter.Kind;
import vn.unicom.thi360.attempt.spi.AnnouncementContent;
import vn.unicom.thi360.attempt.spi.AnnouncementNotificationSink;
import vn.unicom.thi360.attempt.spi.ProductLink;
import vn.unicom.thi360.shared.ids.Ids;

public class MobileNotificationFixturesIT extends AbstractIntegrationTest {

    public static final class Fixtures {
        public static final Set<String> SET = Set.of(
                "api/me-notifications-list-200.json",
                "api/me-notifications-list-200-empty.json",
                "api/me-notifications-list-200-with-announcement.json",
                "api/me-notifications-get-200-system.json",
                "api/me-notifications-get-200-announcement.json",
                "api/me-notifications-get-404-not-found.json",
                "api/me-notifications-unread-200.json",
                "api/me-notifications-unread-200-with-announcement.json",
                "api/me-notifications-read-204.json",
                "api/me-notifications-read-404-not-found.json",
                "api/me-notifications-read-all-204.json",
                "api/me-notifications-read-all-409.json");

        private Fixtures() {}
    }

    public static final Set<String> FIXTURES = Fixtures.SET;

    private static final Set<String> LIST_DYNAMIC_FIELDS = Set.of("id", "attemptId", "createdAt", "readAt");

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private StudentNotificationWriter notificationWriter;
    @Autowired private AnnouncementNotificationSink announcementNotificationSink;
    @Autowired private PlatformTransactionManager transactionManager;

    private final List<UUID> createdUserIds = new ArrayList<>();
    private MobileFixtureCertifier certifier;
    private MobileContractSchema mobileSchema;

    @BeforeEach
    void setUp() throws Exception {
        certifier = new MobileFixtureCertifier(objectMapper);
        mobileSchema = MobileContractSchema.load(
                MobileFixtureCertifier.contractsMobileDir().resolve("openapi-mobile.json"), objectMapper);
    }

    @AfterEach
    void tearDown() {
        for (UUID userId : createdUserIds) {
            jdbc.update("DELETE FROM attempt.student_notification WHERE user_id = ?", userId);
            AttemptTestFixtures.cleanupUser(jdbc, userId);
        }
        createdUserIds.clear();
    }

    @Test
    void allNotificationContractFixturesMatchLiveResponses() throws Exception {
        UUID emptyStudent = createStudent("mc-notif-empty");
        MvcResult emptyRes = mockMvc.perform(get("/api/v1/me/notifications")
                        .header(HttpHeaders.ACCEPT_LANGUAGE, "vi")
                        .with(AttemptTestFixtures.asExamUser(emptyStudent, "learner")))
                .andReturn();
        certifyWithSchema("api/me-notifications-list-200-empty.json", "listMyNotifications", 200, emptyRes, Set.of());

        UUID student = createStudent("mc-notif-main");
        Instant t0 = Instant.parse("2026-12-12T08:00:00Z");

        UUID nGraded = recordNotification(
                student,
                Kind.ESSAY_GRADED,
                "MC_ESSAY_GRADED:" + Ids.newId(),
                Ids.newId(),
                orderedMap("examName", "BCA đầy đủ (thu nhỏ)", "score", 7, "scaleMax", 47.75),
                t0);
        UUID nApproved = recordNotification(
                student,
                Kind.APPEAL_APPROVED,
                "MC_APPEAL_APPROVED:" + Ids.newId(),
                Ids.newId(),
                orderedMap("examName", "BCA đầy đủ (thu nhỏ)", "itemNumbers", List.of(1)),
                t0.plusSeconds(60));
        UUID nRegraded = recordNotification(
                student,
                Kind.ESSAY_REGRADED,
                "MC_ESSAY_REGRADED:" + Ids.newId(),
                Ids.newId(),
                orderedMap("examName", "BCA đầy đủ (thu nhỏ)", "before", 7, "after", 8, "scaleMax", 47.75, "isAppeal", true),
                t0.plusSeconds(120));
        recordNotification(
                student,
                Kind.APPEAL_REJECTED,
                "MC_APPEAL_REJECTED:" + Ids.newId(),
                Ids.newId(),
                orderedMap("examName", "BCA đầy đủ (thu nhỏ)", "rejectReason", "Điểm chấm đã phù hợp với hướng dẫn chấm"),
                t0.plusSeconds(180));
        UUID nAnnouncement = recordAnnouncement(
                student,
                new AnnouncementContent(
                        "Lịch thi thử đợt mới",
                        "Đề thi thử BCA đã mở đăng ký trên hệ thống.",
                        new ProductLink("EXAM", "BCA-MINI-01")),
                t0.plusSeconds(240));

        MvcResult unreadRes = mockMvc.perform(get("/api/v1/me/notifications/unread-count")
                        .header(HttpHeaders.ACCEPT_LANGUAGE, "vi")
                        .with(AttemptTestFixtures.asExamUser(student, "learner")))
                .andReturn();
        certifyWithSchema("api/me-notifications-unread-200.json", "getMyUnreadNotificationCount", 200, unreadRes, Set.of());

        MvcResult unreadWithAnnouncementRes = mockMvc.perform(get("/api/v1/me/notifications/unread-count")
                        .param("supports", "ANNOUNCEMENT")
                        .header(HttpHeaders.ACCEPT_LANGUAGE, "vi")
                        .with(AttemptTestFixtures.asExamUser(student, "learner")))
                .andReturn();
        certifyWithSchema(
                "api/me-notifications-unread-200-with-announcement.json",
                "getMyUnreadNotificationCount",
                200,
                unreadWithAnnouncementRes,
                Set.of());

        MvcResult listRes = mockMvc.perform(get("/api/v1/me/notifications")
                        .header(HttpHeaders.ACCEPT_LANGUAGE, "vi")
                        .with(AttemptTestFixtures.asExamUser(student, "learner")))
                .andReturn();
        certifyWithSchema("api/me-notifications-list-200.json", "listMyNotifications", 200, listRes, LIST_DYNAMIC_FIELDS);

        MvcResult listWithAnnouncementRes = mockMvc.perform(get("/api/v1/me/notifications")
                        .param("supports", "ANNOUNCEMENT")
                        .header(HttpHeaders.ACCEPT_LANGUAGE, "vi")
                        .with(AttemptTestFixtures.asExamUser(student, "learner")))
                .andReturn();
        certifyWithSchema(
                "api/me-notifications-list-200-with-announcement.json",
                "listMyNotifications",
                200,
                listWithAnnouncementRes,
                LIST_DYNAMIC_FIELDS);

        MvcResult getSystemRes = mockMvc.perform(get("/api/v1/me/notifications/{id}", nGraded)
                        .header(HttpHeaders.ACCEPT_LANGUAGE, "vi")
                        .with(AttemptTestFixtures.asExamUser(student, "learner")))
                .andReturn();
        certifyWithSchema(
                "api/me-notifications-get-200-system.json",
                "getMyNotification",
                200,
                getSystemRes,
                LIST_DYNAMIC_FIELDS);

        MvcResult getAnnouncementRes = mockMvc.perform(get("/api/v1/me/notifications/{id}", nAnnouncement)
                        .header(HttpHeaders.ACCEPT_LANGUAGE, "vi")
                        .with(AttemptTestFixtures.asExamUser(student, "learner")))
                .andReturn();
        certifyWithSchema(
                "api/me-notifications-get-200-announcement.json",
                "getMyNotification",
                200,
                getAnnouncementRes,
                LIST_DYNAMIC_FIELDS);

        MvcResult getMissingRes = mockMvc.perform(get("/api/v1/me/notifications/{id}", UUID.randomUUID())
                        .header(HttpHeaders.ACCEPT_LANGUAGE, "vi")
                        .with(AttemptTestFixtures.asExamUser(student, "learner")))
                .andReturn();
        certifyWithSchema(
                "api/me-notifications-get-404-not-found.json",
                "getMyNotification",
                404,
                getMissingRes,
                Set.of("traceId"));

        MvcResult readOneRes = mockMvc.perform(post("/api/v1/me/notifications/{id}/read", nGraded)
                        .header(HttpHeaders.ACCEPT_LANGUAGE, "vi")
                        .with(AttemptTestFixtures.asExamUser(student, "learner")))
                .andExpect(content().bytes(new byte[0]))
                .andReturn();
        certifyWithSchema("api/me-notifications-read-204.json", "markMyNotificationRead", 204, readOneRes, Set.of());

        MvcResult readMissingRes = mockMvc.perform(post("/api/v1/me/notifications/{id}/read", UUID.randomUUID())
                        .header(HttpHeaders.ACCEPT_LANGUAGE, "vi")
                        .with(AttemptTestFixtures.asExamUser(student, "learner")))
                .andReturn();
        certifyWithSchema(
                "api/me-notifications-read-404-not-found.json",
                "markMyNotificationRead",
                404,
                readMissingRes,
                Set.of("traceId"));

        MvcResult readAllMismatchRes = mockMvc.perform(post("/api/v1/me/notifications/read-all")
                        .param("expectedPrincipal", "wrong-principal")
                        .header(HttpHeaders.ACCEPT_LANGUAGE, "vi")
                        .with(AttemptTestFixtures.asExamUser(student, "learner")))
                .andReturn();
        certifyWithSchema(
                "api/me-notifications-read-all-409.json",
                "markAllMyNotificationsRead",
                409,
                readAllMismatchRes,
                Set.of("traceId"));

        MvcResult readAllRes = mockMvc.perform(post("/api/v1/me/notifications/read-all")
                        .header(HttpHeaders.ACCEPT_LANGUAGE, "vi")
                        .with(AttemptTestFixtures.asExamUser(student, "learner")))
                .andExpect(content().bytes(new byte[0]))
                .andReturn();
        certifyWithSchema("api/me-notifications-read-all-204.json", "markAllMyNotificationsRead", 204, readAllRes, Set.of());

        assertThat(nApproved).isNotNull();
        assertThat(nRegraded).isNotNull();
        certifier.assertCertifiedExactly(FIXTURES);
    }

    private UUID createStudent(String label) {
        UUID id = AttemptTestFixtures.createStudentAccount(
                jdbc, label + "-" + UUID.randomUUID().toString().substring(0, 6));
        createdUserIds.add(id);
        return id;
    }

    private UUID recordNotification(
            UUID userId, Kind kind, String sourceKey, UUID attemptId, Map<String, Object> payload, Instant createdAt) {
        new TransactionTemplate(transactionManager)
                .executeWithoutResult(status -> notificationWriter.record(userId, kind, sourceKey, attemptId, payload));
        UUID id = jdbc.queryForObject(
                "SELECT id FROM attempt.student_notification WHERE source_key = ?", UUID.class, sourceKey);
        jdbc.update(
                "UPDATE attempt.student_notification SET created_at = ? WHERE id = ?",
                Timestamp.from(createdAt),
                id);
        return id;
    }

    private UUID recordAnnouncement(UUID userId, AnnouncementContent content, Instant createdAt) {
        UUID announcementId = Ids.newId();
        Map<UUID, UUID> inserted = announcementNotificationSink.insert(announcementId, content, List.of(userId));
        UUID id = inserted.get(userId);
        jdbc.update(
                "UPDATE attempt.student_notification SET created_at = ? WHERE id = ?",
                Timestamp.from(createdAt),
                id);
        return id;
    }

    private void certifyWithSchema(
            String relativePath, String operationId, int expectedStatus, MvcResult result, Set<String> dynamicFields)
            throws Exception {
        int actualStatus = result.getResponse().getStatus();
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(actualStatus).as("%s HTTP status (body=%s)", relativePath, body).isEqualTo(expectedStatus);
        if (expectedStatus != 204) {
            JsonNode payload = objectMapper.readTree(body);
            List<MobileContractSchema.Violation> violations =
                    mobileSchema.validateResponse(operationId, expectedStatus, payload);
            assertThat(violations)
                    .as("%s must conform to openapi-mobile.json (%s %d)", relativePath, operationId, expectedStatus)
                    .isEmpty();
        }
        certifier.certify(relativePath, expectedStatus, result, dynamicFields);
    }

    private static Map<String, Object> orderedMap(Object... kv) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            map.put((String) kv[i], kv[i + 1]);
        }
        return map;
    }
}
