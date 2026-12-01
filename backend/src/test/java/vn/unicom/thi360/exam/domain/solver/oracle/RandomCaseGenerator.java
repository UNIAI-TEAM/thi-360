package vn.unicom.thi360.exam.domain.solver.oracle;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import vn.unicom.thi360.exam.domain.solver.AnswerTerm;
import vn.unicom.thi360.exam.domain.solver.CellQuota;
import vn.unicom.thi360.exam.domain.solver.CountingUnit;
import vn.unicom.thi360.exam.domain.solver.DimensionQuota;
import vn.unicom.thi360.exam.domain.solver.GroupQuota;
import vn.unicom.thi360.exam.domain.solver.MatrixQuota;
import vn.unicom.thi360.exam.domain.solver.PathCandidate;
import vn.unicom.thi360.exam.domain.solver.QuotaUnit;
import vn.unicom.thi360.exam.domain.solver.SectionOnPath;
import vn.unicom.thi360.exam.domain.solver.SolvePart;
import vn.unicom.thi360.exam.domain.solver.SubjectChoice;
import vn.unicom.thi360.exam.domain.solver.SubjectQuota;
import vn.unicom.thi360.exam.domain.solver.TopicCap;
import vn.unicom.thi360.exam.domain.solver.TopicCell;
import vn.unicom.thi360.exam.domain.solver.oracle.OracleCase.Category;

/**
 * Sinh ca ngẫu nhiên có hạt giống cho {@code PaperSolverOracleTest} (contract W-ORACLE):
 * ≥ 500 ca, trong đó ≥ 200 ca có chỉ tiêu cấp môn trải trên ≥ 2 nhóm và có chùm, ≥ 100 ca có
 * {@link SubjectChoice}. Mọi ca nằm trong miền duyệt vét cạn của {@link BruteForceOracle}
 * (≤ 4 nhóm, ≤ 3 môn, ≤ 12 ứng viên mỗi nhóm, chùm 2–3 câu con, choice 3 môn chọn 2).
 *
 * <p>Mỗi nhóm ca có nhánh "bất khả thi": cấm một giá trị đã khai chỉ tiêu khỏi toàn bộ nguồn, hoặc
 * cắt nguồn xuống dưới số câu cần, hoặc bắt hai nhóm tranh một ứng viên — để phân bố VALID/INVALID
 * của oracle không lệch hẳn.
 */
public final class RandomCaseGenerator {

    private static final String[] ANSWER_TYPES =
            {"SINGLE_CHOICE", "SHORT_ANSWER", "TRUE_FALSE", "MULTIPLE_CHOICE"};
    private static final String[] GRADES = {"G10", "G11", "G12"};
    private static final String[] DIFFICULTIES = {"NB", "TH", "VD"};
    /** Quy tắc chấm giả lập cho bộ lọc {@code expectedScoringRule} của nhóm (R2-17). */
    private static final String[] SCORING_RULES = {"ALL_OR_NOTHING", "PARTIAL_CREDIT", "PER_ITEM"};
    private static final String[] FORMATS = {"INTEGER", "DECIMAL", "FRACTION", "TEXT"};
    private static final String[] NODES = {"nA", "nB", "nC", "nD"};

    private final Random random;
    private int nextId;

    public RandomCaseGenerator(long seed) {
        this.random = new Random(seed);
    }

