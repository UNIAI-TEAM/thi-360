package vn.unicom.thi360.commerce.entitlement.access;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.entitlement.access.api.MyExamBundleRef;
import vn.unicom.thi360.commerce.entitlement.access.api.MyExamCard;
import vn.unicom.thi360.commerce.entitlement.access.application.MyExamsService;
import vn.unicom.thi360.commerce.fulfillment.application.FulfillmentService;
import vn.unicom.thi360.commerce.order.application.CommerceExamDeletionBlocker;
import vn.unicom.thi360.commerce.order.domain.OrderState;
import vn.unicom.thi360.commerce.order.domain.PaymentMethod;
import vn.unicom.thi360.commerce.order.supportref.PurchaseGrantClocks;
import vn.unicom.thi360.commerce.payment.domain.PaymentState;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRepository;
import vn.unicom.thi360.commerce.spi.EntitlementBenefits;
import vn.unicom.thi360.commerce.spi.EntitlementPort;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures.BundleExamSnapshot;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures.OrderLineSnapshot;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures.OrderUnitSnapshot;
import vn.unicom.thi360.exam.spi.ExamDeleteBlockReason;
import vn.unicom.thi360.shared.ids.Ids;

class CartAccessIT extends AbstractIntegrationTest {

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private CatalogLookup catalogLookup;
    @Autowired private PromotionRepository promotionRepository;
    @Autowired private FulfillmentService fulfillmentService;
    @Autowired private EntitlementPort entitlementPort;
    @Autowired private MyExamsService myExamsService;
    @Autowired private CommerceExamDeletionBlocker examDeletionBlocker;
    @Autowired private PurchaseGrantClocks purchaseGrantClocks;

