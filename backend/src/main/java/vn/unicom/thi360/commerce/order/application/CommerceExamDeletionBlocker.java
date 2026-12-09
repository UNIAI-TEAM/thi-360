package vn.unicom.thi360.commerce.order.application;

import java.sql.Array;
import java.util.Collection;
import java.util.EnumSet;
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
 * Chặn xóa bài thi đã có đơn/mục đơn, đã giao cho lớp hoặc đang nằm trong bộ đề (UNI-3122).
 * Chỉ truy vấn các bảng trong schema {@code commerce} theo đúng ranh giới module.
 */
@Component
public class CommerceExamDeletionBlocker implements ExamDeletionBlocker {

    private final JdbcTemplate jdbc;

    public CommerceExamDeletionBlocker(JdbcTemplate jdbc) {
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
        String[] idTextArray = unique.stream().map(UUID::toString).toArray(String[]::new);
        Map<UUID, EnumSet<ExamDeleteBlockReason>> collected = new LinkedHashMap<>();

        jdbc.query(
                "SELECT DISTINCT exam_id FROM ("
                        + "SELECT exam_id FROM commerce.purchase_order WHERE exam_id = ANY(?) "
                        + "UNION "
                        + "SELECT exam_id FROM commerce.purchase_order_item WHERE exam_id = ANY(?)"
                        + ") t",
                ps -> {
                    Array sqlArray = ps.getConnection().createArrayOf("uuid", idArray);
                    ps.setArray(1, sqlArray);
                    ps.setArray(2, sqlArray);
                },
                rs -> {
                    addReason(collected, rs.getObject(1, UUID.class), ExamDeleteBlockReason.EXAM_DELETE_HAS_ORDERS);
                });

        jdbc.query(
                "SELECT DISTINCT exam_id FROM commerce.class_exam_assignment WHERE exam_id = ANY(?)",
                ps -> {
                    Array sqlArray = ps.getConnection().createArrayOf("uuid", idArray);
                    ps.setArray(1, sqlArray);
                },
                rs -> {
                    addReason(collected, rs.getObject(1, UUID.class), ExamDeleteBlockReason.EXAM_DELETE_ASSIGNED_TO_CLASS);
                });

        jdbc.query(
                "SELECT DISTINCT exam_id FROM ("
                        + "SELECT exam_id FROM commerce.bundle_item WHERE exam_id = ANY(?) "
                        + "UNION "
                        + "SELECT (elem ->> 'examId')::uuid AS exam_id "
                        + "FROM commerce.bundle_version bv, "
                        + "LATERAL jsonb_array_elements(COALESCE(bv.snapshot -> 'items', '[]'::jsonb)) elem "
                        + "WHERE elem ->> 'examId' = ANY(?)"
                        + ") t",
                ps -> {
                    Array uuidArray = ps.getConnection().createArrayOf("uuid", idArray);
                    Array textArray = ps.getConnection().createArrayOf("text", idTextArray);
                    ps.setArray(1, uuidArray);
                    ps.setArray(2, textArray);
                },
                rs -> {
                    addReason(collected, rs.getObject(1, UUID.class), ExamDeleteBlockReason.EXAM_DELETE_IN_BUNDLE);
                });

        Map<UUID, Set<ExamDeleteBlockReason>> result = new LinkedHashMap<>();
        collected.forEach((id, reasons) -> result.put(id, Set.copyOf(reasons)));
        return result;
    }

    private static void addReason(
            Map<UUID, EnumSet<ExamDeleteBlockReason>> collected, UUID examId, ExamDeleteBlockReason reason) {
        if (examId != null) {
            collected.computeIfAbsent(examId, ignored -> EnumSet.noneOf(ExamDeleteBlockReason.class)).add(reason);
        }
    }
}
