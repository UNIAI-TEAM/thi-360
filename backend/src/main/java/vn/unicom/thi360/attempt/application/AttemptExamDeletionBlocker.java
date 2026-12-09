package vn.unicom.thi360.attempt.application;

import java.sql.Array;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.exam.spi.ExamDeleteBlockReason;
import vn.unicom.thi360.exam.spi.ExamDeletionBlocker;

/**
 * Chặn xóa bài thi đã có lượt thi học viên trong {@code attempt.attempt} (UNI-3122).
 * Lượt xem thử/làm thử của quản trị viên không nằm trong bảng này nên không chặn xóa.
 */
@Component
public class AttemptExamDeletionBlocker implements ExamDeletionBlocker {

    private final JdbcTemplate jdbc;

    public AttemptExamDeletionBlocker(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Map<UUID, Set<ExamDeleteBlockReason>> findBlockers(Collection<UUID> examIds) {
        if (examIds == null || examIds.isEmpty()) {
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
        Map<UUID, Set<ExamDeleteBlockReason>> result = new LinkedHashMap<>();
        jdbc.query(
                "SELECT DISTINCT exam_id FROM attempt.attempt WHERE exam_id = ANY(?)",
                ps -> {
                    Array sqlArray = ps.getConnection().createArrayOf("uuid", idArray);
                    ps.setArray(1, sqlArray);
                },
                rs -> {
                    UUID examId = rs.getObject(1, UUID.class);
                    if (examId != null) {
                        result.put(examId, Set.of(ExamDeleteBlockReason.EXAM_DELETE_HAS_ATTEMPTS));
                    }
                });
        return result;
    }
}
