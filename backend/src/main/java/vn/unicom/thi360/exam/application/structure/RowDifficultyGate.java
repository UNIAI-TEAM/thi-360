package vn.unicom.thi360.exam.application.structure;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import vn.unicom.thi360.exam.domain.BlockCounts;
import vn.unicom.thi360.exam.domain.BlockMatrix;
import vn.unicom.thi360.exam.domain.MatrixCell;
import vn.unicom.thi360.exam.domain.MatrixDimensionValue;
import vn.unicom.thi360.exam.domain.MatrixMode;
import vn.unicom.thi360.exam.domain.MatrixUnit;
import vn.unicom.thi360.exam.domain.Percentages;
import vn.unicom.thi360.exam.domain.QuestionBlock;
import vn.unicom.thi360.exam.domain.QuotaBasis;
import vn.unicom.thi360.exam.domain.ResolvedCounts;

/**
 * FTM R-16 on save (plan P-1), the server side of the web's {@code budgetViolation}: a PUT may not drop a subject
 * count that bounds what the rows took, nor raise how far the rows exceed a bound. Data already over its bound may be
 * brought down step by step. The equality part (R-16b) stays a check matter.
 */
final class RowDifficultyGate {
    /** A level whose rows took {@code rows} questions of the {@code cap} the subject allows. */
    record Breach(String difficultyCode, int cap, int rows) {
    }

    /** {@code caps} holds the bounded levels, {@code full} whether unstated levels get 0, {@code entered} levels above zero. */
    private record Budget(Map<String, Integer> caps, boolean full, Set<String> entered, Map<String, Integer> taken) {
        int excess(String level) {
            Integer cap = cap(level);
            return cap == null ? 0 : Math.max(0, taken.getOrDefault(level, 0) - cap);
        }

        Integer cap(String level) {
            return caps.containsKey(level) ? caps.get(level) : full ? 0 : null;
        }
    }

    private static final BigDecimal MAX = BigDecimal.valueOf(Integer.MAX_VALUE);

    private RowDifficultyGate() {
    }

    /** {@code stored} is null for a subject the saved structure does not have. */
    static List<Breach> find(KindSections.Located stored, KindSections.Located effective) {
        return find(stored, effective, Set.of(), Set.of());
    }

    static List<Breach> find(KindSections.Located stored, KindSections.Located effective,
            Set<String> subjectDropped, Set<String> subjectStoredEntered) {
        Budget before = stored == null ? new Budget(Map.of(), false, Set.of(), Map.of()) : budget(stored);
        Budget after = budget(effective);
        List<Breach> found = new ArrayList<>();
        for (Map.Entry<String, Integer> level : after.taken().entrySet()) {
            String code = level.getKey();
            int rows = level.getValue();
            boolean dropped = !after.entered().contains(code)
                    && (before.entered().contains(code)
                            || subjectDropped.contains(code)
                            || (subjectStoredEntered.contains(code)
                                    && rows > before.taken().getOrDefault(code, 0)));
            if (rows > 0 && dropped) {
                found.add(new Breach(code, 0, rows));
            } else if (after.excess(code) > before.excess(code)) {
                found.add(new Breach(code, after.cap(code), rows));
            }
        }
        return found;
    }

    static Set<String> entered(KindSections.Located located) {
        Set<String> entered = new HashSet<>();
        declared(located.section().matrix()).forEach(value -> {
            if (value.value().signum() > 0) entered.add(value.code());
        });
        return entered;
    }

    private static Budget budget(KindSections.Located located) {
        Integer count = located.count();
        BlockMatrix matrix = located.section().matrix();
        Map<String, Integer> subject = levels(matrix, count);
        Map<String, Integer> caps = new LinkedHashMap<>();
        subject.forEach((code, value) -> {
            if (value > 0) caps.put(code, value);
        });
        long total = subject.values().stream().mapToLong(Integer::longValue).sum();
        boolean full = !subject.isEmpty() && count != null && total == count;
        Set<String> entered = entered(located);
        ResolvedCounts counts = BlockCounts.resolve(located.section(), count);
        Map<String, Integer> taken = new LinkedHashMap<>();
        for (QuestionBlock block : located.section().blocks()) {
            if (Boolean.TRUE.equals(block.omitted())) continue;
            levels(block.matrix(), counts.of(block.id())).forEach((code, value) -> taken.merge(code, value, RowDifficultyGate::add));
        }
        return new Budget(caps, full, entered, taken);
    }

    /** Question counts by level; empty when nothing is declared or a percent matrix cannot be converted yet. */
    private static Map<String, Integer> levels(BlockMatrix matrix, Integer count) {
        List<MatrixDimensionValue> values = declared(matrix);
        BigDecimal sum = values.stream().map(MatrixDimensionValue::value).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (sum.signum() == 0) return Map.of();
        boolean percent = matrix.unit() == MatrixUnit.PERCENT;
        if (percent && (count == null || count <= 0 || sum.compareTo(BigDecimal.valueOf(100)) != 0)) return Map.of();
        int[] counts = percent
                ? Percentages.apportion(values.stream().map(MatrixDimensionValue::value).toList(), count)
                : values.stream().mapToInt(value -> value.value().min(MAX).intValue()).toArray();
        Map<String, Integer> levels = new LinkedHashMap<>();
        for (int i = 0; i < counts.length; i++) {
            levels.merge(values.get(i).code(), counts[i], RowDifficultyGate::add);
        }
        return levels;
    }

    /** Saturates: a junk count must read as too many, not as an arithmetic error. */
    private static int add(int left, int right) {
        return (int) Math.min(Integer.MAX_VALUE, (long) left + right);
    }

    private static List<MatrixDimensionValue> declared(BlockMatrix matrix) {
        if (matrix == null || matrix.basis() != QuotaBasis.QUESTION) return List.of();
        return matrix.mode() != MatrixMode.COMBINED ? matrix.byDifficulty()
                : matrix.cells().stream().map((MatrixCell cell) ->
                        new MatrixDimensionValue(cell.difficultyCode(), cell.value())).toList();
    }
}
