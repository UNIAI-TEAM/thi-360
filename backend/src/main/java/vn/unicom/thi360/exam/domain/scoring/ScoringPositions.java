package vn.unicom.thi360.exam.domain.scoring;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import vn.unicom.thi360.exam.domain.BlockCounts;
import vn.unicom.thi360.exam.domain.ChildCondition;
import vn.unicom.thi360.exam.domain.ExamPart;
import vn.unicom.thi360.exam.domain.ExamPartOption;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;
import vn.unicom.thi360.exam.domain.ItemShape;
import vn.unicom.thi360.exam.domain.QuestionBlock;
import vn.unicom.thi360.exam.domain.ResolvedCounts;
import vn.unicom.thi360.questionbank.spi.QuestionType;

/**
 * Các vị trí và ô chấm điểm của một cấu trúc (UNI-1744 v2): ánh xạ cây cấu trúc (phần → môn/phương án → nhóm) thành
 * các vị trí nhóm ({@link Position}) và các ô cấp phần theo dạng câu ({@link Cell}). Câu chùm không có quy tắc riêng:
 * mỗi câu con được gom về ô của đúng dạng câu con.
 */
public final class ScoringPositions {

    private ScoringPositions() {
    }

    /**
     * Một vị trí nhóm câu trong cấu trúc (dùng để ánh xạ blockId khi sinh đề, đóng băng bản chụp và mirror điểm).
     */
    public record Position(ExamPart part, ExamSection section, ExamPartOption option, boolean pool,
            QuestionBlock block, Integer scoredCount, Integer unitsPerQuestion, Integer structureCount) {

        public String blockId() {
            return block.id();
        }

        public String partId() {
            return part.id();
        }

        public String sectionId() {
            return section == null ? null : section.id();
        }

        public String subjectCode() {
            return section == null ? null : section.subjectCode();
        }

        public boolean omitted() {
            return Boolean.TRUE.equals(block.omitted());
        }

        /** Dạng câu được chấm theo quy tắc: dạng câu con với câu chùm, còn lại là dạng của nhóm. */
        public QuestionType scoredType() {
            return block.questionType() == QuestionType.QUESTION_SET ? block.childAnswerType() : block.questionType();
        }
    }

    /**
     * Một ô điểm cấp phần × (môn) × dạng câu hỏi (UNI-1744 v2): đây là đơn vị hiển thị một dòng trong bảng điểm bước 3
     * và là khóa ghi đè cấp phần.
     *
     * @param part             phần thi
     * @param subjectCode      mã môn (có thể null với nhóm cấp phương án không gắn môn)
     * @param option           phương án tự chọn khi các phương án tách môn/mã (null khi chung hoặc đã gộp nhánh cùng môn)
     * @param questionType     dạng câu hỏi được chấm (không bao giờ là {@code QUESTION_SET})
     * @param requiredCount    số câu phải làm tính vào tổng điểm (đã trừ câu tự chọn ngoài nhánh như Tin học 4/6)
     * @param onPaperCount     tổng số câu in trên đề thuộc ô này (có thể lớn hơn {@code requiredCount} ở phần tự chọn)
     * @param unitsPerQuestion số ý/cặp/ô mỗi câu khi cố định được
     * @param omitted          toàn bộ các nhóm trong ô đều bị bỏ khỏi bài
     * @param fromCluster      có ít nhất một nhóm là câu chùm (gợi ý hiển thị: câu con theo dạng câu con)
     * @param blockIds         danh sách mã nhóm đóng góp vào ô này
     */
    public record Cell(
            ExamPart part,
            String subjectCode,
            ExamPartOption option,
            QuestionType questionType,
            int requiredCount,
            int onPaperCount,
            Integer unitsPerQuestion,
            boolean omitted,
            boolean fromCluster,
            List<String> blockIds) {

        public String partId() {
            return part.id();
        }

        public String cellKey() {
            return ExamScoringSheet.ReviewTrack.cellKeyOf(partId(), subjectCode, questionType);
        }

        public ExamScoringSheet.Fingerprint fingerprint() {
            return new ExamScoringSheet.Fingerprint(requiredCount, unitsPerQuestion, omitted ? Boolean.TRUE : null);
        }
    }

    public static List<Position> of(ExamStructureDocument doc) {
        List<Position> out = new ArrayList<>();
        if (doc == null) return out;
        for (ExamPart part : doc.parts()) {
            if (part == null) continue;
            for (ExamSection section : part.sections()) collect(out, part, section, null, false);
            for (ExamSection section : part.subjectPool()) collect(out, part, section, null, true);
            for (ExamPartOption option : part.options()) {
                if (option == null) continue;
                for (ExamSection section : option.sections()) collect(out, part, section, option, false);
                for (QuestionBlock block : option.blocks()) {
                    if (block == null || block.id() == null) continue;
                    out.add(position(part, null, option, false, block, BlockCounts.configured(block)));
                }
            }
        }
        return out;
    }

