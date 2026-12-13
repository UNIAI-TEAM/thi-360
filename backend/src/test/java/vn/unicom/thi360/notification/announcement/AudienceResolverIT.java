package vn.unicom.thi360.notification.announcement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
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
import vn.unicom.thi360.commerce.fulfillment.application.FulfillmentService;
import vn.unicom.thi360.commerce.order.domain.OrderState;
import vn.unicom.thi360.commerce.order.domain.PaymentMethod;
import vn.unicom.thi360.commerce.order.domain.ProductType;
import vn.unicom.thi360.commerce.payment.domain.PaymentState;
import vn.unicom.thi360.commerce.promotion.domain.DiscountType;
import vn.unicom.thi360.commerce.promotion.domain.PromotionAudienceType;
import vn.unicom.thi360.commerce.promotion.domain.PromotionScope;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRepository;
import vn.unicom.thi360.commerce.spi.EntitlementPort;
import vn.unicom.thi360.commerce.spi.SaleProduct;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures.BundleExamSnapshot;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures.OrderLineSnapshot;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures.OrderSnapshot;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures.OrderUnitSnapshot;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.notification.announcement.api.AnnouncementAudienceRequest;
import vn.unicom.thi360.notification.announcement.api.AnnouncementProductRef;
import vn.unicom.thi360.notification.announcement.api.EstimateAudienceRequest;
import vn.unicom.thi360.notification.announcement.application.AudienceResolver;
import vn.unicom.thi360.notification.announcement.domain.Audience;
import vn.unicom.thi360.notification.announcement.domain.AudienceType;
import vn.unicom.thi360.shared.testapi.MutableClock;

@Import(AnnouncementTestSupport.MutableClockConfig.class)
class AudienceResolverIT extends AbstractIntegrationTest {

    @Autowired
    private AudienceResolver audienceResolver;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private CatalogLookup catalogLookup;

    @Autowired
    private PromotionRepository promotionRepository;

    @Autowired
    private FulfillmentService fulfillmentService;

    @Autowired
    private EntitlementPort entitlementPort;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private MutableClock mutableClock;

    private CommerceTestFixtures fixtures;
    private final List<UUID> createdBundles = new ArrayList<>();
    private final List<UUID> extraUsers = new ArrayList<>();

    @BeforeEach
    void setUp() {
        mutableClock.setAt(AnnouncementTestSupport.DEFAULT_NOW);
        fixtures = new CommerceTestFixtures(
                jdbc, objectMapper, catalogLookup, promotionRepository, testSecuritySupport, transactionManager);
    }

    @AfterEach
    void tearDown() {
        mutableClock.reset();
        fixtures.cleanup();
        AnnouncementTestSupport.cleanupBundles(jdbc, createdBundles);
        createdBundles.clear();
        AnnouncementTestSupport.cleanupUsers(jdbc, extraUsers);
        extraUsers.clear();
    }

