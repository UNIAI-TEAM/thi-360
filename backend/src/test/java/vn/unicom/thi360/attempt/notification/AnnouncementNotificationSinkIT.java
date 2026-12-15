package vn.unicom.thi360.attempt.notification;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.attempt.spi.AnnouncementContent;
import vn.unicom.thi360.attempt.spi.AnnouncementNotificationSink;
import vn.unicom.thi360.attempt.spi.InsertedNotification;
import vn.unicom.thi360.attempt.spi.ProductLink;
import vn.unicom.thi360.attempt.spi.StudentNotificationListener;
import vn.unicom.thi360.shared.ids.Ids;

@Import(AnnouncementNotificationSinkIT.RecordingListenerConfig.class)
class AnnouncementNotificationSinkIT extends AbstractIntegrationTest {

    @TestConfiguration
    static class RecordingListenerConfig {

        @Bean
        RecordingListener recordingAnnouncementListener() {
            return new RecordingListener();
        }
    }

    static class RecordingListener implements StudentNotificationListener {

        private final List<List<InsertedNotification>> batches = new CopyOnWriteArrayList<>();

        @Override
        public void onInserted(List<InsertedNotification> rows) {
            batches.add(List.copyOf(rows));
        }

        List<List<InsertedNotification>> batches() {
            return batches;
        }

        void clear() {
            batches.clear();
        }
    }

    @Autowired private AnnouncementNotificationSink sink;
    @Autowired private RecordingListener recordingListener;
    @Autowired private JdbcTemplate jdbc;

    private final List<UUID> announcementIds = new ArrayList<>();

    @AfterEach
    void cleanup() {
        recordingListener.clear();
        for (UUID announcementId : announcementIds) {
            jdbc.update("DELETE FROM attempt.student_notification WHERE announcement_id = ?", announcementId);
        }
        announcementIds.clear();
    }

    @Test
    void insertsBatchIdempotentlyAndNotifiesListenerOnlyForNewRows() {
        UUID announcementId = Ids.newId();
        announcementIds.add(announcementId);
        UUID u1 = Ids.newId();
        UUID u2 = Ids.newId();
        UUID u3 = Ids.newId();
        UUID u4 = Ids.newId();
        AnnouncementContent content = new AnnouncementContent(
                "Mở đề mới", "Đề thi thử mới đã sẵn sàng", new ProductLink("EXAM", "DE-2026"));

        Map<UUID, UUID> firstResult = sink.insert(announcementId, content, List.of(u1, u2, u3));

        assertThat(firstResult).hasSize(3).containsKeys(u1, u2, u3);
        assertThat(recordingListener.batches()).hasSize(1);
        assertThat(recordingListener.batches().getFirst())
                .containsExactlyInAnyOrder(
                        new InsertedNotification(firstResult.get(u1), u1, announcementId),
                        new InsertedNotification(firstResult.get(u2), u2, announcementId),
                        new InsertedNotification(firstResult.get(u3), u3, announcementId));

        recordingListener.clear();

        Map<UUID, UUID> secondResult = sink.insert(announcementId, content, List.of(u2, u3, u4));

        assertThat(secondResult).hasSize(3).containsKeys(u2, u3, u4);
        assertThat(secondResult.get(u2)).isEqualTo(firstResult.get(u2));
        assertThat(secondResult.get(u3)).isEqualTo(firstResult.get(u3));
        assertThat(secondResult.get(u4)).isNotNull().isNotIn(firstResult.values());
        assertThat(recordingListener.batches()).hasSize(1);
        assertThat(recordingListener.batches().getFirst())
                .containsExactly(new InsertedNotification(secondResult.get(u4), u4, announcementId));

        Integer totalRows = jdbc.queryForObject(
                "SELECT COUNT(*) FROM attempt.student_notification WHERE announcement_id = ?",
                Integer.class,
                announcementId);
        assertThat(totalRows).isEqualTo(4);

        String sourceKey = jdbc.queryForObject(
                "SELECT source_key FROM attempt.student_notification WHERE id = ?",
                String.class,
                secondResult.get(u4));
        assertThat(sourceKey).isEqualTo("ANNOUNCEMENT:" + announcementId + ":" + u4);
    }
}
