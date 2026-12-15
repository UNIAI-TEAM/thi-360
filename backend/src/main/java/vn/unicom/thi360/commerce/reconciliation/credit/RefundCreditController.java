package vn.unicom.thi360.commerce.reconciliation.credit;

import jakarta.validation.Valid;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import org.springframework.web.bind.annotation.*;

import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.security.RequirePermission;

import java.time.LocalDate;
import java.util.UUID;

@RestController
@RequestMapping(
        "/api/v1/admin/orders/{order}/payments/{payment}/refund-decisions/{decision}/refunds/{refund}/credit-evidence")
class RefundCreditController {
    private final RefundCreditEvidence evidence;

    RefundCreditController(RefundCreditEvidence evidence) {
        this.evidence = evidence;
    }

    @Schema(name = "ConfirmRefundCreditRequest")
    record Confirmation(@NotBlank String documentId, @NotNull LocalDate effectiveDate) {}

    @GetMapping
    @Operation(operationId = "getRefundCreditEvidence")
    @RequirePermission(Permissions.ORDER_REFUND)
    RefundCreditEvidence.Summary read(
            @PathVariable UUID order,
            @PathVariable UUID payment,
            @PathVariable UUID decision,
            @PathVariable UUID refund) {
        return evidence.read(order, payment, decision, refund);
    }

    @PostMapping
    @Operation(operationId = "confirmRefundCreditEvidence")
    @RequirePermission(Permissions.ORDER_REFUND)
    RefundCreditEvidence.Summary confirm(
            @PathVariable UUID order,
            @PathVariable UUID payment,
            @PathVariable UUID decision,
            @PathVariable UUID refund,
            @Valid @RequestBody Confirmation request) {
        return evidence.confirm(
                order, payment, decision, refund, request.documentId(), request.effectiveDate());
    }
}
