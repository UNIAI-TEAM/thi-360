package vn.unicom.thi360.commerce.refund;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doReturn;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.audit.spi.AuditEvent.Operation;
import vn.unicom.thi360.audit.spi.AuditRecorder;
import vn.unicom.thi360.audit.spi.RefundReversalReceiptLookup;
import vn.unicom.thi360.commerce.refund.application.PendingRefundAuditCorrections;
import vn.unicom.thi360.commerce.refund.application.PendingRefundAuditCorrections.Result;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;

class PendingRefundAuditCorrectionIT extends AbstractIntegrationTest {
    @Autowired JdbcTemplate db;
    @Autowired PendingRefundAuditCorrections corrections;
    @Autowired PlatformTransactionManager transactions;
    @Autowired AuditRecorder audit;
    @MockitoSpyBean RefundReversalReceiptLookup receipts;
    private final List<UUID> createdOrderIds = new ArrayList<>();

    @AfterEach
    void cleanupMoneyTransitions() {
        CommerceTestFixtures.deleteMoneyArtifactsForOrders(db, createdOrderIds);
        createdOrderIds.clear();
    }

    private record Rows(UUID payment, UUID order, UUID refund, UUID original, UUID reversal) {
        Rows() { this(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()); }
    }
    private void source(Rows r) {
        createdOrderIds.add(r.order);
        db.update("""
                INSERT INTO commerce.money_transition(id,kind,payment_class,payment_id,order_id,refund_id,amount_vnd,occurred_at)
                VALUES (?,'REFUND','PRINCIPAL',?,?,?,50000,now()-interval '1 day')
                """,r.original,r.payment,r.order,r.refund);
        db.update("""
                INSERT INTO commerce.money_transition(id,kind,payment_class,payment_id,order_id,refund_id,amount_vnd,occurred_at,corrects_id)
                VALUES (?,'REVERSAL','PRINCIPAL',?,?,?,50000,now(),?)
                """,r.reversal,r.payment,r.order,r.refund,r.original);
    }
    private void confirmation(Rows r) {
        new TransactionTemplate(transactions).executeWithoutResult(tx ->
                audit.record(Operation.REFUND_CONFIRMED.on(r.refund,r.refund).build()));
    }

    @Test void missingOriginalAndIncompatibleHistoricalCaptureNeverAcknowledgeDelivery() {
        Rows r = new Rows();
        new TransactionTemplate(transactions).executeWithoutResult(tx -> source(r));
        assertThat(corrections.capture(r.reversal)).isEqualTo(Result.CONFIRMATION_MISSING);
        confirmation(r);
        new TransactionTemplate(transactions).executeWithoutResult(tx ->
                audit.record(Operation.REFUND_REVERSED.on(r.refund,r.reversal).build()));
        assertThat(corrections.capture(r.reversal)).isEqualTo(Result.CAPTURE_CONFLICT);
        assertThat(corrections.capture(r.reversal)).isEqualTo(Result.CAPTURE_CONFLICT);
        assertThat(db.queryForObject("SELECT pending_reason FROM commerce.pending_refund_audit_correction WHERE reversal_id=?",
                String.class,r.reversal)).isEqualTo("CAPTURE_CONFLICT");
    }

    @Test void rollbackKeepsSourceAndReceiptAtomicAndRetryClosesExactlyOneLinkedEvent() {
        Rows r = new Rows();
        var tx = new TransactionTemplate(transactions);
        tx.executeWithoutResult(status -> { source(r); status.setRollbackOnly(); });
        assertThat(corrections.capture(r.reversal)).isEqualTo(Result.NOT_PENDING);
        tx.executeWithoutResult(status -> source(r));
        assertThat(corrections.capture(r.reversal)).isEqualTo(Result.CONFIRMATION_MISSING);
        confirmation(r);
        var lostAcknowledgement = new IllegalStateException("simulated capture acknowledgement failure");
        doReturn(new RefundReversalReceiptLookup.NotCaptured())
                .doThrow(lostAcknowledgement)
                .doCallRealMethod().when(receipts).lookup(r.refund,r.refund,r.reversal);
        assertThatThrownBy(() -> corrections.capture(r.reversal))
                .isInstanceOf(org.springframework.dao.InvalidDataAccessApiUsageException.class)
                .hasRootCause(lostAcknowledgement);
        assertThat(db.queryForObject("SELECT count(*) FROM audit.operation_transition WHERE target_id=? AND transition_key=?",
                Long.class,r.refund,"REFUND_REVERSED:"+r.reversal)).isZero();
        assertThat(corrections.capture(r.reversal)).isEqualTo(Result.CAPTURED);
        assertThat(corrections.capture(r.reversal)).isEqualTo(Result.NOT_PENDING);
        assertThat(receipts.lookup(r.refund,r.refund,r.reversal)).isInstanceOf(RefundReversalReceiptLookup.Linked.class);
    }
}
