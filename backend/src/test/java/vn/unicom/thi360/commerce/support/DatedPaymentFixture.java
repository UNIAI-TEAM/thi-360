package vn.unicom.thi360.commerce.support;

import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import org.springframework.context.ApplicationContext;
import org.springframework.transaction.PlatformTransactionManager;
import vn.unicom.thi360.audit.spi.AuditRecorder;
import vn.unicom.thi360.commerce.order.infrastructure.OrderHistoryRepository;
import vn.unicom.thi360.commerce.order.infrastructure.PurchaseOrderRepository;
import vn.unicom.thi360.commerce.payment.application.PaymentOutcomeApplier;
import vn.unicom.thi360.commerce.payment.infrastructure.PaymentEventRepository;
import vn.unicom.thi360.commerce.payment.infrastructure.PaymentRepository;
import vn.unicom.thi360.commerce.promotion.application.PromotionRedemptionService;

/** Use the regular counted-payment transaction; control only its clock and the gateway notification. */
public final class DatedPaymentFixture {
    private DatedPaymentFixture() {}

    public static PaymentOutcomeApplier.ApplyResult accept(ApplicationContext ctx, EntityManager em,
            CommerceTestFixtures.StubOrder order, CommerceTestFixtures.StubPayment payment, Instant at) {
        var writer=new PaymentOutcomeApplier(ctx.getBean(PurchaseOrderRepository.class),ctx.getBean(OrderHistoryRepository.class),
                ctx.getBean(PaymentRepository.class),ctx.getBean(PaymentEventRepository.class),
                ctx.getBean(PromotionRedemptionService.class),ctx.getBean(AuditRecorder.class),em,
                ctx.getBean(PlatformTransactionManager.class),Clock.fixed(at,ZoneOffset.UTC));
        return writer.applyIpnOutcome(payment.id(),order.id(),Map.of("vnp_ResponseCode","00","vnp_TransactionStatus","00"),Map.of());
    }
}
