package vn.unicom.thi360.commerce.refund.infrastructure;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import vn.unicom.thi360.commerce.refund.domain.UnitRefundAllocation;

public interface UnitRefundAllocationRepository extends JpaRepository<UnitRefundAllocation, UUID> {

    @Query("""
            SELECT CASE WHEN COUNT(a) > 0 THEN true ELSE false END
            FROM UnitRefundAllocation a
            WHERE a.refundId = :refundId AND a.correctsId IS NULL
            """)
    boolean existsOriginalByRefundId(@Param("refundId") UUID refundId);

    @Query("""
            SELECT a FROM UnitRefundAllocation a
            WHERE a.refundId = :refundId AND a.correctsId IS NULL
            ORDER BY a.id ASC
            """)
    List<UnitRefundAllocation> findOriginalsByRefundId(@Param("refundId") UUID refundId);

    @Query("""
            SELECT CASE WHEN COUNT(a) > 0 THEN true ELSE false END
            FROM UnitRefundAllocation a
            WHERE a.correctsId = :correctsId
            """)
    boolean existsReversalFor(@Param("correctsId") UUID correctsId);
}
