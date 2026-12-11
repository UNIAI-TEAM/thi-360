package vn.unicom.thi360.attempt.infrastructure;

import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import vn.unicom.thi360.attempt.domain.EssayAssignment;

@Repository
public interface EssayAssignmentRepository extends JpaRepository<EssayAssignment, UUID> {

    List<EssayAssignment> findAllByItemIdIn(Collection<UUID> itemIds);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT a FROM EssayAssignment a WHERE a.itemId = :itemId")
    Optional<EssayAssignment> findByItemIdForUpdate(@Param("itemId") UUID itemId);
}
