package vn.unicom.thi360.notification.announcement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MvcResult;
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
class AnnouncementIdempotencyIT extends AbstractIntegrationTest {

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
    void replayReturns200WithCurrentStateEvenAfterTimePassedEditCancelLockAndDiscontinue() throws Exception {
        var exam = fixtures.insertOnSaleProduct("HSA", 100_000L, 1);
        UUID student1 = trackUser(AnnouncementTestSupport.insertUser(jdbc, "Idem One", "i1@idem.test", 2, false));
        UUID student2 = trackUser(AnnouncementTestSupport.insertUser(jdbc, "Idem Two", "i2@idem.test", 2, false));
        UUID actorId = UUID.randomUUID();
        String key = "idem-replay-" + UUID.randomUUID();
        Instant scheduledAt = AnnouncementTestSupport.DEFAULT_NOW.plus(Duration.ofHours(2));

        AnnouncementRequest firstRequest = new AnnouncementRequest(
                "Tieu de goc",
                "Noi dung goc",
                new AnnouncementProductRef(SaleProduct.Type.EXAM, exam.examId()),
                new AnnouncementAudienceRequest(AudienceType.SELECTED, null, List.of(student1, student2)),
                new AnnouncementTimingRequest(TimingMode.SCHEDULED, scheduledAt));

        MvcResult createdRes = mockMvc.perform(post("/api/v1/admin/announcements")
                        .with(asUser(actorId, "creator1", Permissions.ANNOUNCEMENT_MODIFY, Permissions.ANNOUNCEMENT_VIEW))
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(firstRequest)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.version").value(0))
                .andExpect(jsonPath("$.status").value("SCHEDULED"))
                .andReturn();

        UUID id = UUID.fromString(objectMapper.readTree(createdRes.getResponse().getContentAsString()).path("id").asText());
        createdAnnouncements.add(id);

        UpdateAnnouncementRequest editRequest = new UpdateAnnouncementRequest(
                "Tieu de da sua",
                "Noi dung da sua",
                null,
                new AnnouncementAudienceRequest(AudienceType.ALL_STUDENTS, null, null),
                new AnnouncementTimingRequest(TimingMode.SCHEDULED, scheduledAt.plus(Duration.ofHours(1))),
                0);
        mockMvc.perform(put("/api/v1/admin/announcements/" + id)
                        .with(asUser(actorId, "creator1", Permissions.ANNOUNCEMENT_MODIFY, Permissions.ANNOUNCEMENT_VIEW))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(editRequest)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1));

        mockMvc.perform(post("/api/v1/admin/announcements/" + id + "/cancel")
                        .with(asUser(actorId, "creator1", Permissions.ANNOUNCEMENT_MODIFY, Permissions.ANNOUNCEMENT_VIEW))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new CancelAnnouncementRequest(1))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(2))
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        mutableClock.advance(Duration.ofHours(5));
        jdbc.update("UPDATE identity.user_account SET status = 3 WHERE id = ?", student1);
        fixtures.updateStorefrontPriceAndVersion(exam.examId(), 100_000L, 1, "DISCONTINUED");

        AnnouncementRequest replayRequest = new AnnouncementRequest(
                "\u00A0Tieu de goc\u3000",
                "\u3000Noi dung goc\u00A0",
                new AnnouncementProductRef(SaleProduct.Type.EXAM, exam.examId()),
                new AnnouncementAudienceRequest(AudienceType.SELECTED, null, List.of(student2, student1)),
                new AnnouncementTimingRequest(TimingMode.SCHEDULED, scheduledAt));

