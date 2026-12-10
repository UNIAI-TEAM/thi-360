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
 * các vị trí nhóm ({@link Position}) và các ô cấp phần × môn × dạng câu ({@link Cell}). Môn trong phần tự chọn
 * ({@code subjectPool}, {@code SUBJECT_CHOICE}) giữ nguyên thành từng ô riêng theo môn để thiết lập và ghi đè theo môn.
 * Câu chùm không có quy tắc riêng: mỗi câu con được gom về ô của đúng dạng câu con.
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
     * và là khóa ghi đè cấp phần của môn.
     *
     * @param part             phần thi
     * @param subjectCode      mã môn (null với nhóm/phần không gắn môn)
     * @param option           phương án tự chọn khi ô thuộc {@code part.options()} (null khi chung/kho hoặc đã gộp nhánh cùng môn)
     * @param questionType     dạng câu hỏi được chấm (không bao giờ là {@code QUESTION_SET})
     * @param requiredCount    số câu phải làm tính vào tổng điểm của môn/phần (đã trừ câu tự chọn ngoài nhánh như Tin học 4/6)
     * @param onPaperCount     tổng số câu in trên đề thuộc ô này (có thể lớn hơn {@code requiredCount} ở phần tự chọn)
     * @param unitsPerQuestion số ý/cặp/ô mỗi câu khi cố định được
     * @param omitted          toàn bộ các nhóm trong ô đều bị bỏ khỏi bài
     * @param fromCluster      có ít nhất một nhóm là câu chùm (gợi ý hiển thị: câu con theo dạng câu con)
     * @param blockIds         danh sách mã nhóm đóng góp vào ô này
     * @param fromPool         ô thuộc kho môn tự chọn ({@code part.subjectPool()})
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
            List<String> blockIds,
            boolean fromPool) {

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
     * Gom cấu trúc thành các ô {@code (phần, môn, dạng câu)} giữ nguyên thứ tự cây cấu trúc. Môn trong phần tự chọn
     * ({@code subjectPool} và {@code options}) tách thành từng ô theo môn; nhánh cùng một môn (vd. Tin học THPTQG
     * Phần II) gộp theo đúng số câu phải làm.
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
                    String optId = optionKey(pos.option());
                    byOption.computeIfAbsent(optId, ignored -> new ArrayList<>()).add(pos);
                    optionById.putIfAbsent(optId, pos.option());
                } else if (pos.pool()) {
                    pool.add(pos);
                } else {
                    shared.add(pos);
                }
            }

            // Kiểm tra xem các nhánh/phương án có chung đúng một môn như Tin học THPTQG Phần II không.
            boolean singleBranchSubject = !byOption.isEmpty() && allOptionsShareSameSubject(shared, byOption);

            if (singleBranchSubject) {
                // Gộp chung + nhánh vào cùng một ô: số câu phải làm = chung + 1 nhánh (lớn nhất); số câu trên đề = tổng.
                Map<String, CellBuilder> sharedMap = accumulate(part, shared, null, false);
                Map<String, List<CellBuilder>> optionBuilders = new LinkedHashMap<>();
                for (List<Position> optPositions : byOption.values()) {
                    Map<String, CellBuilder> one = accumulate(part, optPositions, null, false);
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
                accumulate(part, shared, null, false).values().forEach(b -> result.add(b.build()));
                if (!pool.isEmpty()) {
                    accumulate(part, pool, null, true).values().forEach(b -> result.add(b.build()));
                }
                for (Map.Entry<String, List<Position>> entry : byOption.entrySet()) {
                    ExamPartOption opt = optionById.get(entry.getKey());
                    accumulate(part, entry.getValue(), opt, false).values().forEach(b -> result.add(b.build()));
                }
            }
        }
        return result;
    }

    static String optionKey(ExamPartOption option) {
        if (option == null) return "";
        if (option.id() != null) return option.id();
        return option.code() != null ? option.code() : "opt";
    }

    private static boolean allOptionsShareSameSubject(List<Position> shared,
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

    private static Map<String, CellBuilder> accumulate(ExamPart part, List<Position> positions, ExamPartOption option,
            boolean fromPool) {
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
                            block.id(), fromPool);
                }
            } else {
                QuestionType type = effectiveCellType(pos);
                int count = pos.scoredCount() == null ? 0 : pos.scoredCount();
                boolean fromCluster = block.questionType() == QuestionType.QUESTION_SET;
                addContribution(map, part, pos.subjectCode(), option, type, count, pos.unitsPerQuestion(), omitted,
                        fromCluster, block.id(), fromPool);
            }
        }
        return map;
    }

    private static void addContribution(Map<String, CellBuilder> map, ExamPart part, String subjectCode,
            ExamPartOption option, QuestionType type, int count, Integer units, boolean omitted, boolean fromCluster,
            String blockId, boolean fromPool) {
        String key = (subjectCode == null ? "" : subjectCode) + "|" + type.name();
        CellBuilder builder = map.computeIfAbsent(key,
                ignored -> new CellBuilder(part, subjectCode, option, type, units, omitted, fromPool));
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
        final boolean fromPool;
        Integer units;
        boolean omitted;
        boolean fromCluster;
        int requiredCount;
        int onPaperCount;
        final List<String> blockIds = new ArrayList<>();

        CellBuilder(ExamPart part, String subjectCode, ExamPartOption option, QuestionType type, Integer units,
                boolean omitted, boolean fromPool) {
            this.part = part;
            this.subjectCode = subjectCode;
            this.option = option;
            this.type = type;
            this.units = units;
            this.omitted = omitted;
            this.fromPool = fromPool;
        }

        CellBuilder copyEmpty() {
            return new CellBuilder(part, subjectCode, option, type, units, true, fromPool);
        }

        Cell build() {
            return new Cell(part, subjectCode, option, type, requiredCount, onPaperCount, units, omitted, fromCluster,
                    List.copyOf(blockIds), fromPool);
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