    /**
     * Gom cấu trúc thành các ô {@code (phần, môn, dạng câu)} giữ nguyên thứ tự cây cấu trúc. Câu tự chọn (Tin học
     * làm 2 trong 6 câu Đúng/Sai, Công nghệ, mã CA/QĐ, HSA phần 3) chỉ tính số câu phải làm vào {@code requiredCount}.
     */
    public static List<Cell> cells(ExamStructureDocument doc) {
        if (doc == null) return List.of();
        List<Cell> result = new ArrayList<>();
        for (ExamPart part : doc.parts()) {
            if (part == null) continue;
            List<Position> partPositions = ofPart(part);
            if (partPositions.isEmpty()) continue;

            List<Position> shared = new ArrayList<>();
            List<Position> pool = new ArrayList<>();
            Map<String, List<Position>> byOption = new LinkedHashMap<>();
            Map<String, ExamPartOption> optionById = new LinkedHashMap<>();
            for (Position pos : partPositions) {
                if (pos.option() != null) {
                    String optId = pos.option().id() != null ? pos.option().id()
                            : (pos.option().code() != null ? pos.option().code() : "opt");
                    byOption.computeIfAbsent(optId, ignored -> new ArrayList<>()).add(pos);
                    optionById.putIfAbsent(optId, pos.option());
                } else if (pos.pool()) {
                    pool.add(pos);
                } else {
                    shared.add(pos);
                }
            }

            // Kiểm tra xem các nhánh/phương án có chung đúng một cặp (môn, dạng câu) như Tin học THPTQG Phần II không.
            boolean singleBranchSubject = !byOption.isEmpty() && allOptionsShareSameSubjectAndType(shared, byOption);

            if (singleBranchSubject) {
                // Gộp chung + nhánh vào cùng một ô: số câu phải làm = chung + 1 nhánh (lớn nhất); số câu trên đề = tổng.
                Map<String, CellBuilder> sharedMap = accumulate(part, shared, null);
                Map<String, List<CellBuilder>> optionBuilders = new LinkedHashMap<>();
                for (List<Position> optPositions : byOption.values()) {
                    Map<String, CellBuilder> one = accumulate(part, optPositions, null);
                    one.forEach((key, b) -> optionBuilders.computeIfAbsent(key, ignored -> new ArrayList<>()).add(b));
                }
                Set<String> allKeys = new LinkedHashSet<>(sharedMap.keySet());
                allKeys.addAll(optionBuilders.keySet());
                for (String key : allKeys) {
                    CellBuilder base = sharedMap.get(key);
                    List<CellBuilder> branches = optionBuilders.getOrDefault(key, List.of());
                    CellBuilder merged = base != null ? base : branches.getFirst().copyEmpty();
                    int optReq = 0;
                    int optPaper = 0;
                    for (CellBuilder b : branches) {
                        optReq = Math.max(optReq, b.requiredCount);
                        optPaper += b.onPaperCount;
                        merged.blockIds.addAll(b.blockIds);
                        merged.fromCluster |= b.fromCluster;
                        if (merged.units == null) merged.units = b.units;
                        if (!b.omitted) merged.omitted = false;
                    }
                    merged.requiredCount += optReq;
                    merged.onPaperCount += optPaper;
                    result.add(merged.build());
                }
            } else {
                accumulate(part, shared, null).values().forEach(b -> result.add(b.build()));
                if (!pool.isEmpty()) {
                    Map<String, CellBuilder> poolMap = accumulate(part, pool, null);
                    // Phần dùng kho môn tự chọn (`subjectPool`, vd. BCA 4×15 làm 15; QDA 5×25+50 làm 50):
                    // tổng số câu trên kho lớn hơn số câu phải làm của phần → thu gọn theo dạng câu về đúng số câu phải làm.
                    int poolTotal = poolMap.values().stream().filter(b -> !b.omitted)
                            .mapToInt(b -> b.requiredCount).sum();
                    int sharedTotal = shared.stream().filter(p -> !p.omitted())
                            .mapToInt(p -> p.scoredCount() == null ? 0 : p.scoredCount()).sum();
                    Integer partReq = part.questionCountRequired() != null
                            ? part.questionCountRequired() : part.questionCount();
                    if (partReq != null && partReq > sharedTotal && poolTotal > partReq - sharedTotal) {
                        result.addAll(collapseGroupedCells(part, null, poolMap, partReq - sharedTotal));
                    } else {
                        poolMap.values().forEach(b -> result.add(b.build()));
                    }
                }
                for (Map.Entry<String, List<Position>> entry : byOption.entrySet()) {
                    ExamPartOption opt = optionById.get(entry.getKey());
                    Map<String, CellBuilder> optMap = accumulate(part, entry.getValue(), opt);
                    // Phương án chọn môn (vd. HSA Khoa học 17+17+16=50 trên 5 môn gồm TN + TLN):
                    // tổng số câu trên các môn của phương án lớn hơn số câu phải làm → thu gọn theo dạng câu về đúng số câu phải làm.
                    Integer optRequired = optionRequiredCount(part, opt, shared);
                    int rawSum = optMap.values().stream().filter(b -> !b.omitted)
                            .mapToInt(b -> b.requiredCount).sum();
                    if (optRequired != null && rawSum > optRequired && optRequired > 0) {
                        result.addAll(collapseGroupedCells(part, opt, optMap, optRequired));
                        continue;
                    }
                    optMap.values().forEach(b -> result.add(b.build()));
                }
            }
        }
        return result;
    }

