package vn.unicom.thi360.attempt.infrastructure;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import vn.unicom.thi360.attempt.domain.AttemptEvent;
import vn.unicom.thi360.attempt.domain.AttemptEventType;
import vn.unicom.thi360.attempt.infrastructure.capture.AttemptEventWriter;

@Repository
public interface AttemptEventRepository extends JpaRepository<AttemptEvent, UUID>, AttemptEventWriter {

    @Override
    <S extends AttemptEvent> S save(S event);

    @Override
    <S extends AttemptEvent> List<S> saveAll(Iterable<S> events);

    List<AttemptEvent> findByAttemptIdOrderByAtAscIdAsc(UUID attemptId);

    boolean existsByAttemptIdAndType(UUID attemptId, AttemptEventType type);

    @Query(value = """
            SELECT e.id FROM attempt.attempt_event e
            JOIN attempt.attempt a ON a.id = e.attempt_id
            JOIN attempt.attempt_part p ON p.attempt_id = a.id AND p.id = e.part_id
            WHERE a.id = :attemptId AND e.type = 'GENERATION_FAILED'
              AND e.at >= a.started_at AND e.at >= p.choice_confirmed_at
              AND e.at <= COALESCE(a.finished_at, :now) AND e.at <= :now
              AND p.choice IS NOT NULL AND p.started_at IS NULL
              AND ((a.state = 'IN_PROGRESS' AND p.state = 'GENERATION_FAILED') OR
                   (a.finished_at IS NOT NULL AND p.state = 'SKIPPED'))
              AND p.generation_tries > :retryCount
              AND e.data->>'generationTries' = cast(p.generation_tries as text)
              AND e.data->>'reason' = p.generation_error
            ORDER BY e.at DESC, e.id LIMIT 1
            """, nativeQuery = true)
    Optional<UUID> exhaustedGenerationEvidence(@Param("attemptId") UUID attemptId,
            @Param("now") Instant now, @Param("retryCount") int retryCount);

    @Query("""
            SELECT DISTINCT e.attemptId
            FROM AttemptEvent e
            WHERE e.attemptId IN :attemptIds
              AND e.type = :type
            """)
    List<UUID> findAttemptIdsWithType(
            @Param("attemptIds") Collection<UUID> attemptIds,
            @Param("type") AttemptEventType type);
}
