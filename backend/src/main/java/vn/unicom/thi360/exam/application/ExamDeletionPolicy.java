package vn.unicom.thi360.exam.application;

import java.sql.Array;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import vn.unicom.thi360.exam.spi.ExamDeleteBlockReason;
import vn.unicom.thi360.exam.spi.ExamDeletionBlocker;

/**
 * Nguồn sự thật về điều kiện xóa mềm bài thi (UNI-3122):
 * chỉ cho xóa khi bài chưa từng có phiên bản công bố, chưa có lượt thi học viên,
 * chưa có đơn/mục đơn, chưa giao cho lớp và chưa nằm trong bộ đề nào.
 */
@Service
public class ExamDeletionPolicy {

    private final JdbcTemplate jdbc;
    private final List<ExamDeletionBlocker> blockers;

    public ExamDeletionPolicy(JdbcTemplate jdbc, List<ExamDeletionBlocker> blockers) {
        this.jdbc = jdbc;
        this.blockers = blockers == null ? List.of() : List.copyOf(blockers);
    }

    /** Lý do chặn có độ ưu tiên cao nhất cho một bài thi, hoặc rỗng nếu đủ điều kiện xóa. */
    public Optional<ExamDeleteBlockReason> blockReasonOf(UUID examId) {
        if (examId == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(blockReasons(List.of(examId)).get(examId));
    }

    /**
     * Tính lý do chặn xóa theo lô cho danh sách id bài thi để hiển thị cột/menu danh sách
     * mà không phát sinh truy vấn theo từng dòng.
     */
    public Map<UUID, ExamDeleteBlockReason> blockReasons(Collection<UUID> examIds) {
        if (examIds == null || examIds.isEmpty()) {
            return Map.of();
        }
        Set<UUID> uniqueIds = new LinkedHashSet<>();
        for (UUID id : examIds) {
            if (id != null) {
                uniqueIds.add(id);
            }
        }
        if (uniqueIds.isEmpty()) {
            return Map.of();
        }

        Map<UUID, EnumSet<ExamDeleteBlockReason>> reasonsByExam = new LinkedHashMap<>();
        Set<UUID> published = findPublishedExamIds(uniqueIds);
        for (UUID id : published) {
            reasonsByExam.computeIfAbsent(id, ignored -> EnumSet.noneOf(ExamDeleteBlockReason.class))
                    .add(ExamDeleteBlockReason.EXAM_DELETE_PUBLISHED);
        }

        List<UUID> remaining = new ArrayList<>(uniqueIds.size());
        for (UUID id : uniqueIds) {
            if (!published.contains(id)) {
                remaining.add(id);
            }
        }
        if (!remaining.isEmpty()) {
            for (ExamDeletionBlocker blocker : blockers) {
                Map<UUID, Set<ExamDeleteBlockReason>> found = blocker.findBlockers(remaining);
                if (found == null || found.isEmpty()) {
                    continue;
                }
                found.forEach((examId, reasons) -> {
                    if (examId != null && reasons != null && !reasons.isEmpty()) {
                        reasonsByExam.computeIfAbsent(examId, ignored -> EnumSet.noneOf(ExamDeleteBlockReason.class))
                                .addAll(reasons);
                    }
                });
            }
        }

        Map<UUID, ExamDeleteBlockReason> primary = new LinkedHashMap<>();
        reasonsByExam.forEach((examId, set) -> {
            if (!set.isEmpty()) {
                primary.put(examId, set.iterator().next());
            }
        });
        return primary;
    }

    private Set<UUID> findPublishedExamIds(Set<UUID> examIds) {
        UUID[] idArray = examIds.toArray(UUID[]::new);
        Set<UUID> published = new LinkedHashSet<>();
        jdbc.query(
                "SELECT e.id FROM exam.exam e "
                        + "WHERE e.id = ANY(?) "
                        + "AND (e.status <> 'DRAFT' OR e.serving_version IS NOT NULL "
                        + "OR EXISTS (SELECT 1 FROM exam.exam_version v WHERE v.exam_id = e.id))",
                ps -> {
                    Array sqlArray = ps.getConnection().createArrayOf("uuid", idArray);
                    ps.setArray(1, sqlArray);
                },
                rs -> {
                    UUID id = rs.getObject(1, UUID.class);
                    if (id != null) {
                        published.add(id);
                    }
                });
        return published;
    }
}