    private static Integer optionRequiredCount(ExamPart part, ExamPartOption opt, List<Position> shared) {
        if (opt == null) return null;
        if (opt.countsByPick() != null && !opt.countsByPick().isEmpty()) {
            return opt.countsByPick().stream().mapToInt(Integer::intValue).sum();
        }
        if (opt.chooseSubjects() != null && opt.chooseSubjects() > 0 && opt.sections().size() > opt.chooseSubjects()) {
            int sharedTotal = shared.stream().filter(p -> !p.omitted())
                    .mapToInt(p -> p.scoredCount() == null ? 0 : p.scoredCount()).sum();
            Integer partReq = part.questionCountRequired() != null
                    ? part.questionCountRequired() : part.questionCount();
            if (partReq != null && partReq > sharedTotal) {
                return partReq - sharedTotal;
            }
        }
        return null;
    }

    private static List<Cell> collapseGroupedCells(ExamPart part, ExamPartOption option,
            Map<String, CellBuilder> poolMap, int poolRequired) {
        Map<QuestionType, Integer> paperByType = new EnumMap<>(QuestionType.class);
        Map<QuestionType, List<String>> blocksByType = new EnumMap<>(QuestionType.class);
        Map<QuestionType, Integer> unitsByType = new EnumMap<>(QuestionType.class);
        Set<QuestionType> unitsUnfixed = new HashSet<>();
        Map<QuestionType, Boolean> clusterByType = new EnumMap<>(QuestionType.class);
        Map<String, Map<QuestionType, Integer>> bySubject = new LinkedHashMap<>();
        Map<String, Integer> subjectTotals = new LinkedHashMap<>();

        Map<QuestionType, Integer> omittedPaperByType = new EnumMap<>(QuestionType.class);
        Map<QuestionType, List<String>> omittedBlocksByType = new EnumMap<>(QuestionType.class);
        Map<QuestionType, Integer> omittedUnitsByType = new EnumMap<>(QuestionType.class);
        Set<QuestionType> omittedUnitsUnfixed = new HashSet<>();
        Map<QuestionType, Boolean> omittedClusterByType = new EnumMap<>(QuestionType.class);

        for (CellBuilder b : poolMap.values()) {
            if (b.omitted) {
                omittedPaperByType.merge(b.type, b.onPaperCount, Integer::sum);
                List<String> blocks = omittedBlocksByType.computeIfAbsent(b.type, ignored -> new ArrayList<>());
                for (String blockId : b.blockIds) {
                    if (!blocks.contains(blockId)) blocks.add(blockId);
                }
                mergePoolUnits(omittedUnitsByType, omittedUnitsUnfixed, b.type, b.units);
                omittedClusterByType.merge(b.type, b.fromCluster, Boolean::logicalOr);
                continue;
            }
            if (b.requiredCount <= 0) continue;

            paperByType.merge(b.type, b.onPaperCount, Integer::sum);
            List<String> blocks = blocksByType.computeIfAbsent(b.type, ignored -> new ArrayList<>());
            for (String blockId : b.blockIds) {
                if (!blocks.contains(blockId)) blocks.add(blockId);
            }
            mergePoolUnits(unitsByType, unitsUnfixed, b.type, b.units);
            clusterByType.merge(b.type, b.fromCluster, Boolean::logicalOr);

            String subj = b.subjectCode == null ? "" : b.subjectCode;
            bySubject.computeIfAbsent(subj, ignored -> new EnumMap<>(QuestionType.class))
                    .merge(b.type, b.requiredCount, Integer::sum);
            subjectTotals.merge(subj, b.requiredCount, Integer::sum);
        }

        List<Cell> cells = new ArrayList<>();
        if (!paperByType.isEmpty()) {
            PoolAnalysis analysis = analyzePool(bySubject, subjectTotals, paperByType, poolRequired);
            for (QuestionType type : paperByType.keySet()) {
                Integer units = unitsUnfixed.contains(type) ? null : unitsByType.get(type);
                cells.add(new Cell(part, null, option, type, analysis.representativeCounts().getOrDefault(type, 0),
                        paperByType.get(type), units, false,
                        Boolean.TRUE.equals(clusterByType.get(type)), List.copyOf(blocksByType.get(type))));
            }
        }
        for (QuestionType type : omittedPaperByType.keySet()) {
            if (!paperByType.containsKey(type)) {
                Integer units = omittedUnitsUnfixed.contains(type) ? null : omittedUnitsByType.get(type);
                cells.add(new Cell(part, null, option, type, 0, omittedPaperByType.get(type), units, true,
                        Boolean.TRUE.equals(omittedClusterByType.get(type)),
                        List.copyOf(omittedBlocksByType.get(type))));
            }
        }
        return cells;
    }

