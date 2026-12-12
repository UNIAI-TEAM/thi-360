package vn.unicom.thi360.commerce.refund.infrastructure;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import vn.unicom.thi360.commerce.refund.domain.OrderLineReturnUnit;

public interface OrderLineReturnUnitRepository
        extends JpaRepository<OrderLineReturnUnit, OrderLineReturnUnit.Key> {

    @Query("""
            SELECT u.ordinal FROM OrderLineReturnUnit u
            WHERE u.returnId = :returnId
            ORDER BY u.ordinal DESC
            """)
    List<Integer> findOrdinalsByReturnIdDesc(@Param("returnId") UUID returnId);

    @Query("""
            SELECT u.ordinal FROM OrderLineReturnUnit u
            WHERE u.lineId = :lineId AND u.holds = true
            """)
    Set<Integer> findHeldOrdinalsByLineId(@Param("lineId") UUID lineId);

    @Query(value = """
            SELECT COUNT(*)
            FROM commerce.order_line_return_unit u
            JOIN commerce.order_line_return r ON r.id = u.return_id
            WHERE r.order_id = :orderId AND u.holds = true
            """, nativeQuery = true)
    long countHeldUnitsByOrderId(@Param("orderId") UUID orderId);
}
