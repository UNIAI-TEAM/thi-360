package vn.unicom.thi360.commerce.refund.application;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.commerce.entitlement.domain.EntitlementGrant;
import vn.unicom.thi360.commerce.entitlement.infrastructure.EntitlementGrantRepository;
import vn.unicom.thi360.commerce.order.domain.OrderState;
import vn.unicom.thi360.commerce.order.domain.PurchaseOrder;
import vn.unicom.thi360.commerce.order.domain.PurchaseOrderLine;
import vn.unicom.thi360.commerce.order.domain.PurchaseOrderUnit;
import vn.unicom.thi360.commerce.order.infrastructure.PurchaseOrderUnitRepository;
import vn.unicom.thi360.commerce.refund.infrastructure.OrderLineReturnUnitRepository;

@Component
public class LineReturnCapacity {

    private final PurchaseOrderUnitRepository purchaseOrderUnitRepository;
    private final OrderLineReturnUnitRepository lineReturnUnitRepository;
    private final EntitlementGrantRepository entitlementGrantRepository;

    public LineReturnCapacity(
            PurchaseOrderUnitRepository purchaseOrderUnitRepository,
            OrderLineReturnUnitRepository lineReturnUnitRepository,
            EntitlementGrantRepository entitlementGrantRepository) {
        this.purchaseOrderUnitRepository = Objects.requireNonNull(purchaseOrderUnitRepository);
        this.lineReturnUnitRepository = Objects.requireNonNull(lineReturnUnitRepository);
        this.entitlementGrantRepository = Objects.requireNonNull(entitlementGrantRepository);
    }

    public List<PurchaseOrderUnit> unreturnedUnitsDesc(UUID lineId) {
        Set<Integer> held = lineReturnUnitRepository.findHeldOrdinalsByLineId(lineId);
        return purchaseOrderUnitRepository.findByLineIdOrderByOrdinalAsc(lineId).stream()
                .filter(u -> !held.contains(u.getOrdinal()))
                .sorted(Comparator.comparingInt(PurchaseOrderUnit::getOrdinal).reversed())
                .toList();
    }

    public int maxUnits(PurchaseOrder order, PurchaseOrderLine line) {
        return maxUnits(order, line, unreturnedUnitsDesc(line.getId()));
    }

    public int maxUnits(PurchaseOrder order, PurchaseOrderLine line, List<PurchaseOrderUnit> unreturnedDesc) {
        if (order.getState() != OrderState.FULFILLED || unreturnedDesc.isEmpty()) {
            return 0;
        }
        return Math.min(unreturnedDesc.size(), maxReturnableByAttempts(line));
    }

    private int maxReturnableByAttempts(PurchaseOrderLine line) {
        List<EntitlementGrant> grants = entitlementGrantRepository.findByOrderLineIdOrderByExamIdAscIdAsc(line.getId());
        if (grants.isEmpty()) {
            return 0;
        }
        int minUnits = Integer.MAX_VALUE;
        for (EntitlementGrant grant : grants) {
            int unitsForGrant = grant.isRefunded() ? 0 : Math.max(0, grant.attemptsLeft() / line.getAttemptsPerUnit());
            if (unitsForGrant < minUnits) {
                minUnits = unitsForGrant;
            }
        }
        return minUnits == Integer.MAX_VALUE ? 0 : minUnits;
    }
}