    private static void mergePoolUnits(Map<QuestionType, Integer> unitsByType, Set<QuestionType> unitsUnfixed,
            QuestionType type, Integer units) {
        if (unitsUnfixed.contains(type)) return;
        if (units == null) {
            unitsByType.remove(type);
            unitsUnfixed.add(type);
            return;
        }
        Integer existing = unitsByType.get(type);
        if (existing == null) {
            unitsByType.put(type, units);
        } else if (!existing.equals(units)) {
            unitsByType.remove(type);
            unitsUnfixed.add(type);
        }
    }

    /** Kiểm tra một ô có phải ô kho môn tự chọn đã thu gọn hay không. */
    static boolean isCollapsedPoolCell(Cell cell, Map<String, Position> posByBlock) {
        if (cell == null || cell.subjectCode() != null || cell.option() != null || cell.blockIds().isEmpty()) {
            return false;
        }
        boolean anyActive = false;
        for (String blockId : cell.blockIds()) {
            Position pos = posByBlock.get(blockId);
            if (pos == null || pos.omitted()) continue;
            if (!pos.pool()) return false;
            anyActive = true;
        }
        return anyActive;
    }

    /** Kiểm tra một ô có phải ô phương án chọn môn ({@code SUBJECT_CHOICE}) đã thu gọn hay không. */
    static boolean isCollapsedOptionCell(Cell cell, Map<String, Position> posByBlock) {
        if (cell == null || cell.subjectCode() != null || cell.option() == null || cell.blockIds().isEmpty()) {
            return false;
        }
        boolean anyActive = false;
        for (String blockId : cell.blockIds()) {
            Position pos = posByBlock.get(blockId);
            if (pos == null || pos.omitted()) continue;
            if (pos.option() == null) return false;
            anyActive = true;
        }
        return anyActive;
    }

    /**
     * Danh sách mã phương án (hoặc {@code ""} cho kho {@code subjectPool}) trong một phần có tổ hợp môn hợp lệ mang
     * cơ cấu dạng câu khác nhau (vd. QDA subjectPool hoặc HSA Khoa học).
     */
    static Set<String> varyingChoiceGroupKeys(ExamPart part) {
        Set<String> varying = new LinkedHashSet<>();
        if (part == null) return varying;
        if (hasVaryingPoolTypeComposition(part)) {
            varying.add("");
        }
        if (part.options().isEmpty()) return varying;
        List<Position> partPositions = ofPart(part);
        List<Position> shared = new ArrayList<>();
        Map<String, List<Position>> byOption = new LinkedHashMap<>();
        Map<String, ExamPartOption> optionById = new LinkedHashMap<>();
        for (Position pos : partPositions) {
            if (pos.option() != null) {
                String optId = optionKey(pos.option());
                byOption.computeIfAbsent(optId, ignored -> new ArrayList<>()).add(pos);
                optionById.putIfAbsent(optId, pos.option());
            } else if (!pos.pool()) {
                shared.add(pos);
            }
        }
        if (allOptionsShareSameSubjectAndType(shared, byOption)) return varying;
        for (Map.Entry<String, List<Position>> entry : byOption.entrySet()) {
            ExamPartOption opt = optionById.get(entry.getKey());
            Integer optReq = optionRequiredCount(part, opt, shared);
            if (optReq == null || optReq <= 0) continue;
            Map<String, CellBuilder> optMap = accumulate(part, entry.getValue(), opt);
            int rawSum = optMap.values().stream().filter(b -> !b.omitted).mapToInt(b -> b.requiredCount).sum();
            if (rawSum <= optReq) continue;
            if (hasVaryingGroupComposition(optMap, optReq)) {
                varying.add(entry.getKey());
            }
        }
        return varying;
    }