    @Test
    void buyersOfExamFollowsCompletedReturns() throws Exception {
        var examX = fixtures.insertOnSaleProduct("HSA", 100_000L, 1);
        var examZ = fixtures.insertOnSaleProduct("HSA", 100_000L, 1);
        UUID kindId = catalogLookup.findActiveItem("EXAM", "HSA").orElseThrow().id();
        String bundleCode = "BNDY" + CommerceTestFixtures.shortToken();
        UUID bundleY = AnnouncementTestSupport.insertBundleOnSale(
                jdbc, kindId, bundleCode, "Bundle Y " + bundleCode, "ON_SALE",
                List.of(examX.examId(), examZ.examId()));
        createdBundles.add(bundleY);

        var userA = fixtures.createLearner();
        var userB = fixtures.createLearner();
        var userC = fixtures.createLearner();
        var userD = fixtures.createLearner();
        var userE = fixtures.createLearner();
        var userF = fixtures.createLearner(true, "vi", 3, false);
        var userG = fixtures.createLearner();
        var userH = fixtures.createLearner();
        AnnouncementTestSupport.assignManageRole(jdbc, userH.id());
        var userI = fixtures.createLearner();
        var userJ = fixtures.createLearner();
        var userK = fixtures.createLearner();
        var userL = fixtures.createLearner();
        var userM = fixtures.createLearner();
        var userN = fixtures.createLearner();
        var userO = fixtures.createLearner();

        Instant paidAt = AnnouncementTestSupport.DEFAULT_NOW.minusSeconds(3600);

        // A: mua X lẻ
        fixtures.insertStubOrder(userA, examX, OrderState.FULFILLED, PaymentMethod.VNPAY, 100_000L, null, paidAt);

        // B: mua bộ Y chứa X
        var bundleLine = OrderLineSnapshot.bundle(
                bundleY, 1, bundleCode, "Bundle Y " + bundleCode, 1, 1,
                List.of(new OrderUnitSnapshot(180_000L, null, 0L, 0L)),
                List.of(BundleExamSnapshot.from(examX), BundleExamSnapshot.from(examZ)),
                Map.of());
        fixtures.insertCartOrder(userB, OrderState.FULFILLED, PaymentMethod.VNPAY, paidAt, List.of(bundleLine), null);

        // C: mua X, hoàn toàn bộ (COMPLETED)
        var orderC = fixtures.insertStubOrder(userC, examX, OrderState.FULFILLED, PaymentMethod.VNPAY, 100_000L, null, paidAt);
        AnnouncementTestSupport.insertLineReturn(
                jdbc, transactionManager, orderC.id(), fixtures.lineIdsOf(orderC.id()).getFirst(), "COMPLETED", 1);

        // D: đơn chưa trả
        fixtures.insertStubOrder(userD, examX, OrderState.PENDING_PAYMENT, PaymentMethod.VNPAY, 100_000L, paidAt.plusSeconds(900), null);

        // E: có X qua lớp học (không mua)
        UUID classId = fixtures.createClassRoom();
        fixtures.addClassMember(classId, userE.id());
        jdbc.update("""
                INSERT INTO commerce.entitlement
                    (id, user_id, exam_id, source, source_ref, attempts_total, attempts_used, attempts_reserved,
                     attempts_revoked, created_at, updated_at, version)
                VALUES (?, ?, ?, 'CLASS', ?, 2, 0, 0, 0, now(), now(), 0)
                """, UUID.randomUUID(), userE.id(), examX.examId(), classId);

        // F: mua X bị khoá
        fixtures.insertStubOrder(userF, examX, OrderState.FULFILLED, PaymentMethod.VNPAY, 100_000L, null, paidAt);

        // G: mua X và dùng hết lượt
        var orderG = fixtures.insertStubOrder(userG, examX, OrderState.PAID, PaymentMethod.VNPAY, 100_000L, null, paidAt);
        fixtures.insertStubPayment(orderG, 1, 100_000L, PaymentState.SUCCEEDED);
        assertThat(fulfillmentService.fulfill(orderG.id())).isTrue();
        UUID entG = jdbc.queryForObject(
                "SELECT id FROM commerce.entitlement WHERE user_id = ? AND exam_id = ?",
                UUID.class, userG.id(), examX.examId());
        UUID attemptG = UUID.randomUUID();
        entitlementPort.reserve(userG.id(), entG, attemptG);
        entitlementPort.confirmUse(attemptG);

        // H: admin có đơn mua X
        fixtures.insertStubOrder(userH, examX, OrderState.FULFILLED, PaymentMethod.VNPAY, 100_000L, null, paidAt);

        // I: voucher 100%
        var voucher100 = fixtures.createVoucher(
                "V100", DiscountType.PERCENT, 100L, null, 10, 2, false,
                PromotionScope.ALL, PromotionAudienceType.ALL);
        var orderI = fixtures.insertOrder(userI, OrderSnapshot.freeByVoucher(examX, voucher100, OrderState.PAID, paidAt));
        assertThat(fulfillmentService.fulfill(orderI.id())).isTrue();

        // J: mua 2 hoàn 1 COMPLETED
        var qty2Line = new OrderLineSnapshot(
                ProductType.EXAM, examX.examId(), examX.versionNo(), null, null,
                examX.code(), examX.name(), List.of(), Map.of(), 2, 1,
                List.of(
                        new OrderUnitSnapshot(100_000L, null, 0L, 0L),
                        new OrderUnitSnapshot(100_000L, null, 0L, 0L)),
                List.of());
        var orderJ = fixtures.insertCartOrder(userJ, OrderState.FULFILLED, PaymentMethod.VNPAY, paidAt, List.of(qty2Line), null);
        AnnouncementTestSupport.insertLineReturn(
                jdbc, transactionManager, orderJ.id(), fixtures.lineIdsOf(orderJ.id()).getFirst(), "COMPLETED", 1);

        // K: trả lại PROCESSING
        var orderK = fixtures.insertStubOrder(userK, examX, OrderState.FULFILLED, PaymentMethod.VNPAY, 100_000L, null, paidAt);
        AnnouncementTestSupport.insertLineReturn(
                jdbc, transactionManager, orderK.id(), fixtures.lineIdsOf(orderK.id()).getFirst(), "PROCESSING", 1);

        // L: trả lại WAITING_MANUAL
        var orderL = fixtures.insertStubOrder(userL, examX, OrderState.FULFILLED, PaymentMethod.VNPAY, 100_000L, null, paidAt);
        AnnouncementTestSupport.insertLineReturn(
                jdbc, transactionManager, orderL.id(), fixtures.lineIdsOf(orderL.id()).getFirst(), "WAITING_MANUAL", 1);

        // M: trả lại CANCELLED và REVERSED (hai đơn khác nhau)
        var orderM1 = fixtures.insertStubOrder(userM, examX, OrderState.FULFILLED, PaymentMethod.VNPAY, 100_000L, null, paidAt);
        AnnouncementTestSupport.insertLineReturn(
                jdbc, transactionManager, orderM1.id(), fixtures.lineIdsOf(orderM1.id()).getFirst(), "CANCELLED", 1);
        var orderM2 = fixtures.insertStubOrder(userM, examX, OrderState.FULFILLED, PaymentMethod.VNPAY, 100_000L, null, paidAt.plusSeconds(60));
        AnnouncementTestSupport.insertLineReturn(
                jdbc, transactionManager, orderM2.id(), fixtures.lineIdsOf(orderM2.id()).getFirst(), "REVERSED", 1);

        // N: hai đơn (một hoàn hết, một chưa hoàn)
        var orderN1 = fixtures.insertStubOrder(userN, examX, OrderState.FULFILLED, PaymentMethod.VNPAY, 100_000L, null, paidAt);
        AnnouncementTestSupport.insertLineReturn(
                jdbc, transactionManager, orderN1.id(), fixtures.lineIdsOf(orderN1.id()).getFirst(), "COMPLETED", 1);
        fixtures.insertStubOrder(userN, examX, OrderState.FULFILLED, PaymentMethod.VNPAY, 100_000L, null, paidAt.plusSeconds(120));

        // O: mua 2 hoàn 1 + 1 ở hai yêu cầu COMPLETED
        var orderO = fixtures.insertCartOrder(userO, OrderState.FULFILLED, PaymentMethod.VNPAY, paidAt, List.of(qty2Line), null);
        UUID lineO = fixtures.lineIdsOf(orderO.id()).getFirst();
        AnnouncementTestSupport.insertLineReturn(jdbc, transactionManager, orderO.id(), lineO, "COMPLETED", 1);
        AnnouncementTestSupport.insertLineReturn(jdbc, transactionManager, orderO.id(), lineO, "COMPLETED", 2);

        List<UUID> resolvedExamX = audienceResolver.resolve(new Audience.Buyers(SaleProduct.Type.EXAM, examX.examId()));
        assertThat(resolvedExamX)
                .as("Đã mua X phải đúng tập {A, B, G, I, J, K, L, M, N}")
                .containsExactlyInAnyOrder(
                        userA.id(), userB.id(), userG.id(), userI.id(),
                        userJ.id(), userK.id(), userL.id(), userM.id(), userN.id());

        List<UUID> resolvedBundleY = audienceResolver.resolve(new Audience.Buyers(SaleProduct.Type.BUNDLE, bundleY));
        assertThat(resolvedBundleY)
                .as("Đã mua Y phải đúng tập {B}")
                .containsExactly(userB.id());

        List<UUID> resolvedAll = audienceResolver.resolve(new Audience.AllStudents());
        assertThat(resolvedAll).contains(userA.id(), userB.id(), userE.id(), userG.id(), userI.id());
        assertThat(resolvedAll).doesNotContain(userF.id(), userH.id());

        mockMvc.perform(post("/api/v1/admin/announcements/estimate")
                        .with(asUser(Permissions.ANNOUNCEMENT_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new EstimateAudienceRequest(
                                new AnnouncementAudienceRequest(
                                        AudienceType.BUYERS,
                                        new AnnouncementProductRef(SaleProduct.Type.EXAM, examX.examId()),
                                        null)))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(resolvedExamX.size()));

        mockMvc.perform(post("/api/v1/admin/announcements/estimate")
                        .with(asUser(Permissions.ANNOUNCEMENT_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new EstimateAudienceRequest(
                                new AnnouncementAudienceRequest(
                                        AudienceType.BUYERS,
                                        new AnnouncementProductRef(SaleProduct.Type.BUNDLE, bundleY),
                                        null)))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(resolvedBundleY.size()));

        mockMvc.perform(post("/api/v1/admin/announcements/estimate")
                        .with(asUser(Permissions.ANNOUNCEMENT_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new EstimateAudienceRequest(
                                new AnnouncementAudienceRequest(AudienceType.ALL_STUDENTS, null, null)))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(resolvedAll.size()));
    }

    @Test
    void selectedEstimateMatchesResolveAndDropsLockedOrSoftDeletedAccountsLater() throws Exception {
        UUID activeKeep = trackUser(AnnouncementTestSupport.insertUser(jdbc, "Keep Active", "keep@sel.test", 2, false));
        UUID willLock = trackUser(AnnouncementTestSupport.insertUser(jdbc, "Will Lock", "lock@sel.test", 2, false));
        UUID willDelete = trackUser(AnnouncementTestSupport.insertUser(jdbc, "Will Delete", "del@sel.test", 2, false));

        List<UUID> selectedIds = List.of(activeKeep, willLock, willDelete);
        mockMvc.perform(post("/api/v1/admin/announcements/estimate")
                        .with(asUser(Permissions.ANNOUNCEMENT_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new EstimateAudienceRequest(
                                new AnnouncementAudienceRequest(AudienceType.SELECTED, null, selectedIds)))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(3));

        assertThat(audienceResolver.resolve(new Audience.Selected(selectedIds)))
                .containsExactlyInAnyOrder(activeKeep, willLock, willDelete);

        jdbc.update("UPDATE identity.user_account SET status = 3 WHERE id = ?", willLock);
        jdbc.update("UPDATE identity.user_account SET deleted_at = ? WHERE id = ?",
                Timestamp.from(AnnouncementTestSupport.DEFAULT_NOW), willDelete);

        assertThat(audienceResolver.resolve(new Audience.Selected(selectedIds)))
                .containsExactly(activeKeep);
    }

    private UUID trackUser(UUID id) {
        extraUsers.add(id);
        return id;
    }
}
