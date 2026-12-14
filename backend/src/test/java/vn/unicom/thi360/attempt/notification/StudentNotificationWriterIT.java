package vn.unicom.thi360.attempt.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.attempt.notification.StudentNotificationWriter.Kind;
import vn.unicom.thi360.attempt.spi.InsertedNotification;
import vn.unicom.thi360.attempt.spi.StudentNotificationListener;
import vn.unicom.thi360.shared.ids.Ids;

@Import(StudentNotificationWriterIT.RecordingListenerConfig.class)
class StudentNotificationWriterIT extends AbstractIntegrationTest {

    private static final String TEST_LISTENER_TABLE = "attempt.t1_test_listener_event";

    @TestConfiguration
    static class RecordingListenerConfig {

        @Bean
        StudentNotificationListener sqlRecordingNotificationListener(JdbcTemplate jdbcTemplate) {
            return rows -> {
                for (InsertedNotification row : rows) {
                    jdbcTemplate.update(
                            "INSERT INTO " + TEST_LISTENER_TABLE
                                    + " (notification_id, user_id, announcement_id) VALUES (?, ?, ?)",
                            row.notificationId(),
                            row.userId(),
                            row.announcementId());
                }
            };
        }
    }

    @Autowired private StudentNotificationWriter writer;
    @Autowired private StudentNotificationRepository repository;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private Clock clock;
    @Autowired private PlatformTransactionManager transactionManager;

    private final List<UUID> userIds = new ArrayList<>();

    @BeforeEach
    void ensureListenerTable() {
        jdbc.execute(
                """
                CREATE TABLE IF NOT EXISTS attempt.t1_test_listener_event (
                    notification_id uuid NOT NULL,
                    user_id uuid NOT NULL,
                    announcement_id uuid NULL
                )
                """);
    }

    @AfterEach
    void cleanup() {
        for (UUID userId : userIds) {
            jdbc.update("DELETE FROM attempt.t1_test_listener_event WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM attempt.student_notification WHERE user_id = ?", userId);
        }
        userIds.clear();
        jdbc.execute("DROP TABLE IF EXISTS attempt.t1_test_listener_event");
    }

    @Test
    void recordIsIdempotentBySourceKeyInsideTransaction() {
        UUID userId = Ids.newId();
        UUID attemptId = Ids.newId();
        userIds.add(userId);
        String sourceKey = "ESSAY_GRADED:" + attemptId;
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        AtomicReference<Optional<UUID>> firstId = new AtomicReference<>();
        AtomicReference<Optional<UUID>> secondId = new AtomicReference<>();

        tx.executeWithoutResult(status -> {
            firstId.set(writer.record(
                    userId, Kind.ESSAY_GRADED, sourceKey, attemptId, Map.of("score", "8.5", "examName", "Đề 1")));
            secondId.set(writer.record(
                    userId, Kind.ESSAY_GRADED, sourceKey, attemptId, Map.of("score", "9.0", "examName", "Đề 1")));
        });

        assertThat(firstId.get()).isPresent();
        assertThat(secondId.get()).isEmpty();

        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM attempt.student_notification WHERE source_key = ?",
                Integer.class,
                sourceKey);
        assertThat(count).isEqualTo(1);
        assertThat(repository.countByUserIdAndReadAtIsNull(userId)).isEqualTo(1L);
        StudentNotification saved = repository
                .findByUserIdOrderByCreatedAtDesc(userId, org.springframework.data.domain.PageRequest.of(0, 10))
                .getContent()
                .getFirst();
        assertThat(saved.getId()).isEqualTo(firstId.get().orElseThrow());
        assertThat(saved.getPayload().get("score")).isEqualTo("8.5");
        assertThat(saved.getKind()).isEqualTo(Kind.ESSAY_GRADED);

