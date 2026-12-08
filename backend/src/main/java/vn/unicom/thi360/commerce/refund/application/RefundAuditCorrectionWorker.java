package vn.unicom.thi360.commerce.refund.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@Profile("worker")
@ConditionalOnProperty(name="thi360.commerce.scheduling.enabled", havingValue="true", matchIfMissing=true)
final class RefundAuditCorrectionWorker {
    private static final Logger log = LoggerFactory.getLogger(RefundAuditCorrectionWorker.class);
    private final PendingRefundAuditCorrections corrections;
    RefundAuditCorrectionWorker(PendingRefundAuditCorrections corrections) { this.corrections = corrections; }

    @Scheduled(fixedDelayString="${thi360.commerce.refund-audit-correction.interval:PT30S}")
    void run() {
        for (var id : corrections.due()) {
            try { corrections.capture(id); }
            catch (RuntimeException failure) {
                log.warn("Refund audit correction {} remains pending", id, failure);
                corrections.delayAfterRollback(id);
            }
        }
    }
}
