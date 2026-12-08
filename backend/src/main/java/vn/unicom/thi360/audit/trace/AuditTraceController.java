package vn.unicom.thi360.audit.trace;

import io.swagger.v3.oas.annotations.Operation;

import java.util.UUID;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.security.RequirePermission;

@RestController
@RequestMapping(value = "/api/v1/admin/audit-events", produces = MediaType.APPLICATION_JSON_VALUE)
public class AuditTraceController {
    private final DirectAuditReader reader;
    private final AuditChainReader chain;

    public AuditTraceController(DirectAuditReader reader, AuditChainReader chain) {
        this.reader = reader;
        this.chain = chain;
    }

    @Operation(operationId = "getAuditTraceEventDetail")
    @GetMapping("/{id}")
    @RequirePermission(Permissions.AUDIT_VIEW)
    public AuditEventSummary detail(@PathVariable UUID id) {
        return reader.detail(id);
    }

    @GetMapping("/{id}/chain")
    @RequirePermission(Permissions.AUDIT_VIEW)
    public TraceChain.View openAuditEventChain(@PathVariable UUID id,
            @RequestParam(defaultValue = "FORWARD") TraceChain.Direction direction,
            @RequestParam(required = false) TraceChain.Kind requestedKind,
            @RequestParam(required = false) List<String> via,
            @RequestParam(required = false) UUID after,
            @RequestParam(defaultValue = "25") int size) {
        return chain.read(id, direction, requestedKind, via == null ? List.of() : via, after, size);
    }
}
