package vn.unicom.thi360.support.evidence;

import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import vn.unicom.thi360.identity.spi.*;
import vn.unicom.thi360.shared.security.RequirePermission;
import vn.unicom.thi360.support.intake.spi.SupportCaseChanges;

import java.util.UUID;

@RestController
class EvidenceReportController {
    private final SupportCaseChanges cases;
    private final OperationsAccess access;
    private final EvidencePrivacy privacy;

    EvidenceReportController(
            SupportCaseChanges cases, OperationsAccess access, EvidencePrivacy privacy) {
        this.cases = cases;
        this.access = access;
        this.privacy = privacy;
    }

    @PostMapping("/api/v1/admin/support/tickets/{ticket}/messages/{message}/quarantine")
    @RequirePermission({Permissions.SUPPORT_VIEW, Permissions.SUPPORT_MODIFY})
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    public void quarantineSupportMessage(@PathVariable UUID ticket, @PathVariable UUID message) {
        var scope = cases.lock(ticket);
        if (!access.queues(access.currentSession(), OperationsAccess.QueueAction.MODIFY)
                .contains(scope.queueId())) throw EvidenceService.missing();
        privacy.quarantine(new EvidencePrivacy.Report(ticket, message));
    }
}
