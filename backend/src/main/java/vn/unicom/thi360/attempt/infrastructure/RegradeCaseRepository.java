package vn.unicom.thi360.attempt.infrastructure;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import vn.unicom.thi360.attempt.domain.RegradeCase;
import vn.unicom.thi360.attempt.domain.grading.RegradeSource;

@Repository
public interface RegradeCaseRepository extends JpaRepository<RegradeCase, UUID> {

    List<RegradeCase> findByAttemptIdOrderBySubmittedAtAsc(UUID attemptId);

    Optional<RegradeCase> findByAttemptIdAndIdempotencyKey(UUID attemptId, String idempotencyKey);

    @Query("""
            SELECT c FROM RegradeCase c
            WHERE c.attemptId = :attemptId
              AND c.state IN ('PENDING', 'SUBMITTED', 'APPROVED')
            """)
    Optional<RegradeCase> findOpenByAttemptId(@Param("attemptId") UUID attemptId);

    long countByAttemptIdAndSource(UUID attemptId, RegradeSource source);
}
