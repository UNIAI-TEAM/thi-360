package vn.unicom.thi360.commerce.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;
import vn.unicom.thi360.audit.spi.AuditRecorder;
import vn.unicom.thi360.commerce.entitlement.access.application.ExamLearnerGate;
import vn.unicom.thi360.commerce.fulfillment.application.FulfillmentService;
import vn.unicom.thi360.commerce.order.application.OrderCodeGenerator;
import vn.unicom.thi360.commerce.order.application.OrderService;
import vn.unicom.thi360.commerce.order.application.OrderService.CreateOrderRequest;
import vn.unicom.thi360.commerce.order.application.OrderService.CreateOrderResponse;
import vn.unicom.thi360.commerce.order.domain.OrderState;
import vn.unicom.thi360.commerce.order.domain.ProductType;
import vn.unicom.thi360.commerce.order.domain.PurchaseOrder;
import vn.unicom.thi360.commerce.order.domain.PurchaseOrderLine;
import vn.unicom.thi360.commerce.order.domain.PurchaseOrderUnit;
import vn.unicom.thi360.commerce.order.infrastructure.OrderHistoryRepository;
import vn.unicom.thi360.commerce.order.infrastructure.PurchaseOrderItemRepository;
import vn.unicom.thi360.commerce.order.infrastructure.PurchaseOrderLineRepository;
import vn.unicom.thi360.commerce.order.infrastructure.PurchaseOrderRepository;
import vn.unicom.thi360.commerce.order.infrastructure.PurchaseOrderUnitRepository;
import vn.unicom.thi360.commerce.order.infrastructure.StorefrontProductLockRepository;
import vn.unicom.thi360.commerce.payment.gateway.VnpayGateway;
import vn.unicom.thi360.commerce.payment.gateway.VnpayGateway.PayRequest;
import vn.unicom.thi360.commerce.payment.infrastructure.PaymentRepository;
import vn.unicom.thi360.commerce.pricing.PendingPaymentOrderLookup;
import vn.unicom.thi360.commerce.pricing.PriceCalculator;
import vn.unicom.thi360.commerce.pricing.PriceCalculator.CartPricingResult;
import vn.unicom.thi360.commerce.pricing.PriceCalculator.DiscountApplied;
import vn.unicom.thi360.commerce.pricing.cart.CartPricing;
import vn.unicom.thi360.commerce.pricing.cart.QuoteFingerprint;
import vn.unicom.thi360.commerce.pricing.cart.QuoteFingerprint.FingerprintLine;
import vn.unicom.thi360.commerce.pricing.cart.QuoteFingerprint.FingerprintUnit;
import vn.unicom.thi360.commerce.pricing.cart.UnitPrice;
import vn.unicom.thi360.commerce.pricing.cart.VoucherOutcome;
import vn.unicom.thi360.commerce.pricing.cart.api.CartLineRequest;
import vn.unicom.thi360.commerce.promotion.application.PromotionRedemptionService;
import vn.unicom.thi360.commerce.storefront.domain.SaleState;
import vn.unicom.thi360.commerce.storefront.infrastructure.StorefrontProductRepository.StoredProduct;
import vn.unicom.thi360.identity.spi.UserDirectory;
import vn.unicom.thi360.identity.spi.UserDirectory.MailContact;
import vn.unicom.thi360.identity.spi.UserDirectory.UserSummary;
import vn.unicom.thi360.shared.api.BusinessRuleException;
import vn.unicom.thi360.shared.idempotency.IdempotentCommand;
import vn.unicom.thi360.shared.security.LoginChannel;
import vn.unicom.thi360.shared.web.AppMessages;

class OrderCodeGeneratorAndLocaleTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-11-21T03:00:00Z");

    @Test
    void txnRefRejectsAttemptSeqAbove99() {
        PurchaseOrderRepository repo = mock(PurchaseOrderRepository.class);
        OrderCodeGenerator generator = new OrderCodeGenerator(
                repo, Clock.fixed(FIXED_NOW, ZoneOffset.UTC));

        assertThat(generator.txnRef("DH261121ABCDEF", 99)).isEqualTo("DH261121ABCDEF99");
        assertThatThrownBy(() -> generator.txnRef("DH261121ABCDEF", 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> generator.txnRef("DH261121ABCDEF", 100))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void payOrderRejectsAttemptSeqAbove99AndMapsVietnameseLocaleToVnAndEnglishToEn() {
        UUID userId = UUID.randomUUID();
        UUID examId = UUID.randomUUID();
        String orderCode = "DH261121UNIT01";
        UUID orderId = UUID.randomUUID();
        UUID lineId = UUID.randomUUID();
        PurchaseOrder order = PurchaseOrder.createPending(
                orderId, orderCode, userId, "hocvien", "Hoc Vien",
                new PurchaseOrder.Totals(0L, DiscountApplied.NONE, 200_000L),
                null, FIXED_NOW.plusSeconds(900), FIXED_NOW);
        PurchaseOrderLine line = PurchaseOrderLine.forExam(
                lineId, orderId, 1, examId, 1, "HSA01", "Exam HSA01", List.of(), Map.of(), 1, 2, FIXED_NOW);
        PurchaseOrderUnit unit = new PurchaseOrderUnit(
                UUID.randomUUID(), lineId, orderId, 1, 200_000L, null, 0L, 0L, 200_000L);

        ExamLearnerGate learnerGate = mock(ExamLearnerGate.class);
        when(learnerGate.requireLearner()).thenReturn(userId);
        StorefrontProductLockRepository lockRepo = mock(StorefrontProductLockRepository.class);
        when(lockRepo.findByNormalizedCodes(List.of("hsa01"))).thenReturn(Map.of("hsa01", new StoredProduct(
                UUID.randomUUID(), examId, UUID.randomUUID(), "HSA01", "Exam HSA01",
                SaleState.ON_SALE, 1, 200_000L, 2, "{}", "{}")));

        PurchaseOrderRepository orderRepo = mock(PurchaseOrderRepository.class);
        when(orderRepo.lockByCode(orderCode)).thenReturn(Optional.of(order));
        when(orderRepo.findById(any())).thenReturn(Optional.of(order));
        PurchaseOrderLineRepository lineRepo = mock(PurchaseOrderLineRepository.class);
        when(lineRepo.findByOrderIdOrderByPositionAsc(orderId)).thenReturn(List.of(line));
        PurchaseOrderUnitRepository unitRepo = mock(PurchaseOrderUnitRepository.class);
        when(unitRepo.findByOrderIdOrdered(orderId)).thenReturn(List.of(unit));

        PaymentRepository paymentRepo = mock(PaymentRepository.class);
        when(paymentRepo.findMaxAttemptSeqByOrderId(order.getId())).thenReturn(99);

        VnpayGateway vnpayGateway = mock(VnpayGateway.class);
        when(vnpayGateway.pay(any())).thenReturn("/mock-vnpay?ok=1");
        UserDirectory userDirectory = mock(UserDirectory.class);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any(TransactionDefinition.class)))
                .thenReturn(new SimpleTransactionStatus());

        OrderService service = new OrderService(
                learnerGate,
                lockRepo,
                orderRepo,
                lineRepo,
                unitRepo,
                mock(PurchaseOrderItemRepository.class),
                mock(OrderHistoryRepository.class),
                paymentRepo,
                mock(PriceCalculator.class),
                mock(PendingPaymentOrderLookup.class),
                mock(PromotionRedemptionService.class),
                mock(FulfillmentService.class),
                vnpayGateway,
                new OrderCodeGenerator(orderRepo, Clock.fixed(FIXED_NOW, ZoneOffset.UTC)),
                userDirectory,
                mock(IdempotentCommand.class),
                mock(AuditRecorder.class),
                AppMessages.defaultInstance(),
                new ObjectMapper(),
                txManager,
                Clock.fixed(FIXED_NOW, ZoneOffset.UTC),
                Duration.ofMinutes(15),
                "http://localhost:3000",
                null, null, null, null);

        assertThatThrownBy(() -> service.payOrder(orderCode, null, "127.0.0.1", LoginChannel.WEB))
                .isInstanceOf(BusinessRuleException.class)
                .extracting(ex -> ((BusinessRuleException) ex).getCode())
                .isEqualTo("PAYMENT_ATTEMPTS_EXCEEDED");
        assertThatThrownBy(() -> service.payOrder(orderCode, null, "127.0.0.1", LoginChannel.MOBILE))
                .isInstanceOf(BusinessRuleException.class)
                .extracting(ex -> ((BusinessRuleException) ex).getCode())
                .isEqualTo("PAYMENT_ATTEMPTS_EXCEEDED");

        when(paymentRepo.findMaxAttemptSeqByOrderId(order.getId())).thenReturn(1);
        when(paymentRepo.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        when(userDirectory.findMailContact(userId)).thenReturn(Optional.of(
                new MailContact(userId, "Hoc Vien", "hv@test.local", true, "vi")));

        service.payOrder(orderCode, null, "127.0.0.1", LoginChannel.WEB);
        ArgumentCaptor<PayRequest> reqCaptor = ArgumentCaptor.forClass(PayRequest.class);
        verify(vnpayGateway).pay(reqCaptor.capture());
        assertThat(reqCaptor.getValue().locale()).isEqualTo("vn");
        assertThat(reqCaptor.getValue().returnUrl()).isEqualTo("http://localhost:3000/checkout/result");

        when(userDirectory.findMailContact(userId)).thenReturn(Optional.of(
                new MailContact(userId, "Hoc Vien", "hv@test.local", true, null)));
        service.payOrder(orderCode, null, "127.0.0.1", LoginChannel.MOBILE);
        verify(vnpayGateway, org.mockito.Mockito.times(2)).pay(reqCaptor.capture());
        assertThat(reqCaptor.getValue().locale()).isEqualTo("vn");
        assertThat(reqCaptor.getValue().returnUrl()).isEqualTo("http://localhost:3000/checkout/result/app");

        when(userDirectory.findMailContact(userId)).thenReturn(Optional.of(
                new MailContact(userId, "Hoc Vien", "hv@test.local", true, "EN")));
        service.payOrder(orderCode, null, "127.0.0.1", LoginChannel.WEB);
        verify(vnpayGateway, org.mockito.Mockito.times(3)).pay(reqCaptor.capture());
        assertThat(reqCaptor.getValue().locale()).isEqualTo("en");
        assertThat(reqCaptor.getValue().returnUrl()).isEqualTo("http://localhost:3000/checkout/result");
    }

    @Test
    @SuppressWarnings("unchecked")
    void createOrderReplacesPendingOrderWhenAttemptLimit99ReachedInsteadOfReusing() {
        UUID userId = UUID.randomUUID();
        UUID examId = UUID.randomUUID();
        UUID exhaustedId = UUID.randomUUID();
        UUID lineId = UUID.randomUUID();
        PurchaseOrder exhaustedPending = PurchaseOrder.createPending(
                exhaustedId, "DH261121EXH099", userId, "hocvien", "Hoc Vien",
                new PurchaseOrder.Totals(0L, DiscountApplied.NONE, 200_000L),
                null, FIXED_NOW.plusSeconds(900), FIXED_NOW);
        PurchaseOrderLine existingLine = PurchaseOrderLine.forExam(
                lineId, exhaustedId, 1, examId, 1, "HSA01", "Exam HSA01", List.of(), Map.of(), 1, 2, FIXED_NOW);
        PurchaseOrderUnit existingUnit = new PurchaseOrderUnit(
                UUID.randomUUID(), lineId, exhaustedId, 1, 200_000L, null, 0L, 0L, 200_000L);
        String fp = QuoteFingerprint.of(
                List.of(new FingerprintLine(
                        1, "HSA01", 1, 1, List.of(new FingerprintUnit(1, 200_000L, null, 0L, 0L)))),
                null, null);

        ExamLearnerGate learnerGate = mock(ExamLearnerGate.class);
        when(learnerGate.requireLearner()).thenReturn(userId);
        StorefrontProductLockRepository lockRepo = mock(StorefrontProductLockRepository.class);
        when(lockRepo.lockByNormalizedCodesInOrder(any())).thenReturn(Map.of(
                "hsa01", new StoredProduct(
                        UUID.randomUUID(), examId, UUID.randomUUID(), "HSA01", "Exam HSA01",
                        SaleState.ON_SALE, 1, 200_000L, 2, "{}", "{}")));

        PurchaseOrderRepository orderRepo = mock(PurchaseOrderRepository.class);
        when(orderRepo.lockPendingByUser(userId)).thenReturn(Optional.of(exhaustedPending));
        when(orderRepo.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        when(orderRepo.existsByCode(any())).thenReturn(false);

        Map<UUID, List<PurchaseOrderLine>> savedLinesByOrder = new java.util.HashMap<>();
        savedLinesByOrder.put(exhaustedId, List.of(existingLine));
        PurchaseOrderLineRepository lineRepo = mock(PurchaseOrderLineRepository.class);
        when(lineRepo.saveAllAndFlush(any())).thenAnswer(inv -> {
            List<PurchaseOrderLine> list = inv.getArgument(0);
            for (PurchaseOrderLine l : list) {
                savedLinesByOrder.computeIfAbsent(l.getOrderId(), k -> new java.util.ArrayList<>()).add(l);
            }
            return list;
        });
        when(lineRepo.findByOrderIdOrderByPositionAsc(any()))
                .thenAnswer(inv -> savedLinesByOrder.getOrDefault(inv.getArgument(0), List.of()));

        Map<UUID, List<PurchaseOrderUnit>> savedUnitsByOrder = new java.util.HashMap<>();
        savedUnitsByOrder.put(exhaustedId, List.of(existingUnit));
        PurchaseOrderUnitRepository unitRepo = mock(PurchaseOrderUnitRepository.class);
        when(unitRepo.saveAllAndFlush(any())).thenAnswer(inv -> {
            List<PurchaseOrderUnit> list = inv.getArgument(0);
            for (PurchaseOrderUnit u : list) {
                savedUnitsByOrder.computeIfAbsent(u.getOrderId(), k -> new java.util.ArrayList<>()).add(u);
            }
            return list;
        });
        when(unitRepo.findByOrderIdOrdered(any()))
                .thenAnswer(inv -> savedUnitsByOrder.getOrDefault(inv.getArgument(0), List.of()));

        PaymentRepository paymentRepo = mock(PaymentRepository.class);
        when(paymentRepo.findMaxAttemptSeqByOrderId(exhaustedPending.getId())).thenReturn(99);
        when(paymentRepo.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

        PriceCalculator priceCalculator = mock(PriceCalculator.class);
        CartPricing mockPricing = new CartPricing(
                List.of(new UnitPrice(1, 1, 200_000L, null, 0L, 0L, 200_000L)),
                new VoucherOutcome.None(),
                200_000L, 0L, 0L, 200_000L,
                Map.of(), fp);
        when(priceCalculator.quoteCart(any())).thenReturn(new CartPricingResult(
                mockPricing, List.of(), List.of(), null, null, Map.of(), null));

        UserDirectory userDirectory = mock(UserDirectory.class);
        when(userDirectory.findById(userId)).thenReturn(Optional.of(
                new UserSummary(userId, "hocvien", "Hoc Vien", true)));
        when(userDirectory.findMailContact(userId)).thenReturn(Optional.empty());

        VnpayGateway vnpayGateway = mock(VnpayGateway.class);
        when(vnpayGateway.pay(any())).thenReturn("/mock-vnpay?ok=1");

        IdempotentCommand idempotentCommand = mock(IdempotentCommand.class);
        when(idempotentCommand.execute(any(), any(), any(), any(Class.class), any(Supplier.class)))
                .thenAnswer(inv -> ((Supplier<?>) inv.getArgument(4)).get());

        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any(TransactionDefinition.class)))
                .thenReturn(new SimpleTransactionStatus());

        OrderService service = new OrderService(
                learnerGate,
                lockRepo,
                orderRepo,
                lineRepo,
                unitRepo,
                mock(PurchaseOrderItemRepository.class),
                mock(OrderHistoryRepository.class),
                paymentRepo,
                priceCalculator,
                mock(PendingPaymentOrderLookup.class),
                mock(PromotionRedemptionService.class),
                mock(FulfillmentService.class),
                vnpayGateway,
                new OrderCodeGenerator(orderRepo, Clock.fixed(FIXED_NOW, ZoneOffset.UTC)),
                userDirectory,
                idempotentCommand,
                mock(AuditRecorder.class),
                AppMessages.defaultInstance(),
                new ObjectMapper(),
                txManager,
                Clock.fixed(FIXED_NOW, ZoneOffset.UTC),
                Duration.ofMinutes(15),
                "http://localhost:3000",
                null, null, null, null);

        CreateOrderResponse response = service.createOrder(
                "idem-max99",
                new CreateOrderRequest(List.of(new CartLineRequest("HSA01", 1)), null, fp, 200_000L, userId),
                "127.0.0.1",
                LoginChannel.WEB);

        assertThat(exhaustedPending.getState()).isEqualTo(OrderState.REPLACED);
        assertThat(response.order().id()).isNotEqualTo(exhaustedPending.getId());
        assertThat(exhaustedPending.getReplacedByOrderId()).isEqualTo(response.order().id());
        assertThat(response.next()).isEqualTo("REDIRECT");
    }
}
