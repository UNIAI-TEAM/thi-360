package vn.unicom.thi360.commerce.tracefeed.spi;

import java.util.Optional;
import java.util.List;
import java.util.UUID;

/** Exact source bindings; an unmapped historical payment has no display code. */
public interface MoneyTraceFeed {
    record OrderKey(UUID id, String code) {}
    record PaymentKey(UUID id, UUID orderId, String code) {}
    record Refund(UUID id, UUID paymentId, UUID orderId, UUID decisionId) {}
    record Decision(UUID id, UUID paymentId, UUID verifiedClaimId, UUID previousId) {}
    record Transition(UUID id, UUID paymentId, UUID orderId, UUID refundId, UUID correctsId) {}
    enum TicketLink { PRESENT, MISSING_SOURCE, RESTRICTED }

    Optional<OrderKey> orderByExactCode(String code);
    Optional<OrderKey> orderById(UUID orderId);
    Optional<PaymentKey> paymentByExactCode(String code);
    Optional<PaymentKey> paymentById(UUID paymentId);
    Optional<UUID> orderOfPayment(UUID paymentId);
    Optional<Boolean> awaitingFirstGrant(UUID paymentId);
    Optional<Boolean> freeOrder(UUID orderId);
    List<UUID> paymentsForOrder(UUID orderId, UUID after, int limit);
    List<UUID> grantsForOrder(UUID orderId, UUID after, int limit);
    List<UUID> refundsForPayment(UUID paymentId, UUID after, int limit);
    record PurchasedVersion(UUID lineId, UUID examId, int version) {}
    List<PurchasedVersion> purchasedVersions(UUID orderId, UUID after, int limit);
    Optional<Refund> refund(UUID refundId);
    Optional<Decision> decision(UUID decisionId);
    Optional<Transition> originalRefundMovement(UUID refundId);
    Optional<Transition> transition(UUID transitionId);
    TicketLink decisionTicket(UUID decisionId, UUID ticketId);
}
