package vn.unicom.thi360.reporting.query;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.shared.api.ForbiddenException;

@Service
class HeldReportAuthorizationVerifier implements HeldReportAuthorization {
    private final AppliedReports reports;
    HeldReportAuthorizationVerifier(AppliedReports reports) { this.reports=reports; }

    @Override
    // Let EXPORT persist a typed refusal under its existing lock; other exceptions abort the decision.
    @Transactional(propagation=Propagation.MANDATORY,noRollbackFor={ForbiddenException.class,ReportSnapshotExpiredException.class})
    public void require(ReportSnapshotReader.Binding original, Gate gate) {
        if (gate==null || original==null) throw new ForbiddenException();
        // A separate proxied service opens its own fresh snapshot after the EXPORT lock wait.
        reports.requireFinal(original,gate);
    }
}
