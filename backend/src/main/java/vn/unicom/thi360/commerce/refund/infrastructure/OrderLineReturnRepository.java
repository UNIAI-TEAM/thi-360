package vn.unicom.thi360.commerce.refund.infrastructure;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import vn.unicom.thi360.commerce.refund.domain.OrderLineReturn;

public interface OrderLineReturnRepository extends JpaRepository<OrderLineReturn, UUID> {

    @Query("SELECT r.orderId FROM OrderLineReturn r WHERE r.id = :id")
    Optional<UUID> findOrderIdById(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM OrderLineReturn r WHERE r.id = :id")
    Optional<OrderLineReturn> lockById(@Param("id") UUID id);

    Optional<OrderLineReturn> findByOrderIdAndIdempotencyKey(UUID orderId, String idempotencyKey);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM OrderLineReturn r WHERE r.decisionId = :decisionId")
    Optional<OrderLineReturn> lockByDecisionId(@Param("decisionId") UUID decisionId);

    Optional<OrderLineReturn> findByDecisionId(UUID decisionId);
}
