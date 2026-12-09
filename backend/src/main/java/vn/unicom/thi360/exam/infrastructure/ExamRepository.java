package vn.unicom.thi360.exam.infrastructure;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import vn.unicom.thi360.exam.domain.Exam;

public interface ExamRepository extends JpaRepository<Exam, UUID> {
    Optional<Exam> findByCodeNormalizedAndDeletedAtIsNull(String codeNormalized);

    Optional<Exam> findByIdAndDeletedAtIsNull(UUID id);

    boolean existsByIdAndDeletedAtIsNull(UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from Exam e where e.id = :id and e.deletedAt is null")
    Optional<Exam> findByIdAndDeletedAtIsNullForUpdate(@Param("id") UUID id);
}
