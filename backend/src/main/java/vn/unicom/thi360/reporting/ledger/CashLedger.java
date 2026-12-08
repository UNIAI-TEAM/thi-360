package vn.unicom.thi360.reporting.ledger;

import vn.unicom.thi360.reporting.ledger.LedgerProjection.Cut;
import vn.unicom.thi360.reporting.ledger.LedgerProjection.Result;
import vn.unicom.thi360.reporting.ledger.LedgerProjection.Window;

/** Internal read contract for REPORT and EXPORT. Persist the cut with the report snapshot.
 * Payment and refund lookup codes on a movement's Source are nullable first-observation evidence.
 * A linked movement is present only when both facts are visible at the cut; consumers must also
 * authorize each destination under current rights before disclosing either code or a link between them.
 * A reversal has no separate public code. Never resolve an absent code from live commerce data.
 * Authorize the commerce scope before reading; expose source-level IDs/links only with source permission.
 * Confirmed cash lacking order history is flagged on its detail and cannot establish a buyer or purchase. */
public interface CashLedger {
    Cut pin();
    Result read(Cut cut, Window window);
}