        List<InsertedNotification> recorded = jdbc.query(
                "SELECT notification_id, user_id, announcement_id FROM attempt.t1_test_listener_event WHERE user_id = ?",
                (rs, rowNum) -> new InsertedNotification(
                        rs.getObject("notification_id", UUID.class),
                        rs.getObject("user_id", UUID.class),
                        rs.getObject("announcement_id", UUID.class)),
                userId);
        assertThat(recorded).containsExactly(new InsertedNotification(saved.getId(), userId, null));
    }

    @Test
    void recordOutsideTransactionThrowsIllegalTransactionStateException() {
        UUID userId = Ids.newId();
        UUID attemptId = Ids.newId();
        userIds.add(userId);

        assertThatThrownBy(() -> writer.record(
                userId,
                Kind.APPEAL_APPROVED,
                "APPEAL_APPROVED:" + Ids.newId(),
                attemptId,
                Map.of("examName", "Đề 2")))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    void rollbackRevertsNotificationAtomically() {
        UUID userId = Ids.newId();
        UUID attemptId = Ids.newId();
        userIds.add(userId);
        String sourceKey = "ESSAY_REGRADED:" + Ids.newId();
        TransactionTemplate tx = new TransactionTemplate(transactionManager);

        tx.executeWithoutResult(status -> {
            writer.record(userId, Kind.ESSAY_REGRADED, sourceKey, attemptId, Map.of("before", "7", "after", "8"));
            status.setRollbackOnly();
        });

        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM attempt.student_notification WHERE source_key = ?",
                Integer.class,
                sourceKey);
        assertThat(count).isZero();

        Integer listenerCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM attempt.t1_test_listener_event WHERE user_id = ?",
                Integer.class,
                userId);
        assertThat(listenerCount).isZero();
    }

    @Test
    void writerWithNoListenersRecordsNormally() {
        UUID userId = Ids.newId();
        UUID attemptId = Ids.newId();
        userIds.add(userId);
        String sourceKey = "NO_LISTENER:" + attemptId;
        JdbcStudentNotificationWriter standaloneWriter =
                new JdbcStudentNotificationWriter(jdbc, objectMapper, clock, List.of());

        Optional<UUID> inserted = new TransactionTemplate(transactionManager)
                .execute(status -> standaloneWriter.record(
                        userId, Kind.ESSAY_GRADED, sourceKey, attemptId, Map.of("examName", "Đề không listener")));

        assertThat(inserted).isPresent();
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM attempt.student_notification WHERE id = ?",
                Integer.class,
                inserted.orElseThrow());
        assertThat(count).isEqualTo(1);
    }

    @Test
    void springContextWithNoListenerBeansWiresWriterAndRecordsNormally() {
        UUID userId = Ids.newId();
        UUID attemptId = Ids.newId();
        userIds.add(userId);
        String sourceKey = "NO_LISTENER_CTX:" + attemptId;

        try (AnnotationConfigApplicationContext isolatedContext = new AnnotationConfigApplicationContext()) {
            isolatedContext.registerBean(JdbcTemplate.class, () -> jdbc);
            isolatedContext.registerBean(ObjectMapper.class, () -> objectMapper);
            isolatedContext.registerBean(Clock.class, () -> clock);
            isolatedContext.register(JdbcStudentNotificationWriter.class);
            isolatedContext.refresh();

            assertThat(isolatedContext.getBeansOfType(StudentNotificationListener.class)).isEmpty();
            StudentNotificationWriter isolatedWriter = isolatedContext.getBean(StudentNotificationWriter.class);

            Optional<UUID> inserted = new TransactionTemplate(transactionManager)
                    .execute(status -> isolatedWriter.record(
                            userId,
                            Kind.ESSAY_GRADED,
                            sourceKey,
                            attemptId,
                            Map.of("examName", "Đề context không listener")));

            assertThat(inserted).isPresent();
            Integer count = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM attempt.student_notification WHERE id = ?",
                    Integer.class,
                    inserted.orElseThrow());
            assertThat(count).isEqualTo(1);
        }
    }
}
