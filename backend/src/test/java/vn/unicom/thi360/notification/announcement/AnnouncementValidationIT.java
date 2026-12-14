package vn.unicom.thi360.notification.announcement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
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
import vn.unicom.thi360.notification.announcement.domain.AudienceType;
import vn.unicom.thi360.notification.announcement.domain.TimingMode;
import vn.unicom.thi360.shared.testapi.MutableClock;

@Import(AnnouncementTestSupport.MutableClockConfig.class)
class AnnouncementValidationIT extends AbstractIntegrationTest {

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
    void rejectsInvalidTitleBodyTimingProductsAndAudienceWithoutPersistingOrAuditing() throws Exception {
        var onSaleExam = fixtures.insertOnSaleProduct("HSA", 100_000L, 1);
        var discontinuedExam = fixtures.insertProduct("HSA", "DISCONTINUED", 100_000L, 1, 1, List.of());
        UUID activeStudent = trackUser(AnnouncementTestSupport.insertUser(jdbc, "Student Valid", "sv@val.test", 2, false));
        UUID lockedStudent = trackUser(AnnouncementTestSupport.insertUser(jdbc, "Student Locked", "sl@val.test", 3, false));
        UUID deletedStudent = trackUser(AnnouncementTestSupport.insertUser(jdbc, "Student Deleted", "sd@val.test", 2, true));
        UUID adminUser = trackUser(AnnouncementTestSupport.insertUser(jdbc, "Admin User", "au@val.test", 2, false));
        AnnouncementTestSupport.assignManageRole(jdbc, adminUser);

        Instant now = AnnouncementTestSupport.DEFAULT_NOW;
        int initialAnnouncements = countAnnouncements();
        int initialAudits = countAnnouncementAudits();

        assertBadField(req(null, "Body", null, allStudents(), nowTiming()), "title");
        assertBadField(req("\u00A0\u3000  ", "Body", null, allStudents(), nowTiming()), "title");
        assertBadField(req("🎉".repeat(81), "Body", null, allStudents(), nowTiming()), "title");

        assertBadField(req("Title", null, null, allStudents(), nowTiming()), "body");
        assertBadField(req("Title", "\u00A0\u3000", null, allStudents(), nowTiming()), "body");
        assertBadField(req("Title", "a".repeat(501), null, allStudents(), nowTiming()), "body");

        assertBadField(req("Title", "Body", null, allStudents(), scheduled(now.minusSeconds(1))), "timing.scheduledAt");
        assertBadField(req("Title", "Body", null, allStudents(), scheduled(now)), "timing.scheduledAt");
        assertBadField(req("Title", "Body", null, allStudents(), scheduled(now.plus(Duration.ofDays(30)).plusSeconds(1))),
                "timing.scheduledAt");

        assertBadField(req("Title", "Body", new AnnouncementProductRef(SaleProduct.Type.EXAM, UUID.randomUUID()),
                allStudents(), nowTiming()), "link");
        assertBadField(req("Title", "Body", new AnnouncementProductRef(SaleProduct.Type.EXAM, discontinuedExam.examId()),
                allStudents(), nowTiming()), "link");

        assertBadField(req("Title", "Body", null,
                new AnnouncementAudienceRequest(AudienceType.BUYERS,
                        new AnnouncementProductRef(SaleProduct.Type.EXAM, UUID.randomUUID()), null),
                nowTiming()), "audience.product");
        assertBadField(req("Title", "Body", null,
                new AnnouncementAudienceRequest(AudienceType.BUYERS,
                        new AnnouncementProductRef(SaleProduct.Type.EXAM, discontinuedExam.examId()), null),
                nowTiming()), "audience.product");

        assertBadField(req("Title", "Body", null,
                new AnnouncementAudienceRequest(AudienceType.SELECTED, null, List.of()), nowTiming()), "audience.userIds");

        assertBadField(req("Title", "Body", null,
                new AnnouncementAudienceRequest(AudienceType.SELECTED, null, List.of(activeStudent, activeStudent)),
                nowTiming()), "audience.userIds");
        assertBadField(req("Title", "Body", null,
                new AnnouncementAudienceRequest(AudienceType.SELECTED, null, List.of(activeStudent, adminUser)),
                nowTiming()), "audience.userIds");
        assertBadField(req("Title", "Body", null,
                new AnnouncementAudienceRequest(AudienceType.SELECTED, null, List.of(activeStudent, lockedStudent)),
                nowTiming()), "audience.userIds");
        assertBadField(req("Title", "Body", null,
                new AnnouncementAudienceRequest(AudienceType.SELECTED, null, List.of(activeStudent, deletedStudent)),
                nowTiming()), "audience.userIds");

        assertBadField(req("Title", "Body", null,
                new AnnouncementAudienceRequest(
                        AudienceType.ALL_STUDENTS,
                        new AnnouncementProductRef(SaleProduct.Type.EXAM, onSaleExam.examId()),
                        null),
                nowTiming()), "audience.product");
        assertBadField(req("Title", "Body", null,
                new AnnouncementAudienceRequest(
                        AudienceType.BUYERS,
                        new AnnouncementProductRef(SaleProduct.Type.EXAM, onSaleExam.examId()),
                        List.of(activeStudent)),
                nowTiming()), "audience.userIds");
        assertBadField(req("Title", "Body", null,
                new AnnouncementAudienceRequest(
                        AudienceType.SELECTED,
                        new AnnouncementProductRef(SaleProduct.Type.EXAM, onSaleExam.examId()),
                        List.of(activeStudent)),
                nowTiming()), "audience.product");

        assertThat(countAnnouncements()).isEqualTo(initialAnnouncements);
        assertThat(countAnnouncementAudits()).isEqualTo(initialAudits);
    }

