package vn.unicom.thi360.commerce.entitlement.infrastructure;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import vn.unicom.thi360.commerce.entitlement.domain.EntitlementGrant;

public interface EntitlementGrantRepository extends JpaRepository<EntitlementGrant, UUID> {

    record LineGrantRef(UUID id, UUID entitlementId, UUID examId) {
    }

    Optional<EntitlementGrant> findByOrderLineIdAndExamId(UUID orderLineId, UUID examId);

    @Query("""
            SELECT new vn.unicom.thi360.commerce.entitlement.infrastructure.EntitlementGrantRepository$LineGrantRef(
                g.id, g.entitlementId, g.examId)
            FROM EntitlementGrant g
            WHERE g.orderLineId = :orderLineId
            ORDER BY g.examId ASC, g.id ASC
            """)
    List<LineGrantRef> findLineGrantRefs(@Param("orderLineId") UUID orderLineId);

    @Query("""
            SELECT g FROM EntitlementGrant g
            WHERE g.orderLineId = :orderLineId
            ORDER BY g.examId ASC, g.id ASC
            """)
    List<EntitlementGrant> findByOrderLineIdOrderByExamIdAscIdAsc(@Param("orderLineId") UUID orderLineId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT g FROM EntitlementGrant g
            WHERE g.orderLineId = :orderLineId
            ORDER BY g.examId ASC, g.id ASC
            """)
    List<EntitlementGrant> lockByOrderLineIdOrderByExamIdAscIdAsc(@Param("orderLineId") UUID orderLineId);

    Optional<EntitlementGrant> findByOrderIdAndExamId(UUID orderId, UUID examId);

    Optional<EntitlementGrant> findByCompensationAttemptId(UUID compensationAttemptId);

    @Query("SELECT g.entitlementId FROM EntitlementGrant g WHERE g.id = :id")
    Optional<UUID> findEntitlementIdById(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT g FROM EntitlementGrant g WHERE g.id = :id")
    Optional<EntitlementGrant> lockById(@Param("id") UUID id);

    /**
     * Oldest grant of the entitlement (lowest {@code seq}, E21) that still has an attempt to give, locked; the
     * entitlement row is already locked (B2 order).
     */
    Optional<EntitlementGrant> findByClassAssignmentIdAndEntitlementId(UUID classAssignmentId, UUID entitlementId);

    @Query("""
            SELECT g.id FROM EntitlementGrant g
            WHERE g.classAssignmentId = :classAssignmentId
            ORDER BY g.entitlementId ASC, g.seq ASC
            """)
    List<UUID> findIdsByClassAssignmentId(@Param("classAssignmentId") UUID classAssignmentId);

    @Query("""
            SELECT g.id FROM EntitlementGrant g
            WHERE g.entitlementId = :entitlementId
              AND g.kind = vn.unicom.thi360.commerce.spi.GrantSource.CLASS
            ORDER BY g.seq ASC
            """)
    List<UUID> findClassGrantIdsByEntitlementId(@Param("entitlementId") UUID entitlementId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT g FROM EntitlementGrant g
            WHERE g.entitlementId = :entitlementId AND g.id = :grantId AND g.revokedAt IS NULL
              AND g.attempts - g.attemptsUsed - g.attemptsReserved - g.attemptsRevoked > 0
            ORDER BY g.seq ASC
            """)
    Optional<EntitlementGrant> lockWithAttemptsLeft(@Param("entitlementId") UUID entitlementId, @Param("grantId") UUID grantId);
}
