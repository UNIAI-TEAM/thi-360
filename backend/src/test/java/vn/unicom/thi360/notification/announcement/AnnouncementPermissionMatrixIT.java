package vn.unicom.thi360.notification.announcement;

import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.PlatformTransactionManager;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRepository;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.notification.announcement.api.AnnouncementAudienceRequest;
import vn.unicom.thi360.notification.announcement.api.AnnouncementRequest;
import vn.unicom.thi360.notification.announcement.api.AnnouncementTimingRequest;
import vn.unicom.thi360.notification.announcement.api.CancelAnnouncementRequest;
import vn.unicom.thi360.notification.announcement.api.EstimateAudienceRequest;
import vn.unicom.thi360.notification.announcement.api.UpdateAnnouncementRequest;
import vn.unicom.thi360.notification.announcement.domain.AudienceType;
import vn.unicom.thi360.notification.announcement.domain.TimingMode;
import vn.unicom.thi360.shared.testapi.MutableClock;

@Import(AnnouncementTestSupport.MutableClockConfig.class)
class AnnouncementPermissionMatrixIT extends AbstractIntegrationTest {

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
    void enforcesPermissionMatrixAcrossAll8EndpointsAndOptionFilters() throws Exception {
        Instant future = AnnouncementTestSupport.DEFAULT_NOW.plus(Duration.ofDays(1));
        AnnouncementRequest validCreate = new AnnouncementRequest(
                "Perm Test",
                "Perm Body",
                null,
                new AnnouncementAudienceRequest(AudienceType.ALL_STUDENTS, null, null),
                new AnnouncementTimingRequest(TimingMode.SCHEDULED, future));
        EstimateAudienceRequest estimateReq = new EstimateAudienceRequest(
                new AnnouncementAudienceRequest(AudienceType.ALL_STUDENTS, null, null));

        // Seed one announcement as platform admin so VIEW / edit / cancel have a target
        UUID seedId = createAs(asPlatformAdmin(), validCreate);

        // 1. No permission (and student): all 8 endpoints -> 403
        for (RequestPostProcessor unauthorized : List.of(asUser(Permissions.USER_VIEW), asStudent())) {
            mockMvc.perform(get("/api/v1/admin/announcements").with(unauthorized))
                    .andExpect(status().isForbidden());
            mockMvc.perform(get("/api/v1/admin/announcements/" + seedId).with(unauthorized))
                    .andExpect(status().isForbidden());
            mockMvc.perform(post("/api/v1/admin/announcements")
                            .with(unauthorized)
                            .header("Idempotency-Key", "np-" + UUID.randomUUID())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(validCreate)))
                    .andExpect(status().isForbidden());
            mockMvc.perform(put("/api/v1/admin/announcements/" + seedId)
                            .with(unauthorized)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(toUpdate(validCreate, 0))))
                    .andExpect(status().isForbidden());
            mockMvc.perform(post("/api/v1/admin/announcements/" + seedId + "/cancel")
                            .with(unauthorized)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(new CancelAnnouncementRequest(0))))
                    .andExpect(status().isForbidden());
            mockMvc.perform(post("/api/v1/admin/announcements/estimate")
                            .with(unauthorized)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(estimateReq)))
                    .andExpect(status().isForbidden());
            mockMvc.perform(get("/api/v1/admin/announcements/student-options").with(unauthorized))
                    .andExpect(status().isForbidden());
            mockMvc.perform(get("/api/v1/admin/announcements/product-options").with(unauthorized))
                    .andExpect(status().isForbidden());
        }

        // 2. VIEW only: list/detail -> 200; other 6 -> 403
        RequestPostProcessor viewOnly = asUser(Permissions.ANNOUNCEMENT_VIEW);
        mockMvc.perform(get("/api/v1/admin/announcements").with(viewOnly))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/admin/announcements/" + seedId).with(viewOnly))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/admin/announcements")
                        .with(viewOnly)
                        .header("Idempotency-Key", "vo-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validCreate)))
                .andExpect(status().isForbidden());
        mockMvc.perform(put("/api/v1/admin/announcements/" + seedId)
                        .with(viewOnly)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(toUpdate(validCreate, 0))))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/admin/announcements/" + seedId + "/cancel")
                        .with(viewOnly)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new CancelAnnouncementRequest(0))))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/admin/announcements/estimate")
                        .with(viewOnly)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(estimateReq)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/admin/announcements/student-options").with(viewOnly))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/admin/announcements/product-options").with(viewOnly))
                .andExpect(status().isForbidden());

        // 3. MODIFY (without USER.VIEW or EXAM.VIEW): all 6 MODIFY endpoints -> 2xx; with VIEW also list/detail -> 200
        RequestPostProcessor modifyOnly = asUser(Permissions.ANNOUNCEMENT_MODIFY);
        UUID modId = createAs(modifyOnly, validCreate);
        mockMvc.perform(put("/api/v1/admin/announcements/" + modId)
                        .with(modifyOnly)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(toUpdate(validCreate, 0))))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/admin/announcements/" + modId + "/cancel")
                        .with(modifyOnly)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new CancelAnnouncementRequest(1))))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/admin/announcements/estimate")
                        .with(modifyOnly)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(estimateReq)))
                .andExpect(status().isOk());

        // Options endpoints filter strictly active students & on-sale products without USER.VIEW / EXAM.VIEW
        String tag = "Opt" + UUID.randomUUID().toString().substring(0, 6);
        UUID activeStu = trackUser(AnnouncementTestSupport.insertUser(jdbc, tag + " Active", tag + ".a@opt.test", 2, false));
        UUID lockedStu = trackUser(AnnouncementTestSupport.insertUser(jdbc, tag + " Locked", tag + ".l@opt.test", 3, false));
        UUID adminUsr = trackUser(AnnouncementTestSupport.insertUser(jdbc, tag + " Admin", tag + ".m@opt.test", 2, false));
        AnnouncementTestSupport.assignManageRole(jdbc, adminUsr);

        mockMvc.perform(get("/api/v1/admin/announcements/student-options")
                        .with(modifyOnly)
                        .param("q", tag))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].userId").value(activeStu.toString()))
                .andExpect(jsonPath("$[*].userId", everyItem(not(lockedStu.toString()))))
                .andExpect(jsonPath("$[*].userId", everyItem(not(adminUsr.toString()))));

        var onSaleExam = fixtures.insertOnSaleProduct("HSA", 100_000L, 1);
        var discontinuedExam = fixtures.insertProduct("HSA", "DISCONTINUED", 100_000L, 1, 1, List.of());
        jdbc.update("UPDATE commerce.storefront_product SET name = ? WHERE exam_id = ?", "SP " + tag + " On", onSaleExam.examId());
        jdbc.update("UPDATE commerce.storefront_product SET name = ? WHERE exam_id = ?", "SP " + tag + " Off", discontinuedExam.examId());

        mockMvc.perform(get("/api/v1/admin/announcements/product-options")
                        .with(modifyOnly)
                        .param("q", tag))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].productId").value(onSaleExam.examId().toString()));

        RequestPostProcessor modifyAndView = asUser(Permissions.ANNOUNCEMENT_MODIFY, Permissions.ANNOUNCEMENT_VIEW);
        mockMvc.perform(get("/api/v1/admin/announcements").with(modifyAndView))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/admin/announcements/" + modId).with(modifyAndView))
                .andExpect(status().isOk());

        // 4. Platform admin bypasses all gates across all 8 endpoints -> 2xx
        RequestPostProcessor platformAdmin = asPlatformAdmin();
        mockMvc.perform(get("/api/v1/admin/announcements").with(platformAdmin))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/admin/announcements/" + seedId).with(platformAdmin))
                .andExpect(status().isOk());
        UUID paId = createAs(platformAdmin, validCreate);
        mockMvc.perform(put("/api/v1/admin/announcements/" + paId)
                        .with(platformAdmin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(toUpdate(validCreate, 0))))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/admin/announcements/" + paId + "/cancel")
                        .with(platformAdmin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new CancelAnnouncementRequest(1))))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/admin/announcements/estimate")
                        .with(platformAdmin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(estimateReq)))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/admin/announcements/student-options").with(platformAdmin))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/admin/announcements/product-options").with(platformAdmin))
                .andExpect(status().isOk());
    }

    private UUID createAs(RequestPostProcessor user, AnnouncementRequest req) throws Exception {
        String raw = mockMvc.perform(post("/api/v1/admin/announcements")
                        .with(user)
                        .header("Idempotency-Key", "pm-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        UUID id = UUID.fromString(objectMapper.readTree(raw).path("id").asText());
        createdAnnouncements.add(id);
        return id;
    }

    private static UpdateAnnouncementRequest toUpdate(AnnouncementRequest req, int version) {
        return new UpdateAnnouncementRequest(
                req.title(), req.body(), req.link(), req.audience(), req.timing(), version);
    }

    private UUID trackUser(UUID id) {
        createdUsers.add(id);
        return id;
    }
}
