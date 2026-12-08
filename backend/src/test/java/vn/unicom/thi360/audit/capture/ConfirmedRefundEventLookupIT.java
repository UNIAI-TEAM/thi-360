package vn.unicom.thi360.audit.capture;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.audit.application.AuditArchiveJob;
import vn.unicom.thi360.audit.infrastructure.AuditPartitionManager;
import vn.unicom.thi360.audit.infrastructure.AuditPartitionManager.QuarterPartition;
import vn.unicom.thi360.audit.spi.AuditEvent;
import vn.unicom.thi360.audit.spi.AuditRecorder;
import vn.unicom.thi360.audit.spi.ConfirmedRefundEventLookup;
import vn.unicom.thi360.audit.spi.RefundReversalReceiptLookup;
import vn.unicom.thi360.shared.outbox.OutboxRelay;
import vn.unicom.thi360.shared.testapi.MutableClock;

@TestPropertySource(properties = "thi360.outbox.scheduling.enabled=false")
class ConfirmedRefundEventLookupIT extends AbstractIntegrationTest {
    @Autowired ConfirmedRefundEventLookup lookup;
    @Autowired RefundReversalReceiptLookup receipts;
    @Autowired AuditRecorder recorder;
    @Autowired TransactionTemplate tx;
    @Autowired JdbcTemplate jdbc;
    @Autowired OutboxRelay relay;
    @Autowired AuditArchiveJob archive;
    @Autowired AuditPartitionManager partitions;
    @Autowired MutableClock clock;

    @TestConfiguration
    static class Time {
        @Bean @Primary MutableClock refundTestClock() { return new MutableClock(Clock.systemUTC()); }
    }

    @AfterEach
    void restoreClock() { clock.setAt(Instant.now()); }

    @Test
    void deferredOrRolledBackCaptureHasNoCommittedBinding() {
        UUID refund = UUID.randomUUID();
        assertThat(lookup.findEventId(refund, refund)).isEmpty();
        var observer = new TransactionTemplate(tx.getTransactionManager());
        observer.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        tx.executeWithoutResult(status -> {
            recorder.record(AuditEvent.Operation.REFUND_CONFIRMED.on(refund, refund).build());
            assertThat(lookup.findEventId(refund, refund)).isPresent();
            observer.executeWithoutResult(other -> assertThat(lookup.findEventId(refund, refund)).isEmpty());
            status.setRollbackOnly();
        });
        assertThat(lookup.findEventId(refund, refund)).isEmpty();
        assertThat(jdbc.queryForList("SELECT id FROM shared.outbox_event WHERE payload->>'targetId' = ?",
                UUID.class, refund.toString())).isEmpty();
    }

    @Test
    @Transactional
    void requiresTheExactModuleTargetOperationAndSourceTransition() {
        UUID refund = UUID.randomUUID(), transition = UUID.randomUUID(), otherRefund = UUID.randomUUID();
        recorder.record(AuditEvent.builder("other", "REFUND_CONFIRMED")
                .target("REFUND", refund.toString(), null).transition(transition).build());
        recorder.record(AuditEvent.builder("commerce", "REFUND_CONFIRMED")
                .target("ORDER", refund.toString(), null).transition(transition).build());
        recorder.record(AuditEvent.Operation.REFUND_REJECTED.on(refund, transition).build());
        recorder.record(AuditEvent.Operation.REFUND_CONFIRMED.on(otherRefund, transition).build());
        UUID otherTransition = UUID.randomUUID();
        recorder.record(AuditEvent.Operation.REFUND_CONFIRMED.on(refund, otherTransition).build());
        assertThat(lookup.findEventId(refund, transition)).isEmpty();
        assertThat(lookup.findEventId(otherRefund, transition)).isPresent();
        assertThat(lookup.findEventId(refund, otherTransition)).isPresent();
    }

    @Test
    void historicalReversalWithoutAnEdgeCannotBeAcknowledgedByReplayingCapture() {
        UUID refund = UUID.randomUUID(), reversal = UUID.randomUUID();
        var event = AuditEvent.Operation.REFUND_REVERSED.on(refund, reversal);
        assertThat(receipts.lookup(refund, refund, reversal)).isInstanceOf(RefundReversalReceiptLookup.NotCaptured.class);
        tx.executeWithoutResult(s -> recorder.record(event.build()));
        assertThat(receipts.lookup(refund, refund, reversal)).isInstanceOf(RefundReversalReceiptLookup.Incompatible.class);
        tx.executeWithoutResult(s -> recorder.record(AuditEvent.Operation.REFUND_CONFIRMED.on(refund, refund).build()));
        tx.executeWithoutResult(s -> recorder.record(event.corrects(lookup.findEventId(refund, refund).orElseThrow()).build()));
        assertThat(receipts.lookup(refund, refund, reversal)).isInstanceOf(RefundReversalReceiptLookup.Incompatible.class);
    }