    static String optionKey(ExamPartOption option) {
        if (option == null) return "";
        if (option.id() != null) return option.id();
        return option.code() != null ? option.code() : "opt";
    }

    private static boolean hasVaryingGroupComposition(Map<String, CellBuilder> groupMap, int required) {
        Map<QuestionType, Integer> paperByType = new EnumMap<>(QuestionType.class);
        Map<String, Map<QuestionType, Integer>> bySubject = new LinkedHashMap<>();
        Map<String, Integer> subjectTotals = new LinkedHashMap<>();
        for (CellBuilder b : groupMap.values()) {
            if (b.omitted || b.requiredCount <= 0) continue;
            paperByType.merge(b.type, b.onPaperCount, Integer::sum);
            String subj = b.subjectCode == null ? "" : b.subjectCode;
            bySubject.computeIfAbsent(subj, ignored -> new EnumMap<>(QuestionType.class))
                    .merge(b.type, b.requiredCount, Integer::sum);
            subjectTotals.merge(subj, b.requiredCount, Integer::sum);
        }
        if (paperByType.size() < 2) return false;
        return analyzePool(bySubject, subjectTotals, paperByType, required).varyingTypeComposition();
    }

    /**
     * Kiểm tra một phần có kho {@code subjectPool} đã thu gọn mà các tổ hợp môn hợp lệ mang cơ cấu dạng câu khác nhau
     * (vd. QDA: KHTN gồm 48 TN + 2 TLN còn KHXH/Tiếng Anh gồm 50 TN). Khi đó nếu các dạng đặt điểm/câu khác nhau thì
     * tổng điểm tối đa sẽ lệch theo môn thí sinh chọn.
     */
    static boolean hasVaryingPoolTypeComposition(ExamPart part) {
        if (part == null || part.subjectPool().isEmpty()) return false;
        List<Position> partPositions = ofPart(part);
        if (partPositions.isEmpty()) return false;

        List<Position> shared = new ArrayList<>();
        List<Position> pool = new ArrayList<>();
        Map<String, List<Position>> byOption = new LinkedHashMap<>();
        for (Position pos : partPositions) {
            if (pos.option() != null) {
                String optId = optionKey(pos.option());
                byOption.computeIfAbsent(optId, ignored -> new ArrayList<>()).add(pos);
            } else if (pos.pool()) {
                pool.add(pos);
            } else {
                shared.add(pos);
            }
        }
        if (pool.isEmpty() || (!byOption.isEmpty() && allOptionsShareSameSubjectAndType(shared, byOption))) {
            return false;
        }
        Map<String, CellBuilder> poolMap = accumulate(part, pool, null);
        int poolTotal = poolMap.values().stream().filter(b -> !b.omitted).mapToInt(b -> b.requiredCount).sum();
        int sharedTotal = shared.stream().filter(p -> !p.omitted())
                .mapToInt(p -> p.scoredCount() == null ? 0 : p.scoredCount()).sum();
        Integer partReq = part.questionCountRequired() != null ? part.questionCountRequired() : part.questionCount();
        if (partReq == null || partReq <= sharedTotal || poolTotal <= partReq - sharedTotal) {
            return false;
        }
        return hasVaryingGroupComposition(poolMap, partReq - sharedTotal);
    }

    private record PoolAnalysis(Map<QuestionType, Integer> representativeCounts, boolean varyingTypeComposition) {
    }

    private record TypeProfile(int[] counts) {
        @Override
        public boolean equals(Object o) {
            return o instanceof TypeProfile other && Arrays.equals(counts, other.counts);
        }

        @Override
        public int hashCode() {
            return Arrays.hashCode(counts);
        }
    }

