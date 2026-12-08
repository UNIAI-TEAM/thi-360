package vn.unicom.thi360.exam.domain.scoring;

import java.util.ArrayList;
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
                        result.addAll(collapsePoolCells(part, poolMap, partReq - sharedTotal));
                    } else {
                        poolMap.values().forEach(b -> result.add(b.build()));
                    }
                }
                for (Map.Entry<String, List<Position>> entry : byOption.entrySet()) {
                    ExamPartOption opt = optionById.get(entry.getKey());
                    Map<String, CellBuilder> optMap = accumulate(part, entry.getValue(), opt);
                    // Nếu option có countsByPick (vd. HSA Khoa học 17+17+16=50 trên 5 môn), điều chỉnh về số câu phải làm.
                    if (opt != null && opt.countsByPick() != null && !opt.countsByPick().isEmpty()) {
                        int required = opt.countsByPick().stream().mapToInt(Integer::intValue).sum();
                        int rawSum = optMap.values().stream().filter(b -> !b.omitted)
                                .mapToInt(b -> b.requiredCount).sum();
                        if (rawSum > required && required > 0) {
                            // Nếu tất cả cùng một dạng (vd. SINGLE_CHOICE 1 đ/câu), thu gọn thành 1 ô đại diện phương án.
                            Set<QuestionType> types = new LinkedHashSet<>();
                            optMap.values().forEach(b -> types.add(b.type));
                            if (types.size() == 1) {
                                CellBuilder first = optMap.values().iterator().next();
                                List<String> allBlocks = new ArrayList<>();
                                boolean anyCluster = false;
                                for (CellBuilder b : optMap.values()) {
                                    allBlocks.addAll(b.blockIds);
                                    anyCluster |= b.fromCluster;
                                }
                                result.add(new Cell(part, null, opt, first.type, required, rawSum,
                                        first.units, false, anyCluster, List.copyOf(allBlocks)));
                                continue;
                            }
                        }
                    }
                    optMap.values().forEach(b -> result.add(b.build()));
                }
            }
        }
        return result;
    }

    private static List<Cell> collapsePoolCells(ExamPart part, Map<String, CellBuilder> poolMap, int poolRequired) {
        Map<QuestionType, Integer> paperByType = new LinkedHashMap<>();
        Map<QuestionType, List<String>> blocksByType = new LinkedHashMap<>();
        Map<QuestionType, Integer> unitsByType = new LinkedHashMap<>();
        Map<QuestionType, Boolean> clusterByType = new LinkedHashMap<>();
        Map<String, Map<QuestionType, Integer>> bySubject = new LinkedHashMap<>();
        Map<String, Integer> subjectTotals = new LinkedHashMap<>();
        Map<QuestionType, CellBuilder> omittedByType = new LinkedHashMap<>();

        for (CellBuilder b : poolMap.values()) {
            if (b.omitted || b.requiredCount <= 0) {
                omittedByType.putIfAbsent(b.type, b);
                continue;
            }
            paperByType.merge(b.type, b.onPaperCount, Integer::sum);
            List<String> blocks = blocksByType.computeIfAbsent(b.type, ignored -> new ArrayList<>());
            for (String blockId : b.blockIds) {
                if (!blocks.contains(blockId)) blocks.add(blockId);
            }
            if (unitsByType.get(b.type) == null && b.units != null) unitsByType.put(b.type, b.units);
            clusterByType.merge(b.type, b.fromCluster, Boolean::logicalOr);

            String subj = b.subjectCode == null ? "" : b.subjectCode;
            bySubject.computeIfAbsent(subj, ignored -> new LinkedHashMap<>())
                    .merge(b.type, b.requiredCount, Integer::sum);
            subjectTotals.merge(subj, b.requiredCount, Integer::sum);
        }

        List<Cell> cells = new ArrayList<>();
        if (!paperByType.isEmpty()) {
            Map<QuestionType, Integer> reqByType = pickRepresentativePoolCounts(
                    bySubject, subjectTotals, paperByType, poolRequired);
            for (QuestionType type : paperByType.keySet()) {
                cells.add(new Cell(part, null, null, type, reqByType.getOrDefault(type, 0),
                        paperByType.get(type), unitsByType.get(type), false,
                        Boolean.TRUE.equals(clusterByType.get(type)), List.copyOf(blocksByType.get(type))));
            }
        }
        for (Map.Entry<QuestionType, CellBuilder> entry : omittedByType.entrySet()) {
            if (!paperByType.containsKey(entry.getKey())) {
                CellBuilder b = entry.getValue();
                cells.add(new Cell(part, null, null, b.type, 0, b.onPaperCount, b.units, true, b.fromCluster,
                        List.copyOf(b.blockIds)));
            }
        }
        return cells;
    }

    /**
     * Chọn tổ hợp đại diện từ kho môn tự chọn có tổng câu đúng bằng {@code poolRequired} và phủ đủ mọi dạng câu hỏi
     * có mặt trên kho (vd. BCA: 1 môn = 15 TN; QDA: 2 môn KHTN = 48 TN + 2 TLN = 50). Nếu không có tổ hợp con khớp
     * chính xác hoặc phủ đủ dạng câu, phân bổ theo tỷ lệ câu trên kho sao cho tổng đúng bằng {@code poolRequired}.
     */
    private static Map<QuestionType, Integer> pickRepresentativePoolCounts(
            Map<String, Map<QuestionType, Integer>> bySubject,
            Map<String, Integer> subjectTotals,
            Map<QuestionType, Integer> paperByType,
            int poolRequired) {
        if (paperByType.size() == 1) {
            QuestionType only = paperByType.keySet().iterator().next();
            return Map.of(only, poolRequired);
        }
        List<String> subjects = new ArrayList<>(bySubject.keySet());
        if (subjects.size() <= 16) {
            List<String> best = findBestSubjectSubset(subjects, bySubject, subjectTotals, poolRequired,
                    paperByType.size());
            if (best != null) {
                Map<QuestionType, Integer> counts = new LinkedHashMap<>();
                for (String s : best) {
                    bySubject.get(s).forEach((t, c) -> counts.merge(t, c, Integer::sum));
                }
                if (counts.size() == paperByType.size()) {
                    return counts;
                }
            }
        }
        return apportionCounts(paperByType, poolRequired);
    }

    private static List<String> findBestSubjectSubset(
            List<String> subjects,
            Map<String, Map<QuestionType, Integer>> bySubject,
            Map<String, Integer> subjectTotals,
            int target,
            int allTypesCount) {
        List<String> current = new ArrayList<>();
        List<String> best = new ArrayList<>();
        int[] bestTypes = { -1 };
        searchSubset(0, 0, target, allTypesCount, subjects, bySubject, subjectTotals, current, best, bestTypes);
        return bestTypes[0] < 0 ? null : best;
    }

    private static void searchSubset(
            int idx,
            int sum,
            int target,
            int allTypesCount,
            List<String> subjects,
            Map<String, Map<QuestionType, Integer>> bySubject,
            Map<String, Integer> subjectTotals,
            List<String> current,
            List<String> best,
            int[] bestTypes) {
        if (bestTypes[0] == allTypesCount) return;
        if (sum == target) {
            Set<QuestionType> types = new LinkedHashSet<>();
            for (String s : current) types.addAll(bySubject.get(s).keySet());
            if (types.size() > bestTypes[0]) {
                bestTypes[0] = types.size();
                best.clear();
                best.addAll(current);
            }
            return;
        }
        if (sum > target || idx >= subjects.size()) return;
        String subject = subjects.get(idx);
        current.add(subject);
        searchSubset(idx + 1, sum + subjectTotals.getOrDefault(subject, 0), target, allTypesCount,
                subjects, bySubject, subjectTotals, current, best, bestTypes);
        current.remove(current.size() - 1);
        searchSubset(idx + 1, sum, target, allTypesCount,
                subjects, bySubject, subjectTotals, current, best, bestTypes);
    }

    private static Map<QuestionType, Integer> apportionCounts(Map<QuestionType, Integer> weights, int target) {
        Map<QuestionType, Integer> out = new LinkedHashMap<>();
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
        remainders.sort((a, b) -> Double.compare(b.getValue(), a.getValue()));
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
