package vn.unicom.thi360.attempt.infrastructure;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import vn.unicom.thi360.attempt.domain.RegradeCaseItem;

@Repository
public interface RegradeCaseItemRepository extends JpaRepository<RegradeCaseItem, RegradeCaseItem.PK> {

    List<RegradeCaseItem> findByCaseIdOrderByItemIdAsc(UUID caseId);

    List<RegradeCaseItem> findByItemId(UUID itemId);
}
