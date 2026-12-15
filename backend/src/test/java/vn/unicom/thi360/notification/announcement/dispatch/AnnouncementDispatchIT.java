package vn.unicom.thi360.notification.announcement.dispatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.attempt.spi.AnnouncementNotificationSink;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRepository;
import vn.unicom.thi360.commerce.spi.SaleProduct;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;
import vn.unicom.thi360.identity.push.PushDeviceTestSupport;
import vn.unicom.thi360.identity.push.PushDeviceTestSupport.TestStudent;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.notification.announcement.AnnouncementTestSupport;
import vn.unicom.thi360.notification.announcement.api.AnnouncementAudienceRequest;
import vn.unicom.thi360.notification.announcement.api.AnnouncementProductRef;
import vn.unicom.thi360.notification.announcement.api.AnnouncementRequest;
import vn.unicom.thi360.notification.announcement.api.AnnouncementTimingRequest;
import vn.unicom.thi360.notification.announcement.application.AudienceResolver;
import vn.unicom.thi360.notification.announcement.domain.AudienceType;
import vn.unicom.thi360.notification.announcement.domain.TimingMode;
import vn.unicom.thi360.shared.security.SessionStore;
import vn.unicom.thi360.shared.testapi.MutableClock;

@Import(AnnouncementTestSupport.MutableClockConfig.class)
class AnnouncementDispatchIT extends AbstractIntegrationTest {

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
    private SessionStore sessionStore;

    @Autowired
    private MutableClock mutableClock;

    @Autowired
    private AnnouncementDispatcher announcementDispatcher;

    @Autowired
    private AnnouncementDispatchStore dispatchStore;

    @Autowired
    private AudienceResolver audienceResolver;

    @Autowired
    private AnnouncementNotificationSink notificationSink;