    /**
     * Phân tích kho môn tự chọn theo tiêu chí tất định, hoàn toàn độc lập thứ tự môn tác giả nhập:
     * <ul>
     *   <li>Duyệt toàn bộ tổ hợp môn có tổng câu đúng bằng {@code poolRequired} (khi số môn {@code <= 16}) để xác định
     *       các tổ hợp hợp lệ có mang cơ cấu dạng câu khác nhau hay không ({@code varyingTypeComposition}).</li>
     *   <li>Chọn cơ cấu đại diện tốt nhất theo thứ tự ưu tiên: phủ nhiều dạng câu nhất → tối đa hóa số câu của các dạng
     *       thiểu số (tăng dần) → thứ tự ổn định theo {@link QuestionType#ordinal()}.</li>
     *   <li>Nếu không có tổ hợp con khớp chính xác hoặc phủ đủ dạng câu, phân bổ theo tỷ lệ câu trên kho.</li>
     * </ul>
     */
    private static PoolAnalysis analyzePool(
            Map<String, Map<QuestionType, Integer>> bySubject,
            Map<String, Integer> subjectTotals,
            Map<QuestionType, Integer> paperByType,
            int poolRequired) {
        if (paperByType.size() == 1) {
            QuestionType only = paperByType.keySet().iterator().next();
            return new PoolAnalysis(Map.of(only, poolRequired), false);
        }
        List<QuestionType> orderedTypes = new ArrayList<>(paperByType.keySet());
        orderedTypes.sort(Comparator.comparingInt(Enum::ordinal));
        List<String> subjects = new ArrayList<>(bySubject.keySet());
        int typeCount = orderedTypes.size();

        if (subjects.size() <= 16) {
            int n = subjects.size();
            int[] totals = new int[n];
            int[][] typeMatrix = new int[n][typeCount];
            for (int i = 0; i < n; i++) {
                String subj = subjects.get(i);
                totals[i] = subjectTotals.getOrDefault(subj, 0);
                Map<QuestionType, Integer> subMap = bySubject.get(subj);
                for (int t = 0; t < typeCount; t++) {
                    typeMatrix[i][t] = subMap.getOrDefault(orderedTypes.get(t), 0);
                }
            }
            int[] suffixSum = new int[n + 1];
            for (int i = n - 1; i >= 0; i--) {
                suffixSum[i] = suffixSum[i + 1] + totals[i];
            }
            int[] current = new int[typeCount];
            Set<TypeProfile> distinctProfiles = new HashSet<>();
            int[][] bestHolder = new int[1][];
            searchPoolSubsets(0, 0, poolRequired, totals, suffixSum, typeMatrix, current, distinctProfiles, bestHolder);

            if (!distinctProfiles.isEmpty()) {
                boolean varying = distinctProfiles.size() > 1;
                int[] best = bestHolder[0];
                if (best != null && coveredTypeCount(best) == typeCount) {
                    Map<QuestionType, Integer> counts = new EnumMap<>(QuestionType.class);
                    for (int t = 0; t < typeCount; t++) {
                        counts.put(orderedTypes.get(t), best[t]);
                    }
                    return new PoolAnalysis(counts, varying);
                }
                return new PoolAnalysis(apportionCounts(paperByType, poolRequired), varying);
            }
        }
        boolean varying = subjectsHaveDifferentTypeRatios(bySubject, subjectTotals, orderedTypes);
        return new PoolAnalysis(apportionCounts(paperByType, poolRequired), varying);
    }

    private static void searchPoolSubsets(
            int idx,
            int sum,
            int target,
            int[] totals,
            int[] suffixSum,
            int[][] typeMatrix,
            int[] current,
            Set<TypeProfile> distinctProfiles,
            int[][] bestHolder) {
        if (sum == target) {
            int[] snapshot = Arrays.copyOf(current, current.length);
            if (distinctProfiles.add(new TypeProfile(snapshot))) {
                if (bestHolder[0] == null || isBetterComposition(snapshot, bestHolder[0])) {
                    bestHolder[0] = snapshot;
                }
            }
            return;
        }
        if (sum > target || idx >= totals.length || sum + suffixSum[idx] < target) return;
        int[] row = typeMatrix[idx];
        for (int t = 0; t < current.length; t++) current[t] += row[t];
        searchPoolSubsets(idx + 1, sum + totals[idx], target, totals, suffixSum, typeMatrix,
                current, distinctProfiles, bestHolder);
        for (int t = 0; t < current.length; t++) current[t] -= row[t];
        searchPoolSubsets(idx + 1, sum, target, totals, suffixSum, typeMatrix,
                current, distinctProfiles, bestHolder);
    }

    private static int coveredTypeCount(int[] counts) {
        int covered = 0;
        for (int c : counts) {
            if (c > 0) covered++;
        }
        return covered;
    }

    private static boolean isBetterComposition(int[] candidate, int[] best) {
        int candTypes = coveredTypeCount(candidate);
        int bestTypes = coveredTypeCount(best);
        if (candTypes != bestTypes) return candTypes > bestTypes;
        int[] candSorted = sortedPositiveCounts(candidate, candTypes);
        int[] bestSorted = sortedPositiveCounts(best, bestTypes);
        for (int i = 0; i < candSorted.length; i++) {
            if (candSorted[i] != bestSorted[i]) return candSorted[i] > bestSorted[i];
        }
        for (int i = 0; i < candidate.length; i++) {
            if (candidate[i] != best[i]) return candidate[i] > best[i];
        }
        return false;
    }

    private static int[] sortedPositiveCounts(int[] counts, int positiveCount) {
        int[] out = new int[positiveCount];
        int p = 0;
        for (int c : counts) {
            if (c > 0) out[p++] = c;
        }
        Arrays.sort(out);
        return out;
    }