        mockMvc.perform(post("/api/v1/admin/announcements")
                        .with(asUser(actorId, "creator1", Permissions.ANNOUNCEMENT_MODIFY, Permissions.ANNOUNCEMENT_VIEW))
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(replayRequest)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id.toString()))
                .andExpect(jsonPath("$.version").value(2))
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.title").value("Tieu de da sua"));

        Integer createAuditCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM shared.outbox_event WHERE topic = 'audit' AND payload::text LIKE ? AND payload::text LIKE '%ANNOUNCEMENT_CREATED%'",
                Integer.class,
                "%" + id + "%");
        assertThat(createAuditCount).isEqualTo(1);

        AnnouncementRequest differentBody = new AnnouncementRequest(
                "Tieu de khac",
                "Noi dung goc",
                null,
                new AnnouncementAudienceRequest(AudienceType.ALL_STUDENTS, null, null),
                new AnnouncementTimingRequest(TimingMode.NOW, null));
        mockMvc.perform(post("/api/v1/admin/announcements")
                        .with(asUser(actorId, "creator1", Permissions.ANNOUNCEMENT_MODIFY))
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(differentBody)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));

        UUID otherActorId = UUID.randomUUID();
        MvcResult otherCreatorRes = mockMvc.perform(post("/api/v1/admin/announcements")
                        .with(asUser(otherActorId, "creator2", Permissions.ANNOUNCEMENT_MODIFY))
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(differentBody)))
                .andExpect(status().isCreated())
                .andReturn();
        UUID otherId = UUID.fromString(
                objectMapper.readTree(otherCreatorRes.getResponse().getContentAsString()).path("id").asText());
        createdAnnouncements.add(otherId);
        assertThat(otherId).isNotEqualTo(id);
    }

    @Test
    void rejectsMissingKeyWith400() throws Exception {
        AnnouncementRequest request = new AnnouncementRequest(
                "Tieu de",
                "Noi dung",
                null,
                new AnnouncementAudienceRequest(AudienceType.ALL_STUDENTS, null, null),
                new AnnouncementTimingRequest(TimingMode.NOW, null));

        mockMvc.perform(post("/api/v1/admin/announcements")
                        .with(asUser(Permissions.ANNOUNCEMENT_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REQUIRED"));
    }

    @Test
    void openApiDeclaresIdempotencyKeyHeaderRequired() throws Exception {
        String raw = mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
        JsonNode params = objectMapper.readTree(raw)
                .path("paths")
                .path("/api/v1/admin/announcements")
                .path("post")
                .path("parameters");
        assertThat(params.isArray()).isTrue();
        JsonNode idempotencyParam = null;
        for (JsonNode param : params) {
            if ("Idempotency-Key".equals(param.path("name").asText())) {
                idempotencyParam = param;
                break;
            }
        }
        assertThat(idempotencyParam)
                .as("POST /api/v1/admin/announcements must declare Idempotency-Key parameter")
                .isNotNull();
        assertThat(idempotencyParam.path("in").asText()).isEqualTo("header");
        assertThat(idempotencyParam.path("required").asBoolean())
                .as("Idempotency-Key header must be required in OpenAPI")
                .isTrue();
    }

    @Test
    void concurrentSameBodyCreatesOnceAndConcurrentDifferentBodyReturnsOne201AndOne409() throws Exception {
        UUID actorId = UUID.randomUUID();
        String sameKey = "idem-conc-same-" + UUID.randomUUID();
        AnnouncementRequest reqA = new AnnouncementRequest(
                "Dong thoi A",
                "Noi dung A",
                null,
                new AnnouncementAudienceRequest(AudienceType.ALL_STUDENTS, null, null),
                new AnnouncementTimingRequest(TimingMode.NOW, null));
        AnnouncementRequest reqB = new AnnouncementRequest(
                "Dong thoi B",
                "Noi dung B",
                null,
                new AnnouncementAudienceRequest(AudienceType.ALL_STUDENTS, null, null),
                new AnnouncementTimingRequest(TimingMode.NOW, null));

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch readySame = new CountDownLatch(2);
            CountDownLatch goSame = new CountDownLatch(1);
            Future<MvcResult> f1 = pool.submit(() -> performConcurrentCreate(actorId, sameKey, reqA, readySame, goSame));
            Future<MvcResult> f2 = pool.submit(() -> performConcurrentCreate(actorId, sameKey, reqA, readySame, goSame));
            assertThat(readySame.await(5, TimeUnit.SECONDS)).isTrue();
            goSame.countDown();

            MvcResult r1 = f1.get(15, TimeUnit.SECONDS);
            MvcResult r2 = f2.get(15, TimeUnit.SECONDS);
            List<Integer> statusesSame = List.of(r1.getResponse().getStatus(), r2.getResponse().getStatus());
            assertThat(statusesSame).containsExactlyInAnyOrder(201, 200);

            UUID id1 = UUID.fromString(objectMapper.readTree(r1.getResponse().getContentAsString()).path("id").asText());
            UUID id2 = UUID.fromString(objectMapper.readTree(r2.getResponse().getContentAsString()).path("id").asText());
            assertThat(id1).isEqualTo(id2);
            createdAnnouncements.add(id1);

            Integer rowCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM notification.announcement WHERE created_by = ? AND idempotency_key = ?",
                    Integer.class, actorId, sameKey);
            assertThat(rowCount).isEqualTo(1);

            String diffKey = "idem-conc-diff-" + UUID.randomUUID();
            CountDownLatch readyDiff = new CountDownLatch(2);
            CountDownLatch goDiff = new CountDownLatch(1);
            Future<MvcResult> d1 = pool.submit(() -> performConcurrentCreate(actorId, diffKey, reqA, readyDiff, goDiff));
            Future<MvcResult> d2 = pool.submit(() -> performConcurrentCreate(actorId, diffKey, reqB, readyDiff, goDiff));
            assertThat(readyDiff.await(5, TimeUnit.SECONDS)).isTrue();
            goDiff.countDown();

            MvcResult dr1 = d1.get(15, TimeUnit.SECONDS);
            MvcResult dr2 = d2.get(15, TimeUnit.SECONDS);
            assertThat(List.of(dr1.getResponse().getStatus(), dr2.getResponse().getStatus()))
                    .containsExactlyInAnyOrder(201, 409);

            MvcResult createdWinner = dr1.getResponse().getStatus() == 201 ? dr1 : dr2;
            MvcResult conflictLoser = dr1.getResponse().getStatus() == 409 ? dr1 : dr2;
            createdAnnouncements.add(UUID.fromString(
                    objectMapper.readTree(createdWinner.getResponse().getContentAsString()).path("id").asText()));
            JsonNode err = objectMapper.readTree(conflictLoser.getResponse().getContentAsString());
            assertThat(err.path("code").asText()).isEqualTo("IDEMPOTENCY_KEY_REUSED");
        } finally {
            pool.shutdownNow();
        }
    }

    private MvcResult performConcurrentCreate(
            UUID actorId,
            String key,
            AnnouncementRequest body,
            CountDownLatch ready,
            CountDownLatch go) throws Exception {
        String json = objectMapper.writeValueAsString(body);
        ready.countDown();
        assertThat(go.await(5, TimeUnit.SECONDS)).isTrue();
        return mockMvc.perform(post("/api/v1/admin/announcements")
                        .with(asUser(actorId, "conc-admin", Permissions.ANNOUNCEMENT_MODIFY))
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json))
                .andReturn();
    }

    private UUID trackUser(UUID id) {
        createdUsers.add(id);
        return id;
    }
}
