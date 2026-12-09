package vn.unicom.thi360.exam.domain.solver;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Phân bổ HSA theo nhóm môn tự nhiên/xã hội theo B10; nhóm null tính là một nhóm chung. */
public final class ChoiceGroupAllocator implements SubjectCountAllocator {
    @Override
    public List<int[]> allocations(SubjectChoice choice, List<SectionOnPath> picked) {
        // Validation solves each subject at the largest configured count once.
        select(choice, picked, 0);
        int[] counts = new int[picked.size()];
        Arrays.fill(counts, choice.countsByPick().stream().mapToInt(Integer::intValue).max().orElseThrow());
        return List.of(counts);
    }

    @Override
    public int[] select(SubjectChoice choice, List<SectionOnPath> picked, long seed) {
        List<int[]> allocations = paperAllocations(choice, picked);
        return allocations.get(new java.util.Random(seed).nextInt(allocations.size()));
    }

    private List<int[]> paperAllocations(SubjectChoice choice, List<SectionOnPath> picked) {
        long nulls = picked.stream().filter(s -> s.choiceGroup() == null).count();
        if (nulls > 0 && nulls < picked.size()) {
            throw new IllegalArgumentException("choiceGroup must not mix null and non-null");
        }
        if (picked.stream().anyMatch(s -> s.choiceGroup() != null
                && !"NATURAL".equals(s.choiceGroup()) && !"SOCIAL".equals(s.choiceGroup()))) {
            throw new IllegalArgumentException("choiceGroup must be NATURAL or SOCIAL");
        }
        int high = choice.countsByPick().stream().mapToInt(Integer::intValue).max().orElseThrow();
        int low = choice.countsByPick().stream().mapToInt(Integer::intValue).min().orElseThrow();
        int k = picked.size();
        if (high == low) {
            int[] counts = new int[k];
            Arrays.fill(counts, high);
            return List.of(counts);
        }
        int lowCount = (int) choice.countsByPick().stream().filter(c -> c == low).count();
        long highCount = choice.countsByPick().stream().filter(c -> c == high).count();
        if (lowCount + highCount != k) {
            throw new IllegalArgumentException("countsByPick may have at most two distinct values");
        }
        long natural = picked.stream().filter(s -> "NATURAL".equals(s.choiceGroup())).count();
        long social = k - nulls - natural;
        List<int[]> result = new ArrayList<>();
        if (natural > 0 && social > 0 && natural != social && Math.min(natural, social) == lowCount) {
            String minority = natural < social ? "NATURAL" : "SOCIAL";
            int[] counts = new int[k];
            for (int i = 0; i < k; i++) {
                counts[i] = minority.equals(picked.get(i).choiceGroup()) ? low : high;
            }
            result.add(counts);
            return result;
        }
        collectLowSubsets(k, lowCount, 0, new int[lowCount], 0, high, low, result);
        return result;
    }

    private static void collectLowSubsets(int k, int lowCount, int start, int[] chosen, int depth,
            int high, int low, List<int[]> out) {
        if (depth == lowCount) {
            int[] counts = new int[k];
            Arrays.fill(counts, high);
            for (int idx : chosen) {
                counts[idx] = low;
            }
            out.add(counts);
            return;
        }
        for (int i = start; i <= k - (lowCount - depth); i++) {
            chosen[depth] = i;
            collectLowSubsets(k, lowCount, i + 1, chosen, depth + 1, high, low, out);
        }
    }
}