    /**
     * Sinh {@code count} ca: {@code minQuotaSets} ca đầu là {@link Category#SUBJECT_QUOTA_SETS},
     * {@code minChoice} ca tiếp theo là {@link Category#SUBJECT_CHOICE}, phần còn lại rải ngẫu
     * nhiên trên mọi nhóm.
     */
    public List<OracleCase> generate(int count, int minQuotaSets, int minChoice) {
        List<OracleCase> out = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            Category category;
            if (i < minQuotaSets) {
                category = Category.SUBJECT_QUOTA_SETS;
            } else if (i < minQuotaSets + minChoice) {
                category = Category.SUBJECT_CHOICE;
            } else {
                int r = random.nextInt(10);
                category = switch (r) {
                    case 0, 1 -> Category.BASIC_SINGLE;
                    case 2, 3 -> Category.SUBJECT_QUOTA;
                    case 4 -> Category.SETS;
                    case 5, 6 -> Category.SUBJECT_QUOTA_SETS;
                    case 7, 8 -> Category.SUBJECT_CHOICE;
                    default -> Category.SHARED_SOURCE;
                };
            }
            out.add(generate(category));
        }
        return out;
    }

    /** Sinh một ca của một nhóm. */
    public OracleCase generate(Category category) {
        return switch (category) {
            case BASIC_SINGLE -> basicSingle();
            case SUBJECT_QUOTA -> subjectQuota();
            case SETS -> sets();
            case SUBJECT_QUOTA_SETS -> subjectQuotaSets();
            case SUBJECT_CHOICE -> subjectChoice();
            case SHARED_SOURCE -> sharedSource();
            case TSA_RANGED_SET_TOTAL -> tsaRangedSetTotal();
            case TSA_ANSWER_TERMS -> tsaAnswerTerms();
            case TSA_TOPIC_MATRIX -> tsaTopicMatrix();
            case TSA_COMBINED -> tsaCombined();
        };
    }

    /**
     * Đường sinh riêng cho kiểm thử oracle TSA (≥ 2.000 ca, mỗi loại TSA ít nhất
     * {@code minPerCategory} ca), không đụng tới chuỗi ngẫu nhiên của {@link #generate(int, int, int)}.
     */
    public List<OracleCase> generateTsa(int count, int minPerCategory) {
        Category[] tsaCats = {
            Category.TSA_RANGED_SET_TOTAL,
            Category.TSA_ANSWER_TERMS,
            Category.TSA_TOPIC_MATRIX,
            Category.TSA_COMBINED
        };
        List<OracleCase> out = new ArrayList<>(count);
        for (Category cat : tsaCats) {
            for (int i = 0; i < minPerCategory && out.size() < count; i++) {
                out.add(generate(cat));
            }
        }
        int idx = 0;
        while (out.size() < count) {
            out.add(generate(tsaCats[idx % tsaCats.length]));
            idx++;
        }
        Collections.shuffle(out, random);
        return out;
    }

    // ------------------------------------------------------------ các nhóm ca

    /** 1–3 môn × 1 nhóm câu đơn, không chỉ tiêu cấp môn; nguồn đủ hoặc thiếu. */
    private OracleCase basicSingle() {
        int subjects = pickWeighted(new int[] {50, 35, 15}, 3);
        List<SectionOnPath> sections = new ArrayList<>();
        Map<GroupQuota, List<PathCandidate>> sources = new LinkedHashMap<>();
        int q = 0;
        for (int s = 0; s < subjects; s++) {
            int count = 1 + random.nextInt(3); // 1..3 câu
            GroupQuota group = filtered(GroupQuota.single("g-" + nextId + "-" + s, count));
            int poolSize = count + random.nextInt(6);
            List<PathCandidate> pool = new ArrayList<>();
            String answerType = pick(ANSWER_TYPES);
            for (int i = 0; i < poolSize; i++) {
                pool.add(standalone("q" + (q++), answerType));
            }
            if (random.nextInt(4) == 0) {
                // nguồn thiếu rõ ràng: còn ít hơn số câu cần
                int leave = Math.max(0, count - 1);
                while (pool.size() > leave) {
                    pool.remove(pool.size() - 1);
                }
            }
            sources.put(group, applyFilters(group, pool));
            sections.add(section("S" + s, count, SubjectQuota.NONE, List.of(group)));
        }
        return new OracleCase(nextId++, Category.BASIC_SINGLE,
                List.of(new SolvePart.Fixed("p1", sections)), sources);
    }

    /** Một môn có chỉ tiêu dạng trả lời hoặc lớp × độ khó, 1–2 nhóm câu đơn. */
    private OracleCase subjectQuota() {
        int count = 3 + random.nextInt(4); // 3..6 câu
        int groups = random.nextBoolean() ? 1 : 2;
        List<GroupQuota> groupList = new ArrayList<>();
        Map<GroupQuota, List<PathCandidate>> sources = new LinkedHashMap<>();
        int remaining = count;
        for (int g = 0; g < groups; g++) {
            int take = g == groups - 1 ? remaining : 1 + random.nextInt(Math.max(1, remaining - 1));
            remaining -= take;
            groupList.add(filtered(GroupQuota.single("g-" + nextId + "-" + g, take)));
        }
        SubjectQuota quota = randomSubjectQuota(count, false);
        String banned = random.nextInt(3) == 0 ? pickBannedValue(quota) : null;
        List<PathCandidate> pool = new ArrayList<>();
        for (int i = 0; i < count + 4; i++) {
            pool.add(candidateForQuota("p" + nextId + "-" + i, quota, banned));
        }
        for (int g = 0; g < groupList.size(); g++) {
            List<PathCandidate> src = new ArrayList<>(pool);
            if (g > 0 && random.nextBoolean()) {
                src.removeIf(c -> random.nextInt(4) == 0);
            }
            cap(src);
            sources.put(groupList.get(g), applyFilters(groupList.get(g), src));
        }
        SectionOnPath section = section("MATH", count, quota, groupList);
        return new OracleCase(nextId++, Category.SUBJECT_QUOTA,
                List.of(SolvePart.Fixed.of("p1", section)), sources);
    }

    /** Một môn gồm nhóm chùm (+ có thể một nhóm câu đơn), không chỉ tiêu cấp môn. */
    private OracleCase sets() {
        int setSize = 2 + random.nextInt(2);
        int setCount = 1 + random.nextInt(2);
        List<GroupQuota> groups = new ArrayList<>();
        Map<GroupQuota, List<PathCandidate>> sources = new LinkedHashMap<>();
        GroupQuota setGroup = filtered(GroupQuota.set("gs-" + nextId, setCount, setSize,
                random.nextInt(3) == 0 ? pick(ANSWER_TYPES) : null));
        groups.add(setGroup);
        int total = setCount * setSize;
        int singles = 0;
        if (random.nextBoolean()) {
            singles = 1 + random.nextInt(2);
            total += singles;
            groups.add(filtered(GroupQuota.single("g-" + nextId, singles)));
        }
        String childType = setGroup.childAnswerType();
        List<PathCandidate> pool = new ArrayList<>();
        boolean shortfall = random.nextInt(4) == 0;
        int n = shortfall ? Math.max(0, setCount - 1) : setCount + random.nextInt(4);
        for (int i = 0; i < n; i++) {
            pool.add(setCandidate("set" + nextId + "-" + i, setSize, childType));
        }
        if (random.nextInt(4) == 0 && !pool.isEmpty()) {
            // chùm không đúng kích thước/dạng con → không dùng được
            pool.add(setCandidate("bad" + nextId, setSize == 2 ? 3 : 2, null));
        }
        sources.put(setGroup, applyFilters(setGroup, pool));
        if (singles > 0) {
            List<PathCandidate> singles0 = new ArrayList<>();
            boolean singleShort = random.nextInt(4) == 0;
            int ns = singleShort ? Math.max(0, singles - 1) : singles + random.nextInt(3);
            for (int i = 0; i < ns; i++) {
                singles0.add(standalone("s" + nextId + "-" + i, pick(ANSWER_TYPES)));
            }
            sources.put(groups.get(1), applyFilters(groups.get(1), singles0));
        }
        return new OracleCase(nextId++, Category.SETS,
                List.of(SolvePart.Fixed.of("p1",
                        section("ENG", total, SubjectQuota.NONE, groups))), sources);
    }

    /**
     * Chỉ tiêu cấp môn (dạng trả lời và/hoặc lớp × độ khó, COUNT hoặc PERCENT) trải trên một
     * nhóm chùm + một nhóm câu đơn — trọng tâm của contract (≥ 200 ca).
     */
    private OracleCase subjectQuotaSets() {
        if (random.nextInt(4) == 0) {
            // hai mục cùng mã môn trên một đường (R2-3/R2-4): mỗi mục giữ chỉ tiêu, nhóm và
            // phần còn lại của riêng nó
            return repeatedSubjectSections();
        }
        int setSize = 2 + random.nextInt(2);
        int setCount = 1 + random.nextInt(2);
        int singles = 1 + random.nextInt(3);
        int total = setCount * setSize + singles;
        List<GroupQuota> groups = new ArrayList<>();
        Map<GroupQuota, List<PathCandidate>> sources = new LinkedHashMap<>();
        GroupQuota setGroup = filtered(GroupQuota.set("gs-" + nextId, setCount, setSize, null));
        GroupQuota singleGroup = filtered(random.nextInt(4) == 0
                ? GroupQuota.remainder("gr-" + nextId)
                : GroupQuota.single("g-" + nextId, singles));
        groups.add(setGroup);
        groups.add(singleGroup);
        boolean percent = random.nextInt(4) == 0;
        SubjectQuota quota = randomSubjectQuota(total, percent);
        String banned = random.nextInt(3) == 0 ? pickBannedValue(quota) : null;

        int usableSets = setCount + random.nextInt(3);
        List<PathCandidate> setPool = new ArrayList<>();
        for (int i = 0; i < usableSets; i++) {
            setPool.add(setCandidateForQuota("set" + nextId + "-" + i, setSize, quota, banned));
        }
        if (random.nextInt(3) == 0) {
            // một chùm lệch chỉ tiêu: lấy thì vượt chỉ tiêu môn
            setPool.add(setCandidate("bad" + nextId, setSize, null));
        }
        sources.put(setGroup, applyFilters(setGroup, setPool));

        List<PathCandidate> singlePool = new ArrayList<>();
        for (int i = 0; i < singles + random.nextInt(5); i++) {
            singlePool.add(candidateForQuota("q" + nextId + "-" + i, quota, banned));
        }
        cap(singlePool);
        sources.put(singleGroup, applyFilters(singleGroup, singlePool));
        return new OracleCase(nextId++, Category.SUBJECT_QUOTA_SETS,
                List.of(SolvePart.Fixed.of("p1", section("MATH", total, quota, groups))),
                sources);
    }

    /**
     * Hai {@link SectionOnPath} cùng {@code subjectCode} trên một đường: mục A có nhóm chùm
     * (+ nhóm câu đơn/phần còn lại), mục B một nhóm câu đơn; mỗi mục khai chỉ tiêu cấp môn và
     * nhận phần còn lại của riêng nó (R2-3, R2-4). Nguồn từng nhóm độc lập.
     */
    private OracleCase repeatedSubjectSections() {
        int setSize = 2 + random.nextInt(2);
        int singlesA = 1 + random.nextInt(3);
        int countA = setSize + singlesA; // mục A: 1 chùm + câu đơn
        int countB = 1 + random.nextInt(4);
        List<GroupQuota> groupsA = new ArrayList<>();
        List<GroupQuota> groupsB = new ArrayList<>();
        Map<GroupQuota, List<PathCandidate>> sources = new LinkedHashMap<>();
        GroupQuota setGroup = filtered(GroupQuota.set("gs-" + nextId, 1, setSize, null));
        GroupQuota gA = filtered(random.nextInt(3) == 0
                ? GroupQuota.remainder("gra-" + nextId)
                : GroupQuota.single("ga-" + nextId, singlesA));
        GroupQuota gB = filtered(random.nextInt(3) == 0
                ? GroupQuota.remainder("grb-" + nextId)
                : GroupQuota.single("gb-" + nextId, countB));
        groupsA.add(setGroup);
        groupsA.add(gA);
        groupsB.add(gB);
        SubjectQuota quotaA = randomSubjectQuota(countA, random.nextInt(3) == 0);
        SubjectQuota quotaB = randomSubjectQuota(countB, random.nextInt(3) == 0);
        String bannedA = random.nextInt(4) == 0 ? pickBannedValue(quotaA) : null;
        String bannedB = random.nextInt(5) == 0 ? pickBannedValue(quotaB) : null;

        List<PathCandidate> setPool = new ArrayList<>();
        for (int i = 0; i < 1 + random.nextInt(3); i++) {
            setPool.add(setCandidateForQuota("set" + nextId + "-" + i, setSize, quotaA, bannedA));
        }
        sources.put(setGroup, applyFilters(setGroup, setPool));
        List<PathCandidate> poolA = new ArrayList<>();
        for (int i = 0; i < singlesA + random.nextInt(4); i++) {
            poolA.add(candidateForQuota("qa" + nextId + "-" + i, quotaA, bannedA));
        }
        cap(poolA);
        sources.put(gA, applyFilters(gA, poolA));
        List<PathCandidate> poolB = new ArrayList<>();
        for (int i = 0; i < countB + random.nextInt(4); i++) {
            poolB.add(candidateForQuota("qb" + nextId + "-" + i, quotaB, bannedB));
        }
        cap(poolB);
        sources.put(gB, applyFilters(gB, poolB));
        return new OracleCase(nextId++, Category.SUBJECT_QUOTA_SETS,
                List.of(new SolvePart.Fixed("p1", List.of(
                        new SectionOnPath("MATH", "sec-" + nextId + "-a", countA, quotaA, groupsA),
                        new SectionOnPath("MATH", "sec-" + nextId + "-b", countB, quotaB,
                                groupsB)))),
                sources);
    }

    /**
     * {@code SUBJECT_CHOICE} 3 môn chọn 2 không gắn {@code choiceGroup} — null tính một nhóm
     * chung nên mỗi cách chọn có 2 phân bổ đối xứng (môn i nhận lo, môn kia nhận hi);
     * countsByPick bằng nhau hoặc lệch (3,2); các môn có nhóm câu đơn (đôi khi có chùm) và có
     * thể kèm chỉ tiêu cấp môn theo tỉ lệ. Khoảng 1/3 ca là dạng B10: 5 môn chọn 3 gắn
     * {@code choiceGroup} (NATURAL/SOCIAL) — phân bổ số câu theo nhóm, kể cả ca mọi môn cùng
     * một nhóm (3 phương án). Không bao giờ sinh ca trộn null với non-null (đầu vào vô nghĩa).
     */
    private OracleCase subjectChoice() {
        if (random.nextInt(3) == 0) {
            return choiceGroupChoice();
        }
        boolean uneven = random.nextInt(3) == 0;
        int needed = uneven ? 3 : 4;
        List<Integer> countsByPick = uneven ? List.of(3, 2) : List.of(4, 4);
        List<SectionOnPath> sections = new ArrayList<>();
        Map<GroupQuota, List<PathCandidate>> sources = new LinkedHashMap<>();
        for (int s = 0; s < 3; s++) {
            boolean hasSet = random.nextInt(4) == 0;
            List<GroupQuota> groups = new ArrayList<>();
            SubjectQuota quota = SubjectQuota.NONE;
            if (random.nextInt(4) == 0) {
                quota = randomSubjectQuota(needed, true);
            }
            String banned = random.nextInt(5) == 0 ? pickBannedValue(quota) : null;
            if (hasSet) {
                GroupQuota sg = filtered(GroupQuota.set("gs-" + nextId + "-" + s, 1, 2, null));
                GroupQuota rg = filtered(GroupQuota.remainder("gr-" + nextId + "-" + s));
                groups.add(sg);
                groups.add(rg);
                List<PathCandidate> setPool = new ArrayList<>();
                for (int i = 0; i < 2 + random.nextInt(2); i++) {
                    setPool.add(setCandidateForQuota("set" + nextId + "-" + s + "-" + i, 2,
                            quota, banned));
                }
                sources.put(sg, applyFilters(sg, setPool));
                List<PathCandidate> pool = new ArrayList<>();
                int shortfall = random.nextInt(4) == 0 ? 1 + random.nextInt(2) : 0;
                for (int i = 0; i < needed - 2 - shortfall + 3; i++) {
                    pool.add(candidateForQuota("q" + nextId + "-" + s + "-" + i, quota, banned));
                }
                cap(pool);
                sources.put(rg, applyFilters(rg, pool));
            } else {
                GroupQuota g = filtered(GroupQuota.remainder("g-" + nextId + "-" + s));
                groups.add(g);
                List<PathCandidate> pool = new ArrayList<>();
                int shortfall = random.nextInt(4) == 0 ? 1 + random.nextInt(2) : 0;
                for (int i = 0; i < needed - shortfall + 2; i++) {
                    pool.add(candidateForQuota("q" + nextId + "-" + s + "-" + i, quota, banned));
                }
                cap(pool);
                sources.put(g, applyFilters(g, pool));
            }
            sections.add(new SectionOnPath("CS" + s, "sec-cs" + s, null, quota, groups));
        }
        SubjectChoice choice = new SubjectChoice("opt-sc", sections, 2, countsByPick);
        List<SolvePart> parts = List.of(SolvePart.Choice.of("p1", List.of(choice)));
        return new OracleCase(nextId++, Category.SUBJECT_CHOICE, parts, sources);
    }

    /**
     * Dạng B10 của {@code SUBJECT_CHOICE}: 5 môn chọn 3, mỗi môn gắn {@code choiceGroup}
     * NATURAL hoặc SOCIAL, {@code countsByPick} = [hi, hi, lo] — số câu quyết bởi nhóm có
     * nhiều môn được chọn hơn; mọi môn cùng nhóm sinh 3 phương án đối xứng (đúng một môn lo).
     * Nhóm câu đơn "lấy phần còn lại"; nguồn đủ cho hi hoặc thiếu có chủ đích.
     */
    private OracleCase choiceGroupChoice() {
        int hi = 3 + random.nextInt(2); // 3..4
        int lo = 2;
        List<SectionOnPath> sections = new ArrayList<>();
        Map<GroupQuota, List<PathCandidate>> sources = new LinkedHashMap<>();
        // ~25% ca: mọi môn NATURAL (tối đa đối xứng); còn lại gắn ngẫu nhiên hai nhóm
        boolean allSame = random.nextInt(4) == 0;
        for (int s = 0; s < 5; s++) {
            String cg = allSame ? "NATURAL" : (random.nextBoolean() ? "NATURAL" : "SOCIAL");
            GroupQuota g = filtered(GroupQuota.remainder("g-cg" + nextId + "-" + s));
            List<PathCandidate> pool = new ArrayList<>();
            int shortfall = random.nextInt(4) == 0 ? 1 + random.nextInt(2) : 0;
            for (int i = 0; i < hi - shortfall + 2; i++) {
                pool.add(standalone("cq" + nextId + "-" + s + "-" + i,
                        pick(ANSWER_TYPES)));
            }
            cap(pool);
            sources.put(g, applyFilters(g, pool));
            sections.add(new SectionOnPath("CG" + s, "sec-cg" + s, null, SubjectQuota.NONE,
                    List.of(g), cg));
        }
        SubjectChoice choice = new SubjectChoice("opt-cg", sections, 3,
                List.of(hi, hi, lo));
        List<SolvePart> parts = List.of(SolvePart.Choice.of("p1", List.of(choice)));
        return new OracleCase(nextId++, Category.SUBJECT_CHOICE, parts, sources);
    }

    /** Hai nhóm câu đơn tranh nhau cùng một nhóm ứng viên — tính duy nhất trên đường. */
    private OracleCase sharedSource() {
        int countA = 1 + random.nextInt(2);
        int countB = 1 + random.nextInt(2);
        GroupQuota a = filtered(GroupQuota.single("ga-" + nextId, countA));
        GroupQuota b = filtered(GroupQuota.single("gb-" + nextId, countB));
        boolean starve = random.nextInt(3) == 0; // ~1/3 ca: tổng nguồn < tổng câu cần
        int poolSize = starve ? Math.max(1, countA + countB - 1) : countA + countB + 1;
        List<PathCandidate> shared = new ArrayList<>();
        for (int i = 0; i < poolSize; i++) {
            shared.add(standalone("sh" + nextId + "-" + i, pick(ANSWER_TYPES)));
        }
        List<PathCandidate> srcA = new ArrayList<>(shared);
        List<PathCandidate> srcB = new ArrayList<>(shared);
        if (random.nextBoolean() && srcA.size() > 1) {
            srcA.remove(0);
        }
        if (random.nextBoolean() && srcB.size() > 1) {
            srcB.remove(srcB.size() - 1);
        }
        Map<GroupQuota, List<PathCandidate>> sources = new LinkedHashMap<>();
        sources.put(a, applyFilters(a, srcA));
        sources.put(b, applyFilters(b, srcB));
        SectionOnPath section = section("PHY", countA + countB, SubjectQuota.NONE,
                List.of(a, b));
        return new OracleCase(nextId++, Category.SHARED_SOURCE,
                List.of(SolvePart.Fixed.of("p1", section)), sources);
    }

    // ------------------------------------------------------------ bộ phận sinh

    private SectionOnPath section(String subject, int count, SubjectQuota quota,
            List<GroupQuota> groups) {
        return new SectionOnPath(subject, "sec-" + subject + "-" + nextId, count, quota, groups);
    }

    /**
     * Đôi khi gắn {@code expectedScoringRule} và/hoặc {@code requiredPointsPerUnit} cho nhóm
     * (R2-17): ~1/4 ca mỗi loại, độc lập — cùng {@link #applyFilters} bên dưới sinh nguồn có cả
     * ứng viên hợp lệ lẫn vi phạm.
     */
    private GroupQuota filtered(GroupQuota group) {
        String rule = random.nextInt(4) == 0 ? SCORING_RULES[random.nextInt(3)] : null;
        BigDecimal points = random.nextInt(4) == 0 ? BigDecimal.valueOf(2) : null;
        if (rule == null && points == null) {
            return group;
        }
        return new GroupQuota(group.groupId(), group.kind(), group.questionCount(),
                group.answerType(), group.setCount(), group.setSize(), group.childAnswerType(),
                group.matrix(), group.competencies(), group.mapidGroups(), points, rule,
                group.slotParent(), group.topicQuotas(), group.setRange());
    }

    /**
     * Nguồn của nhóm có bộ lọc quy tắc chấm/điểm: ~70% ứng viên hợp lệ, ~30% vi phạm (sai quy
     * tắc, thiếu hoặc sai điểm) — nhóm không lọc thì giữ nguyên nguồn.
     */
    private List<PathCandidate> applyFilters(GroupQuota group, List<PathCandidate> pool) {
        if (group.expectedScoringRule() == null && group.requiredPointsPerUnit() == null) {
            return pool;
        }
        List<PathCandidate> out = new ArrayList<>(pool.size());
        for (PathCandidate c : pool) {
            out.add(random.nextInt(10) < 7 ? comply(c, group) : violating(c, group));
        }
        return out;
    }

    private PathCandidate comply(PathCandidate c, GroupQuota group) {
        String rule = group.expectedScoringRule() != null ? group.expectedScoringRule()
                : c.scoringRule();
        BigDecimal points = group.requiredPointsPerUnit() != null ? group.requiredPointsPerUnit()
                : BigDecimal.ONE;
        return new PathCandidate(c.questionId(), c.versionNo(), c.setId(), rule,
                unitsWithPoints(c, points));
    }

    private PathCandidate violating(PathCandidate c, GroupQuota group) {
        String rule = c.scoringRule();
        if (group.expectedScoringRule() != null) {
            // sai quy tắc chấm: một quy tắc khác hoặc không khai
            rule = random.nextBoolean() ? null
                    : SCORING_RULES[(random.nextInt(2) + 1
                            + java.util.Arrays.asList(SCORING_RULES)
                                    .indexOf(group.expectedScoringRule()))
                            % SCORING_RULES.length];
        }
        BigDecimal points = c.units().isEmpty() ? null : c.units().get(0).points();
        if (group.requiredPointsPerUnit() != null) {
            // thiếu điểm hoặc sai điểm yêu cầu
            points = random.nextBoolean() ? null
                    : group.requiredPointsPerUnit().add(BigDecimal.ONE);
        }
        return new PathCandidate(c.questionId(), c.versionNo(), c.setId(), rule,
                unitsWithPoints(c, points));
    }

    private List<CountingUnit> unitsWithPoints(PathCandidate c, BigDecimal points) {
        List<CountingUnit> out = new ArrayList<>(c.units().size());
        for (CountingUnit u : c.units()) {
            out.add(new CountingUnit(u.childId(), u.answerType(), u.gradeCode(),
                    u.difficultyCode(), u.mapidIds(), u.competencyCodes(), points,
                    u.quotaAnswerType(), u.answerFormat(), u.ownGradeCode(),
                    u.ownDifficultyCode()));
        }
        return out;
    }

    private PathCandidate standalone(String id, String answerType) {
        return new PathCandidate(id, 1, null, null,
                List.of(new CountingUnit(null, answerType, pick(GRADES), pick(DIFFICULTIES),
                        List.of(), List.of(), BigDecimal.ONE)));
    }

    private PathCandidate setCandidate(String setId, int size, String childType) {
        List<CountingUnit> units = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            units.add(new CountingUnit(setId + "-c" + i,
                    childType != null ? childType : pick(ANSWER_TYPES), pick(GRADES),
                    pick(DIFFICULTIES), List.of(), List.of(), BigDecimal.ONE));
        }
        return new PathCandidate(setId, 1, setId, null, units);
    }

    /**
     * Chỉ tiêu cấp môn ngẫu nhiên: dạng trả lời và/hoặc ma trận lớp × độ khó (COUNT/PERCENT).
     * Ma trận ~1/4 ca là {@link MatrixQuota.Combined} (ô rời), còn lại {@code Separate} — để
     * validator và oracle đều phải đếm đúng ô Combined (R3-3).
     */
    private SubjectQuota randomSubjectQuota(int total, boolean percent) {
        QuotaUnit unit = percent ? QuotaUnit.PERCENT : QuotaUnit.COUNT;
        SubjectQuota.AnswerQuotas answerQuotas = null;
        MatrixQuota matrix = null;
        if (random.nextBoolean()) {
            String major = pick(ANSWER_TYPES);
            String minor = pick(ANSWER_TYPES);
            while (minor.equals(major)) {
                minor = pick(ANSWER_TYPES);
            }
            int small = 1 + random.nextInt(Math.max(1, total / 3));
            List<DimensionQuota> items = percent
                    ? List.of(new DimensionQuota(major, (total - small) * 100 / total),
                            new DimensionQuota(minor, small * 100 / total))
                    : List.of(new DimensionQuota(major, total - small),
                            new DimensionQuota(minor, small));
            answerQuotas = new SubjectQuota.AnswerQuotas(items, unit);
        }
        if (random.nextBoolean()) {
            if (random.nextInt(4) == 0) {
                matrix = new MatrixQuota.Combined(assignCells(total, unit), unit);
            } else {
                List<DimensionQuota> grades = split(total, 2, unit);
                List<DimensionQuota> diffs = split(total, 2 + random.nextInt(2), unit);
                matrix = new MatrixQuota.Separate(
                        assignCodes(grades, GRADES), assignCodes(diffs, DIFFICULTIES), unit);
            }
        }
        if (answerQuotas == null && matrix == null) {
            answerQuotas = new SubjectQuota.AnswerQuotas(
                    List.of(new DimensionQuota(ANSWER_TYPES[0], percent ? 100 : total)), unit);
        }
        return new SubjectQuota(answerQuotas, matrix);
    }

    /** Chia {@code total} vào 2–3 ô Combined khác nhau (lớp i, độ khó i) — suy từ spec B9. */
    private List<CellQuota> assignCells(int total, QuotaUnit unit) {
        int parts = 2 + random.nextInt(2);
        List<CellQuota> out = new ArrayList<>(parts);
        int left = total;
        for (int i = 0; i < parts; i++) {
            int v = i == parts - 1 ? left : Math.max(0, random.nextInt(left + 1));
            left -= v;
            int quota = unit == QuotaUnit.PERCENT ? v * 100 / total : v;
            out.add(new CellQuota(GRADES[i % GRADES.length], DIFFICULTIES[i % DIFFICULTIES.length],
                    quota));
        }
        return out;
    }

    private List<DimensionQuota> split(int total, int parts, QuotaUnit unit) {
        List<DimensionQuota> out = new ArrayList<>(parts);
        int left = total;
        for (int i = 0; i < parts; i++) {
            int v = i == parts - 1 ? left : Math.max(0, random.nextInt(left + 1));
            left -= v;
            out.add(new DimensionQuota("_" + i, unit == QuotaUnit.PERCENT ? v * 100 / total : v));
        }
        return out;
    }

    private List<DimensionQuota> assignCodes(List<DimensionQuota> quotas, String[] codes) {
        List<DimensionQuota> out = new ArrayList<>(quotas.size());
        for (int i = 0; i < quotas.size(); i++) {
            out.add(new DimensionQuota(codes[i % codes.length], quotas.get(i).quota()));
        }
        return out;
    }

    /**
     * Một giá trị đã khai chỉ tiêu của môn để cấm khỏi toàn bộ nguồn (ca bất khả thi):
     * một dạng trả lời, một khối lớp hay một độ khó đã khai.
     */
    private String pickBannedValue(SubjectQuota quota) {
        List<String> declared = new ArrayList<>();
        if (quota.answerQuotas() != null) {
            quota.answerQuotas().items().forEach(d -> declared.add(d.code()));
        }
        if (quota.matrix() instanceof MatrixQuota.Separate s) {
            s.grades().forEach(d -> declared.add(d.code()));
            s.difficulties().forEach(d -> declared.add(d.code()));
        } else if (quota.matrix() instanceof MatrixQuota.Combined c) {
            c.cells().forEach(cell -> declared.add(cell.gradeCode()));
        }
        if (declared.isEmpty()) {
            return null;
        }
        return declared.get(random.nextInt(declared.size()));
    }

    /**
     * Ứng viên có phân loại lấy từ đúng miền chỉ tiêu đã khai để ca khả thi có thật;
     * {@code banned} là một giá trị bị cấm hoàn toàn khỏi nguồn (khiến chỉ tiêu không đạt được).
     */
    private PathCandidate candidateForQuota(String id, SubjectQuota quota, String banned) {
        String type = pick(ANSWER_TYPES);
        if (quota.answerQuotas() != null && random.nextInt(4) > 0) {
            List<String> items = quota.answerQuotas().items().stream()
                    .map(DimensionQuota::code).filter(t -> !t.equals(banned)).toList();
            if (!items.isEmpty()) {
                type = items.get(random.nextInt(items.size()));
            }
        }
        if (type.equals(banned)) {
            type = otherValue(banned, ANSWER_TYPES);
        }
        String grade = pick(GRADES);
        String diff = pick(DIFFICULTIES);
        if (quota.matrix() instanceof MatrixQuota.Separate s) {
            if (!s.grades().isEmpty() && random.nextInt(4) > 0) {
                List<String> gs = s.grades().stream().map(DimensionQuota::code)
                        .filter(v -> !v.equals(banned)).toList();
                if (!gs.isEmpty()) {
                    grade = gs.get(random.nextInt(gs.size()));
                }
            }
            if (!s.difficulties().isEmpty() && random.nextInt(4) > 0) {
                List<String> ds = s.difficulties().stream().map(DimensionQuota::code)
                        .filter(v -> !v.equals(banned)).toList();
                if (!ds.isEmpty()) {
                    diff = ds.get(random.nextInt(ds.size()));
                }
            }
        } else if (quota.matrix() instanceof MatrixQuota.Combined c && !c.cells().isEmpty()
                && random.nextInt(4) > 0) {
            List<CellQuota> cells = c.cells().stream()
                    .filter(cell -> !cell.gradeCode().equals(banned)
                            && !cell.difficultyCode().equals(banned))
                    .toList();
            if (!cells.isEmpty()) {
                CellQuota cell = cells.get(random.nextInt(cells.size()));
                grade = cell.gradeCode();
                diff = cell.difficultyCode();
            }
        }
        if (grade.equals(banned)) {
            grade = otherValue(banned, GRADES);
        }
        if (diff.equals(banned)) {
            diff = otherValue(banned, DIFFICULTIES);
        }
        return new PathCandidate(id, 1, null, null,
                List.of(new CountingUnit(null, type, grade, diff, List.of(), List.of(),
                        BigDecimal.ONE)));
    }

    private PathCandidate setCandidateForQuota(String setId, int size, SubjectQuota quota,
            String banned) {
        List<CountingUnit> units = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            PathCandidate c = candidateForQuota(setId + "-q" + i, quota, banned);
            CountingUnit u = c.units().get(0);
            units.add(new CountingUnit(setId + "-c" + i, u.answerType(), u.gradeCode(),
                    u.difficultyCode(), List.of(), List.of(), u.points()));
        }
        return new PathCandidate(setId, 1, setId, null, units);
    }

    private String otherValue(String banned, String[] pool) {
        for (String v : pool) {
            if (!v.equals(banned)) {
                return v;
            }
        }
        return pool[0];
    }

    // ------------------------------------------------------------ các nhóm ca TSA

    private OracleCase tsaRangedSetTotal() {
        int id = nextId++;
        int minSets = 1 + random.nextInt(2);
        int maxSets = minSets + random.nextInt(2);
        int minSize = 2 + random.nextInt(2);
        int maxSize = minSize + 1;
        int totalRanged = minSets * minSize + random.nextInt(Math.max(1,
                maxSets * maxSize - minSets * minSize + 1));
        if (totalRanged > maxSets * maxSize) {
            totalRanged = maxSets * maxSize;
        }
        String childType = random.nextInt(4) == 0 ? pick(ANSWER_TYPES) : null;
        GroupQuota ranged = GroupQuota.rangedSet("rg-" + id, totalRanged,
                new GroupQuota.SetRange(minSets, maxSets, minSize, maxSize), childType);
        List<GroupQuota> groups = new ArrayList<>();
        groups.add(ranged);
        Map<GroupQuota, List<PathCandidate>> sources = new LinkedHashMap<>();

        boolean withSecondGroup = random.nextBoolean();
        int extraUnits = 0;
        int extraMinSets = 0;
        int extraMaxSets = 0;
        GroupQuota secondGroup = null;
        if (withSecondGroup) {
            int kindPick = random.nextInt(3);
            if (kindPick == 0) {
                extraMinSets = 1;
                extraMaxSets = 1;
                int sSize = 2;
                extraUnits = sSize;
                secondGroup = GroupQuota.set("sg-" + id, 1, sSize, null);
            } else if (kindPick == 1) {
                extraUnits = 2 + random.nextInt(2); // 2..3 (1..2 chùm)
                extraMinSets = 1;
                extraMaxSets = extraUnits;
                secondGroup = new GroupQuota("sg-" + id, GroupQuota.GroupKind.FLEXIBLE_SET,
                        extraUnits, null, null, null, null, null, List.of(), List.of(),
                        null, null);
            } else {
                extraUnits = 1 + random.nextInt(2);
                secondGroup = random.nextBoolean()
                        ? GroupQuota.single("sg-" + id, extraUnits)
                        : GroupQuota.remainder("sg-" + id);
            }
            groups.add(secondGroup);
        }

        int total = totalRanged + extraUnits;
        SectionOnPath.SetTotal setTotal = null;
        if (random.nextInt(4) != 0) {
            int stMin = Math.max(0, minSets + extraMinSets - random.nextInt(2));
            int stMax = maxSets + extraMaxSets - (random.nextInt(3) == 0 ? 1 : 0);
            if (stMax < stMin) {
                stMax = stMin;
            }
            setTotal = new SectionOnPath.SetTotal(stMin, stMax);
        }

        boolean tryValid = random.nextInt(10) < 6;
        List<PathCandidate> rangedPool = new ArrayList<>();
        if (tryValid) {
            int k = minSets + random.nextInt(maxSets - minSets + 1);
            int[] sizes = partitionIntoRange(totalRanged, k, minSize, maxSize);
            if (sizes != null) {
                for (int i = 0; i < sizes.length; i++) {
                    rangedPool.add(tsaSetCandidate("rs" + id + "-" + i, sizes[i], childType,
                            false, false));
                }
            }
        }
        int noise = 3 + random.nextInt(4);
        for (int i = 0; i < noise; i++) {
            int sz = (minSize - 1) + random.nextInt(maxSize - minSize + 3);
            if (sz < 1) {
                sz = 1;
            }
            rangedPool.add(tsaSetCandidate("rn" + id + "-" + i, sz,
                    random.nextInt(4) == 0 ? pick(ANSWER_TYPES) : childType, false, false));
        }
        if (!tryValid && rangedPool.size() > 2 && random.nextBoolean()) {
            rangedPool = new ArrayList<>(rangedPool.subList(0, rangedPool.size() - 1));
        }
        Collections.shuffle(rangedPool, random);
        capSmall(rangedPool, 10);
        sources.put(ranged, rangedPool);

        if (secondGroup != null) {
            List<PathCandidate> p2 = new ArrayList<>();
            if (secondGroup.kind() == GroupQuota.GroupKind.SET) {
                int count = tryValid ? 1 + random.nextInt(2) : random.nextInt(2);
                for (int i = 0; i < count; i++) {
                    p2.add(tsaSetCandidate("s2-" + id + "-" + i, 2, null, false, false));
                }
                if (random.nextBoolean() && !rangedPool.isEmpty()) {
                    p2.add(rangedPool.get(0));
                }
            } else if (secondGroup.kind() == GroupQuota.GroupKind.FLEXIBLE_SET) {
                int count = tryValid ? 2 : random.nextInt(2);
                for (int i = 0; i < count; i++) {
                    int sz = i == 0 ? extraUnits : 1 + random.nextInt(2);
                    p2.add(tsaSetCandidate("s2-" + id + "-" + i, sz, null, false, false));
                }
                if (tryValid) {
                    p2.add(tsaSetCandidate("s2-" + id + "-alt", 1, null, false, false));
                }
                if (random.nextBoolean() && !rangedPool.isEmpty()) {
                    p2.add(rangedPool.get(0));
                }
            } else {
                int count = tryValid ? extraUnits + 2 : Math.max(0, extraUnits - random.nextInt(2));
                for (int i = 0; i < count; i++) {
                    p2.add(tsaStandalone("q2-" + id + "-" + i, pick(ANSWER_TYPES), null,
                            pick(GRADES), pick(DIFFICULTIES), null, null, List.of(), null));
                }
            }
            capSmall(p2, 10);
            sources.put(secondGroup, p2);
        }

        SectionOnPath sec = new SectionOnPath("PHYS", "sec-" + id, total, SubjectQuota.NONE,
                groups, null, setTotal);
        return new OracleCase(id, Category.TSA_RANGED_SET_TOTAL,
                List.of(SolvePart.Fixed.of("p1", sec)), sources);
    }

    private OracleCase tsaAnswerTerms() {
        int id = nextId++;
        int total = 4 + random.nextInt(3); // 4..6
        boolean hasSet = random.nextBoolean();
        List<GroupQuota> groups = new ArrayList<>();
        Map<GroupQuota, List<PathCandidate>> sources = new LinkedHashMap<>();
        int singles = total;
        if (hasSet) {
            int setSize = 2 + random.nextInt(2);
            singles = total - setSize;
            groups.add(GroupQuota.set("as-" + id, 1, setSize, null));
        }
        if (singles > 0) {
            groups.add(random.nextBoolean()
                    ? GroupQuota.single("ag-" + id, singles)
                    : GroupQuota.remainder("ag-" + id));
        }

        // Các mã dạng phân biệt nhau để tương thích cả constructor trước và sau khi nới luật trùng
        List<DimensionQuota> items = new ArrayList<>();
        List<AnswerTerm> terms = new ArrayList<>();
        int exactQuota = 1 + random.nextInt(2);
        Set<String> exactFmt = random.nextBoolean() ? Set.of("INTEGER") : Set.of();
        items.add(new DimensionQuota("SINGLE_CHOICE", exactQuota));
        terms.add(new AnswerTerm(exactFmt, false));

        int minSa = random.nextInt(4) == 0 ? 0 : 1 + random.nextInt(2);
        Set<String> saFormats = random.nextBoolean()
                ? Set.of("INTEGER", "DECIMAL", "FRACTION")
                : Set.of("DECIMAL", "FRACTION");
        // một phần tư số ca là danh sách toàn "Đúng" có tập định dạng (REST = 0, tổng phải bằng số câu)
        boolean allExact = random.nextInt(4) == 0;
        items.add(new DimensionQuota("SHORT_ANSWER", minSa));
        terms.add(new AnswerTerm(saFormats, !allExact));

        boolean withSecondExact = random.nextBoolean() && total - exactQuota >= 2;
        if (withSecondExact) {
            items.add(new DimensionQuota("TRUE_FALSE", 1));
            terms.add(new AnswerTerm(Set.of(), false));
        }
        SubjectQuota.AnswerQuotas aq = new SubjectQuota.AnswerQuotas(items, QuotaUnit.COUNT, terms);
        SubjectQuota quota = new SubjectQuota(aq, null);

        boolean tryValid = random.nextInt(10) < 6;
        boolean omitFormatInPool = !tryValid && random.nextBoolean();
        boolean useQuestionSetAlias = random.nextInt(4) == 0;
        for (GroupQuota g : groups) {
            List<PathCandidate> pool = new ArrayList<>();
            int poolCount = g.kind() == GroupQuota.GroupKind.SET ? 4 : singles + 4;
            for (int i = 0; i < poolCount; i++) {
                if (g.kind() == GroupQuota.GroupKind.SET) {
                    int sz = g.setSize();
                    List<CountingUnit> cu = new ArrayList<>(sz);
                    for (int k = 0; k < sz; k++) {
                        cu.add(randomAnswerUnit(id + "-s" + i + "-c" + k, omitFormatInPool,
                                useQuestionSetAlias, true));
                    }
                    pool.add(new PathCandidate("aset-" + id + "-" + i, 1, "aset-" + id + "-" + i,
                            null, cu));
                } else {
                    CountingUnit u = randomAnswerUnit(null, omitFormatInPool,
                            useQuestionSetAlias && i == 0, false);
                    pool.add(new PathCandidate("aq-" + id + "-" + i, 1, null, null, List.of(u)));
                }
            }
            if (tryValid) {
                ensureValidAnswerSupply(g, pool, aq, total, singles, exactQuota, minSa,
                        withSecondExact);
            }
            Collections.shuffle(pool, random);
            capSmall(pool, 10);
            sources.put(g, pool);
        }

        SectionOnPath sec = new SectionOnPath("MATH", "sec-" + id, total, quota, groups);
        return new OracleCase(id, Category.TSA_ANSWER_TERMS,
                List.of(SolvePart.Fixed.of("p1", sec)), sources);
    }

    private OracleCase tsaTopicMatrix() {
        int id = nextId++;
        int total = 4 + random.nextInt(3); // 4..6
        boolean withSet = random.nextBoolean();
        List<GroupQuota> groups = new ArrayList<>();
        if (withSet) {
            groups.add(GroupQuota.set("ts-" + id, 1, 2, null));
            groups.add(GroupQuota.single("tg-" + id, total - 2));
        } else {
            groups.add(GroupQuota.single("tg-" + id, total));
        }

        int cellCount = 2 + random.nextInt(3); // 2..4 ô
        List<TopicCell> cells = new ArrayList<>();
        int assignedMin = 0;
        for (int c = 0; c < cellCount; c++) {
            int min = (c == cellCount - 1 && random.nextInt(4) == 0) ? 0
                    : Math.min(2, Math.max(0, total - assignedMin - (cellCount - 1 - c)));
            if (min == 0 && c < 2) {
                min = 1;
            }
            assignedMin += min;
            Set<String> rowNodes = c == 0 ? Set.of("nA", "nB")
                    : (c == 1 ? Set.of("nB", "nC") : Set.of("nC", "nD"));
            String g = GRADES[c % 2];
            String d = DIFFICULTIES[c % 3];
            cells.add(new TopicCell("row" + c, rowNodes, g, d, min));
        }
        SubjectQuota quota = new SubjectQuota(null, null, List.of(), List.of(), List.of(), false,
                cells);

        boolean tryValid = random.nextInt(10) < 6;
        boolean breakOwnDiff = !tryValid && random.nextBoolean();
        Map<GroupQuota, List<PathCandidate>> sources = new LinkedHashMap<>();
        int seq = 0;
        List<CountingUnit> seedUnits = new ArrayList<>();
        for (TopicCell cell : cells) {
            for (int k = 0; k < cell.min(); k++) {
                String node = cell.nodeIds().iterator().next();
                String ownG = cell.gradeCode();
                String ownD = breakOwnDiff && seq == 0 ? null : cell.difficultyCode();
                String inhD = breakOwnDiff && seq == 0 ? cell.difficultyCode()
                        : otherValue(cell.difficultyCode(), DIFFICULTIES);
                seedUnits.add(new CountingUnit(null, "SINGLE_CHOICE",
                        otherValue(ownG, GRADES), inhD, List.of(node), List.of(),
                        BigDecimal.ONE, null, null, ownG, ownD));
                seq++;
            }
        }
        while (seedUnits.size() < total) {
            seedUnits.add(tsaStandalone("pad", "SINGLE_CHOICE", null, pick(GRADES),
                    pick(DIFFICULTIES), pick(GRADES), pick(DIFFICULTIES),
                    List.of(pick(NODES)), null).units().get(0));
        }

        int cursor = 0;
        for (GroupQuota g : groups) {
            List<PathCandidate> pool = new ArrayList<>();
            if (g.kind() == GroupQuota.GroupKind.SET) {
                if (tryValid) {
                    CountingUnit u0 = seedUnits.get(cursor++);
                    CountingUnit u1 = seedUnits.get(cursor++);
                    pool.add(new PathCandidate("ts-" + id + "-seed", 1, "ts-" + id + "-seed", null,
                            List.of(withChildId(u0, "ts-c0-" + id),
                                    withChildId(u1, "ts-c1-" + id))));
                }
                for (int i = 0; i < 4; i++) {
                    pool.add(tsaSetCandidate("tn-" + id + "-" + i, 2, null, true, false));
                }
            } else {
                int needed = g.questionCount();
                if (tryValid || breakOwnDiff) {
                    for (int i = 0; i < needed && cursor < seedUnits.size(); i++) {
                        CountingUnit u = seedUnits.get(cursor++);
                        pool.add(new PathCandidate("tq-" + id + "-seed-" + i, 1, null, null,
                                List.of(u)));
                    }
                }
                for (int i = 0; i < 4; i++) {
                    String og = random.nextInt(4) == 0 ? null : pick(GRADES);
                    String od = random.nextInt(4) == 0 ? null : pick(DIFFICULTIES);
                    pool.add(tsaStandalone("tq-" + id + "-" + i, "SINGLE_CHOICE", null,
                            pick(GRADES), pick(DIFFICULTIES), og, od, List.of(pick(NODES)), null));
                }
            }
            Collections.shuffle(pool, random);
            capSmall(pool, 10);
            sources.put(g, pool);
        }

        SectionOnPath sec = new SectionOnPath("BIO", "sec-" + id, total, quota, groups);
        return new OracleCase(id, Category.TSA_TOPIC_MATRIX,
                List.of(SolvePart.Fixed.of("p1", sec)), sources);
    }

    private OracleCase tsaCombined() {
        int id = nextId++;
        int minSets = 2;
        int maxSets = 2;
        int minSize = 2;
        int maxSize = 3;
        int rangedTotal = 4 + random.nextInt(2); // 4..5 (hai chùm: 2+2 hoặc 2+3)
        boolean withSingle = random.nextBoolean();
        int singleCount = withSingle ? 1 + random.nextInt(2) : 0;
        int total = rangedTotal + singleCount;

        GroupQuota ranged = GroupQuota.rangedSet("cg-r-" + id, rangedTotal,
                new GroupQuota.SetRange(minSets, maxSets, minSize, maxSize), null);
        List<GroupQuota> groups = new ArrayList<>();
        groups.add(ranged);
        GroupQuota single = null;
        if (withSingle) {
            single = GroupQuota.single("cg-s-" + id, singleCount);
            groups.add(single);
        }

        SectionOnPath.SetTotal setTotal = random.nextBoolean()
                ? new SectionOnPath.SetTotal(2, 2)
                : new SectionOnPath.SetTotal(1, 2);

        List<DimensionQuota> aqItems = List.of(
                new DimensionQuota("SINGLE_CHOICE", 1),
                new DimensionQuota("SHORT_ANSWER", 1));
        List<AnswerTerm> aqTerms = List.of(
                new AnswerTerm(Set.of(), false),
                new AnswerTerm(Set.of("INTEGER", "DECIMAL"), true));
        SubjectQuota.AnswerQuotas aq = new SubjectQuota.AnswerQuotas(aqItems, QuotaUnit.COUNT,
                aqTerms);

        // Cấy sẵn nghiệm mẫu gồm `total` đơn vị phân loại đầy đủ để ma trận khớp tổng
        List<CountingUnit> seed = new ArrayList<>(total);
        for (int i = 0; i < total; i++) {
            String at = i == 0 ? "SINGLE_CHOICE" : (i == 1 ? "SHORT_ANSWER" : "TRUE_FALSE");
            String fmt = "SHORT_ANSWER".equals(at) ? "INTEGER" : null;
            String g = i % 2 == 0 ? "G10" : "G11";
            String d = i % 3 == 0 ? "NB" : (i % 3 == 1 ? "TH" : "VD");
            List<String> nodes = i == 0 ? List.of("nA") : (i == 1 ? List.of("nB") : List.of("nC"));
            seed.add(new CountingUnit(null, at, g, d, nodes, List.of(), BigDecimal.ONE, at, fmt,
                    g, d));
        }

        MatrixQuota matrix;
        if (random.nextInt(4) == 0) {
            Map<String, Integer> cellCounts = new LinkedHashMap<>();
            for (CountingUnit u : seed) {
                cellCounts.merge(u.gradeCode() + "|" + u.difficultyCode(), 1, Integer::sum);
            }
            List<CellQuota> cq = new ArrayList<>();
            for (Map.Entry<String, Integer> e : cellCounts.entrySet()) {
                String[] parts = e.getKey().split("\\|");
                cq.add(new CellQuota(parts[0], parts[1], e.getValue()));
            }
            matrix = new MatrixQuota.Combined(cq, QuotaUnit.COUNT);
        } else {
            int g10 = 0;
            int g11 = 0;
            int nb = 0;
            int th = 0;
            int vd = 0;
            for (CountingUnit u : seed) {
                if ("G10".equals(u.gradeCode())) g10++;
                else g11++;
                if ("NB".equals(u.difficultyCode())) nb++;
                else if ("TH".equals(u.difficultyCode())) th++;
                else vd++;
            }
            List<DimensionQuota> gs = new ArrayList<>();
            if (g10 > 0) gs.add(new DimensionQuota("G10", g10));
            if (g11 > 0) gs.add(new DimensionQuota("G11", g11));
            List<DimensionQuota> ds = new ArrayList<>();
            if (nb > 0) ds.add(new DimensionQuota("NB", nb));
            if (th > 0) ds.add(new DimensionQuota("TH", th));
            if (vd > 0) ds.add(new DimensionQuota("VD", vd));
            matrix = new MatrixQuota.Separate(gs, ds, QuotaUnit.COUNT);
        }

        List<TopicCell> topicCells = List.of(
                new TopicCell("rowA", Set.of("nA", "nB"), "G10", "NB", 1),
                new TopicCell("rowB", Set.of("nB", "nC"), "G11", "TH", 1));
        List<TopicCap> caps = List.of(
                new TopicCap("capA", null, List.of("nA"), 2),
                new TopicCap("capR", ranged.groupId(), List.of("nC"), 3));
        SubjectQuota quota = new SubjectQuota(aq, matrix, List.of(), List.of(), caps, false,
                topicCells);

        boolean tryValid = random.nextInt(10) < 6;
        boolean breakConstraint = !tryValid;
        int breakMode = breakConstraint ? random.nextInt(4) : -1;

        Map<GroupQuota, List<PathCandidate>> sources = new LinkedHashMap<>();
        List<PathCandidate> rangedPool = new ArrayList<>();
        int sz1 = 2;
        int sz2 = rangedTotal - sz1;
        if (breakMode != 0) {
            List<CountingUnit> u1 = new ArrayList<>();
            for (int k = 0; k < sz1; k++) {
                CountingUnit base = seed.get(k);
                u1.add(withChildId(maybeBreakCapOrMatrix(base, breakMode, k == 0),
                        "cr1-" + id + "-" + k));
            }
            List<CountingUnit> u2 = new ArrayList<>();
            for (int k = 0; k < sz2; k++) {
                CountingUnit base = seed.get(sz1 + k);
                u2.add(withChildId(base, "cr2-" + id + "-" + k));
            }
            rangedPool.add(new PathCandidate("cr1-" + id, 1, "cr1-" + id, null, u1));
            rangedPool.add(new PathCandidate("cr2-" + id, 1, "cr2-" + id, null, u2));
        }
        for (int i = 0; i < 4; i++) {
            int sz = 2 + random.nextInt(2);
            List<CountingUnit> nu = new ArrayList<>(sz);
            for (int k = 0; k < sz; k++) {
                String at = pick(new String[] {"SINGLE_CHOICE", "SHORT_ANSWER", "TRUE_FALSE"});
                String fmt = "SHORT_ANSWER".equals(at) ? pick(FORMATS) : null;
                String g = pick(new String[] {"G10", "G11"});
                String d = pick(DIFFICULTIES);
                nu.add(new CountingUnit("crn-" + id + "-" + i + "-" + k, at, g, d,
                        List.of(pick(NODES)), List.of(), BigDecimal.ONE, at, fmt, g, d));
            }
            rangedPool.add(new PathCandidate("crn-" + id + "-" + i, 1, "crn-" + id + "-" + i,
                    null, nu));
        }
        Collections.shuffle(rangedPool, random);
        capSmall(rangedPool, 10);
        sources.put(ranged, rangedPool);

        if (single != null) {
            List<PathCandidate> sPool = new ArrayList<>();
            if (breakMode != 1) {
                for (int k = 0; k < singleCount; k++) {
                    CountingUnit base = seed.get(rangedTotal + k);
                    CountingUnit u = breakMode == 2 ? new CountingUnit(null, "SHORT_ANSWER",
                            base.gradeCode(), base.difficultyCode(), base.mapidIds(), List.of(),
                            BigDecimal.ONE, "SHORT_ANSWER", "TEXT", base.ownGradeCode(),
                            base.ownDifficultyCode()) : base;
                    sPool.add(new PathCandidate("cs-" + id + "-" + k, 1, null, null, List.of(u)));
                }
            }
            for (int i = 0; i < 3; i++) {
                String at = pick(new String[] {"SINGLE_CHOICE", "SHORT_ANSWER", "TRUE_FALSE"});
                String fmt = "SHORT_ANSWER".equals(at) ? pick(FORMATS) : null;
                String g = pick(new String[] {"G10", "G11"});
                String d = pick(DIFFICULTIES);
                sPool.add(tsaStandalone("csn-" + id + "-" + i, at, fmt, g, d, g, d,
                        List.of(pick(NODES)), null));
            }
            Collections.shuffle(sPool, random);
            capSmall(sPool, 10);
            sources.put(single, sPool);
        }

        if (breakMode == 3) {
            setTotal = new SectionOnPath.SetTotal(3, 3);
        }

        SectionOnPath sec = new SectionOnPath("CHEM", "sec-" + id, total, quota, groups, null,
                setTotal);
        return new OracleCase(id, Category.TSA_COMBINED,
                List.of(SolvePart.Fixed.of("p1", sec)), sources);
    }

    private CountingUnit maybeBreakCapOrMatrix(CountingUnit u, int breakMode, boolean first) {
        if (breakMode == 2 && first) {
            return new CountingUnit(u.childId(), u.answerType(), u.gradeCode(), u.difficultyCode(),
                    List.of("nD"), List.of(), u.points(), u.quotaAnswerType(), u.answerFormat(),
                    null, null);
        }
        return u;
    }

    private CountingUnit randomAnswerUnit(String childId, boolean omitFormatInPool,
            boolean questionSetAlias, boolean isSetChild) {
        String at = pick(new String[] {"SINGLE_CHOICE", "SHORT_ANSWER", "TRUE_FALSE",
                "MULTIPLE_CHOICE"});
        String fmt = null;
        if (!omitFormatInPool) {
            if ("SHORT_ANSWER".equals(at)) {
                fmt = pick(new String[] {"INTEGER", "DECIMAL", "FRACTION", "TEXT"});
            } else if ("SINGLE_CHOICE".equals(at) && random.nextBoolean()) {
                fmt = "INTEGER";
            }
        }
        String qat = questionSetAlias && isSetChild ? "TRUE_FALSE" : at;
        return new CountingUnit(childId, at, "G10", "NB", List.of(), List.of(), BigDecimal.ONE,
                qat, fmt, "G10", "NB");
    }

    private void ensureValidAnswerSupply(GroupQuota g, List<PathCandidate> pool,
            SubjectQuota.AnswerQuotas aq, int total, int singles, int exactQuota, int minSa,
            boolean withSecondExact) {
        List<CountingUnit> seed = new ArrayList<>(total);
        for (int i = 0; i < exactQuota; i++) {
            String fmt = aq.terms().get(0).formats().isEmpty() ? null : "INTEGER";
            seed.add(new CountingUnit(null, "SINGLE_CHOICE", "G10", "NB", List.of(), List.of(),
                    BigDecimal.ONE, "SINGLE_CHOICE", fmt, "G10", "NB"));
        }
        if (withSecondExact) {
            seed.add(new CountingUnit(null, "TRUE_FALSE", "G10", "NB", List.of(), List.of(),
                    BigDecimal.ONE, "TRUE_FALSE", null, "G10", "NB"));
        }
        for (int i = 0; i < Math.max(1, minSa) && seed.size() < total; i++) {
            seed.add(new CountingUnit(null, "SHORT_ANSWER", "G10", "NB", List.of(), List.of(),
                    BigDecimal.ONE, "SHORT_ANSWER", "DECIMAL", "G10", "NB"));
        }
        while (seed.size() < total) {
            seed.add(new CountingUnit(null, "MULTIPLE_CHOICE", "G10", "NB", List.of(), List.of(),
                    BigDecimal.ONE, "MULTIPLE_CHOICE", null, "G10", "NB"));
        }
        if (g.kind() == GroupQuota.GroupKind.SET) {
            List<CountingUnit> cu = new ArrayList<>();
            for (int i = 0; i < g.setSize() && i < seed.size(); i++) {
                cu.add(withChildId(seed.get(i), g.groupId() + "-seed-c" + i));
            }
            pool.add(0, new PathCandidate(g.groupId() + "-seed-set", 1, g.groupId() + "-seed-set",
                    null, cu));
        } else {
            int offset = total - singles;
            for (int i = 0; i < singles && offset + i < seed.size(); i++) {
                pool.add(0, new PathCandidate(g.groupId() + "-seed-" + i, 1, null, null,
                        List.of(seed.get(offset + i))));
            }
        }
    }

    private int[] partitionIntoRange(int total, int k, int minSize, int maxSize) {
        if (k * minSize > total || k * maxSize < total) {
            return null;
        }
        int[] out = new int[k];
        int rem = total - k * minSize;
        for (int i = 0; i < k; i++) {
            out[i] = minSize;
        }
        for (int i = 0; i < k && rem > 0; i++) {
            int add = Math.min(rem, maxSize - out[i]);
            out[i] += add;
            rem -= add;
        }
        return out;
    }

    private PathCandidate tsaStandalone(String id, String answerType, String answerFormat,
            String grade, String diff, String ownGrade, String ownDiff, List<String> mapids,
            String quotaAnswerType) {
        return new PathCandidate(id, 1, null, null, List.of(new CountingUnit(null, answerType,
                grade, diff, mapids, List.of(), BigDecimal.ONE, quotaAnswerType, answerFormat,
                ownGrade, ownDiff)));
    }

    private PathCandidate tsaSetCandidate(String setId, int size, String childType,
            boolean withOwnMeta, boolean mismatchOwn) {
        List<CountingUnit> units = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            String g = pick(GRADES);
            String d = pick(DIFFICULTIES);
            String og = withOwnMeta ? (mismatchOwn ? otherValue(g, GRADES) : g) : null;
            String od = withOwnMeta ? (mismatchOwn ? otherValue(d, DIFFICULTIES) : d) : null;
            List<String> nodes = withOwnMeta ? List.of(pick(NODES)) : List.of();
            units.add(new CountingUnit(setId + "-c" + i,
                    childType != null ? childType : pick(ANSWER_TYPES), g, d, nodes, List.of(),
                    BigDecimal.ONE, null, null, og, od));
        }
        return new PathCandidate(setId, 1, setId, null, units);
    }

    private CountingUnit withChildId(CountingUnit u, String childId) {
        return new CountingUnit(childId, u.answerType(), u.gradeCode(), u.difficultyCode(),
                u.mapidIds(), u.competencyCodes(), u.points(), u.quotaAnswerType(),
                u.answerFormat(), u.ownGradeCode(), u.ownDifficultyCode());
    }

    private void capSmall(List<PathCandidate> pool, int max) {
        while (pool.size() > max) {
            pool.remove(pool.size() - 1);
        }
    }

    private void cap(List<PathCandidate> pool) {
        while (pool.size() > 12) {
            pool.remove(pool.size() - 1);
        }
    }

    private String pick(String[] values) {
        return values[random.nextInt(values.length)];
    }

    private int pickWeighted(int[] weights, int max) {
        int total = 0;
        for (int w : weights) {
            total += w;
        }
        int r = random.nextInt(total);
        int acc = 0;
        for (int i = 0; i < weights.length; i++) {
            acc += weights[i];
            if (r < acc) {
                return Math.min(i + 1, max);
            }
        }
        return max;
    }
}
