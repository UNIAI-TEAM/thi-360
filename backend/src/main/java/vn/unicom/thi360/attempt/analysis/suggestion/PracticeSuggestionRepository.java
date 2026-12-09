package vn.unicom.thi360.attempt.analysis.suggestion;

import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class PracticeSuggestionRepository {

    private final JdbcTemplate jdbc;

    public PracticeSuggestionRepository(JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc);
    }

    public Map<UUID, Integer> countValidAttemptsByExam(UUID ownerId, Collection<UUID> examIds) {
        if (ownerId == null || examIds == null || examIds.isEmpty()) {
            return Map.of();
        }
        Set<UUID> unique = new LinkedHashSet<>();
        for (UUID id : examIds) {
            if (id != null) {
                unique.add(id);
            }
        }
        if (unique.isEmpty()) {
            return Map.of();
        }
        UUID[] idArray = unique.toArray(UUID[]::new);
        Map<UUID, Integer> counts = new HashMap<>(unique.size() * 2);
        jdbc.query(
                """
                SELECT exam_id, COUNT(*) AS attempts_taken
                FROM attempt.attempt
                WHERE user_id = ?
                  AND exam_id = ANY(?)
                  AND state IN ('SCORED', 'PENDING_REVIEW')
                  AND fault_flag IS NULL
                  AND finished_at IS NOT NULL
                GROUP BY exam_id
                """,
                ps -> {
                    ps.setObject(1, ownerId);
                    ps.setArray(2, ps.getConnection().createArrayOf("uuid", idArray));
                },
                rs -> {
                    counts.put(rs.getObject("exam_id", UUID.class), rs.getInt("attempts_taken"));
                });
        return counts;
    }
}
