package vn.unicom.thi360.reporting.ledger;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@Profile("worker")
@ConditionalOnProperty(name = "thi360.reporting.ledger.scheduling.enabled", havingValue = "true", matchIfMissing = true)
class CashLedgerWorker {
    private final CashLedgerImporter importer;

    CashLedgerWorker(CashLedgerImporter importer) { this.importer = importer; }

    @Scheduled(fixedDelayString = "${thi360.reporting.ledger.interval:PT5M}",
            initialDelayString = "${thi360.reporting.ledger.interval:PT5M}")
    void reconcile() { importer.reconcile(); }
}
