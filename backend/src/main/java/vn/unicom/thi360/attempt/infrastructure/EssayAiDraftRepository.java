package vn.unicom.thi360.attempt.infrastructure;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import vn.unicom.thi360.attempt.domain.EssayAiDraftRecord;

@Repository
public interface EssayAiDraftRepository extends JpaRepository<EssayAiDraftRecord, UUID> {

    List<EssayAiDraftRecord> findAllByItemIdIn(Collection<UUID> itemIds);

    @Query("SELECT d.itemId FROM EssayAiDraftRecord d WHERE d.itemId IN :itemIds")
    List<UUID> findExistingItemIds(@Param("itemIds") Collection<UUID> itemIds);
}
