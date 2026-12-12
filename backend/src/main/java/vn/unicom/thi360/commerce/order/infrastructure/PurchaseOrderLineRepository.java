package vn.unicom.thi360.commerce.order.infrastructure;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import vn.unicom.thi360.commerce.order.domain.PurchaseOrderLine;

public interface PurchaseOrderLineRepository extends JpaRepository<PurchaseOrderLine, UUID> {

    List<PurchaseOrderLine> findByOrderIdOrderByPositionAsc(UUID orderId);

    List<PurchaseOrderLine> findByOrderIdInOrderByOrderIdAscPositionAsc(Collection<UUID> orderIds);

    @Query(value = """
            SELECT ru.line_id, COUNT(*)
            FROM commerce.order_line_return_unit ru
            JOIN commerce.purchase_order_line l ON l.id = ru.line_id
            WHERE l.order_id = :orderId AND ru.holds = true
            GROUP BY ru.line_id
            """, nativeQuery = true)
    List<Object[]> countHeldReturnedUnitsByOrderId(@Param("orderId") UUID orderId);
}
