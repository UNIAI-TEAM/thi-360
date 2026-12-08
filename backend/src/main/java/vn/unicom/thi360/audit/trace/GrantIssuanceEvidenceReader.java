package vn.unicom.thi360.audit.trace;

import java.util.UUID;
import java.time.Instant;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.audit.spi.AuditOutcome;
import vn.unicom.thi360.commerce.tracefeed.spi.CommittedUsageFeed;
import vn.unicom.thi360.commerce.tracefeed.spi.MoneyTraceFeed;
import vn.unicom.thi360.shared.api.ForbiddenException;

/** The payment must be named by the issuance event; live order membership only authorizes its disclosure. */
@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
class GrantIssuanceEvidenceReader {
    sealed interface Result {
        record Present(UUID eventId, UUID grantId, UUID paymentId, UUID orderId, Instant occurredAt) implements Result {}
        record MissingSource() implements Result {}
        record Restricted() implements Result {}
        record NotApplicable() implements Result {}
    }

    private final DirectAuditReader audit;
    private final DirectAuditStore store;
    private final CommittedUsageFeed grants;
    private final MoneyTraceFeed money;

    GrantIssuanceEvidenceReader(DirectAuditReader audit, DirectAuditStore store, CommittedUsageFeed grants,
            MoneyTraceFeed money) {
        this.audit = audit;
        this.store = store;
        this.grants = grants;
        this.money = money;
    }

    public Result forEvent(UUID eventId) {
        var origin = audit.detail(eventId);
        if (!"commerce".equals(origin.module()) || !"GRANT_CREATED".equals(origin.action())
                || !"GRANT".equals(origin.targetType()) || origin.outcome() != AuditOutcome.SUCCESS) {
            return new Result.NotApplicable();
        }
        UUID grant = AuditEventScope.exactUuid(origin.targetId());
        if (grant == null) return new Result.MissingSource();
        var keys = store.recordedIssuance(eventId, grant, origin.occurredAt()).orElse(null);
        if (keys == null) return new Result.MissingSource();
        try {
            var grantOrder = grants.purchaseOrder(grant);
            if (grantOrder.isEmpty()) return new Result.Restricted();
            if (!keys.orderId().equals(grantOrder.get())) return new Result.MissingSource();
            var paymentOrder = money.orderOfPayment(keys.paymentId());
            if (paymentOrder.isEmpty()) return new Result.Restricted();
            if (!keys.orderId().equals(paymentOrder.get())) return new Result.MissingSource();
        } catch (ForbiddenException denied) {
            return new Result.Restricted();
        }
        return new Result.Present(eventId, grant, keys.paymentId(), keys.orderId(), origin.occurredAt());
    }
}
