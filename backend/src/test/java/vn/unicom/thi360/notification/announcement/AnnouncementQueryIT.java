package vn.unicom.thi360.notification.announcement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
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
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRepository;
import vn.unicom.thi360.commerce.spi.SaleProduct;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.notification.announcement.api.AnnouncementAudienceRequest;
import vn.unicom.thi360.notification.announcement.api.AnnouncementProductRef;
import vn.unicom.thi360.notification.announcement.api.AnnouncementRequest;
import vn.unicom.thi360.notification.announcement.api.AnnouncementTimingRequest;
import vn.unicom.thi360.notification.announcement.api.UpdateAnnouncementRequest;
import vn.unicom.thi360.notification.announcement.domain.AudienceType;
import vn.unicom.thi360.notification.announcement.domain.TimingMode;
import vn.unicom.thi360.shared.testapi.MutableClock;

@Import(AnnouncementTestSupport.MutableClockConfig.class)
class AnnouncementQueryIT extends AbstractIntegrationTest {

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

    private CommerceTestFixtures fixtures;
    private final List<UUID> createdAnnouncements = new ArrayList<>();
    private final List<UUID> createdUsers = new ArrayList<>();
    private final List<UUID> createdPlatformAdmins = new ArrayList<>();

    @BeforeEach
    void setUp() {
        mutableClock.setAt(AnnouncementTestSupport.DEFAULT_NOW);
        fixtures = new CommerceTestFixtures(
                jdbc, objectMapper, catalogLookup, promotionRepository, testSecuritySupport, transactionManager);
    }

    @AfterEach
    void tearDown() {
        mutableClock.reset();
        AnnouncementTestSupport.cleanupAnnouncements(jdbc, createdAnnouncements);
        createdAnnouncements.clear();
        fixtures.cleanup();
        AnnouncementTestSupport.cleanupUsers(jdbc, createdUsers);
        createdUsers.clear();
        for (UUID paId : createdPlatformAdmins) {
            jdbc.update("DELETE FROM identity.platform_admin WHERE id = ?", paId);
        }
        createdPlatformAdmins.clear();
    }