    private CommerceTestFixtures fixtures;
    private final List<UUID> createdAnnouncements = new ArrayList<>();
    private final List<UUID> createdUserIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        mutableClock.setAt(AnnouncementTestSupport.DEFAULT_NOW);
        fixtures = new CommerceTestFixtures(
                jdbc, objectMapper, catalogLookup, promotionRepository, testSecuritySupport, transactionManager);
    }

    @AfterEach
    void tearDown() {
        mutableClock.reset();
        for (UUID id : new ArrayList<>(createdAnnouncements)) {
            jdbc.update("DELETE FROM attempt.student_notification WHERE announcement_id = ?", id);
        }
        AnnouncementTestSupport.cleanupAnnouncements(jdbc, createdAnnouncements);
        createdAnnouncements.clear();
        for (UUID userId : createdUserIds) {
            sessionStore.deleteAllSessions(userId);
        }
        AnnouncementDispatchTestSupport.cleanupOrdersAndUsersBulk(jdbc, createdUserIds);
        fixtures.cleanup();
    }

    @Test
    void sendNowDeliversToAllAndMarksSent() throws Exception {
        Instant now = mutableClock.instant();
        TestStudent s1 = createStudent("disp-now-1");
        TestStudent s2 = createStudent("disp-now-2");
        TestStudent s3 = createStudent("disp-now-3");

        String sid1 = PushDeviceTestSupport.createMobileSession(sessionStore, s1.id());
        String sid2 = PushDeviceTestSupport.createMobileSession(sessionStore, s2.id());

        UUID reg1Ios = PushDeviceTestSupport.insertDeviceRow(
                jdbc, UUID.randomUUID(), s1.id(), sid1, "IOS", PushDeviceTestSupport.mockToken(),
                "development", "vi", "1.0.1", 1, 1L, true, null, now);
        UUID reg1Android = PushDeviceTestSupport.insertDeviceRow(
                jdbc, UUID.randomUUID(), s1.id(), sid1, "ANDROID", PushDeviceTestSupport.mockToken(),
                null, "vi", "1.0.1", 1, 1L, true, null, now);
        UUID reg2Android = PushDeviceTestSupport.insertDeviceRow(
                jdbc, UUID.randomUUID(), s2.id(), sid2, "ANDROID", PushDeviceTestSupport.mockToken(),
                null, "vi", "1.0.1", 1, 1L, true, null, now);

        UUID announcementId = insertAnnouncementSql(
                "Lich thi moi",
                "Cap nhat lich thi chinh thuc",
                "EXAM",
                UUID.randomUUID(),
                "EX-SNAP-01",
                "De thi snapshot",
                "SELECTED",
                null,
                null,
                "NOW",
                now,
                3,
                List.of(s1.id(), s2.id(), s3.id()));

        announcementDispatcher.runOnce();
        String statusAfterFirstRun = jdbc.queryForObject(
                "SELECT status FROM notification.announcement WHERE id = ?",
                String.class,
                announcementId);

        announcementDispatcher.runOnce();

        String finalStatus = jdbc.queryForObject(
                "SELECT status FROM notification.announcement WHERE id = ?",
                String.class,
                announcementId);
        Integer notifCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM attempt.student_notification WHERE announcement_id = ?",
                Integer.class,
                announcementId);

        assertThat(finalStatus).as("announcement status after two runOnce cycles").isEqualTo("SENT");
        assertThat(notifCount).as("bell notification rows created").isEqualTo(3);
        assertThat(statusAfterFirstRun).as("announcement status after first runOnce cycle").isEqualTo("SENDING");

        Integer recipientCount = jdbc.queryForObject(
                "SELECT recipient_count FROM notification.announcement WHERE id = ?",
                Integer.class,
                announcementId);
        assertThat(recipientCount).isEqualTo(3);

        List<String> payloads = jdbc.queryForList(
                "SELECT payload::text FROM attempt.student_notification WHERE announcement_id = ?",
                String.class,
                announcementId);
        assertThat(payloads).hasSize(3);
        for (String raw : payloads) {
            JsonNode node = objectMapper.readTree(raw);
            assertThat(node.path("title").asText()).isEqualTo("Lich thi moi");
            assertThat(node.path("body").asText()).isEqualTo("Cap nhat lich thi chinh thuc");
            assertThat(node.path("link").path("type").asText()).isEqualTo("EXAM");
            assertThat(node.path("link").path("code").asText()).isEqualTo("EX-SNAP-01");
        }

        List<UUID> jobRegistrations = jdbc.queryForList(
                "SELECT registration_id FROM notification.push_job WHERE announcement_id = ?",
                UUID.class,
                announcementId);
        assertThat(jobRegistrations).containsExactlyInAnyOrder(reg1Ios, reg1Android, reg2Android);
    }

    @Test
    void emptyAudienceMarksSentZeroInFirstRunOnceAndRestartHasNothingLeft() {
        var emptyExam = fixtures.insertOnSaleProduct("HSA", 100_000L, 1);
        Instant now = mutableClock.instant();
        UUID announcementId = insertAnnouncementSql(
                "Khong co nguoi mua",
                "Noi dung",
                null,
                null,
                null,
                null,
                "BUYERS",
                "EXAM",
                emptyExam.examId(),
                "NOW",
                now,
                0,
                null);

        boolean firstProgressed = announcementDispatcher.runOnce();
        assertThat(firstProgressed).isTrue();

        var row = jdbc.queryForMap(
                "SELECT status, version, recipient_count, started_at, finished_at FROM notification.announcement WHERE id = ?",
                announcementId);
        assertThat(row.get("status")).isEqualTo("SENT");
        assertThat(row.get("version")).isEqualTo(1);
        assertThat(row.get("recipient_count")).isEqualTo(0);
        assertThat(row.get("started_at")).isNotNull();
        assertThat(row.get("finished_at")).isNotNull();

        Integer recipientRows = jdbc.queryForObject(
                "SELECT COUNT(*) FROM notification.announcement_recipient WHERE announcement_id = ?",
                Integer.class,
                announcementId);
        Integer notifRows = jdbc.queryForObject(
                "SELECT COUNT(*) FROM attempt.student_notification WHERE announcement_id = ?",
                Integer.class,
                announcementId);
        assertThat(recipientRows).isZero();
        assertThat(notifRows).isZero();

        AnnouncementDispatcher restartedWorker = new AnnouncementDispatcher(
                dispatchStore, audienceResolver, notificationSink, transactionManager, mutableClock);
        assertThat(restartedWorker.runOnce()).isFalse();
        assertThat(jdbc.queryForObject(
                "SELECT version FROM notification.announcement WHERE id = ?", Integer.class, announcementId))
                .isEqualTo(1);
    }

    @Test
    void discontinuedLinkAndAudienceProductsStillResolveBuyersAndKeepSnapshottedLinkCode() throws Exception {
        var linkExam = fixtures.insertOnSaleProduct("HSA", 100_000L, 1);
        var audienceExam = fixtures.insertOnSaleProduct("HSA", 120_000L, 1);
        TestStudent buyer1 = createStudent("disp-disc-1");
        TestStudent buyer2 = createStudent("disp-disc-2");
        TestStudent nonBuyer = createStudent("disp-disc-no");

        insertPaidOrderForExam(buyer1.id(), audienceExam.examId());
        insertPaidOrderForExam(buyer2.id(), audienceExam.examId());

        String createRaw = mockMvc.perform(post("/api/v1/admin/announcements")
                        .with(asUser(Permissions.ANNOUNCEMENT_MODIFY, Permissions.ANNOUNCEMENT_VIEW))
                        .header("Idempotency-Key", "disc-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new AnnouncementRequest(
                                "Thong bao de cu",
                                "De da ngung ban van gui duoc",
                                new AnnouncementProductRef(SaleProduct.Type.EXAM, linkExam.examId()),
                                new AnnouncementAudienceRequest(
                                        AudienceType.BUYERS,
                                        new AnnouncementProductRef(SaleProduct.Type.EXAM, audienceExam.examId()),
                                        null),
                                new AnnouncementTimingRequest(TimingMode.NOW, null)))))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        UUID announcementId = UUID.fromString(objectMapper.readTree(createRaw).path("id").asText());
        createdAnnouncements.add(announcementId);

        fixtures.updateStorefrontPriceAndVersion(linkExam.examId(), 100_000L, 1, "DISCONTINUED");
        fixtures.updateStorefrontPriceAndVersion(audienceExam.examId(), 120_000L, 1, "DISCONTINUED");

        assertThat(announcementDispatcher.runOnce()).isTrue();
        assertThat(announcementDispatcher.runOnce()).isTrue();

        assertThat(jdbc.queryForObject(
                "SELECT status FROM notification.announcement WHERE id = ?", String.class, announcementId))
                .isEqualTo("SENT");
        assertThat(jdbc.queryForObject(
                "SELECT recipient_count FROM notification.announcement WHERE id = ?", Integer.class, announcementId))
                .isEqualTo(2);

        List<UUID> notifiedUsers = jdbc.queryForList(
                "SELECT user_id FROM attempt.student_notification WHERE announcement_id = ?",
                UUID.class,
                announcementId);
        assertThat(notifiedUsers).containsExactlyInAnyOrder(buyer1.id(), buyer2.id());
        assertThat(notifiedUsers).doesNotContain(nonBuyer.id());

        List<String> payloads = jdbc.queryForList(
                "SELECT payload::text FROM attempt.student_notification WHERE announcement_id = ?",
                String.class,
                announcementId);
        for (String raw : payloads) {
            JsonNode node = objectMapper.readTree(raw);
            assertThat(node.path("link").path("type").asText()).isEqualTo("EXAM");
            assertThat(node.path("link").path("code").asText()).isEqualTo(linkExam.code());
        }
    }

    @Test
    void selectedAudienceSkipsSoftDeletedStudentAfterCreation() {
        Instant now = mutableClock.instant();
        TestStudent active = createStudent("disp-sel-ok");
        TestStudent deletedLater = createStudent("disp-sel-del");

        String sidOk = PushDeviceTestSupport.createMobileSession(sessionStore, active.id());
        String sidDel = PushDeviceTestSupport.createMobileSession(sessionStore, deletedLater.id());
        UUID regOk = PushDeviceTestSupport.insertDeviceRow(
                jdbc, UUID.randomUUID(), active.id(), sidOk, "ANDROID", PushDeviceTestSupport.mockToken(),
                null, "vi", "1.0.1", 1, 1L, true, null, now);
        PushDeviceTestSupport.insertDeviceRow(
                jdbc, UUID.randomUUID(), deletedLater.id(), sidDel, "ANDROID", PushDeviceTestSupport.mockToken(),
                null, "vi", "1.0.1", 1, 1L, true, null, now);

        UUID announcementId = insertAnnouncementSql(
                "Chon 2 xoa 1",
                "Chi gui nguoi con hoat dong",
                null,
                null,
                null,
                null,
                "SELECTED",
                null,
                null,
                "NOW",
                now,
                2,
                List.of(active.id(), deletedLater.id()));

        jdbc.update("UPDATE identity.user_account SET deleted_at = ? WHERE id = ?",
                Timestamp.from(now), deletedLater.id());

        announcementDispatcher.runOnce();
        announcementDispatcher.runOnce();

        assertThat(jdbc.queryForObject(
                "SELECT status FROM notification.announcement WHERE id = ?", String.class, announcementId))
                .isEqualTo("SENT");
        assertThat(jdbc.queryForObject(
                "SELECT recipient_count FROM notification.announcement WHERE id = ?", Integer.class, announcementId))
                .isEqualTo(1);
        assertThat(jdbc.queryForList(
                "SELECT user_id FROM attempt.student_notification WHERE announcement_id = ?",
                UUID.class,
                announcementId))
                .containsExactly(active.id());
        assertThat(jdbc.queryForList(
                "SELECT registration_id FROM notification.push_job WHERE announcement_id = ?",
                UUID.class,
                announcementId))
                .containsExactly(regOk);
    }

    @Test
    void scheduledAnnouncementDoesNotRunBeforeScheduledAtAndRunsOnFirstCycleAtOrAfter() {
        Instant now = mutableClock.instant();
        Instant scheduledAt = now.plus(Duration.ofMinutes(10));
        TestStudent student = createStudent("disp-sched");

        UUID announcementId = insertAnnouncementSql(
                "Hen gio",
                "Khong chay som",
                null,
                null,
                null,
                null,
                "SELECTED",
                null,
                null,
                "SCHEDULED",
                scheduledAt,
                1,
                List.of(student.id()));

        assertThat(announcementDispatcher.runOnce()).isFalse();
        assertThat(jdbc.queryForObject(
                "SELECT status FROM notification.announcement WHERE id = ?", String.class, announcementId))
                .isEqualTo("SCHEDULED");

        mutableClock.setAt(scheduledAt.minusMillis(1));
        assertThat(announcementDispatcher.runOnce()).isFalse();
        assertThat(jdbc.queryForObject(
                "SELECT status FROM notification.announcement WHERE id = ?", String.class, announcementId))
                .isEqualTo("SCHEDULED");

        mutableClock.setAt(scheduledAt);
        assertThat(announcementDispatcher.runOnce()).isTrue();
        assertThat(jdbc.queryForObject(
                "SELECT status FROM notification.announcement WHERE id = ?", String.class, announcementId))
                .isEqualTo("SENDING");

        assertThat(announcementDispatcher.runOnce()).isTrue();
        assertThat(jdbc.queryForObject(
                "SELECT status FROM notification.announcement WHERE id = ?", String.class, announcementId))
                .isEqualTo("SENT");
        assertThat(jdbc.queryForList(
                "SELECT user_id FROM attempt.student_notification WHERE announcement_id = ?",
                UUID.class,
                announcementId))
                .containsExactly(student.id());
    }

    private void insertPaidOrderForExam(UUID userId, UUID examId) {
        UUID orderId = UUID.randomUUID();
        UUID lineId = UUID.randomUUID();
        Instant now = mutableClock.instant();
        Timestamp ts = Timestamp.from(now);
        jdbc.update("""
                INSERT INTO commerce.purchase_order
                    (id, code, user_id, state, subtotal_vnd, discount_vnd, total_vnd, currency,
                     idempotency_key, paid_at, fulfilled_at, expires_at, created_at, updated_at, version)
                VALUES (?, ?, ?, 'FULFILLED', 100000, 0, 100000, 'VND', ?, ?, ?, ?, ?, ?, 0)
                """,
                orderId,
                "ORD-" + orderId.toString().substring(0, 8),
                userId,
                "ord-key-" + orderId,
                ts,
                ts,
                Timestamp.from(now.plusSeconds(900)),
                ts,
                ts);
        jdbc.update("""
                INSERT INTO commerce.purchase_order_line
                    (id, order_id, product_type, exam_id, bundle_id, product_code, product_name,
                     unit_price_vnd, quantity, line_total_vnd, attempts_granted)
                VALUES (?, ?, 'EXAM', ?, NULL, 'EX-TEST', 'De test', 100000, 1, 100000, 1)
                """,
                lineId,
                orderId,
                examId);
        jdbc.update("""
                INSERT INTO commerce.purchase_order_item
                    (id, order_id, order_line_id, exam_id, attempts_granted)
                VALUES (?, ?, ?, ?, 1)
                """,
                UUID.randomUUID(),
                orderId,
                lineId,
                examId);
    }

    private TestStudent createStudent(String prefix) {
        TestStudent student = PushDeviceTestSupport.createStudentInDb(jdbc, prefix, "vi");
        createdUserIds.add(student.id());
        return student;
    }

    private UUID insertAnnouncementSql(
            String title,
            String body,
            String linkProductType,
            UUID linkProductId,
            String linkProductCode,
            String linkProductName,
            String audienceType,
            String audienceProductType,
            UUID audienceProductId,
            String timingMode,
            Instant scheduledAt,
            int estimatedCount,
            List<UUID> selectedUserIds) {
        UUID id = UUID.randomUUID();
        createdAnnouncements.add(id);
        Timestamp ts = Timestamp.from(scheduledAt);
        jdbc.update("""
                INSERT INTO notification.announcement (
                    id, title, body,
                    link_product_type, link_product_id, link_product_code, link_product_name,
                    audience_type, audience_product_type, audience_product_id,
                    timing_mode, scheduled_at, status, version, estimated_count,
                    idempotency_key, created_by, created_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'SCHEDULED', 0, ?, ?, ?, ?)
                """,
                id,
                title,
                body,
                linkProductType,
                linkProductId,
                linkProductCode,
                linkProductName,
                audienceType,
                audienceProductType,
                audienceProductId,
                timingMode,
                ts,
                estimatedCount,
                "disp-" + id,
                UUID.randomUUID(),
                ts);
        if (selectedUserIds != null) {
            for (int i = 0; i < selectedUserIds.size(); i++) {
                jdbc.update("""
                        INSERT INTO notification.announcement_selected_user (announcement_id, user_id, position)
                        VALUES (?, ?, ?)
                        """, id, selectedUserIds.get(i), (short) i);
            }
        }
        return id;
    }
}
