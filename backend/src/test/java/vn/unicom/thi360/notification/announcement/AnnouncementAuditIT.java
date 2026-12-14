package vn.unicom.thi360.notification.announcement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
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
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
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
import vn.unicom.thi360.notification.announcement.application.AnnouncementAdminService;
import vn.unicom.thi360.notification.announcement.domain.AudienceType;
import vn.unicom.thi360.notification.announcement.domain.TimingMode;
import vn.unicom.thi360.shared.security.Access;
import vn.unicom.thi360.shared.security.CurrentUser;
import vn.unicom.thi360.shared.security.CurrentUserAuthenticationToken;
import vn.unicom.thi360.shared.security.LoginChannel;
import vn.unicom.thi360.shared.security.PermissionSet;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.shared.testapi.MutableClock;

@Import(AnnouncementTestSupport.MutableClockConfig.class)
class AnnouncementAuditIT extends AbstractIntegrationTest {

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
    private AnnouncementAdminService adminService;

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
        SecurityContextHolder.clearContext();
        mutableClock.reset();
        AnnouncementTestSupport.cleanupAnnouncements(jdbc, createdAnnouncements);
        createdAnnouncements.clear();
        fixtures.cleanup();
        AnnouncementTestSupport.cleanupUsers(jdbc, createdUsers);
        createdUsers.clear();
    }

    @Test
    void recordsCompleteCreateUpdateCancelAuditsWithoutTokens() throws Exception {
        var exam = fixtures.insertOnSaleProduct("HSA", 100_000L, 1);
        UUID student = trackUser(AnnouncementTestSupport.insertUser(jdbc, "Audit Stu", "audit@stu.test", 2, false));
        UUID actorId = UUID.randomUUID();
        Instant future = AnnouncementTestSupport.DEFAULT_NOW.plus(Duration.ofDays(1));

        String raw = mockMvc.perform(post("/api/v1/admin/announcements")
                        .with(asUser(actorId, "auditor", Permissions.ANNOUNCEMENT_MODIFY, Permissions.ANNOUNCEMENT_VIEW))
                        .header("Idempotency-Key", "aud-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new AnnouncementRequest(
                                "Audit Create",
                                "Body Create",
                                new AnnouncementProductRef(SaleProduct.Type.EXAM, exam.examId()),
                                new AnnouncementAudienceRequest(AudienceType.BUYERS,
                                        new AnnouncementProductRef(SaleProduct.Type.EXAM, exam.examId()), null),
                                new AnnouncementTimingRequest(TimingMode.SCHEDULED, future)))))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        UUID id = UUID.fromString(objectMapper.readTree(raw).path("id").asText());
        createdAnnouncements.add(id);

        mockMvc.perform(put("/api/v1/admin/announcements/" + id)
                        .with(asUser(actorId, "auditor", Permissions.ANNOUNCEMENT_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new UpdateAnnouncementRequest(
                                "Audit Updated",
                                "Body Updated",
                                null,
                                new AnnouncementAudienceRequest(AudienceType.SELECTED, null, List.of(student)),
                                new AnnouncementTimingRequest(TimingMode.NOW, null),
                                0))))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/admin/announcements/" + id + "/cancel")
                        .with(asUser(actorId, "auditor", Permissions.ANNOUNCEMENT_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new CancelAnnouncementRequest(1))))
                .andExpect(status().isOk());

        List<String> payloads = jdbc.queryForList("""
                SELECT payload::text
                FROM shared.outbox_event
                WHERE topic = 'audit'
                  AND payload::text LIKE ?
                ORDER BY created_at ASC, id ASC
                """, String.class, "%" + id + "%");

        assertThat(payloads).hasSize(3);
        for (String payloadText : payloads) {
            assertThat(payloadText.toLowerCase()).doesNotContain("token");
        }

        JsonNode createdEv = objectMapper.readTree(payloads.get(0));
        assertThat(createdEv.path("module").asText()).isEqualTo("notification");
        assertThat(createdEv.path("action").asText()).isEqualTo("ANNOUNCEMENT_CREATED");
        assertThat(createdEv.path("actorId").asText()).isEqualTo(actorId.toString());
        assertThat(createdEv.path("occurredAt").asText()).isNotBlank();
        assertThat(createdEv.path("before").isNull()).isTrue();
        assertThat(createdEv.path("after").path("title").asText()).isEqualTo("Audit Create");
        assertThat(createdEv.path("after").path("body").asText()).isEqualTo("Body Create");
        assertThat(createdEv.path("after").path("link").path("productId").asText()).isEqualTo(exam.examId().toString());
        assertThat(createdEv.path("after").path("audienceType").asText()).isEqualTo("BUYERS");
        assertThat(createdEv.path("after").path("audienceProduct").path("productId").asText())
                .isEqualTo(exam.examId().toString());
        assertThat(createdEv.path("after").path("scheduledAt").asText()).isEqualTo(future.toString());
        assertThat(createdEv.path("after").path("status").asText()).isEqualTo("SCHEDULED");

        JsonNode updatedEv = objectMapper.readTree(payloads.get(1));
        assertThat(updatedEv.path("action").asText()).isEqualTo("ANNOUNCEMENT_UPDATED");
        assertThat(updatedEv.path("before").path("title").asText()).isEqualTo("Audit Create");
        assertThat(updatedEv.path("after").path("title").asText()).isEqualTo("Audit Updated");
        assertThat(updatedEv.path("after").path("audienceType").asText()).isEqualTo("SELECTED");
        assertThat(updatedEv.path("after").path("selectedUserIds").get(0).asText()).isEqualTo(student.toString());
        assertThat(updatedEv.path("after").path("timingMode").asText()).isEqualTo("NOW");

        JsonNode cancelledEv = objectMapper.readTree(payloads.get(2));
        assertThat(cancelledEv.path("action").asText()).isEqualTo("ANNOUNCEMENT_CANCELLED");
        assertThat(cancelledEv.path("before").path("status").asText()).isEqualTo("SCHEDULED");
        assertThat(cancelledEv.path("after").path("status").asText()).isEqualTo("CANCELLED");
    }

    @Test
    void rollbackLeavesNoAnnouncementAndNoAuditEvent() {
        UUID actorId = UUID.randomUUID();
        CurrentUser actor = new CurrentUser(
                actorId, "rollback-admin", Realm.APP, Access.MANAGE,
                PermissionSet.ofCodes(List.of(Permissions.ANNOUNCEMENT_MODIFY, Permissions.ANNOUNCEMENT_VIEW)));
        SecurityContextHolder.getContext().setAuthentication(
                new CurrentUserAuthenticationToken(actor, "sid-rb", LoginChannel.WEB));

        String uniqueTitle = "RollbackCheck-" + UUID.randomUUID();
        TransactionTemplate txTemplate = new TransactionTemplate(transactionManager);
        assertThatThrownBy(() -> txTemplate.executeWithoutResult(status -> {
            adminService.create(
                    "rb-" + UUID.randomUUID(),
                    new AnnouncementRequest(
                            uniqueTitle,
                            "Rollback Body",
                            null,
                            new AnnouncementAudienceRequest(AudienceType.ALL_STUDENTS, null, null),
                            new AnnouncementTimingRequest(TimingMode.NOW, null)));
            throw new IllegalStateException("Forced rollback");
        })).isInstanceOf(IllegalStateException.class);

        Integer annCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM notification.announcement WHERE title = ?",
                Integer.class, uniqueTitle);
        Integer auditCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM shared.outbox_event WHERE topic = 'audit' AND payload::text LIKE ?",
                Integer.class, "%" + uniqueTitle + "%");
        assertThat(annCount).isZero();
        assertThat(auditCount).isZero();
    }

    private UUID trackUser(UUID id) {
        createdUsers.add(id);
        return id;
    }
}
