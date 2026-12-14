package vn.unicom.thi360.commerce.admin;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.order.domain.OrderState;
import vn.unicom.thi360.commerce.order.domain.PaymentMethod;
import vn.unicom.thi360.commerce.order.domain.ProductType;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRepository;
import vn.unicom.thi360.commerce.spi.ProductAudiencePort;
import vn.unicom.thi360.commerce.spi.SaleProduct;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures.BundleExamSnapshot;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures.OrderLineSnapshot;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures.OrderUnitSnapshot;
import vn.unicom.thi360.notification.announcement.AnnouncementTestSupport;

class ProductAudienceAdapterIT extends AbstractIntegrationTest {

    @Autowired
    private ProductAudiencePort productAudiencePort;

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

    private CommerceTestFixtures fixtures;
    private final List<UUID> createdBundles = new ArrayList<>();

    @BeforeEach
    void setUp() {
        fixtures = new CommerceTestFixtures(
                jdbc, objectMapper, catalogLookup, promotionRepository, testSecuritySupport, transactionManager);
    }

    @AfterEach
    void tearDown() {
        fixtures.cleanup();
        AnnouncementTestSupport.cleanupBundles(jdbc, createdBundles);
        createdBundles.clear();
    }

    @Test
    void findsAndSearchesOnlyOnSaleProductsWhileFindAnyIncludesDiscontinued() {
        var examOnSale = fixtures.insertOnSaleProduct("HSA", 100_000L, 2);
        var examDiscontinued = fixtures.insertProduct("HSA", "DISCONTINUED", 100_000L, 2, 1, List.of());

        String tag = "PAA" + CommerceTestFixtures.shortToken();
        jdbc.update("UPDATE commerce.storefront_product SET name = ? WHERE exam_id = ?",
                "De Thi " + tag, examOnSale.examId());
        jdbc.update("UPDATE commerce.storefront_product SET name = ? WHERE exam_id = ?",
                "De Ngung " + tag, examDiscontinued.examId());

        UUID kindId = catalogLookup.findActiveItem("EXAM", "HSA").orElseThrow().id();
        String bundleCodeOn = "BON" + CommerceTestFixtures.shortToken();
        UUID bundleOn = AnnouncementTestSupport.insertBundleOnSale(
                jdbc, kindId, bundleCodeOn, "Bo De " + tag, "ON_SALE", List.of(examOnSale.examId()));
        createdBundles.add(bundleOn);

        String bundleCodeOff = "BOF" + CommerceTestFixtures.shortToken();
        UUID bundleUnavailable = AnnouncementTestSupport.insertBundleOnSale(
                jdbc, kindId, bundleCodeOff, "Bo Tam Ngung " + tag, "UNAVAILABLE", List.of(examOnSale.examId()));
        createdBundles.add(bundleUnavailable);

        assertThat(productAudiencePort.findOnSale(SaleProduct.Type.EXAM, examOnSale.examId()))
                .isPresent()
                .get()
                .extracting(SaleProduct::code, SaleProduct::name)
                .containsExactly(examOnSale.code(), "De Thi " + tag);
        assertThat(productAudiencePort.findOnSale(SaleProduct.Type.EXAM, examDiscontinued.examId())).isEmpty();
        assertThat(productAudiencePort.findAny(SaleProduct.Type.EXAM, examDiscontinued.examId())).isPresent();

        assertThat(productAudiencePort.findOnSale(SaleProduct.Type.BUNDLE, bundleOn)).isPresent();
        assertThat(productAudiencePort.findOnSale(SaleProduct.Type.BUNDLE, bundleUnavailable)).isEmpty();
        assertThat(productAudiencePort.findAny(SaleProduct.Type.BUNDLE, bundleUnavailable)).isPresent();

        List<SaleProduct> byName = productAudiencePort.searchOnSale(tag, 20);
        assertThat(byName)
                .extracting(SaleProduct::productId)
                .containsExactlyInAnyOrder(examOnSale.examId(), bundleOn);

        List<SaleProduct> byExamCode = productAudiencePort.searchOnSale(examOnSale.code().toLowerCase(), 20);
        assertThat(byExamCode)
                .extracting(SaleProduct::productId)
                .containsExactly(examOnSale.examId());

        List<SaleProduct> byBundleCode = productAudiencePort.searchOnSale(bundleCodeOn.toLowerCase(), 20);
        assertThat(byBundleCode)
                .extracting(SaleProduct::productId)
                .containsExactly(bundleOn);
    }