    private static boolean subjectsHaveDifferentTypeRatios(
            Map<String, Map<QuestionType, Integer>> bySubject,
            Map<String, Integer> subjectTotals,
            List<QuestionType> orderedTypes) {
        String firstSubject = null;
        int firstTotal = 0;
        Map<QuestionType, Integer> firstCounts = null;
        for (String subj : bySubject.keySet()) {
            int total = subjectTotals.getOrDefault(subj, 0);
            if (total <= 0) continue;
            if (firstSubject == null) {
                firstSubject = subj;
                firstTotal = total;
                firstCounts = bySubject.get(subj);
                continue;
            }
            Map<QuestionType, Integer> curCounts = bySubject.get(subj);
            for (QuestionType t : orderedTypes) {
                long left = (long) firstCounts.getOrDefault(t, 0) * total;
                long right = (long) curCounts.getOrDefault(t, 0) * firstTotal;
                if (left != right) return true;
            }
        }
        return false;
    }

    private static Map<QuestionType, Integer> apportionCounts(Map<QuestionType, Integer> weights, int target) {
        Map<QuestionType, Integer> out = new EnumMap<>(QuestionType.class);
        int baseEach = target >= weights.size() ? 1 : 0;
        int remaining = target - baseEach * weights.size();
        long totalWeight = weights.values().stream().mapToLong(Integer::longValue).sum();
        List<Map.Entry<QuestionType, Double>> remainders = new ArrayList<>();
        for (Map.Entry<QuestionType, Integer> entry : weights.entrySet()) {
            double exact = totalWeight == 0 ? 0.0 : (double) remaining * entry.getValue() / totalWeight;
            int floor = (int) Math.floor(exact);
            out.put(entry.getKey(), baseEach + floor);
            remainders.add(Map.entry(entry.getKey(), exact - floor));
        }
        int allocated = out.values().stream().mapToInt(Integer::intValue).sum();
        remainders.sort((a, b) -> {
            int cmp = Double.compare(b.getValue(), a.getValue());
            return cmp != 0 ? cmp : Integer.compare(a.getKey().ordinal(), b.getKey().ordinal());
        });
        for (int i = 0; allocated < target && i < remainders.size(); i++) {
            QuestionType t = remainders.get(i).getKey();
            out.put(t, out.get(t) + 1);
            allocated++;
        }
        return out;
    }

    private static boolean allOptionsShareSameSubjectAndType(List<Position> shared,
            Map<String, List<Position>> byOption) {
        if (byOption.size() < 2) return false;
        Set<String> signatures = new LinkedHashSet<>();
        for (List<Position> positions : byOption.values()) {
            Set<String> subjects = new LinkedHashSet<>();
            for (Position pos : positions) {
                if (pos.subjectCode() == null) return false;
                subjects.add(pos.subjectCode());
            }
            if (subjects.size() != 1) return false;
            signatures.add(subjects.iterator().next());
        }
        if (signatures.size() != 1) return false;
        String sharedSubject = signatures.iterator().next();
        return shared.isEmpty() || shared.stream().allMatch(p -> Objects.equals(sharedSubject, p.subjectCode()));
    }

    private static Map<String, CellBuilder> accumulate(ExamPart part, List<Position> positions, ExamPartOption option) {
        Map<String, CellBuilder> map = new LinkedHashMap<>();
        for (Position pos : positions) {
            QuestionBlock block = pos.block();
            boolean omitted = pos.omitted();
            if (block.questionType() == QuestionType.QUESTION_SET && block.childAnswerType() == null
                    && !block.childConditions().isEmpty()) {
                int setCount = block.setCount() == null ? 1 : block.setCount();
                for (ChildCondition condition : block.childConditions()) {
                    QuestionType childType = condition.answerType() == null ? QuestionType.SINGLE_CHOICE
                            : condition.answerType();
                    int count = condition.from() != null && condition.to() != null
                            ? (condition.to() - condition.from() + 1) * setCount : 0;
                    Integer units = childUnits(block, condition);
                    addContribution(map, part, pos.subjectCode(), option, childType, count, units, omitted, true,
                            block.id());
                }
            } else {
                QuestionType type = effectiveCellType(pos);
                int count = pos.scoredCount() == null ? 0 : pos.scoredCount();
                boolean fromCluster = block.questionType() == QuestionType.QUESTION_SET;
                addContribution(map, part, pos.subjectCode(), option, type, count, pos.unitsPerQuestion(), omitted,
                        fromCluster, block.id());
            }
        }
        return map;
    }