    @Test
    void reversalLinkedToAnotherRefundIsIncompatibleEvenWithTheSameConfirmationTransition() {
        UUID refund = UUID.randomUUID(), otherRefund = UUID.randomUUID(), reversal = UUID.randomUUID();
        tx.executeWithoutResult(s -> {
            recorder.record(AuditEvent.Operation.REFUND_CONFIRMED.on(refund, refund).build());
            recorder.record(AuditEvent.Operation.REFUND_CONFIRMED.on(otherRefund, refund).build());
            recorder.record(AuditEvent.Operation.REFUND_REVERSED.on(refund, reversal)
                    .corrects(lookup.findEventId(otherRefund, refund).orElseThrow()).build());
        });
        assertThat(receipts.lookup(refund, refund, reversal)).isInstanceOf(RefundReversalReceiptLookup.Incompatible.class);
        assertThat(receipts.lookup(otherRefund, refund, reversal)).isInstanceOf(RefundReversalReceiptLookup.NotCaptured.class);
    }

    @Test
    void capturedIdentitySurvivesSourceReplayHotDeliveryAndArchive() {
        UUID refund = UUID.randomUUID();
        var confirmation = AuditEvent.Operation.REFUND_CONFIRMED.on(refund, refund).build();
        clock.setAt(Instant.parse("2012-05-10T12:00:00Z"));
        tx.executeWithoutResult(s -> recorder.record(confirmation));
        UUID original = lookup.findEventId(refund, refund).orElseThrow();
        UUID delivery = jdbc.queryForObject("""
                SELECT id FROM shared.outbox_event
                WHERE topic = 'audit' AND payload->>'targetId' = ? AND payload->>'id' = ?
                """, UUID.class, refund.toString(), original.toString());
        assertThat(original).isNotIn(refund, delivery);
        assertThat(jdbc.queryForList("SELECT id FROM audit.audit_event WHERE id = ?", UUID.class, original)).isEmpty();

        tx.executeWithoutResult(s -> recorder.record(confirmation));
        assertThat(jdbc.queryForList("SELECT id FROM shared.outbox_event WHERE payload->>'targetId' = ?",
                UUID.class, refund.toString())).containsExactly(delivery);
        relay.relayBatch();
        assertThat(jdbc.queryForList("SELECT id FROM audit.audit_event WHERE target_id = ?",
                UUID.class, refund.toString())).containsExactly(original);
        assertThat(lookup.findEventId(refund, refund)).contains(original);

        clock.setAt(Instant.now());
        archive.archivePartition(QuarterPartition.of(2012, 2));
        assertThat(lookup.findEventId(refund, refund)).contains(original);
        tx.executeWithoutResult(s -> recorder.record(confirmation));
        assertThat(jdbc.update("UPDATE shared.outbox_event SET processed_at = NULL WHERE id = ?", delivery)).isOne();
        relay.relayBatch();
        assertThat(jdbc.queryForObject("SELECT processed_at IS NOT NULL FROM shared.outbox_event WHERE id = ?",
                Boolean.class, delivery)).isTrue();
        assertThat(partitions.isQuarterPartitionAttached(2012, 2)).isFalse();
        assertThat(jdbc.queryForList("SELECT id FROM audit.audit_event_archive WHERE target_id = ?",
                UUID.class, refund.toString())).containsExactly(original);
        assertThat(jdbc.queryForList("SELECT id FROM audit.audit_event WHERE target_id = ?",
                UUID.class, refund.toString())).isEmpty();
        UUID reversal = UUID.randomUUID();
        tx.executeWithoutResult(s -> recorder.record(AuditEvent.Operation.REFUND_REVERSED.on(refund, reversal)
                .corrects(lookup.findEventId(refund, refund).orElseThrow()).build()));
        assertThat(jdbc.queryForObject("""
                SELECT corrects_event_id FROM audit.operation_transition WHERE target_id = ? AND transition_key = ?
                """, UUID.class, refund, "REFUND_REVERSED:" + reversal)).isEqualTo(original);
        UUID reversalEvent = jdbc.queryForObject("""
                SELECT (payload->>'id')::uuid FROM shared.outbox_event
                WHERE payload->>'targetId' = ? AND payload->>'action' = 'REFUND_REVERSED'
                """, UUID.class, refund.toString());
        var linked = new RefundReversalReceiptLookup.Linked(reversalEvent);
        assertThat(receipts.lookup(refund, refund, reversal)).isEqualTo(linked);
        tx.executeWithoutResult(s -> recorder.record(AuditEvent.Operation.REFUND_REVERSED.on(refund, reversal)
                .corrects(original).build()));
        assertThat(receipts.lookup(refund, refund, reversal)).isEqualTo(linked);
        assertThat(receipts.lookup(refund, UUID.randomUUID(), reversal)).isInstanceOf(RefundReversalReceiptLookup.Incompatible.class);
        assertThat(receipts.lookup(refund, refund, UUID.randomUUID())).isInstanceOf(RefundReversalReceiptLookup.NotCaptured.class);
    }
}