    @Test
    void acceptsBoundaryInputsEmoji80Body500Exact30DaysNowSelected1And200AndRejects201ValidStudents() throws Exception {
        Instant now = AnnouncementTestSupport.DEFAULT_NOW;
        List<UUID> twoHundredStudents = new ArrayList<>();
        for (int i = 0; i < 200; i++) {
            twoHundredStudents.add(trackUser(AnnouncementTestSupport.insertUser(
                    jdbc, "Stu " + i, "stu" + i + "." + UUID.randomUUID().toString().substring(0, 6) + "@val.test", 2, false)));
        }

        String body500 = "Dong 1\n" + "x".repeat(493);
        UUID id1 = createAndTrack(req(
                "\u00A0" + "🎉".repeat(80) + "\u3000",
                body500,
                null,
                new AnnouncementAudienceRequest(AudienceType.SELECTED, null, List.of(twoHundredStudents.getFirst())),
                scheduled(now.plus(Duration.ofDays(30)))));
        assertThat(id1).isNotNull();

        UUID id2 = createAndTrack(req(
                "Thong bao 200",
                "Noi dung gui ngay",
                null,
                new AnnouncementAudienceRequest(AudienceType.SELECTED, null, twoHundredStudents),
                nowTiming()));
        assertThat(id2).isNotNull();

        UUID student201 = trackUser(AnnouncementTestSupport.insertUser(
                jdbc, "Stu 200", "stu200." + UUID.randomUUID().toString().substring(0, 6) + "@val.test", 2, false));
        List<UUID> twoHundredAndOneStudents = new ArrayList<>(twoHundredStudents);
        twoHundredAndOneStudents.add(student201);

        int announcementsBefore201 = countAnnouncements();
        int auditsBefore201 = countAnnouncementAudits();
        assertBadFieldCode(
                req(
                        "Thong bao 201",
                        "Noi dung vuot gioi han 200 hoc vien",
                        null,
                        new AnnouncementAudienceRequest(AudienceType.SELECTED, null, twoHundredAndOneStudents),
                        nowTiming()),
                "audience.userIds",
                "ANNOUNCEMENT_AUDIENCE_USERS_TOO_MANY");
        assertThat(countAnnouncements()).isEqualTo(announcementsBefore201);
        assertThat(countAnnouncementAudits()).isEqualTo(auditsBefore201);
    }

    private void assertBadField(AnnouncementRequest request, String expectedField) throws Exception {
        mockMvc.perform(post("/api/v1/admin/announcements")
                        .with(asUser(Permissions.ANNOUNCEMENT_MODIFY))
                        .header("Idempotency-Key", "val-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[?(@.field == '" + expectedField + "')]").isNotEmpty());
    }

    private void assertBadFieldCode(AnnouncementRequest request, String expectedField, String expectedCode) throws Exception {
        mockMvc.perform(post("/api/v1/admin/announcements")
                        .with(asUser(Permissions.ANNOUNCEMENT_MODIFY))
                        .header("Idempotency-Key", "val-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[?(@.field == '" + expectedField
                        + "' && @.code == '" + expectedCode + "')]").isNotEmpty());
    }

    private UUID createAndTrack(AnnouncementRequest request) throws Exception {
        String body = mockMvc.perform(post("/api/v1/admin/announcements")
                        .with(asUser(Permissions.ANNOUNCEMENT_MODIFY))
                        .header("Idempotency-Key", "ok-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        JsonNode root = objectMapper.readTree(body);
        UUID id = UUID.fromString(root.path("id").asText());
        createdAnnouncements.add(id);
        return id;
    }

    private int countAnnouncements() {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM notification.announcement", Integer.class);
        return count == null ? 0 : count;
    }

    private int countAnnouncementAudits() {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM shared.outbox_event WHERE topic = 'audit' AND payload::text LIKE '%ANNOUNCEMENT_CREATED%'",
                Integer.class);
        return count == null ? 0 : count;
    }

    private static AnnouncementRequest req(
            String title,
            String body,
            AnnouncementProductRef link,
            AnnouncementAudienceRequest audience,
            AnnouncementTimingRequest timing) {
        return new AnnouncementRequest(title, body, link, audience, timing);
    }

    private static AnnouncementAudienceRequest allStudents() {
        return new AnnouncementAudienceRequest(AudienceType.ALL_STUDENTS, null, null);
    }

    private static AnnouncementTimingRequest nowTiming() {
        return new AnnouncementTimingRequest(TimingMode.NOW, null);
    }

    private static AnnouncementTimingRequest scheduled(Instant at) {
        return new AnnouncementTimingRequest(TimingMode.SCHEDULED, at);
    }

    private UUID trackUser(UUID id) {
        createdUsers.add(id);
        return id;
    }
}
