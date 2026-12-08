package vn.unicom.thi360.identity.api;

import io.swagger.v3.oas.annotations.Operation;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.unicom.thi360.identity.application.scope.LiveOperationsAccess;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.security.RequirePermission;

@RestController
class OperationsNavigationController {
    private final LiveOperationsAccess access;
    OperationsNavigationController(LiveOperationsAccess access) { this.access = access; }

    @GetMapping("/api/v1/admin/operations/entries")
    @Operation(operationId = "getOperationsEntries")
    @RequirePermission(anyOf = {Permissions.SUPPORT_VIEW, Permissions.REPORT_VIEW, Permissions.AUDIT_VIEW})
    ResponseEntity<LiveOperationsAccess.Navigation> entries() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(access.navigation());
    }
}
