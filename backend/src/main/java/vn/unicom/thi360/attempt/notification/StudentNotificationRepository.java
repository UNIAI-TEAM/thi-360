package vn.unicom.thi360.attempt.notification;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface StudentNotificationRepository extends JpaRepository<StudentNotification, UUID> {

    Page<StudentNotification> findByUserIdOrderByCreatedAtDesc(UUID userId, Pageable pageable);

    Page<StudentNotification> findByUserIdAndKindNotOrderByCreatedAtDesc(
            UUID userId, StudentNotificationWriter.Kind excludedKind, Pageable pageable);

    long countByUserIdAndReadAtIsNull(UUID userId);

    long countByUserIdAndReadAtIsNullAndKindNot(UUID userId, StudentNotificationWriter.Kind excludedKind);

    Optional<StudentNotification> findByIdAndUserId(UUID id, UUID userId);
}
