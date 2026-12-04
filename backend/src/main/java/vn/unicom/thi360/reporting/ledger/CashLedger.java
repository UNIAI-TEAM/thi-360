package vn.unicom.thi360.reporting.ledger;

import vn.unicom.thi360.reporting.ledger.LedgerProjection.Cut;
import vn.unicom.thi360.reporting.ledger.LedgerProjection.Result;
import vn.unicom.thi360.reporting.ledger.LedgerProjection.Window;

/** Internal read contract for REPORT. Persist the cut with the report snapshot.
 * Authorize the commerce scope before reading; expose source-level IDs/links only with source permission.
 * Confirmed cash lacking order history is flagged on its detail and cannot establish a buyer or purchase. */
public interface CashLedger {
    Cut pin();
    Result read(Cut cut, Window window);
}
