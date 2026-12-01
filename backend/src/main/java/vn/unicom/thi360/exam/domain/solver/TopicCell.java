package vn.unicom.thi360.exam.domain.solver;

import java.util.Objects;
import java.util.Set;

/**
 * Một ô Bắt buộc của bảng chuyên đề × độ khó của môn (TSA R-5, phạm vi gán riêng {@code TOPIC_MATRIX}): đề có ít
 * nhất {@code min} câu đánh số mang một nút của {@code nodeIds}, có khối lớp riêng {@code gradeCode} và độ khó
 * riêng {@code difficultyCode} ({@link CountingUnit#ownGradeCode()}, {@link CountingUnit#ownDifficultyCode()}).
 * Mỗi câu đánh số được tính cho tối đa một ô của cả bảng; {@code min = 0} không ràng buộc gì.
 *
 * @param rowId          id dòng chuyên đề
 * @param nodeIds        nút MAPID của dòng, đã gồm nút con
 * @param gradeCode      khối lớp của dòng
 * @param difficultyCode độ khó của ô
 * @param min            số câu tối thiểu
 */
public record TopicCell(String rowId, Set<String> nodeIds, String gradeCode, String difficultyCode, int min) {

    public TopicCell {
        Objects.requireNonNull(rowId, "rowId must not be null");
        Objects.requireNonNull(gradeCode, "gradeCode must not be null");
        Objects.requireNonNull(difficultyCode, "difficultyCode must not be null");
        nodeIds = Set.copyOf(nodeIds);
        if (min < 0) {
            throw new IllegalArgumentException("min must not be negative");
        }
    }

    /** Mã của ô trong {@link QuotaRef} ({@code TOPIC_CELL}) và {@link TopicAssignment}: dòng và độ khó. */
    public String id() {
        return rowId + "/" + difficultyCode;
    }

    /** Đơn vị đánh số khớp ô: nút MAPID của dòng, đúng khối lớp và độ khó của chính đơn vị. */
    public boolean matches(CountingUnit unit) {
        if (!gradeCode.equals(unit.ownGradeCode()) || !difficultyCode.equals(unit.ownDifficultyCode())) {
            return false;
        }
        for (String id : unit.mapidIds()) {
            if (nodeIds.contains(id)) {
                return true;
            }
        }
        return false;
    }
}