    @Test
    void buyerIdsHandlesDirectBundleAndPartialOrCumulativeCompletedReturns() {
        var examX = fixtures.insertOnSaleProduct("HSA", 100_000L, 2);
        var examOther = fixtures.insertOnSaleProduct("HSA", 100_000L, 1);
        UUID kindId = catalogLookup.findActiveItem("EXAM", "HSA").orElseThrow().id();
        String bundleCode = "BY" + CommerceTestFixtures.shortToken();
        UUID bundleY = AnnouncementTestSupport.insertBundleOnSale(
                jdbc, kindId, bundleCode, "Bundle " + bundleCode, "ON_SALE",
                List.of(examX.examId(), examOther.examId()));
        createdBundles.add(bundleY);

        var directBuyer = fixtures.createLearner();
        var bundleBuyer = fixtures.createLearner();
        var fullyReturnedBundleBuyer = fixtures.createLearner();
        var partialReturnedExamBuyer = fixtures.createLearner();
        var cumulativeReturnedExamBuyer = fixtures.createLearner();
        Instant paidAt = Instant.now();

        fixtures.insertStubOrder(directBuyer, examX, OrderState.FULFILLED, PaymentMethod.VNPAY, 100_000L, null, paidAt);

        var bundleLine = OrderLineSnapshot.bundle(
                bundleY, 1, bundleCode, "Bundle " + bundleCode, 1, 1,
                List.of(new OrderUnitSnapshot(180_000L, null, 0L, 0L)),
                List.of(BundleExamSnapshot.from(examX), BundleExamSnapshot.from(examOther)),
                Map.of());
        fixtures.insertCartOrder(bundleBuyer, OrderState.PAID, PaymentMethod.VNPAY, paidAt, List.of(bundleLine), null);

        var returnedBundleOrder = fixtures.insertCartOrder(
                fullyReturnedBundleBuyer, OrderState.FULFILLED, PaymentMethod.VNPAY, paidAt, List.of(bundleLine), null);
        AnnouncementTestSupport.insertLineReturn(
                jdbc, transactionManager, returnedBundleOrder.id(), fixtures.lineIdsOf(returnedBundleOrder.id()).getFirst(),
                "COMPLETED", 1);

        var qty2Line = new OrderLineSnapshot(
                ProductType.EXAM, examX.examId(), examX.versionNo(), null, null,
                examX.code(), examX.name(), List.of(), Map.of(), 2, 2,
                List.of(
                        new OrderUnitSnapshot(100_000L, null, 0L, 0L),
                        new OrderUnitSnapshot(100_000L, null, 0L, 0L)),
                List.of());
        var partialOrder = fixtures.insertCartOrder(
                partialReturnedExamBuyer, OrderState.FULFILLED, PaymentMethod.VNPAY, paidAt, List.of(qty2Line), null);
        AnnouncementTestSupport.insertLineReturn(
                jdbc, transactionManager, partialOrder.id(), fixtures.lineIdsOf(partialOrder.id()).getFirst(),
                "COMPLETED", 1);

        var cumulativeOrder = fixtures.insertCartOrder(
                cumulativeReturnedExamBuyer, OrderState.FULFILLED, PaymentMethod.VNPAY, paidAt, List.of(qty2Line), null);
        UUID cumLineId = fixtures.lineIdsOf(cumulativeOrder.id()).getFirst();
        AnnouncementTestSupport.insertLineReturn(jdbc, transactionManager, cumulativeOrder.id(), cumLineId, "COMPLETED", 1);
        AnnouncementTestSupport.insertLineReturn(jdbc, transactionManager, cumulativeOrder.id(), cumLineId, "COMPLETED", 2);

        assertThat(productAudiencePort.buyerIds(SaleProduct.Type.EXAM, examX.examId()))
                .containsExactlyInAnyOrder(directBuyer.id(), bundleBuyer.id(), partialReturnedExamBuyer.id());
        assertThat(productAudiencePort.buyerIds(SaleProduct.Type.BUNDLE, bundleY))
                .containsExactly(bundleBuyer.id());
    }
}
