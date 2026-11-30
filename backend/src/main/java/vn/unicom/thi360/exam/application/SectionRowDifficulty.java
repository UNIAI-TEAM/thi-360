package vn.unicom.thi360.exam.application;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import vn.unicom.thi360.exam.domain.BlockCounts;
import vn.unicom.thi360.exam.domain.BlockMatrix;
import vn.unicom.thi360.exam.domain.ExamPart;
import vn.unicom.thi360.exam.domain.ExamPartOption;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;
import vn.unicom.thi360.exam.domain.MatrixCell;
import vn.unicom.thi360.exam.domain.MatrixDimensionValue;
import vn.unicom.thi360.exam.domain.MatrixMode;
import vn.unicom.thi360.exam.domain.QuestionBlock;
import vn.unicom.thi360.exam.domain.QuotaBasis;

/**
 * FTM R-16: the difficulty counts of the rows stay inside the difficulty counts of their subject, whatever the
 * enforcement. Counts only: a PERCENT matrix is converted with the solver's own rounding.
 */
final class SectionRowDifficulty {
    static final String CODE = "SECTION_ROW_DIFFICULTY_MISMATCH";

    /** One level whose rows ({@code rows} questions in total) do not fit the subject ({@code subject} questions). */
    record Mismatch(String sectionId, String difficultyCode, int subject, int rows) { }

    private SectionRowDifficulty() { }

    static List<Mismatch> find(ExamStructureDocument document) {
        List<Mismatch> found = new ArrayList<>();
        for (ExamPart part : document.parts()) {
            part.sections().forEach(section -> found.addAll(find(section, null)));
            part.subjectPool().forEach(section -> found.addAll(find(section, null)));
            for (ExamPartOption option : part.options()) {
                option.sections().forEach(section -> found.addAll(find(section, option)));
            }
        }
        return found;
    }

    /** {@code option} is the option that holds the section, or null. */
    static List<Mismatch> find(ExamSection section, ExamPartOption option) {
        Integer count = section.questionCount();
        if (count == null && option != null && option.countsByPick() != null) {
            count = option.countsByPick().stream().filter(Objects::nonNull).max(Integer::compare).orElse(null);
        }
        if (count == null) return List.of();
        Map<String, Integer> subject = counts(section.matrix(), count);
        if (subject.isEmpty()) return List.of();
        List<QuestionBlock> rows = section.blocks().stream().filter(block -> !Boolean.TRUE.equals(block.omitted())).toList();
        int fixed = rows.stream().mapToInt(SectionRowDifficulty::declared).sum();
        Map<String, Integer> taken = new LinkedHashMap<>();
        boolean allDeclared = true;
        boolean anyDeclared = false;
        for (QuestionBlock row : rows) {
            Map<String, Integer> values = counts(row.matrix(),
                    BlockCounts.isRemainder(row) ? Math.max(0, count - fixed) : declared(row));
            allDeclared &= !values.isEmpty();
            anyDeclared |= !values.isEmpty();
            values.forEach((code, value) -> taken.merge(code, value, Integer::sum));
        }
        if (!anyDeclared) return List.of();
        boolean complete = subject.values().stream().mapToInt(Integer::intValue).sum() == count;
        Set<String> levels = new LinkedHashSet<>(subject.keySet());
        if (complete || allDeclared) levels.addAll(taken.keySet());
        List<Mismatch> found = new ArrayList<>();
        for (String level : levels) {
            int cap = subject.getOrDefault(level, 0);
            int sum = taken.getOrDefault(level, 0);
            if (sum > cap || (allDeclared && sum < cap)) found.add(new Mismatch(section.id(), level, cap, sum));
        }
        return found;
    }

    private static int declared(QuestionBlock block) {
        Integer count = BlockCounts.declared(block);
        return count == null ? 0 : count;
    }

    /** Positive question counts by difficulty; empty when the matrix declares none or cannot be counted. */
    private static Map<String, Integer> counts(BlockMatrix matrix, int total) {
        if (matrix == null || matrix.basis() != QuotaBasis.QUESTION) return Map.of();
        boolean combined = matrix.mode() == MatrixMode.COMBINED;
        List<String> levels = combined ? matrix.cells().stream().map(MatrixCell::difficultyCode).toList()
                : matrix.byDifficulty().stream().map(MatrixDimensionValue::code).toList();
        List<BigDecimal> values = (combined ? matrix.cells().stream().map(MatrixCell::value)
                : matrix.byDifficulty().stream().map(MatrixDimensionValue::value))
                .map(value -> value == null ? BigDecimal.ZERO : value).toList();
        int[] rows = ExamCheckQuantities.rows(values, matrix.unit(), total);
        Map<String, Integer> counts = new LinkedHashMap<>();
        if (rows != null) for (int i = 0; i < rows.length; i++) if (rows[i] > 0) counts.merge(levels.get(i), rows[i], Integer::sum);
        return counts;
    }
}