    private static void addContribution(Map<String, CellBuilder> map, ExamPart part, String subjectCode,
            ExamPartOption option, QuestionType type, int count, Integer units, boolean omitted, boolean fromCluster,
            String blockId) {
        String key = (subjectCode == null ? "" : subjectCode) + "|" + type.name();
        CellBuilder builder = map.computeIfAbsent(key,
                ignored -> new CellBuilder(part, subjectCode, option, type, units, omitted));
        if (!omitted) {
            builder.requiredCount += count;
            builder.omitted = false;
        }
        builder.onPaperCount += count;
        if (builder.units == null) builder.units = units;
        builder.fromCluster |= fromCluster;
        if (blockId != null && !builder.blockIds.contains(blockId)) builder.blockIds.add(blockId);
    }

    /** Dạng câu đại diện cho một vị trí khi gom vào ô: câu chùm không định rõ dạng câu con quy về SINGLE_CHOICE. */
    public static QuestionType effectiveCellType(Position pos) {
        QuestionType scored = pos.scoredType();
        if (scored == null || scored == QuestionType.QUESTION_SET) return QuestionType.SINGLE_CHOICE;
        return scored;
    }

    private static List<Position> ofPart(ExamPart part) {
        List<Position> out = new ArrayList<>();
        for (ExamSection section : part.sections()) collect(out, part, section, null, false);
        for (ExamSection section : part.subjectPool()) collect(out, part, section, null, true);
        for (ExamPartOption option : part.options()) {
            if (option == null) continue;
            for (ExamSection section : option.sections()) collect(out, part, section, option, false);
            for (QuestionBlock block : option.blocks()) {
                if (block == null || block.id() == null) continue;
                out.add(position(part, null, option, false, block, BlockCounts.configured(block)));
            }
        }
        return out;
    }

    private static final class CellBuilder {
        final ExamPart part;
        final String subjectCode;
        final ExamPartOption option;
        final QuestionType type;
        Integer units;
        boolean omitted;
        boolean fromCluster;
        int requiredCount;
        int onPaperCount;
        final List<String> blockIds = new ArrayList<>();

        CellBuilder(ExamPart part, String subjectCode, ExamPartOption option, QuestionType type, Integer units,
                boolean omitted) {
            this.part = part;
            this.subjectCode = subjectCode;
            this.option = option;
            this.type = type;
            this.units = units;
            this.omitted = omitted;
        }

        CellBuilder copyEmpty() {
            return new CellBuilder(part, subjectCode, option, type, units, true);
        }

        Cell build() {
            return new Cell(part, subjectCode, option, type, requiredCount, onPaperCount, units, omitted, fromCluster,
                    List.copyOf(blockIds));
        }
    }

    private static void collect(List<Position> out, ExamPart part, ExamSection section, ExamPartOption option,
            boolean pool) {
        if (section == null) return;
        ResolvedCounts resolved = BlockCounts.resolve(section, section.questionCount());
        for (QuestionBlock block : section.blocks()) {
            if (block == null || block.id() == null) continue;
            Integer count = resolved.of(block.id());
            if (count == null || Boolean.TRUE.equals(block.omitted())) count = BlockCounts.configured(block);
            out.add(position(part, section, option, pool, block, count));
        }
    }

    private static Position position(ExamPart part, ExamSection section, ExamPartOption option, boolean pool,
            QuestionBlock block, Integer structureCount) {
        boolean cloze = block.questionType() == QuestionType.CLOZE;
        Integer scored = structureCount;
        Integer units = unitsPerQuestion(block);
        if (cloze) {
            scored = block.setCount() != null ? block.setCount()
                    : structureCount != null && units != null && units > 0 ? structureCount / units : null;
        }
        return new Position(part, section, option, pool, block, scored, units, structureCount);
    }

    /** Số ý của mỗi câu được chấm, khi cấu trúc cố định được. */
    static Integer unitsPerQuestion(QuestionBlock block) {
        QuestionType type = block.questionType() == QuestionType.QUESTION_SET
                ? block.childAnswerType() : block.questionType();
        return units(type, block.itemShape(), block);
    }

    /** Số ý của câu con dạng {@code condition.answerType()} trong câu chùm, theo hình dạng khai báo ở điều kiện câu con. */
    static Integer childUnits(QuestionBlock block, ChildCondition condition) {
        return condition.answerType() == QuestionType.CLOZE ? null
                : units(condition.answerType(), condition.itemShape(), block);
    }

    private static Integer units(QuestionType type, ItemShape shape, QuestionBlock block) {
        if (type == null) return 1;
        return switch (type) {
            case TRUE_FALSE -> shape == null ? null
                    : shape.statements() != null ? shape.statements()
                    : shape.statementsIn().size() == 1 ? shape.statementsIn().getFirst() : null;
            case MATCHING -> shape == null ? null : shape.leftItems();
            case CLOZE -> block.setSize();
            case SINGLE_CHOICE, MULTIPLE_CHOICE, SHORT_ANSWER, ESSAY, QUESTION_SET -> 1;
        };
    }
}
