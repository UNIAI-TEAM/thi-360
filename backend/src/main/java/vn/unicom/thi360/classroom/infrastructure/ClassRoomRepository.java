package vn.unicom.thi360.classroom.infrastructure;

import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import vn.unicom.thi360.classroom.domain.ClassRoom;

public interface ClassRoomRepository extends JpaRepository<ClassRoom, UUID> {

    Optional<ClassRoom> findByIdAndDeletedAtIsNull(UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM ClassRoom c WHERE c.id = :id AND c.deletedAt IS NULL")
    Optional<ClassRoom> findByIdAndDeletedAtIsNullForUpdate(@Param("id") UUID id);

    boolean existsByCodeNormalizedAndDeletedAtIsNull(String codeNormalized);

    boolean existsByCodeNormalizedAndDeletedAtIsNullAndIdNot(String codeNormalized, UUID id);

    List<ClassRoom> findAllByIdInAndDeletedAtIsNull(Collection<UUID> ids);

    Optional<ClassRoom> findByCodeNormalizedAndDeletedAtIsNull(String codeNormalized);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM ClassRoom c WHERE c.codeNormalized = :codeNormalized AND c.deletedAt IS NULL")
    Optional<ClassRoom> findByCodeNormalizedAndDeletedAtIsNullForUpdate(@Param("codeNormalized") String codeNormalized);

    List<ClassRoom> findAllByCodeNormalizedInAndDeletedAtIsNull(Collection<String> codeNormalized);

    @Query("""
            SELECT c FROM ClassRoom c
            WHERE c.deletedAt IS NULL
            ORDER BY CASE WHEN c.status = vn.unicom.thi360.classroom.domain.ClassStatus.ACTIVE THEN 0 ELSE 1 END,
                     c.createdAt DESC, c.id DESC
            """)
    List<ClassRoom> findRecentNonDeleted(Pageable pageable);

    @Query("""
            SELECT c FROM ClassRoom c
            WHERE c.deletedAt IS NULL
              AND (LOWER(c.code) LIKE :pattern ESCAPE '\\'
                   OR LOWER(c.name) LIKE :pattern ESCAPE '\\')
            ORDER BY CASE WHEN c.status = vn.unicom.thi360.classroom.domain.ClassStatus.ACTIVE THEN 0 ELSE 1 END,
                     c.createdAt DESC, c.id DESC
            """)
    List<ClassRoom> searchNonDeleted(@Param("pattern") String pattern, Pageable pageable);
}
