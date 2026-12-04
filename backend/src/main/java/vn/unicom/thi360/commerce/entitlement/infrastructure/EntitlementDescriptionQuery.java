package vn.unicom.thi360.commerce.entitlement.infrastructure;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.commerce.classassignment.application.AssignmentStartWindowSource.Window;
import vn.unicom.thi360.commerce.entitlement.application.GrantPreparationToken;
import vn.unicom.thi360.commerce.entitlement.application.GrantStartWindowResolver;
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
        if (token != null) tokens.verify(token, owner, entitlement, next);
        if (next == null) return Optional.empty();
        boolean ambiguous = selection.history().size() > 1 || !(next.window() instanceof Window.Unbounded);
        return Optional.of(new Reservation(next.id(), ambiguous));
    }
}
