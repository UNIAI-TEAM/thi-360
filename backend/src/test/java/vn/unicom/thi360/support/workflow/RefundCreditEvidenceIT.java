package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@TestPropertySource(
        properties = {
            "thi360.operations.business-calendar.years[2020].version=synthetic-2020",
            "thi360.operations.business-calendar.years[2020].source=FLOW test",
            "thi360.operations.business-calendar.years[2020].holidays[0]=2020-01-01"
        })
class RefundCreditEvidenceIT extends RefundCreditFixture {
    @Test
    void ledgerSuccessWithoutBankEvidenceRemainsDue() throws Exception {
        staff(QUEUE, "ORDER.VIEW", "ORDER.REFUND");
        var accountant = login(true, null);
        var src = recordedRefund(account.getId());
        delegate(account.getId(), src);
        assertThat(
                        jdbc.queryForObject(
                                """
SELECT count(*) FROM commerce.money_transition WHERE refund_id=? AND kind='REFUND'
""",
                                Integer.class,
                                src.refund()))
                .isEqualTo(1);
        var original = ok(read(accountant, "/api/v1/admin/refunds/" + src.refund()));
        assertThat(original.required("state").asText()).isEqualTo("SUCCEEDED");
        var summary = ok(read(accountant, src.path()));
        assertThat(summary.required("status").asText()).isEqualTo("DUE_UNCONFIRMED");
        assertThat(summary.required("approvedAt").asText()).isEqualTo("2020-12-15T03:00:00Z");
        assertThat(summary.required("dueAt").asText()).isEqualTo("2020-12-24T10:30:00Z");
        assertThat(summary.required("recordedAt").asText()).isEqualTo("2020-12-16T03:00:00Z");
        assertThat(summary.required("verification").isNull()).isTrue();
        assertThat(summary.required("canConfirm").asBoolean()).isFalse();
    }
}

abstract class RefundCreditFixture extends SupportHttpFixture {
    private final List<Source> createdRefunds = new ArrayList<>();
    private final List<UUID> createdDelegations = new ArrayList<>();

    record Source(UUID order, UUID payment, UUID decision, UUID refund) {
        String path() {
            return "/api/v1/admin/orders/"
                    + order
                    + "/payments/"
                    + payment
                    + "/refund-decisions/"
                    + decision
                    + "/refunds/"
                    + refund
                    + "/credit-evidence";
        }
    }

    Source recordedRefund(UUID actor) {
        Source source = recordedRefund(jdbc, actor);
        createdRefunds.add(source);
        return source;
    }

    @AfterEach
    void cleanupRefundCreditFixture() {
        for (Source s : createdRefunds) {
            jdbc.update("DELETE FROM commerce.refund_credit_verification WHERE refund_id = ?", s.refund());
            jdbc.update("DELETE FROM commerce.verified_manual_settlement WHERE decision_id = ?", s.decision());
            jdbc.update("DELETE FROM commerce.refund WHERE id = ?", s.refund());
            jdbc.update("DELETE FROM commerce.refund_decision_ticket WHERE decision_id = ?", s.decision());
            jdbc.update("DELETE FROM commerce.refund_decision WHERE payment_id = ?", s.payment());
            jdbc.update("DELETE FROM commerce.verified_refund_claim WHERE payment_id = ?", s.payment());
            jdbc.update("DELETE FROM commerce.refund_source_finding WHERE payment_id = ?", s.payment());
            jdbc.update("DELETE FROM commerce.payment_event WHERE payment_id = ?", s.payment());
            jdbc.update("DELETE FROM commerce.payment WHERE id = ?", s.payment());
            jdbc.update("DELETE FROM commerce.purchase_order WHERE id = ?", s.order());
        }
        createdRefunds.clear();
        for (UUID delegationId : createdDelegations) {
            jdbc.update("DELETE FROM identity.ops_delegation WHERE id = ?", delegationId);
        }
        createdDelegations.clear();
    }

