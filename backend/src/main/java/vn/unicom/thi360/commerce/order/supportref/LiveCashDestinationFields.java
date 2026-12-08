package vn.unicom.thi360.commerce.order.supportref;

import java.time.Instant;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.commerce.spi.CashDestinationFields;
import vn.unicom.thi360.commerce.spi.CashDetailVisibility;
import vn.unicom.thi360.commerce.spi.CashDetailVisibility.PaymentKey;
import vn.unicom.thi360.commerce.spi.CashDetailVisibility.RefundKey;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.shared.api.ForbiddenException;

@Component
class LiveCashDestinationFields implements CashDestinationFields {
    private final OperationsAccess access;
    private final CashDetailVisibility destinations;
    private final CashDestinationRows source;

    LiveCashDestinationFields(OperationsAccess access, CashDetailVisibility destinations, CashDestinationRows source) {
        this.access = access;
        this.destinations = destinations;
        this.source = source;
    }

    @Override
    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED)
    public Optional<Map<UUID, Set<Field>>> fields(Binding b, Set<Pin> originals) {
        if (b == null || !V1.equals(b.policy()) || b.owner() == null || b.scopeVersion() < 0
                || originals == null || originals.isEmpty() || originals.size() > 500) return Optional.empty();
        var byId = new HashMap<UUID,Pin>();
        var payments = new HashSet<PaymentKey>();
        var refunds = new HashSet<RefundKey>();
        for (var p : originals) {
            if (p == null || p.transitionId() == null || p.paymentId() == null || p.orderId() == null
                    || p.unsignedAmountVnd() <= 0 || (p.correctsId() != null && p.refundId() == null)
                    || byId.put(p.transitionId(),p) != null) return Optional.empty();
            payments.add(new PaymentKey(p.orderId(),p.paymentId()));
            if (p.refundId() != null) refunds.add(new RefundKey(p.orderId(),p.paymentId(),p.refundId()));
        }
        try {
            if (b.scopeVersion() != access.scopeVersion(b.owner())) return Optional.empty();
            var v = destinations.visible(b.owner(),Set.copyOf(payments),Set.copyOf(refunds));
            if (!v.payments().equals(payments) || !v.refunds().equals(refunds)) return Optional.empty();
            var result = decide(byId, source.rows(byId.keySet()));
            return access.scopeVersion(b.owner()) == b.scopeVersion() ? result : Optional.empty();
        } catch (ForbiddenException denied) {
            return Optional.empty();
        }
    }

    private static Optional<Map<UUID,Set<Field>>> decide(Map<UUID,Pin> pins, List<CashDestinationRows.Row> rows) {
        var result = new HashMap<UUID,Set<Field>>();
        for (var r : rows) {
            var p = pins.get(r.transition());
            if (p == null || !p.orderId().equals(r.order()) || !p.paymentId().equals(r.payment())
                    || !Objects.equals(p.refundId(),r.refund()) || !Objects.equals(p.correctsId(),r.corrects())
                    || p.unsignedAmountVnd() != r.sourceAmount()) return Optional.empty();
            EnumSet<Field> fields;
            if ("COLLECTION".equals(r.kind()) && p.refundId()==null && p.correctsId()==null
                    && r.paymentAmount()==r.sourceAmount()) {
                fields=EnumSet.of(Field.PAYMENT_AMOUNT_VND);
                admitDate(fields, Field.PAYMENT_CREATED_AT, p.destinationDate(), r.created());
                if (p.paymentLookupCode()!=null && p.paymentLookupCode().equals(r.paymentCode()))
                    fields.add(Field.PAYMENT_LOOKUP_CODE);
            } else if ("REFUND".equals(r.kind()) && p.refundId()!=null && p.correctsId()==null
                    && r.refundAmount()!=null && r.refundAmount()==r.sourceAmount()) {
                fields=EnumSet.of(Field.REFUND_AMOUNT_VND);
                admitDate(fields, Field.REFUND_REQUESTED_AT, p.destinationDate(), r.requested());
            } else if ("REVERSAL".equals(r.kind()) && p.refundId()!=null && p.correctsId()!=null
                    && r.refundAmount()!=null && r.correctedAmount()!=null && r.correctedAmount()==r.sourceAmount()) {
                // RefundResponse.reversal.amountVnd, not the possibly different refund command amount.
                fields=EnumSet.of(Field.REVERSAL_AMOUNT_VND);
            } else return Optional.empty();
            if (p.orderCode()!=null && p.orderCode().equals(r.orderCode())) fields.add(Field.ORDER_CODE);
            if (result.put(r.transition(),Set.copyOf(fields))!=null) return Optional.empty();
        }
        return result.keySet().equals(pins.keySet()) ? Optional.of(Map.copyOf(result)) : Optional.empty();
    }

    private static void admitDate(Set<Field> fields, Field field, Instant observed, Instant current) {
        if (observed!=null && observed.equals(current)) fields.add(field);
    }
}
