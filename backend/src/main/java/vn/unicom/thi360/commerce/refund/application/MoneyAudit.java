package vn.unicom.thi360.commerce.refund.application;

import java.util.Map;
import java.util.UUID;
import vn.unicom.thi360.audit.spi.AuditEvent.Operation;
import vn.unicom.thi360.audit.spi.AuditRecorder;
import vn.unicom.thi360.commerce.payment.domain.LateSuccessReview;
import vn.unicom.thi360.commerce.payment.domain.Payment;
import vn.unicom.thi360.commerce.refund.domain.Refund;

public final class MoneyAudit {
    private MoneyAudit() {}

    public static void lateDecision(AuditRecorder recorder, Payment payment, LateSuccessReview resolution) {
        recorder.record(Operation.LATE_PAYMENT_DECIDED.on(payment.getId(), payment.getId())
                .after(Map.of("orderId", payment.getOrderId(), "paymentId", payment.getId(),
                        "resolution", resolution.name())).build());
    }

    public static void collection(AuditRecorder recorder, Payment payment, boolean excess) {
        var fields = Map.<String,Object>of("orderId", payment.getOrderId(), "paymentId", payment.getId(),
                "amountVnd", payment.getAmountVnd());
        var op = excess ? Operation.EXCESS_PAYMENT_CONFIRMED : Operation.PAYMENT_CONFIRMED;
        recorder.record(op.on(payment.getId(), payment.getId()).after(fields).build());
        if (!excess) recorder.record(Operation.ORDER_PAID.on(payment.getOrderId(), payment.getId()).after(fields).build());
    }

    public static void refund(AuditRecorder recorder, Operation op, Refund refund, UUID sourceResult) {
        var fields = new java.util.LinkedHashMap<String,Object>();
        fields.put("orderId", refund.getOrderId());
        fields.put("paymentId", refund.getPaymentId());
        fields.put("amountVnd", refund.getAmountVnd());
        fields.put("sourceResultId", sourceResult);
        if (refund.getDecisionId() != null) fields.put("decisionId", refund.getDecisionId());
        recorder.record(op.on(refund.getId(), sourceResult).after(fields).build());
    }
}