    private CommerceTestFixtures fixtures;
    private final List<UUID> bundleIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        fixtures = new CommerceTestFixtures(jdbc, mapper, catalogLookup, promotionRepository, testSecuritySupport);
        bundleIds.clear();
    }

    @AfterEach
    void tearDown() {
        fixtures.cleanup();
        for (UUID bundleId : bundleIds) {
            jdbc.update("DELETE FROM commerce.storefront_product WHERE bundle_id = ?", bundleId);
            jdbc.update("DELETE FROM commerce.bundle WHERE id = ?", bundleId);
        }
        bundleIds.clear();
    }

    @Test
    void fifoConsumptionMyExamsBundleAndDeletionBlockerWorkOnMultiLineOrders() {
        var buyer = fixtures.createLearner();
        var examA = fixtures.insertOnSaleProduct("HSA", 100_000L, 1);
        var examC = fixtures.insertOnSaleProduct("HSA", 120_000L, 1);
        var examD = fixtures.insertOnSaleProduct("QDA", 80_000L, 1);
        UUID bundleId = insertBundle("HSA", 200_000L, 1);
        String bundleCode = jdbc.queryForObject(
                "SELECT code FROM commerce.bundle WHERE id = ?", String.class, bundleId);
        String bundleName = jdbc.queryForObject(
                "SELECT name FROM commerce.bundle WHERE id = ?", String.class, bundleId);

        OrderLineSnapshot line1 = OrderLineSnapshot.exam(
                examA, 1, 1, null, 0L, 0L,
                List.of("OPT-LINE1"), Map.of("aiExplanation", true));
        OrderLineSnapshot line2 = OrderLineSnapshot.bundle(
                bundleId, 1, bundleCode, bundleName,
                2, 1,
                List.of(OrderUnitSnapshot.fullPrice(200_000L), OrderUnitSnapshot.fullPrice(200_000L)),
                List.of(
                        new BundleExamSnapshot(examA.examId(), examA.versionNo(), examA.code(), examA.name(),
                                List.of("OPT-LINE2"), 1),
                        new BundleExamSnapshot(examC.examId(), examC.versionNo(), examC.code(), examC.name(),
                                List.of("OPT-C"), 1)),
                Map.of("aiExplanation", false));
        OrderLineSnapshot line3 = OrderLineSnapshot.exam(examD);

        var order = fixtures.insertCartOrder(
                buyer, OrderState.PAID, PaymentMethod.VNPAY, Instant.now(), List.of(line1, line2, line3));
        fixtures.insertStubPayment(order, 1, 580_000L, PaymentState.SUCCEEDED);

        assertThat(fulfillmentService.fulfill(order.id())).isTrue();

        List<UUID> lineIds = fixtures.lineIdsOf(order.id());
        UUID grantLine1A = jdbc.queryForObject(
                "SELECT id FROM commerce.entitlement_grant WHERE order_line_id = ? AND exam_id = ?",
                UUID.class, lineIds.get(0), examA.examId());
        UUID grantLine2A = jdbc.queryForObject(
                "SELECT id FROM commerce.entitlement_grant WHERE order_line_id = ? AND exam_id = ?",
                UUID.class, lineIds.get(1), examA.examId());
        UUID entitlementA = jdbc.queryForObject(
                "SELECT id FROM commerce.entitlement WHERE user_id = ? AND exam_id = ? AND source = 'PURCHASE'",
                UUID.class, buyer.id(), examA.examId());

        UUID attempt1 = Ids.newId();
        EntitlementBenefits b1 = entitlementPort.reserve(buyer.id(), entitlementA, attempt1);
        assertThat(b1.grantId()).isEqualTo(grantLine1A);
        assertThat(b1.optionCodes()).containsExactly("OPT-LINE1");
        assertThat(b1.benefits()).containsEntry("aiExplanation", true);
        entitlementPort.confirmUse(attempt1);

        UUID attempt2 = Ids.newId();
        EntitlementBenefits b2 = entitlementPort.reserve(buyer.id(), entitlementA, attempt2);
        assertThat(b2.grantId()).isEqualTo(grantLine2A);
        assertThat(b2.optionCodes()).containsExactly("OPT-LINE2");
        assertThat(b2.benefits()).containsEntry("aiExplanation", false);
        entitlementPort.confirmUse(attempt2);

        List<MyExamCard> cards = myExamsService.list(buyer.id());
        MyExamCard cardA = cards.stream().filter(c -> examA.examId().equals(c.examId())).findFirst().orElseThrow();
        MyExamCard cardC = cards.stream().filter(c -> examC.examId().equals(c.examId())).findFirst().orElseThrow();
        MyExamCard cardD = cards.stream().filter(c -> examD.examId().equals(c.examId())).findFirst().orElseThrow();

        assertThat(cardA.attemptsLeft()).isEqualTo(1);
        assertThat(cardA.bundles()).extracting(MyExamBundleRef::bundleId).contains(bundleId);
        assertThat(cardC.attemptsLeft()).isEqualTo(2);
        assertThat(cardC.bundles()).extracting(MyExamBundleRef::bundleId).contains(bundleId);
        assertThat(cardD.bundles()).isEmpty();

        var blockers = examDeletionBlocker.findBlockers(List.of(examA.examId(), examC.examId(), examD.examId()));
        assertThat(blockers.get(examA.examId())).isEqualTo(Set.of(ExamDeleteBlockReason.EXAM_DELETE_HAS_ORDERS));
        assertThat(blockers.get(examC.examId())).isEqualTo(Set.of(ExamDeleteBlockReason.EXAM_DELETE_HAS_ORDERS));
        assertThat(blockers.get(examD.examId())).isEqualTo(Set.of(ExamDeleteBlockReason.EXAM_DELETE_HAS_ORDERS));

        assertThat(purchaseGrantClocks.forOwner(buyer.id(), order.id())).isPresent();
    }

    private UUID insertBundle(String kindCode, long listPriceVnd, int attemptsPerExam) {
        UUID bundleId = Ids.newId();
        UUID kindId = catalogLookup.findActiveItem("EXAM", kindCode).orElseThrow().id();
        String code = "BDL" + CommerceTestFixtures.shortToken();
        jdbc.update("""
                INSERT INTO commerce.bundle
                    (id, code, code_normalized, name, exam_kind_item_id, list_price_vnd, attempts_per_exam,
                     benefit_ai_explanation, benefit_strength_weakness, status, serving_version, revision, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, false, false, 'PUBLISHED', 1, 0, now(), now())
                """, bundleId, code, code.toLowerCase(), "Bundle " + code, kindId, listPriceVnd, attemptsPerExam);
        bundleIds.add(bundleId);
        return bundleId;
    }
}
