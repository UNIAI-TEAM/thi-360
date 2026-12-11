package vn.unicom.thi360.attempt.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.attempt.notification.StudentNotificationWriter.Kind;
import vn.unicom.thi360.shared.ids.Ids;

class StudentNotificationWriterIT extends AbstractIntegrationTest {

    @Autowired private StudentNotificationWriter writer;
    @Autowired private StudentNotificationRepository repository;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PlatformTransactionManager transactionManager;

    private final List<UUID> userIds = new ArrayList<>();

    @AfterEach
    void cleanup() {
        for (UUID userId : userIds) {
            jdbc.update("DELETE FROM attempt.student_notification WHERE user_id = ?", userId);
        }
        userIds.clear();
    }

    @Test
    void recordIsIdempotentBySourceKeyInsideTransaction() {
        UUID userId = Ids.newId();
        UUID attemptId = Ids.newId();
        userIds.add(userId);
        String sourceKey = "ESSAY_GRADED:" + attemptId;
        TransactionTemplate tx = new TransactionTemplate(transactionManager);

        tx.executeWithoutResult(status -> {
            writer.record(userId, Kind.ESSAY_GRADED, sourceKey, attemptId, Map.of("score", "8.5", "examName", "Đề 1"));
            writer.record(userId, Kind.ESSAY_GRADED, sourceKey, attemptId, Map.of("score", "9.0", "examName", "Đề 1"));
        });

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
        assertThat(saved.getPayload().get("score")).isEqualTo("8.5");
        assertThat(saved.getKind()).isEqualTo(Kind.ESSAY_GRADED);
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
    }
}
