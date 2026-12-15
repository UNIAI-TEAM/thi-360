package vn.unicom.thi360.notification.announcement.dispatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.dao.CannotSerializeTransactionException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.attempt.spi.AnnouncementNotificationSink;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRepository;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;
import vn.unicom.thi360.identity.push.PushDeviceTestSupport;
import vn.unicom.thi360.identity.push.PushDeviceTestSupport.TestStudent;
import vn.unicom.thi360.notification.announcement.AnnouncementTestSupport;
import vn.unicom.thi360.notification.announcement.application.AudienceResolver;
import vn.unicom.thi360.shared.testapi.MutableClock;

@Import(AnnouncementTestSupport.MutableClockConfig.class)
class AnnouncementResumeIT extends AbstractIntegrationTest {

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private CatalogLookup catalogLookup;

    @Autowired
    private PromotionRepository promotionRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private MutableClock mutableClock;

    @Autowired
    private AnnouncementDispatcher announcementDispatcher;

    @Autowired
    private AnnouncementDispatchStore dispatchStore;

    @Autowired
    private AudienceResolver audienceResolver;

    @MockitoSpyBean
    private AnnouncementNotificationSink notificationSink;

    private CommerceTestFixtures fixtures;
    private final List<UUID> createdAnnouncements = new ArrayList<>();
    private final List<UUID> createdUsers = new ArrayList<>();

    @BeforeEach
    void setUp() {
        reset(notificationSink);
        mutableClock.setAt(AnnouncementTestSupport.DEFAULT_NOW);
        fixtures = new CommerceTestFixtures(
                jdbc, objectMapper, catalogLookup, promotionRepository, testSecuritySupport, transactionManager);
    }

    @AfterEach
    void tearDown() {
        reset(notificationSink);
        mutableClock.reset();
        for (UUID id : new ArrayList<>(createdAnnouncements)) {
            jdbc.update("DELETE FROM attempt.student_notification WHERE announcement_id = ?", id);
        }
        AnnouncementTestSupport.cleanupAnnouncements(jdbc, createdAnnouncements);
        createdAnnouncements.clear();
        AnnouncementDispatchTestSupport.cleanupOrdersAndUsersBulk(jdbc, transactionManager, createdUsers);
        fixtures.cleanup();
    }

    @Test
    void resumes1200RecipientsAfterBatch2FailureWithBrandNewWorkerAndFrozenAudience() {
        final int initialBuyers = 1200;
        var exam = fixtures.insertOnSaleProduct("HSA", 100_000L, 1);
        Instant now = mutableClock.instant();

        List<UUID> buyerIds = AnnouncementDispatchTestSupport.bulkInsertStudents(jdbc, initialBuyers, "res", now);
        createdUsers.addAll(buyerIds);
        AnnouncementDispatchTestSupport.bulkInsertPaidOrders(jdbc, transactionManager, buyerIds, exam.examId(), now);

        UUID announcementId = AnnouncementDispatchTestSupport.insertAnnouncementSql(
                jdbc, "Thong bao 1200", "Noi dung 1200",
                null, null, null, null,
                "BUYERS", "EXAM", exam.examId(),
                "NOW", now, initialBuyers, null);
        createdAnnouncements.add(announcementId);

        assertThat(announcementDispatcher.runOnce()).isTrue();
        assertThat(AnnouncementDispatchTestSupport.readStatus(jdbc, announcementId)).isEqualTo("SENDING");
        assertThat(jdbc.queryForObject(
                "SELECT recipient_count FROM notification.announcement WHERE id = ?", Integer.class, announcementId))
                .isEqualTo(initialBuyers);

        TestStudent lateBuyer = PushDeviceTestSupport.createStudentInDb(jdbc, "resume-late", "vi");
        createdUsers.add(lateBuyer.id());
        AnnouncementDispatchTestSupport.bulkInsertPaidOrders(jdbc, transactionManager, List.of(lateBuyer.id()), exam.examId(), now);

        AtomicInteger sinkCalls = new AtomicInteger();
        doAnswer(inv -> {
                    if (sinkCalls.incrementAndGet() == 2) {
                        throw new CannotSerializeTransactionException(
                                "simulated batch 2 failure", new SQLException("serialization failure", "40001"));
                    }
                    return inv.callRealMethod();
                })
                .when(notificationSink)
                .insert(eq(announcementId), any(), anyList());

        assertThat(announcementDispatcher.runOnce()).isTrue();
        assertThat(AnnouncementDispatchTestSupport.countNotifications(jdbc, announcementId)).isEqualTo(500);
        assertThat(AnnouncementDispatchTestSupport.readStatus(jdbc, announcementId)).isEqualTo("SENDING");

        assertThat(announcementDispatcher.runOnce()).isFalse();
        assertThat(AnnouncementDispatchTestSupport.countNotifications(jdbc, announcementId)).isEqualTo(500);
        assertThat(AnnouncementDispatchTestSupport.readStatus(jdbc, announcementId)).isEqualTo("SENDING");

        reset(notificationSink);

        AnnouncementDispatcher freshWorker = new AnnouncementDispatcher(
                dispatchStore, audienceResolver, notificationSink, transactionManager, mutableClock);

        int cycles = 0;
        while (freshWorker.runOnce()) {
            cycles++;
            assertThat(cycles).isLessThanOrEqualTo(5);
        }

        assertThat(AnnouncementDispatchTestSupport.readStatus(jdbc, announcementId)).isEqualTo("SENT");
        assertThat(AnnouncementDispatchTestSupport.countNotifications(jdbc, announcementId)).isEqualTo(initialBuyers);

        Integer distinctUsers = jdbc.queryForObject(
                "SELECT COUNT(DISTINCT user_id) FROM attempt.student_notification WHERE announcement_id = ?",
                Integer.class,
                announcementId);
        assertThat(distinctUsers).isEqualTo(initialBuyers);

        Integer pendingRecipients = jdbc.queryForObject(
                "SELECT COUNT(*) FROM notification.announcement_recipient WHERE announcement_id = ? AND notification_id IS NULL",
                Integer.class,
                announcementId);
        assertThat(pendingRecipients).isZero();

        Integer lateBuyerNotified = jdbc.queryForObject(
                "SELECT COUNT(*) FROM attempt.student_notification WHERE announcement_id = ? AND user_id = ?",
                Integer.class,
                announcementId,
                lateBuyer.id());
        assertThat(lateBuyerNotified).isZero();
    }
}
