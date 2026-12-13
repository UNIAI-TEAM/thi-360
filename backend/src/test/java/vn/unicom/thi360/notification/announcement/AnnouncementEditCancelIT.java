package vn.unicom.thi360.notification.announcement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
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
import org.springframework.http.HttpHeaders;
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
import vn.unicom.thi360.notification.announcement.api.CancelAnnouncementRequest;
import vn.unicom.thi360.notification.announcement.api.UpdateAnnouncementRequest;
import vn.unicom.thi360.notification.announcement.domain.AudienceType;
import vn.unicom.thi360.notification.announcement.domain.TimingMode;
import vn.unicom.thi360.shared.testapi.MutableClock;

@Import(AnnouncementTestSupport.MutableClockConfig.class)
class AnnouncementEditCancelIT extends AbstractIntegrationTest {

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
    }

    @Test
    void editsFullAnnouncementIncludingSwitchToNowAndCancelsWhenScheduled() throws Exception {
        var exam1 = fixtures.insertOnSaleProduct("HSA", 100_000L, 1);
        var exam2 = fixtures.insertOnSaleProduct("HSA", 150_000L, 1);
        UUID student = trackUser(AnnouncementTestSupport.insertUser(jdbc, "Edit Stu", "edit@stu.test", 2, false));
        Instant future = AnnouncementTestSupport.DEFAULT_NOW.plus(Duration.ofDays(2));

        UUID id = createScheduled(new AnnouncementRequest(
                "Tieu de 1",
                "Noi dung 1",
                new AnnouncementProductRef(SaleProduct.Type.EXAM, exam1.examId()),
                new AnnouncementAudienceRequest(AudienceType.BUYERS,
                        new AnnouncementProductRef(SaleProduct.Type.EXAM, exam1.examId()), null),
                new AnnouncementTimingRequest(TimingMode.SCHEDULED, future)));

        UpdateAnnouncementRequest editReq = new UpdateAnnouncementRequest(
                "Tieu de 2",
                "Noi dung 2",
                new AnnouncementProductRef(SaleProduct.Type.EXAM, exam2.examId()),
                new AnnouncementAudienceRequest(AudienceType.SELECTED, null, List.of(student)),
                new AnnouncementTimingRequest(TimingMode.NOW, null),
                0);

        mockMvc.perform(put("/api/v1/admin/announcements/" + id)
                        .with(asUser(Permissions.ANNOUNCEMENT_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(editReq)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.title").value("Tieu de 2"))
                .andExpect(jsonPath("$.body").value("Noi dung 2"))
                .andExpect(jsonPath("$.link.productId").value(exam2.examId().toString()))
                .andExpect(jsonPath("$.link.code").value(exam2.code()))
                .andExpect(jsonPath("$.audienceType").value("SELECTED"))
                .andExpect(jsonPath("$.selectedUsers.length()").value(1))
                .andExpect(jsonPath("$.selectedUsers[0].userId").value(student.toString()))
                .andExpect(jsonPath("$.timing.mode").value("NOW"));

        // Stale version even with invalid past scheduledAt -> 409 ANNOUNCEMENT_STALE (checked BEFORE dynamic 400)
        UpdateAnnouncementRequest staleWithBadTime = new UpdateAnnouncementRequest(
                "Stale",
                "Body",
                null,
                new AnnouncementAudienceRequest(AudienceType.ALL_STUDENTS, null, null),
                new AnnouncementTimingRequest(TimingMode.SCHEDULED, AnnouncementTestSupport.DEFAULT_NOW.minusSeconds(60)),
                0);

        mockMvc.perform(put("/api/v1/admin/announcements/" + id)
                        .with(asUser(Permissions.ANNOUNCEMENT_MODIFY))
                        .header(HttpHeaders.ACCEPT_LANGUAGE, "vi")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(staleWithBadTime)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ANNOUNCEMENT_STALE"))
                .andExpect(jsonPath("$.message").value("Thông báo đã thay đổi, tải lại"));

        mockMvc.perform(put("/api/v1/admin/announcements/" + id)
                        .with(asUser(Permissions.ANNOUNCEMENT_MODIFY))
                        .header(HttpHeaders.ACCEPT_LANGUAGE, "en")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(staleWithBadTime)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ANNOUNCEMENT_STALE"))
                .andExpect(jsonPath("$.message").value("This announcement has changed, reload it"));

        // Discontinued product on edit -> 400
        fixtures.updateStorefrontPriceAndVersion(exam2.examId(), 150_000L, 1, "DISCONTINUED");
        UpdateAnnouncementRequest discontinuedLinkEdit = new UpdateAnnouncementRequest(
                "Tieu de 3",
                "Noi dung 3",
                new AnnouncementProductRef(SaleProduct.Type.EXAM, exam2.examId()),
                new AnnouncementAudienceRequest(AudienceType.ALL_STUDENTS, null, null),
                new AnnouncementTimingRequest(TimingMode.NOW, null),
                1);
        mockMvc.perform(put("/api/v1/admin/announcements/" + id)
                        .with(asUser(Permissions.ANNOUNCEMENT_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(discontinuedLinkEdit)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[?(@.field == 'link')]").isNotEmpty());

        // Cancel with stale version -> 409 ANNOUNCEMENT_STALE
        mockMvc.perform(post("/api/v1/admin/announcements/" + id + "/cancel")
                        .with(asUser(Permissions.ANNOUNCEMENT_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new CancelAnnouncementRequest(0))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ANNOUNCEMENT_STALE"));

        // Cancel with current version -> 200 CANCELLED, v2
        mockMvc.perform(post("/api/v1/admin/announcements/" + id + "/cancel")
                        .with(asUser(Permissions.ANNOUNCEMENT_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new CancelAnnouncementRequest(1))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.version").value(2));

        assertThat(jdbc.queryForObject("SELECT status FROM notification.announcement WHERE id = ?", String.class, id))
                .isEqualTo("CANCELLED");
    }

    @Test
    void editAndCancelOnSendingOrSentReturns409AlreadyStartedBeforeVersionOrDynamicValidation() throws Exception {
        Instant future = AnnouncementTestSupport.DEFAULT_NOW.plus(Duration.ofDays(1));
        UUID sendingId = createScheduled(new AnnouncementRequest(
                "Dang gui",
                "Noi dung",
                null,
                new AnnouncementAudienceRequest(AudienceType.ALL_STUDENTS, null, null),
                new AnnouncementTimingRequest(TimingMode.SCHEDULED, future)));
        UUID sentId = createScheduled(new AnnouncementRequest(
                "Da gui",
                "Noi dung",
                null,
                new AnnouncementAudienceRequest(AudienceType.ALL_STUDENTS, null, null),
                new AnnouncementTimingRequest(TimingMode.SCHEDULED, future)));

        jdbc.update("UPDATE notification.announcement SET status = 'SENDING', version = 1, started_at = now() WHERE id = ?", sendingId);
        jdbc.update("UPDATE notification.announcement SET status = 'SENT', version = 2, started_at = now(), finished_at = now() WHERE id = ?", sentId);

        UpdateAnnouncementRequest editReq = new UpdateAnnouncementRequest(
                "Sua tre",
                "Noi dung",
                null,
                new AnnouncementAudienceRequest(AudienceType.ALL_STUDENTS, null, null),
                new AnnouncementTimingRequest(TimingMode.SCHEDULED, AnnouncementTestSupport.DEFAULT_NOW.minusSeconds(10)),
                0);

        // SENDING -> 409 ANNOUNCEMENT_ALREADY_STARTED (vi & en)
        mockMvc.perform(put("/api/v1/admin/announcements/" + sendingId)
                        .with(asUser(Permissions.ANNOUNCEMENT_MODIFY))
                        .header(HttpHeaders.ACCEPT_LANGUAGE, "vi")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(editReq)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ANNOUNCEMENT_ALREADY_STARTED"))
                .andExpect(jsonPath("$.message").value("Thông báo đã bắt đầu gửi"));

        mockMvc.perform(post("/api/v1/admin/announcements/" + sendingId + "/cancel")
                        .with(asUser(Permissions.ANNOUNCEMENT_MODIFY))
                        .header(HttpHeaders.ACCEPT_LANGUAGE, "en")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new CancelAnnouncementRequest(0))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ANNOUNCEMENT_ALREADY_STARTED"))
                .andExpect(jsonPath("$.message").value("This announcement has already started sending"));

        // SENT -> 409 ANNOUNCEMENT_ALREADY_STARTED
        mockMvc.perform(put("/api/v1/admin/announcements/" + sentId)
                        .with(asUser(Permissions.ANNOUNCEMENT_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(editReq)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ANNOUNCEMENT_ALREADY_STARTED"));

        mockMvc.perform(post("/api/v1/admin/announcements/" + sentId + "/cancel")
                        .with(asUser(Permissions.ANNOUNCEMENT_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new CancelAnnouncementRequest(2))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ANNOUNCEMENT_ALREADY_STARTED"));
    }

    private UUID createScheduled(AnnouncementRequest request) throws Exception {
        String body = mockMvc.perform(post("/api/v1/admin/announcements")
                        .with(asUser(Permissions.ANNOUNCEMENT_MODIFY))
                        .header("Idempotency-Key", "ec-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        UUID id = UUID.fromString(objectMapper.readTree(body).path("id").asText());
        createdAnnouncements.add(id);
        return id;
    }

    private UUID trackUser(UUID id) {
        createdUsers.add(id);
        return id;
    }
}