    @Test
    void lists25AnnouncementsNewestFirstPaginatedBy20FiltersStatusAndShowsCreatorNamesIncludingPlatformAdmin()
            throws Exception {
        UUID staffId = trackUser(AnnouncementTestSupport.insertUser(jdbc, "Nguyen Quan Tri", "staff@q.test", 2, false));
        UUID platformAdminId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO identity.platform_admin
                    (id, username, full_name, created_at, updated_at)
                VALUES (?, ?, ?, now(), now())
                """, platformAdminId, "super." + platformAdminId.toString().substring(0, 6), "Super Platform Admin");
        createdPlatformAdmins.add(platformAdminId);

        List<UUID> insertedOrder = new ArrayList<>();
        Instant base = AnnouncementTestSupport.DEFAULT_NOW;
        for (int i = 0; i < 25; i++) {
            UUID id = UUID.randomUUID();
            createdAnnouncements.add(id);
            insertedOrder.add(id);
            Instant createdAt = base.plusSeconds(i * 10L);
            String status = i < 5 ? "SENT" : "SCHEDULED";
            Integer recipientCount = i < 5 ? 42 : null;
            Instant startedAt = i < 5 ? createdAt.plusSeconds(5) : null;
            UUID creator = (i == 24) ? platformAdminId : staffId;
            jdbc.update("""
                    INSERT INTO notification.announcement
                        (id, title, body, audience_type, timing_mode, scheduled_at, status, version,
                         estimated_count, recipient_count, idempotency_key, created_by, created_at, started_at)
                    VALUES (?, ?, ?, 'ALL_STUDENTS', 'SCHEDULED', ?, ?, 0, 100, ?, ?, ?, ?, ?)
                    """,
                    id,
                    "Thong bao #" + i,
                    "Noi dung #" + i,
                    Timestamp.from(createdAt.plus(Duration.ofHours(1))),
                    status,
                    recipientCount,
                    "q-key-" + id,
                    creator,
                    Timestamp.from(createdAt),
                    startedAt == null ? null : Timestamp.from(startedAt));
        }

        String page0Raw = mockMvc.perform(get("/api/v1/admin/announcements")
                        .with(asUser(Permissions.ANNOUNCEMENT_VIEW))
                        .param("page", "0")
                        .param("size", "20"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(20))
                .andExpect(jsonPath("$.totalItems").value(25))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.items[0].id").value(insertedOrder.get(24).toString()))
                .andExpect(jsonPath("$.items[0].createdByName").value("Super Platform Admin"))
                .andExpect(jsonPath("$.items[0].recipientCount").value(100))
                .andExpect(jsonPath("$.items[0].recipientCountIsEstimate").value(true))
                .andExpect(jsonPath("$.items[1].createdByName").value("Nguyen Quan Tri"))
                .andReturn()
                .getResponse()
                .getContentAsString();
        JsonNode page0 = objectMapper.readTree(page0Raw);
        assertThat(page0.path("items").get(19).path("id").asText()).isEqualTo(insertedOrder.get(5).toString());

        // Filter by SENT -> 5 items, recipientCountIsEstimate = false, recipientCount = 42
        mockMvc.perform(get("/api/v1/admin/announcements")
                        .with(asUser(Permissions.ANNOUNCEMENT_VIEW))
                        .param("status", "SENT")
                        .param("page", "0")
                        .param("size", "20"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(5))
                .andExpect(jsonPath("$.totalItems").value(5))
                .andExpect(jsonPath("$.items[0].status").value("SENT"))
                .andExpect(jsonPath("$.items[0].recipientCount").value(42))
                .andExpect(jsonPath("$.items[0].recipientCountIsEstimate").value(false));
    }

    @Test
    void detailShowsUpdatedStudentEmailPushStatsTimingModeAfterSwitchToNowAnd404ForMissing() throws Exception {
        var linkExam = fixtures.insertOnSaleProduct("HSA", 100_000L, 1);
        UUID student = trackUser(AnnouncementTestSupport.insertUser(jdbc, "Email Change Stu", "old@q.test", 2, false));
        Instant future = AnnouncementTestSupport.DEFAULT_NOW.plus(Duration.ofDays(1));

        String createRaw = mockMvc.perform(post("/api/v1/admin/announcements")
                        .with(asUser(Permissions.ANNOUNCEMENT_MODIFY, Permissions.ANNOUNCEMENT_VIEW))
                        .header("Idempotency-Key", "q-det-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new AnnouncementRequest(
                                "Chi tiet",
                                "Noi dung chi tiet",
                                new AnnouncementProductRef(SaleProduct.Type.EXAM, linkExam.examId()),
                                new AnnouncementAudienceRequest(AudienceType.SELECTED, null, List.of(student)),
                                new AnnouncementTimingRequest(TimingMode.SCHEDULED, future)))))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        UUID id = UUID.fromString(objectMapper.readTree(createRaw).path("id").asText());
        createdAnnouncements.add(id);

        // Switch timing to NOW via edit
        mockMvc.perform(put("/api/v1/admin/announcements/" + id)
                        .with(asUser(Permissions.ANNOUNCEMENT_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new UpdateAnnouncementRequest(
                                "Chi tiet",
                                "Noi dung chi tiet",
                                new AnnouncementProductRef(SaleProduct.Type.EXAM, linkExam.examId()),
                                new AnnouncementAudienceRequest(AudienceType.SELECTED, null, List.of(student)),
                                new AnnouncementTimingRequest(TimingMode.NOW, null),
                                0))))
                .andExpect(status().isOk());

        // Update student's email -> detail must display NEW email
        jdbc.update("UPDATE identity.user_account SET email = 'new@q.test', email_normalized = 'new@q.test' WHERE id = ?",
                student);

        // Insert 4 recipients with notification_id: 3 have push jobs (3 ACCEPTED, 2 PENDING, 1 FAILED), 1 has 0 push jobs
        UUID r1 = UUID.randomUUID();
        UUID r2 = UUID.randomUUID();
        UUID r3 = UUID.randomUUID();
        UUID r4NoDevice = UUID.randomUUID();
        UUID n1 = UUID.randomUUID();
        UUID n2 = UUID.randomUUID();
        UUID n3 = UUID.randomUUID();
        UUID n4 = UUID.randomUUID();
        insertRecipient(id, r1, n1);
        insertRecipient(id, r2, n2);
        insertRecipient(id, r3, n3);
        insertRecipient(id, r4NoDevice, n4);
        jdbc.update("UPDATE notification.announcement SET status = 'SENT', recipient_count = 4, started_at = now(), finished_at = now() WHERE id = ?", id);

        insertPushJob(n1, r1, id, "IOS", "ACCEPTED", null);
        insertPushJob(n1, r1, id, "ANDROID", "ACCEPTED", null);
        insertPushJob(n2, r2, id, "IOS", "ACCEPTED", null);
        insertPushJob(n2, r2, id, "ANDROID", "PENDING", null);
        insertPushJob(n3, r3, id, "IOS", "PENDING", null);
        insertPushJob(n3, r3, id, "ANDROID", "FAILED", "TOKEN_INVALID");

        mockMvc.perform(get("/api/v1/admin/announcements/" + id)
                        .with(asUser(Permissions.ANNOUNCEMENT_VIEW)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id.toString()))
                .andExpect(jsonPath("$.timing.mode").value("NOW"))
                .andExpect(jsonPath("$.link.productId").value(linkExam.examId().toString()))
                .andExpect(jsonPath("$.link.code").value(linkExam.code()))
                .andExpect(jsonPath("$.link.name").value(linkExam.name()))
                .andExpect(jsonPath("$.selectedUsers[0].userId").value(student.toString()))
                .andExpect(jsonPath("$.selectedUsers[0].fullName").value("Email Change Stu"))
                .andExpect(jsonPath("$.selectedUsers[0].email").value("new@q.test"))
                .andExpect(jsonPath("$.notificationsCreated").value(4))
                .andExpect(jsonPath("$.push.accepted").value(3))
                .andExpect(jsonPath("$.push.pending").value(2))
                .andExpect(jsonPath("$.push.failed").value(1))
                .andExpect(jsonPath("$.push.recipientsWithoutDevice").value(1));

        // 404 for non-existent id
        mockMvc.perform(get("/api/v1/admin/announcements/" + UUID.randomUUID())
                        .with(asUser(Permissions.ANNOUNCEMENT_VIEW)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));

        // BUYERS announcement keeps audienceProduct current name via findAny even after discontinued
        var buyerExam = fixtures.insertOnSaleProduct("HSA", 120_000L, 1);
        String buyersRaw = mockMvc.perform(post("/api/v1/admin/announcements")
                        .with(asUser(Permissions.ANNOUNCEMENT_MODIFY, Permissions.ANNOUNCEMENT_VIEW))
                        .header("Idempotency-Key", "q-buy-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new AnnouncementRequest(
                                "Chi tiet nguoi mua",
                                "Noi dung nguoi mua",
                                null,
                                new AnnouncementAudienceRequest(AudienceType.BUYERS,
                                        new AnnouncementProductRef(SaleProduct.Type.EXAM, buyerExam.examId()), null),
                                new AnnouncementTimingRequest(TimingMode.SCHEDULED, future)))))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        UUID buyersId = UUID.fromString(objectMapper.readTree(buyersRaw).path("id").asText());
        createdAnnouncements.add(buyersId);

        jdbc.update("""
                UPDATE commerce.storefront_product
                SET sale_state = 'DISCONTINUED', name = 'Ten Moi Sau Ngung Ban'
                WHERE exam_id = ?
                """, buyerExam.examId());

        mockMvc.perform(get("/api/v1/admin/announcements/" + buyersId)
                        .with(asUser(Permissions.ANNOUNCEMENT_VIEW)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.audienceProduct.type").value("EXAM"))
                .andExpect(jsonPath("$.audienceProduct.productId").value(buyerExam.examId().toString()))
                .andExpect(jsonPath("$.audienceProduct.code").value(buyerExam.code()))
                .andExpect(jsonPath("$.audienceProduct.name").value("Ten Moi Sau Ngung Ban"));
    }

    private void insertRecipient(UUID announcementId, UUID userId, UUID notificationId) {
        jdbc.update("""
                INSERT INTO notification.announcement_recipient (announcement_id, user_id, notification_id)
                VALUES (?, ?, ?)
                """, announcementId, userId, notificationId);
    }

    private void insertPushJob(
            UUID notificationId,
            UUID userId,
            UUID announcementId,
            String platform,
            String status,
            String finalReason) {
        Timestamp now = Timestamp.from(AnnouncementTestSupport.DEFAULT_NOW);
        Timestamp deadline = Timestamp.from(AnnouncementTestSupport.DEFAULT_NOW.plus(Duration.ofHours(1)));
        jdbc.update("""
                INSERT INTO notification.push_job
                    (id, notification_id, user_id, announcement_id, registration_id, registration_version,
                     platform, status, attempts, created_at, deadline_at, next_attempt_at, final_reason)
                VALUES (?, ?, ?, ?, ?, 1, ?, ?, 0, ?, ?, ?, ?)
                """,
                UUID.randomUUID(), notificationId, userId, announcementId, UUID.randomUUID(),
                platform, status, now, deadline, now, finalReason);
    }

    private UUID trackUser(UUID id) {
        createdUsers.add(id);
        return id;
    }
}
