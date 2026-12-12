package vn.unicom.thi360.commerce.order.infrastructure;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import vn.unicom.thi360.commerce.order.domain.PurchaseOrderUnit;

public interface PurchaseOrderUnitRepository extends JpaRepository<PurchaseOrderUnit, UUID> {

    @Query("""
            SELECT u FROM PurchaseOrderUnit u
            JOIN PurchaseOrderLine l ON l.id = u.lineId
            WHERE u.orderId = :orderId
            ORDER BY l.position ASC, u.ordinal ASC
            """)
    List<PurchaseOrderUnit> findByOrderIdOrdered(@Param("orderId") UUID orderId);

    @Query("""
            SELECT u FROM PurchaseOrderUnit u
            JOIN PurchaseOrderLine l ON l.id = u.lineId
            WHERE u.orderId IN :orderIds
            ORDER BY u.orderId ASC, l.position ASC, u.ordinal ASC
            """)
    List<PurchaseOrderUnit> findByOrderIdInOrdered(@Param("orderIds") Collection<UUID> orderIds);

    List<PurchaseOrderUnit> findByLineIdOrderByOrdinalAsc(UUID lineId);
}
