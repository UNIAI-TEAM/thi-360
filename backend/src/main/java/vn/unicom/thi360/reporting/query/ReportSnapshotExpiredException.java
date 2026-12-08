package vn.unicom.thi360.reporting.query;

/** An authorized owner's applied snapshot can no longer be read at its original cut.
 * EXPORT can map this specific failure to expiry. Denied or unknown snapshots do not disclose expiry.
 */
public final class ReportSnapshotExpiredException extends RuntimeException {
    public static final String CODE = "REPORT_SNAPSHOT_EXPIRED";
}
