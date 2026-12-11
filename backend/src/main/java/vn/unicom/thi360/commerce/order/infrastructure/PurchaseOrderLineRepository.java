package vn.unicom.thi360.commerce.order.infrastructure;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import vn.unicom.thi360.commerce.order.domain.PurchaseOrderLine;

public interface PurchaseOrderLineRepository extends JpaRepository<PurchaseOrderLine, UUID> {

    List<PurchaseOrderLine> findByOrderIdOrderByPositionAsc(UUID orderId);

    List<PurchaseOrderLine> findByOrderIdInOrderByOrderIdAscPositionAsc(Collection<UUID> orderIds);
}
