package vn.unicom.thi360.attempt;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** A captured mock payment on the actual source order; the refund and any grant changes use ordinary commands. */
record CapturedFaultPayment(UUID id, UUID orderId, String code, long amount) {
    static CapturedFaultPayment forGrant(JdbcTemplate jdbc, UUID grantId) {
        var order = jdbc.queryForMap("""
                SELECT o.id, o.code, o.amount_due_vnd FROM commerce.entitlement_grant g
                JOIN commerce.purchase_order o ON o.id=g.order_id WHERE g.id=?
                """, grantId);
        String code = (String) order.get("code");
        long amount = ((Number) order.get("amount_due_vnd")).longValue();
        UUID payment = UUID.randomUUID();
        assertThat(jdbc.update("""
                INSERT INTO commerce.payment (id,order_id,attempt_seq,txn_ref,vnp_create_date,vnp_expire_date,
                    amount_vnd,state,is_duplicate,vnp_transaction_no,bank_code,pay_date,response_code,transaction_status,
                    created_at,updated_at,version)
                VALUES (?,?,1,?,'20261121100000','20261121101500',?,'SUCCEEDED',false,?,'NCB',
                    '20261121100100','00','00',now(),now(),0)
                """, payment, order.get("id"), code + "01", amount, "90" + Integer.toUnsignedString(payment.hashCode()))).isOne();
        return new CapturedFaultPayment(payment, (UUID) order.get("id"), code, amount);
    }
}
