package vn.unicom.thi360.commerce.entitlement.application;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.commerce.classassignment.application.AssignmentStartWindowSource.Window;
import vn.unicom.thi360.commerce.spi.EntitlementDescription;

@Component
public class EntitlementDescriptionQuery {
    private final GrantStartWindowResolver grants;

    private final GrantPreparationToken tokens;

    public EntitlementDescriptionQuery(GrantStartWindowResolver grants, GrantPreparationToken tokens) {
        this.tokens = tokens;
        this.grants = grants;
    }

    public Optional<EntitlementDescription> find(UUID userId, UUID entitlementId) {
        var selection = grants.selections(userId, List.of(entitlementId)).get(entitlementId);
        if (selection == null) return Optional.empty();
        var grant = selection.first();
        return Optional.of(grant == null
                ? new EntitlementDescription(selection.examId(), 0, null, null, null, null, List.of())
                : new EntitlementDescription(selection.examId(), selection.attemptsLeft(), grant.id(),
                        grant.source(), grant.orderCode(), grant.grantedAt(), grant.options(), tokens.issue(userId, entitlementId, grant)));
    }
    public record Reservation(UUID grantId, boolean preparationRequired) {}

    public Optional<Reservation> reservation(UUID owner, UUID entitlement, String token) {
        var selection = grants.selections(owner, List.of(entitlement)).get(entitlement);
        var next = selection == null ? null : selection.first();
        // Hết lượt phải báo NO_ATTEMPTS_LEFT, không phải PREPARATION_STALE.
        if (next == null) return Optional.empty();
        // Có dấu thì luôn kiểm: không âm thầm chuyển sang lần cấp khác với lần học viên đã xem.
        if (token != null) tokens.verify(token, owner, entitlement, next);
        return Optional.of(new Reservation(next.id(), isAmbiguous(selection, next)));
    }

    /**
     * Lựa chọn là mơ hồ khi lần cấp kế tiếp có hạn, hoặc còn lần cấp đủ điều kiện khác có hạn
     * hay đường thi khác. Nhiều lần cấp vô hạn cùng đường thi thì FIFO cho cùng kết quả, nên client
     * cũ không gửi dấu vẫn bắt đầu được.
     */
    private static boolean isAmbiguous(GrantStartWindowResolver.Selection selection,
            GrantStartWindowResolver.Candidate next) {
        if (!(next.window() instanceof Window.Unbounded)) return true;
        Set<String> options = Set.copyOf(next.options());
        return selection.history().stream()
                .filter(candidate -> candidate.eligibleAttempts() > 0)
                .anyMatch(candidate -> !(candidate.window() instanceof Window.Unbounded)
                        || !options.equals(Set.copyOf(candidate.options())));
    }
}
