package vn.unicom.thi360.support.evidence;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.security.RequirePermission;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/support/files/{id}/holds")
class EvidenceHoldController {
    private final EvidencePrivacy privacy;

    EvidenceHoldController(EvidencePrivacy privacy) {
        this.privacy = privacy;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @RequirePermission(Permissions.SUPPORT_VIEW)
    public void holdSupportEvidence(
            @PathVariable UUID id, @Valid @RequestBody EvidencePrivacy.Hold command) {
        privacy.hold(id, command);
    }

    @DeleteMapping("/{caseId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @RequirePermission(Permissions.SUPPORT_VIEW)
    public void releaseSupportEvidence(@PathVariable UUID id, @PathVariable UUID caseId) {
        privacy.release(id, caseId);
    }

    @EvidenceDownload
    @GetMapping(
            value = "/{caseId}/content",
            produces = {"image/png", "image/jpeg", "application/pdf"})
    @RequirePermission(Permissions.SUPPORT_VIEW)
    public ResponseEntity<byte[]> readHeldSupportEvidence(
            @PathVariable UUID id, @PathVariable UUID caseId, HttpServletRequest request) {
        return EvidenceController.response(
                privacy.readHeld(id, caseId, request.getMethod().equals("HEAD")));
    }
}
