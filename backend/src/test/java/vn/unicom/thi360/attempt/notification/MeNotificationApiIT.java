package vn.unicom.thi360.attempt.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.attempt.notification.StudentNotificationWriter.Kind;
import vn.unicom.thi360.audit.spi.AuditActorType;
import vn.unicom.thi360.audit.spi.AuditOutcome;
import vn.unicom.thi360.audit.spi.AuditRecorder;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.realtime.spi.Audience;
import vn.unicom.thi360.realtime.spi.RealtimePublisher;
import vn.unicom.thi360.realtime.spi.Signal;
import vn.unicom.thi360.realtime.spi.Topic;
import vn.unicom.thi360.realtime.support.RecordingSignalSink;
import vn.unicom.thi360.shared.ids.Ids;
import vn.unicom.thi360.shared.outbox.OutboxRelay;
import vn.unicom.thi360.shared.security.PrincipalKeyProperties;
import vn.unicom.thi360.shared.security.PrincipalTag;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.shared.security.TestSecurity.SimulatedPrincipal;

@Import(RecordingSignalSink.Config.class)
class MeNotificationApiIT extends AbstractIntegrationTest {

    @Autowired private StudentNotificationWriter writer;
    @Autowired private StudentNotificationQuery query;
    @Autowired private StudentNotificationRepository repository;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private OutboxRelay outboxRelay;
    @Autowired private Clock clock;
    @Autowired private RecordingSignalSink signalSink;
    @Autowired private RealtimePublisher realtimePublisher;
    @Autowired private PrincipalKeyProperties principalKeyProperties;

    private final List<UUID> createdUserIds = new ArrayList<>();

    @BeforeEach
    void clearSignals() {
        signalSink.clear();
    }

    @AfterEach
    void cleanup() {
        for (UUID userId : createdUserIds) {
            jdbc.update("DELETE FROM attempt.student_notification WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM identity.user_account WHERE id = ?", userId);
        }
        createdUserIds.clear();
    }

    @Test
    void listUnreadMarkReadAndMarkAllRead() throws Exception {
        Learner student = createActiveLearner("notif-ac1");
        UUID attempt1 = Ids.newId();
        UUID attempt2 = Ids.newId();
        UUID attempt3 = Ids.newId();
        Instant baseTime = Instant.parse("2026-12-12T01:00:00Z");

        UUID n1 = recordNotification(
                student.id(),
                Kind.ESSAY_GRADED,
                "ESSAY_GRADED:" + attempt1,
                attempt1,
                Map.of("examName", "Đề 1", "score", "8.5", "scaleMax", "10"),
                baseTime);
        UUID n2 = recordNotification(
                student.id(),
                Kind.APPEAL_APPROVED,
                "APPEAL_APPROVED:" + attempt2,
                attempt2,
                Map.of("examName", "Đề 2", "itemNumbers", List.of(41)),
                baseTime.plusSeconds(10));
        UUID n3 = recordNotification(
                student.id(),
                Kind.ESSAY_REGRADED,
                "ESSAY_REGRADED:" + attempt3,
                attempt3,
                Map.of("examName", "Đề 3", "before", "7", "after", "8", "scaleMax", "10"),
                baseTime.plusSeconds(20));

        mockMvc.perform(get("/api/v1/me/notifications/unread-count").with(asLearner(student)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(3));

        JsonNode page0 = readJson(mockMvc.perform(get("/api/v1/me/notifications")
                        .param("page", "0")
                        .param("size", "2")
                        .with(asLearner(student)))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8));
        assertThat(page0.path("page").asInt()).isEqualTo(0);
        assertThat(page0.path("size").asInt()).isEqualTo(2);
        assertThat(page0.path("totalItems").asLong()).isEqualTo(3L);
        assertThat(page0.path("totalPages").asInt()).isEqualTo(2);
        assertThat(page0.path("items")).hasSize(2);
        assertThat(page0.path("items").get(0).path("id").asText()).isEqualTo(n3.toString());
        assertThat(page0.path("items").get(0).path("kind").asText()).isEqualTo("ESSAY_REGRADED");
        assertThat(page0.path("items").get(0).path("attemptId").asText()).isEqualTo(attempt3.toString());
        assertThat(page0.path("items").get(0).path("payload").path("after").asText()).isEqualTo("8");
        assertThat(page0.path("items").get(0).path("readAt").isNull()).isTrue();
        assertThat(page0.path("items").get(1).path("id").asText()).isEqualTo(n2.toString());
        assertThat(page0.path("items").get(1).path("readAt").isNull()).isTrue();

        JsonNode page1 = readJson(mockMvc.perform(get("/api/v1/me/notifications")
                        .param("page", "1")
                        .param("size", "2")
                        .with(asLearner(student)))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8));
        assertThat(page1.path("page").asInt()).isEqualTo(1);
        assertThat(page1.path("size").asInt()).isEqualTo(2);
        assertThat(page1.path("items")).hasSize(1);
        assertThat(page1.path("items").get(0).path("id").asText()).isEqualTo(n1.toString());
        assertThat(page1.path("items").get(0).path("payload").path("score").asText()).isEqualTo("8.5");