    static Source recordedRefund(org.springframework.jdbc.core.JdbcTemplate jdbc, UUID actor) {
        var s =
                new Source(
                        UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        boolean hasHeaderProductCols =
                Boolean.TRUE.equals(
                        jdbc.queryForObject(
                                """
SELECT EXISTS (
    SELECT 1 FROM information_schema.columns
    WHERE table_schema='commerce' AND table_name='purchase_order' AND column_name='product_type'
)
""",
                                Boolean.class));
        boolean hasResultView =
                Boolean.TRUE.equals(
                        jdbc.queryForObject(
                                """
SELECT EXISTS (
    SELECT 1 FROM information_schema.columns
    WHERE table_schema='commerce' AND table_name='purchase_order' AND column_name='result_view'
)
""",
                                Boolean.class));
        boolean hasLines =
                Boolean.TRUE.equals(
                        jdbc.queryForObject(
                                """
SELECT EXISTS (
    SELECT 1 FROM information_schema.tables
    WHERE table_schema='commerce' AND table_name='purchase_order_line'
)
""",
                                Boolean.class));
        UUID examId = UUID.randomUUID();
        Runnable insertOrderAndLines = () -> {
            if (!hasHeaderProductCols) {
                jdbc.update(
                        """
INSERT INTO commerce.purchase_order(id,code,user_id,buyer_username,buyer_full_name,
    discount_applied,amount_due_vnd,payment_method,state,created_at,updated_at)
VALUES(?,?,?,'fixture','Fixture','NONE',50000,'VNPAY','PAID',now(),now())
""",
                        s.order(),
                        s.order().toString(),
                        actor);
            } else {
                jdbc.update(
                        hasResultView
                                ? """
INSERT INTO commerce.purchase_order(id,code,user_id,buyer_username,buyer_full_name,
    exam_id,exam_version_no,product_code,product_name,list_price_vnd,discount_applied,
    amount_due_vnd,attempts_granted,result_view,payment_method,state,created_at,updated_at)
VALUES(?,?,?,'fixture','Fixture',?,1,'fixture','Fixture',50000,'NONE',50000,1,
    'FULL_SOLUTION','VNPAY','PAID',now(),now())
"""
                                : """
INSERT INTO commerce.purchase_order(id,code,user_id,buyer_username,buyer_full_name,
    exam_id,exam_version_no,product_code,product_name,list_price_vnd,discount_applied,
    amount_due_vnd,attempts_granted,payment_method,state,created_at,updated_at)
VALUES(?,?,?,'fixture','Fixture',?,1,'fixture','Fixture',50000,'NONE',50000,1,
    'VNPAY','PAID',now(),now())
""",
                        s.order(),
                        s.order().toString(),
                        actor,
                        examId);
            }
            if (hasLines) {
                UUID lineId = UUID.randomUUID();
                jdbc.update(
                        """
INSERT INTO commerce.purchase_order_line(id,order_id,position,product_type,exam_id,exam_version_no,
    product_code,product_name,option_codes,benefits,quantity,attempts_per_unit,created_at)
VALUES(?,?,1,'EXAM',?,1,'fixture','Fixture','{}'::text[],'{}'::jsonb,1,1,now())
""",
                        lineId,
                        s.order(),
                        examId);
                jdbc.update(
                        """
INSERT INTO commerce.purchase_order_unit(id,line_id,order_id,ordinal,list_price_vnd,
    promotion_discount_vnd,voucher_discount_vnd,amount_due_vnd)
VALUES(?,?,?,1,50000,0,0,50000)
""",
                        UUID.randomUUID(),
                        lineId,
                        s.order());
            }
        };
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()) {
            insertOrderAndLines.run();
        } else {
            new org.springframework.transaction.support.TransactionTemplate(
                            new org.springframework.jdbc.datasource.DataSourceTransactionManager(jdbc.getDataSource()))
                    .executeWithoutResult(status -> insertOrderAndLines.run());
        }
        jdbc.update(
                """
INSERT INTO commerce.payment(id,order_id,attempt_seq,txn_ref,vnp_create_date,vnp_expire_date,
    amount_vnd,state,is_duplicate,created_at,updated_at)
VALUES(?,?,1,?,'20201210080000','20201210100000',50000,'SUCCEEDED',true,
    '2020-12-10 03:00:00+00','2020-12-10 03:05:00+00')
""",
                s.payment(),
                s.order(),
                s.payment().toString());
        int decisions =
                jdbc.update(
                        """
INSERT INTO commerce.refund_decision(id,payment_id,verified_claim_id,amount_vnd,approved_by,approved_at)
SELECT ?,payment_id,id,50000,?,'2020-12-15 03:00:00+00' FROM commerce.verified_refund_claim
WHERE payment_id=? AND source_type='EXCESS_COLLECTION' AND source_case_id=payment_id
""",
                        s.decision(),
                        actor,
                        s.payment());
        assertThat(decisions).isOne();
        boolean hasVerifiedSystemError =
                Boolean.TRUE.equals(
                        jdbc.queryForObject(
                                """
SELECT EXISTS (
    SELECT 1 FROM information_schema.columns
    WHERE table_schema='commerce' AND table_name='refund' AND column_name='verified_system_error'
)
""",
                                Boolean.class));
        jdbc.update(
                hasVerifiedSystemError
                        ? """
INSERT INTO commerce.refund(id,decision_id,payment_id,order_id,amount_vnd,kind,state,
    vnp_request_id,reason,verified_system_error,vnp_response_code,vnp_transaction_status,
    requested_by,requested_at,finished_at,idempotency_key,created_at,updated_at)
VALUES(?,?,?,?,50000,'API','SUCCEEDED',?,'fixture',true,'00','06','fixture',
    '2020-12-15 04:00:00+00','2020-12-16 03:00:00+00',?,now(),'2020-12-16 03:00:00+00')
"""
                        : """
INSERT INTO commerce.refund(id,decision_id,payment_id,order_id,amount_vnd,kind,state,
    vnp_request_id,reason,vnp_response_code,vnp_transaction_status,
    requested_by,requested_at,finished_at,idempotency_key,created_at,updated_at)
VALUES(?,?,?,?,50000,'API','SUCCEEDED',?,'fixture','00','06','fixture',
    '2020-12-15 04:00:00+00','2020-12-16 03:00:00+00',?,now(),'2020-12-16 03:00:00+00')
""",
                s.refund(),
                s.decision(),
                s.payment(),
                s.order(),
                s.refund().toString().replace("-", ""),
                s.refund().toString());
        return s;
    }

    UUID delegate(UUID actor, Source src) {
        var items = List.of(src.order(), src.payment()).stream().sorted().toList();
        UUID id = UUID.randomUUID();
        jdbc.update(
                """
INSERT INTO identity.ops_delegation(id,owner_realm,owner_id,action,case_id,source_id,
    source_revision,item_ids,valid_from,valid_until,grantor_realm,grantor_id,basis_id)
VALUES(?,'APP',?,'VERIFY_REFUND_CREDIT',?,?,1,ARRAY[?,?]::uuid[],
    now()-interval '1 minute',now()+interval '1 hour','MASTER',?,?)
""",
                id,
                actor,
                src.decision(),
                src.refund(),
                items.getFirst(),
                items.getLast(),
                UUID.randomUUID(),
                UUID.randomUUID());
        createdDelegations.add(id);
        return id;
    }
}
