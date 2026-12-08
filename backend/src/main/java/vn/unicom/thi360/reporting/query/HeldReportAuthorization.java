package vn.unicom.thi360.reporting.query;

/** Final server-side check inside the locked EXPORT decision. The original binding comes from
 * that job, never HTTP. Success applies only to this decision; it grants no later metadata or bytes. */
public interface HeldReportAuthorization {
    enum Gate { READY, DOWNLOAD }
    void require(ReportSnapshotReader.Binding original, Gate gate);
}