        JsonNode cappedPage = readJson(mockMvc.perform(get("/api/v1/me/notifications")
                        .param("page", "-1")
                        .param("size", "100")
                        .with(asLearner(student)))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8));
        assertThat(cappedPage.path("page").asInt()).isEqualTo(0);
        assertThat(cappedPage.path("size").asInt()).isEqualTo(StudentNotificationQuery.MAX_PAGE_SIZE);
        assertThat(cappedPage.path("items")).hasSize(3);

        mockMvc.perform(post("/api/v1/me/notifications/{id}/read", n2).with(asLearner(student)))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/v1/me/notifications/unread-count").with(asLearner(student)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(2));

        JsonNode afterSingleRead = readJson(mockMvc.perform(get("/api/v1/me/notifications")
                        .with(asLearner(student)))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8));
        assertThat(afterSingleRead.path("items").get(0).path("readAt").isNull()).isTrue();
        assertThat(afterSingleRead.path("items").get(1).path("readAt").isNull()).isFalse();
        assertThat(afterSingleRead.path("items").get(2).path("readAt").isNull()).isTrue();

        mockMvc.perform(post("/api/v1/me/notifications/read-all").with(asLearner(student)))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/v1/me/notifications/unread-count").with(asLearner(student)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(0));

        JsonNode afterReadAll = readJson(mockMvc.perform(get("/api/v1/me/notifications")
                        .with(asLearner(student)))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8));
        for (JsonNode item : afterReadAll.path("items")) {
            assertThat(item.path("readAt").isNull()).isFalse();
        }
    }

    @Test
    void idor() throws Exception {
        Learner studentA = createActiveLearner("notif-a");
        Learner studentB = createActiveLearner("notif-b");
        Instant now = Instant.parse("2026-12-12T02:00:00Z");

        UUID aNotifId = recordNotification(
                studentA.id(),
                Kind.ESSAY_GRADED,
                "IDOR_A:" + Ids.newId(),
                Ids.newId(),
                Map.of("examName", "SECRET_EXAM_A"),
                now);
        UUID bNotifId = recordNotification(
                studentB.id(),
                Kind.APPEAL_REJECTED,
                "IDOR_B:" + Ids.newId(),
                Ids.newId(),
                Map.of("examName", "SECRET_EXAM_B", "rejectReason", "PRIVATE_REASON_B"),
                now.plusSeconds(5));

        String listA = mockMvc.perform(get("/api/v1/me/notifications").with(asLearner(studentA)))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
        assertThat(listA).contains(aNotifId.toString()).doesNotContain(bNotifId.toString(), "SECRET_EXAM_B", "PRIVATE_REASON_B");

        mockMvc.perform(get("/api/v1/me/notifications/unread-count").with(asLearner(studentA)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(1));

        mockMvc.perform(post("/api/v1/me/notifications/{id}/read", bNotifId).with(asLearner(studentA)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));

        mockMvc.perform(post("/api/v1/me/notifications/{id}/read", Ids.newId()).with(asLearner(studentA)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));

        assertThat(readAtOf(bNotifId)).isNull();

        mockMvc.perform(post("/api/v1/me/notifications/read-all").with(asLearner(studentA)))
                .andExpect(status().isNoContent());

        assertThat(readAtOf(aNotifId)).isNotNull();
        assertThat(readAtOf(bNotifId)).isNull();
        mockMvc.perform(get("/api/v1/me/notifications/unread-count").with(asLearner(studentB)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(1));

        for (RequestPostProcessor admin : List.of(asUser(Permissions.GRADING_MANAGE), asPlatformAdmin())) {
            mockMvc.perform(get("/api/v1/me/notifications").with(admin)).andExpect(status().isForbidden());
            mockMvc.perform(get("/api/v1/me/notifications/unread-count").with(admin)).andExpect(status().isForbidden());
            mockMvc.perform(post("/api/v1/me/notifications/{id}/read", bNotifId).with(admin))
                    .andExpect(status().isForbidden());
            mockMvc.perform(post("/api/v1/me/notifications/read-all").with(admin)).andExpect(status().isForbidden());
        }

        mockMvc.perform(get("/api/v1/me/notifications")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/me/notifications/unread-count")).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/me/notifications/{id}/read", bNotifId)).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/me/notifications/read-all")).andExpect(status().isUnauthorized());

        assertThat(readAtOf(bNotifId)).isNull();
    }

    @Test
    void audit() throws Exception {
        drainOutbox();

        Learner studentA = createActiveLearner("notif-audit-a");
        Learner studentB = createActiveLearner("notif-audit-b");
        Instant now = Instant.parse("2026-12-12T03:00:00Z");

        UUID n1 = recordNotification(studentA.id(), Kind.ESSAY_GRADED, "AUD_1:" + Ids.newId(), Ids.newId(), Map.of(), now);
        UUID n2 = recordNotification(studentA.id(), Kind.ESSAY_REGRADED, "AUD_2:" + Ids.newId(), Ids.newId(), Map.of(), now.plusSeconds(1));
        UUID n3 = recordNotification(studentA.id(), Kind.APPEAL_APPROVED, "AUD_3:" + Ids.newId(), Ids.newId(), Map.of(), now.plusSeconds(2));
        UUID bNotifId = recordNotification(studentB.id(), Kind.ESSAY_GRADED, "AUD_B:" + Ids.newId(), Ids.newId(), Map.of(), now.plusSeconds(3));

        mockMvc.perform(post("/api/v1/me/notifications/{id}/read", n1).with(asLearner(studentA)))
                .andExpect(status().isNoContent());
        drainOutbox();

        List<Map<String, Object>> readEvents = jdbc.queryForList(
                """
                SELECT actor_id, actor_username, actor_type, target_type, target_id, outcome, after::text AS after_json
                FROM audit.audit_event
                WHERE module = ? AND action = ? AND target_id = ?
                """,
                StudentNotificationQuery.AUDIT_MODULE,
                StudentNotificationQuery.AUDIT_ACTION_READ,
                n1.toString());
        assertThat(readEvents).hasSize(1);
        Map<String, Object> readEvent = readEvents.getFirst();
        assertThat(readEvent.get("actor_id")).isEqualTo(studentA.id());
        assertThat(readEvent.get("actor_username")).isEqualTo(studentA.username());
        assertThat(((Number) readEvent.get("actor_type")).intValue()).isEqualTo(AuditActorType.USER.code());
        assertThat(readEvent.get("target_type")).isEqualTo(StudentNotificationQuery.AUDIT_TARGET_TYPE);
        assertThat(((Number) readEvent.get("outcome")).intValue()).isEqualTo(AuditOutcome.SUCCESS.code());

        mockMvc.perform(post("/api/v1/me/notifications/{id}/read", n1).with(asLearner(studentA)))
                .andExpect(status().isNoContent());
        drainOutbox();

        Long readCountAfterRepeat = jdbc.queryForObject(
                "SELECT COUNT(*) FROM audit.audit_event WHERE module = ? AND action = ? AND target_id = ?",
                Long.class,
                StudentNotificationQuery.AUDIT_MODULE,
                StudentNotificationQuery.AUDIT_ACTION_READ,
                n1.toString());
        assertThat(readCountAfterRepeat).isEqualTo(1L);

        mockMvc.perform(post("/api/v1/me/notifications/{id}/read", bNotifId).with(asLearner(studentA)))
                .andExpect(status().isNotFound());
        drainOutbox();

        Long idorAuditCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM audit.audit_event WHERE module = ? AND action = ? AND target_id = ?",
                Long.class,
                StudentNotificationQuery.AUDIT_MODULE,
                StudentNotificationQuery.AUDIT_ACTION_READ,
                bNotifId.toString());
        assertThat(idorAuditCount).isZero();

        mockMvc.perform(post("/api/v1/me/notifications/read-all").with(asLearner(studentA)))
                .andExpect(status().isNoContent());
        drainOutbox();

        List<Map<String, Object>> readAllEvents = jdbc.queryForList(
                """
                SELECT actor_id, actor_username, actor_type, target_type, target_id, outcome, after::text AS after_json
                FROM audit.audit_event
                WHERE module = ? AND action = ? AND target_id = ?
                """,
                StudentNotificationQuery.AUDIT_MODULE,
                StudentNotificationQuery.AUDIT_ACTION_READ_ALL,
                studentA.id().toString());
        assertThat(readAllEvents).hasSize(1);
        Map<String, Object> readAllEvent = readAllEvents.getFirst();
        assertThat(readAllEvent.get("actor_id")).isEqualTo(studentA.id());
        assertThat(readAllEvent.get("actor_username")).isEqualTo(studentA.username());
        assertThat(((Number) readAllEvent.get("actor_type")).intValue()).isEqualTo(AuditActorType.USER.code());
        assertThat(readAllEvent.get("target_type")).isEqualTo(StudentNotificationQuery.AUDIT_TARGET_TYPE);
        assertThat(((Number) readAllEvent.get("outcome")).intValue()).isEqualTo(AuditOutcome.SUCCESS.code());
        assertThat(readJson((String) readAllEvent.get("after_json")).path("updatedCount").asInt()).isEqualTo(2);
        assertThat(readAtOf(n2)).isNotNull();
        assertThat(readAtOf(n3)).isNotNull();

        mockMvc.perform(post("/api/v1/me/notifications/read-all").with(asLearner(studentA)))
                .andExpect(status().isNoContent());
        drainOutbox();

        Long readAllCountAfterRepeat = jdbc.queryForObject(
                "SELECT COUNT(*) FROM audit.audit_event WHERE module = ? AND action = ? AND target_id = ?",
                Long.class,
                StudentNotificationQuery.AUDIT_MODULE,
                StudentNotificationQuery.AUDIT_ACTION_READ_ALL,
                studentA.id().toString());
        assertThat(readAllCountAfterRepeat).isEqualTo(1L);
    }

    @Test
    void auditFailureRollsBackReadState() throws InterruptedException {
        Learner student = createActiveLearner("notif-tx");
        Instant now = Instant.parse("2026-12-12T04:00:00Z");
        UUID n1 = recordNotification(student.id(), Kind.ESSAY_GRADED, "TX_1:" + Ids.newId(), Ids.newId(), Map.of(), now);
        UUID n2 = recordNotification(student.id(), Kind.APPEAL_APPROVED, "TX_2:" + Ids.newId(), Ids.newId(), Map.of(), now.plusSeconds(1));

        AuditRecorder failingRecorder = event -> {
            throw new IllegalStateException("simulated audit failure");
        };
        ProxyFactory proxyFactory = new ProxyFactory(
                new StudentNotificationQuery(
                        repository, jdbc, failingRecorder, clock, realtimePublisher, principalKeyProperties));
        proxyFactory.addAdvice(new TransactionInterceptor(
                transactionManager, new AnnotationTransactionAttributeSource()));
        StudentNotificationQuery failingQuery = (StudentNotificationQuery) proxyFactory.getProxy();

        signalSink.clear();
        assertThatThrownBy(() -> failingQuery.markRead(student.id(), n1))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("simulated audit failure");
        assertThat(readAtOf(n1)).isNull();

        assertThatThrownBy(() -> failingQuery.markAllRead(student.id()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("simulated audit failure");
        assertThat(readAtOf(n1)).isNull();
        assertThat(readAtOf(n2)).isNull();
        assertThat(signalSink.awaitQuiet(Duration.ofMillis(250))).isTrue();
        assertThat(signalSink.recorded()).isEmpty();
    }

    @Test
    void rollbackAfterReadDoesNotSignalUntilCommit() throws InterruptedException {
        Learner student = createActiveLearner("notif-rollback-sig");
        Instant now = Instant.parse("2026-12-12T04:30:00Z");
        UUID n1 = recordNotification(student.id(), Kind.ESSAY_GRADED, "RB_1:" + Ids.newId(), Ids.newId(), Map.of(), now);
        UUID n2 = recordNotification(student.id(), Kind.APPEAL_APPROVED, "RB_2:" + Ids.newId(), Ids.newId(), Map.of(), now.plusSeconds(1));
        Signal expectedSignal =
                new Signal(Topic.LEARNER_BELL, null, new Audience.Owner(student.id(), Realm.APP, null));
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        signalSink.clear();

        tx.executeWithoutResult(status -> {
            query.markRead(student.id(), n1);
            assertThat(readAtOf(n1)).isNotNull();
            status.setRollbackOnly();
        });
        assertThat(readAtOf(n1)).isNull();
        assertThat(signalSink.awaitQuiet(Duration.ofMillis(250))).isTrue();
        assertThat(signalSink.recorded()).isEmpty();

        tx.executeWithoutResult(status -> {
            StudentNotificationQuery.ReadAllResult result =
                    query.readAll(student.id(), Set.of(), Optional.empty());
            assertThat(result).isEqualTo(new StudentNotificationQuery.ReadAllResult.Ok(2));
            assertThat(readAtOf(n1)).isNotNull();
            assertThat(readAtOf(n2)).isNotNull();
            status.setRollbackOnly();
        });
        assertThat(readAtOf(n1)).isNull();
        assertThat(readAtOf(n2)).isNull();
        assertThat(signalSink.awaitQuiet(Duration.ofMillis(250))).isTrue();
        assertThat(signalSink.recorded()).isEmpty();

        tx.executeWithoutResult(status -> query.markRead(student.id(), n1));
        assertThat(readAtOf(n1)).isNotNull();
        signalSink.awaitNext(Duration.ofSeconds(2));
        assertThat(signalSink.recorded()).containsExactly(expectedSignal);

        signalSink.clear();
        StudentNotificationQuery.ReadAllResult committed =
                tx.execute(status -> query.readAll(student.id(), Set.of(), Optional.empty()));
        assertThat(committed).isEqualTo(new StudentNotificationQuery.ReadAllResult.Ok(1));
        assertThat(readAtOf(n2)).isNotNull();
        signalSink.awaitNext(Duration.ofSeconds(2));
        assertThat(signalSink.recorded()).containsExactly(expectedSignal);
    }

    @Test
    void supportsAnnouncementReturnsAnnouncementItemsAndMarksRead() throws Exception {
        Learner student = createActiveLearner("notif-supports");
        Instant now = Instant.parse("2026-12-12T05:00:00Z");
        UUID sysId = recordNotification(
                student.id(), Kind.ESSAY_GRADED, "SUP_SYS:" + Ids.newId(), Ids.newId(), Map.of("examName", "Đề 1"), now);
        UUID annId = Ids.newId();
        UUID annNotifId = Ids.newId();
        jdbc.update(
                """
                INSERT INTO attempt.student_notification
                    (id, user_id, kind, source_key, attempt_id, announcement_id, payload, created_at)
                VALUES (?, ?, 'ANNOUNCEMENT', ?, NULL, ?, '{"title":"Tin mới","body":"Nội dung"}'::jsonb, ?)
                """,
                annNotifId,
                student.id(),
                "ANNOUNCEMENT:" + annId + ":" + student.id(),
                annId,
                Timestamp.from(now.plusSeconds(10)));

        mockMvc.perform(get("/api/v1/me/notifications/unread-count")
                        .param("supports", "ANNOUNCEMENT")
                        .with(asLearner(student)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(2));

        JsonNode page = readJson(mockMvc.perform(get("/api/v1/me/notifications")
                        .param("supports", "ANNOUNCEMENT")
                        .with(asLearner(student)))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8));
        assertThat(page.path("totalItems").asLong()).isEqualTo(2L);
        assertThat(page.path("items").get(0).path("id").asText()).isEqualTo(annNotifId.toString());
        assertThat(page.path("items").get(0).path("kind").asText()).isEqualTo("ANNOUNCEMENT");
        assertThat(page.path("items").get(1).path("id").asText()).isEqualTo(sysId.toString());

        mockMvc.perform(post("/api/v1/me/notifications/read-all")
                        .param("supports", "ANNOUNCEMENT")
                        .with(asLearner(student)))
                .andExpect(status().isNoContent());

        assertThat(readAtOf(sysId)).isNotNull();
        assertThat(readAtOf(annNotifId)).isNotNull();
    }

    @Test
    void readAllMismatchKeepsUnread() throws Exception {
        Learner student = createActiveLearner("notif-mismatch");
        Instant now = Instant.parse("2026-12-12T06:00:00Z");
        UUID n1 = recordNotification(
                student.id(), Kind.ESSAY_GRADED, "MIS_1:" + Ids.newId(), Ids.newId(), Map.of("examName", "Đề 1"), now);
        UUID annNotifId = insertAnnouncementNotification(student.id(), now.plusSeconds(10));
        signalSink.clear();

        String expectedHeader = PrincipalTag.of(Realm.APP, student.id(), principalKeyProperties.keyBytes()).value();

        mockMvc.perform(post("/api/v1/me/notifications/read-all")
                        .param("supports", "ANNOUNCEMENT")
                        .param("expectedPrincipal", "wrong-principal-tag")
                        .header(HttpHeaders.ACCEPT_LANGUAGE, "vi")
                        .with(asLearner(student)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PRINCIPAL_MISMATCH"))
                .andExpect(jsonPath("$.message").isNotEmpty())
                .andExpect(result -> assertThat(result.getResponse().getHeader(PrincipalTag.HEADER_NAME))
                        .isEqualTo(expectedHeader));

        mockMvc.perform(post("/api/v1/me/notifications/read-all")
                        .param("expectedPrincipal", "")
                        .header(HttpHeaders.ACCEPT_LANGUAGE, "en")
                        .with(asLearner(student)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PRINCIPAL_MISMATCH"))
                .andExpect(jsonPath("$.message").isNotEmpty());

        assertThat(readAtOf(n1)).isNull();
        assertThat(readAtOf(annNotifId)).isNull();
        assertThat(signalSink.awaitQuiet(Duration.ofMillis(250))).isTrue();
        assertThat(signalSink.recorded()).isEmpty();
    }

    @Test
    void readAllMatchingPrincipalMarksReadAndSignals() throws Exception {
        Learner student = createActiveLearner("notif-match");
        Instant now = Instant.parse("2026-12-12T06:10:00Z");
        UUID n1 = recordNotification(
                student.id(), Kind.ESSAY_GRADED, "MAT_1:" + Ids.newId(), Ids.newId(), Map.of("examName", "Đề 1"), now);
        UUID annNotifId = insertAnnouncementNotification(student.id(), now.plusSeconds(10));
        String matchingPrincipal = PrincipalTag.of(Realm.APP, student.id(), principalKeyProperties.keyBytes()).value();
        signalSink.clear();

        mockMvc.perform(post("/api/v1/me/notifications/read-all")
                        .param("supports", "ANNOUNCEMENT")
                        .param("expectedPrincipal", matchingPrincipal)
                        .with(asLearner(student)))
                .andExpect(status().isNoContent())
                .andExpect(result -> assertThat(result.getResponse().getHeader(PrincipalTag.HEADER_NAME))
                        .isEqualTo(matchingPrincipal));

        assertThat(readAtOf(n1)).isNotNull();
        assertThat(readAtOf(annNotifId)).isNotNull();
        signalSink.awaitNext(Duration.ofSeconds(2));
        assertThat(signalSink.recorded())
                .containsExactly(new Signal(
                        Topic.LEARNER_BELL, null, new Audience.Owner(student.id(), Realm.APP, null)));
    }

    @Test
    void markReadSignalsOwner() throws Exception {
        Learner student = createActiveLearner("notif-sig-one");
        Instant now = Instant.parse("2026-12-12T06:20:00Z");
        UUID n1 = recordNotification(
                student.id(), Kind.ESSAY_GRADED, "SIG_1:" + Ids.newId(), Ids.newId(), Map.of("examName", "Đề 1"), now);
        signalSink.clear();

        mockMvc.perform(post("/api/v1/me/notifications/{id}/read", n1).with(asLearner(student)))
                .andExpect(status().isNoContent());

        signalSink.awaitNext(Duration.ofSeconds(2));
        assertThat(signalSink.recorded())
                .containsExactly(new Signal(
                        Topic.LEARNER_BELL, null, new Audience.Owner(student.id(), Realm.APP, null)));
    }

    @Test
    void markReadAlreadyReadAndReadAllNoMatchingRowsDoNotSignal() throws Exception {
        Learner student = createActiveLearner("notif-nosig");
        Instant now = Instant.parse("2026-12-12T06:30:00Z");
        UUID n1 = recordNotification(
                student.id(), Kind.ESSAY_GRADED, "NSIG_1:" + Ids.newId(), Ids.newId(), Map.of("examName", "Đề 1"), now);
        UUID annNotifId = insertAnnouncementNotification(student.id(), now.plusSeconds(10));

        mockMvc.perform(post("/api/v1/me/notifications/{id}/read", n1).with(asLearner(student)))
                .andExpect(status().isNoContent());
        signalSink.awaitNext(Duration.ofSeconds(2));
        signalSink.clear();

        mockMvc.perform(post("/api/v1/me/notifications/{id}/read", n1).with(asLearner(student)))
                .andExpect(status().isNoContent());
        assertThat(signalSink.awaitQuiet(Duration.ofMillis(250))).isTrue();
        assertThat(signalSink.recorded()).isEmpty();

        mockMvc.perform(post("/api/v1/me/notifications/read-all").with(asLearner(student)))
                .andExpect(status().isNoContent());
        assertThat(readAtOf(annNotifId)).isNull();
        assertThat(signalSink.awaitQuiet(Duration.ofMillis(250))).isTrue();
        assertThat(signalSink.recorded()).isEmpty();
    }

    private UUID insertAnnouncementNotification(UUID userId, Instant createdAt) {
        UUID annId = Ids.newId();
        UUID annNotifId = Ids.newId();
        jdbc.update(
                """
                INSERT INTO attempt.student_notification
                    (id, user_id, kind, source_key, attempt_id, announcement_id, payload, created_at)
                VALUES (?, ?, 'ANNOUNCEMENT', ?, NULL, ?, '{"title":"Tin mới","body":"Nội dung"}'::jsonb, ?)
                """,
                annNotifId,
                userId,
                "ANNOUNCEMENT:" + annId + ":" + userId,
                annId,
                Timestamp.from(createdAt));
        return annNotifId;
    }

    private UUID recordNotification(
            UUID userId,
            Kind kind,
            String sourceKey,
            UUID attemptId,
            Map<String, Object> payload,
            Instant createdAt) {
        new TransactionTemplate(transactionManager).executeWithoutResult(
                status -> writer.record(userId, kind, sourceKey, attemptId, payload));
        UUID id = jdbc.queryForObject(
                "SELECT id FROM attempt.student_notification WHERE source_key = ?",
                UUID.class,
                sourceKey);
        jdbc.update(
                "UPDATE attempt.student_notification SET created_at = ? WHERE id = ?",
                Timestamp.from(createdAt),
                id);
        return id;
    }

    private Timestamp readAtOf(UUID notificationId) {
        return jdbc.queryForObject(
                "SELECT read_at FROM attempt.student_notification WHERE id = ?",
                Timestamp.class,
                notificationId);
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
