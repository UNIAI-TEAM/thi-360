package vn.unicom.thi360.exam.domain.solver.oracle;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import vn.unicom.thi360.exam.domain.solver.CandidateSource;
import vn.unicom.thi360.exam.domain.solver.ChosenOption;
import vn.unicom.thi360.exam.domain.solver.CompetencyQuota;
import vn.unicom.thi360.exam.domain.solver.CountingUnit;
import vn.unicom.thi360.exam.domain.solver.GroupQuota;
import vn.unicom.thi360.exam.domain.solver.MapidGroupQuota;
import vn.unicom.thi360.exam.domain.solver.PathCandidate;
import vn.unicom.thi360.exam.domain.solver.SectionOnPath;
import vn.unicom.thi360.exam.domain.solver.SolveOption;
import vn.unicom.thi360.exam.domain.solver.SolvePart;
import vn.unicom.thi360.exam.domain.solver.SolvePath;
import vn.unicom.thi360.exam.domain.solver.SolveStatus;
import vn.unicom.thi360.exam.domain.solver.SubjectChoice;
import vn.unicom.thi360.exam.domain.solver.SubjectPick;
import vn.unicom.thi360.exam.domain.solver.TopicCap;
import vn.unicom.thi360.exam.domain.solver.TopicCell;
import vn.unicom.thi360.exam.domain.solver.oracle.OracleSupport.ResolvedAnswerItem;
import vn.unicom.thi360.exam.domain.solver.oracle.OracleSupport.ResolvedQuota;
import vn.unicom.thi360.exam.domain.solver.oracle.OracleSupport.UnitAnswerClass;

/**
 * Oracle độc lập của W-ORACLE: duyệt vét cạn mọi tổ hợp ứng viên cho các ca nhỏ (≤ 4 nhóm trên
 * ≤ 3 môn, ≤ 12 ứng viên mỗi nhóm, chùm 2–3 câu con, tối đa một {@link SubjectChoice}) và kết
 * luận VALID/INVALID theo đúng spec 5.4 — không có hạn thời gian nên không trả UNCONFIRMED.
 *
 * <p>Quy tắc suy ra từ spec (độc lập với cài đặt bộ giải):
 * <ul>
 *   <li>đường tách thành bài toán con theo mã môn, gộp các {@link SectionOnPath} cùng môn;
 *   <li>nhóm SINGLE lấy đúng {@code questionCount} đơn vị ({@code null} = phần còn lại); nhóm SET
 *       lấy đúng {@code setCount} ứng viên, mỗi ứng viên đúng {@code setSize} đơn vị;
 *   <li>một đơn vị đếm tính một lần vào tổng và đồng thời vào mọi chỉ tiêu của nhóm lẫn của môn
 *       (B9); chỉ tiêu đếm cả câu con của chùm;
 *   <li>mỗi câu / phiên bản / câu con dùng tối đa một lần trên cả đường;
 *   <li>đường có {@link SubjectChoice}: VALID khi mọi cách chọn môn VALID, INVALID khi có ít nhất
 *       một cách INVALID (kèm {@code failingPickKeys} đúng các cách chọn lỗi);
 *   <li>chỉ tiêu PERCENT quy bằng phần dư lớn nhất ({@link OracleSupport#apportion}).
 * </ul>
 */
public final class BruteForceOracle {

    /** Ngân sách duyệt: quá thì {@link IllegalStateException} (ca sinh ra phải nhỏ hơn ngưỡng). */
    private static final long MAX_NODES = 2_000_000;

    /** Oracle với quy tắc gán số câu theo thứ tự cấu trúc (D25, tự cài từ spec). */
    public BruteForceOracle() {
    }

    // ------------------------------------------------------------ kết quả

    /**
     * Kết luận của oracle cho một đường (tổng hợp) hoặc một đường con của cách chọn.
     *
     * @param status          VALID hoặc INVALID (oracle không có UNCONFIRMED)
     * @param failingPickKeys {@link OracleSupport#pickKey} của các cách chọn môn lỗi; rỗng khi
     *                        VALID hoặc khi đường không có SUBJECT_CHOICE
     */
    public record Eval(SolveStatus status, Set<String> failingPickKeys) {

        public boolean valid() {
            return status == SolveStatus.VALID;
        }
    }

    // ------------------------------------------------------------ API chính

    /**
     * Giải một đường con đã mở đầy đủ (mọi môn có {@code questionCount}): VALID khi tồn tại một
     * phép xếp ứng viên thỏa mọi ràng buộc trên toàn đường.
     */
    public boolean solveSubpath(List<SectionOnPath> resolvedSections, CandidateSource source) {
        Objects.requireNonNull(source, "source");
        return new Subpath(resolvedSections, source).search();
    }

    /**
     * Kết luận cho một {@link SolvePath} (đầu vào của {@code solvePath} hoặc một phần tử
     * {@code SolveOutcome.results}): phần {@code picks} rỗng nghĩa là "mọi cách chọn"; một cách
     * chọn mỗi phương án nghĩa là đường con đã mở.
     */
    public Eval evaluate(SolvePath path, CandidateSource source) {
        List<List<SubjectPick>> combos = combosOf(path);
        Set<String> failing = new HashSet<>();
        boolean allValid = true;
        for (List<SubjectPick> combo : combos) {
            if (!solveSubpath(resolvedSectionsOf(path, combo), source)) {
                allValid = false;
                for (SubjectPick pick : combo) {
                    failing.add(OracleSupport.pickKey(pick));
                }
            }
        }
        return new Eval(allValid ? SolveStatus.VALID : SolveStatus.INVALID, failing);
    }

    /**
     * Kết luận cho mọi đường mà {@code parts} liệt kê (mỗi cách chọn môn tính một đường), trả map
     * theo {@link #pathKey} của từng dạng đường: khóa đường tổng hợp ({@link #aggregateKey}) cho
     * mỗi đường liệt kê được, cộng khóa từng đường con của từng tổ hợp cách chọn.
     */
    public Map<String, Eval> evaluateAll(List<SolvePart> parts, CandidateSource source) {
        Map<String, Eval> out = new LinkedHashMap<>();
        for (SolvePath path : expand(parts)) {
            Eval agg = evaluate(path, source);
            out.put(pathKey(path), agg);
            List<List<SubjectPick>> combos = combosOf(path);
            if (!combos.isEmpty()) {
                for (List<SubjectPick> combo : combos) {
                    SolvePath sub = subPath(path, combo);
                    Eval e = out.get(pathKey(sub));
                    if (e == null) {
                        boolean valid = solveSubpath(resolvedSectionsOf(path, combo), source);
                        Set<String> failing = valid ? Set.of()
                                : new HashSet<>(combo.stream()
                                        .map(OracleSupport::pickKey).toList());
                        e = new Eval(valid ? SolveStatus.VALID : SolveStatus.INVALID, failing);
                        out.put(pathKey(sub), e);
                    }
                }
            }
        }
        return out;
    }

    // ------------------------------------------------------------ liệt kê đường / cách chọn

    /**
     * Mở {@code parts} thành các đường (tích các phương án của phần tự chọn), mỗi đường mang
     * {@code chosen} + môn cố định + phương án {@link SubjectChoice} đã chọn (chưa mở cách chọn).
     */
    public List<SolvePath> expand(List<SolvePart> parts) {
        List<Acc> acc = new ArrayList<>();
        acc.add(new Acc());
        for (SolvePart part : parts) {
            List<Acc> next = new ArrayList<>();
            switch (part) {
                case SolvePart.Fixed f -> {
                    for (Acc a : acc) {
                        Acc b = a.copy();
                        b.sections.addAll(f.sections());
                        next.add(b);
                    }
                }
                case SolvePart.Choice c -> {
                    for (Acc a : acc) {
                        for (SolveOption option : c.options()) {
                            Acc b = a.copy();
                            b.chosen.add(new ChosenOption(c.partId(), optionIdOf(option)));
                            b.sections.addAll(c.commonSections());
                            switch (option) {
                                case SolveOption.Sections s -> b.sections.addAll(s.sections());
                                case SubjectChoice sc -> b.choices.add(sc);
                            }
                            next.add(b);
                        }
                    }
                }
            }
            acc = next;
        }
        List<SolvePath> out = new ArrayList<>(acc.size());
        long idx = 0;
        for (Acc a : acc) {
            out.add(new SolvePath(idx++, a.chosen, a.sections, a.choices, List.of()));
        }
        return out;
    }

    /**
     * Các tổ hợp cách chọn môn của một đường: tích theo phần tử {@code choices}; phần tử
     * {@code picks} không rỗng thì dùng đúng các cách chọn đó (đường con đã mở hoặc tập con).
     */
    public List<List<SubjectPick>> combosOf(SolvePath path) {
        if (path.choices().isEmpty()) {
            // tích Đề-các của không cách chọn = một tổ hợp rỗng: đường không SUBJECT_CHOICE
            // vẫn là một đường con cần đánh giá (spec 5.4), không phải không đường con
            return List.of(List.of());
        }
        List<List<SubjectPick>> perChoice = new ArrayList<>(path.choices().size());
        for (int i = 0; i < path.choices().size(); i++) {
            List<SubjectPick> provided = i < path.picks().size() ? path.picks().get(i) : List.of();
            perChoice.add(provided.isEmpty()
                    ? OracleSupport.picksOf(path.choices().get(i))
                    : provided);
        }
        List<List<SubjectPick>> combos = new ArrayList<>();
        Deque<SubjectPick> stack = new ArrayDeque<>();
        cartesian(perChoice, 0, stack, combos);
        return combos;
    }

    private void cartesian(List<List<SubjectPick>> perChoice, int i, Deque<SubjectPick> stack,
            List<List<SubjectPick>> out) {
        if (i == perChoice.size()) {
            out.add(List.copyOf(stack));
            return;
        }
        for (SubjectPick pick : perChoice.get(i)) {
            stack.addLast(pick);
            cartesian(perChoice, i + 1, stack, out);
            stack.removeLast();
        }
    }

    /** Các môn của đường con ứng với một tổ hợp cách chọn, số câu đã quyết. */
    public List<SectionOnPath> resolvedSectionsOf(SolvePath path, List<SubjectPick> combo) {
        List<SectionOnPath> out = new ArrayList<>(path.sections());
        for (SubjectPick pick : combo) {
            out.addAll(pick.resolvedSections());
        }
        return out;
    }

    /** Đường con của một tổ hợp cách chọn (đúng một cách chọn mỗi phương án). */
    public SolvePath subPath(SolvePath path, List<SubjectPick> combo) {
        return new SolvePath(path.pathIndex(), path.chosen(), path.sections(), path.choices(),
                combo.stream().map(List::of).toList());
    }

    // ------------------------------------------------------------ khóa đường

    /**
     * Khóa định danh đường để so oracle với kết quả bộ giải: phương án đã chọn + các môn cố định
     * + phương án SUBJECT_CHOICE + chữ ký cách chọn. Phần tử {@code picks} rỗng — hoặc liệt kê
     * đủ mọi cách chọn (solver materialize đường tổng hợp) — mã hóa là {@code ALL}, một cách
     * chọn mã hóa khóa riêng của nó — nên khóa của đường tổng hợp và của đường con từng cách
     * chọn không trùng nhau.
     */
    public static String pathKey(SolvePath path) {
        StringBuilder sb = new StringBuilder(aggregateKey(path));
        sb.append("||");
        for (int i = 0; i < path.choices().size(); i++) {
            if (i > 0) {
                sb.append(';');
            }
            List<SubjectPick> picks = i < path.picks().size() ? path.picks().get(i) : List.of();
            // đường tổng hợp của solver liệt kê đủ mọi cách chọn → cùng khóa "ALL" với oracle
            if (picks.isEmpty()
                    || picks.size() == OracleSupport.picksOf(path.choices().get(i)).size()) {
                sb.append("ALL");
            } else if (picks.size() == 1) {
                sb.append(OracleSupport.pickKey(picks.get(0)));
            } else {
                sb.append('{');
                for (int j = 0; j < picks.size(); j++) {
                    if (j > 0) {
                        sb.append(',');
                    }
                    sb.append(OracleSupport.pickKey(picks.get(j)));
                }
                sb.append('}');
            }
        }
        return sb.toString();
    }

    /** Khóa mức đường liệt kê (bỏ chi tiết cách chọn): chosen + môn cố định + các SUBJECT_CHOICE. */
    public static String aggregateKey(SolvePath path) {
        StringBuilder sb = new StringBuilder();
        for (ChosenOption c : path.chosen()) {
            sb.append(c.partId()).append(':').append(c.optionId()).append(';');
        }
        sb.append('|');
        for (SectionOnPath s : path.sections()) {
            sb.append(s.sectionId()).append(',');
        }
        sb.append('|');
        for (SubjectChoice c : path.choices()) {
            sb.append(c.optionId()).append(',');
        }
        return sb.toString();
    }

    private static String optionIdOf(SolveOption option) {
        return switch (option) {
            case SolveOption.Sections s -> s.optionId();
            case SubjectChoice sc -> sc.optionId();
        };
    }

    private static final class Acc {
        List<ChosenOption> chosen = new ArrayList<>();
        List<SectionOnPath> sections = new ArrayList<>();
        List<SubjectChoice> choices = new ArrayList<>();

        Acc copy() {
            Acc b = new Acc();
            b.chosen.addAll(chosen);
            b.sections.addAll(sections);
            b.choices.addAll(choices);
            return b;
        }
    }

    // ------------------------------------------------------------ giải một đường con

    /** Bài toán con của một môn: các mục cùng mã môn, mỗi mục giữ chỉ tiêu và nhóm của riêng nó. */
    private static final class SubjectProblem {
        final String subjectCode;
        final List<GroupQuota> groups = new ArrayList<>();
        /** Số đơn vị mỗi nhóm phải chiếm, song song {@code groups}. */
        final List<Integer> required = new ArrayList<>();
        final List<SectionScope> scopes = new ArrayList<>();

        SubjectProblem(String subjectCode) {
            this.subjectCode = subjectCode;
        }
    }

    /**
     * Một {@link SectionOnPath} trong bài toán con: chỉ tiêu cấp môn của mục quy trên số câu của
     * chính mục và chỉ tính trên các nhóm của mục đó (spec 5.4: gộp mọi ExamSection cùng môn để
     * giải chung, không gộp phạm vi chỉ tiêu — mỗi mục khai chỉ tiêu riêng của nó).
     */
    private static final class SectionScope {
        final SectionOnPath section;
        final ResolvedQuota quota;
        /** Chỉ số trong {@link SubjectProblem#groups} của các nhóm thuộc mục. */
        final List<Integer> groupIdx = new ArrayList<>();

        SectionScope(SectionOnPath section, ResolvedQuota quota) {
            this.section = section;
            this.quota = quota;
        }
    }

    private final class Subpath {

        private final CandidateSource source;
        private final Map<String, SubjectProblem> problems = new LinkedHashMap<>();
        private final List<GroupQuota> allGroups = new ArrayList<>();
        private final Map<GroupQuota, SubjectProblem> groupSubject = new HashMap<>();
        private final Map<GroupQuota, SectionScope> groupScope = new HashMap<>();
        private final Map<GroupQuota, List<Assignment>> pickSets = new HashMap<>();
        private final boolean feasible;
        private long nodes;

        Subpath(List<SectionOnPath> sections, CandidateSource source) {
            this.source = source;
            boolean feasible = true;
            for (SectionOnPath section : sections) {
                SubjectProblem problem = problems.computeIfAbsent(section.subjectCode(),
                        SubjectProblem::new);
                // chỉ tiêu cấp môn quy trên số câu của chính mục (PERCENT → COUNT)
                SectionScope scope = new SectionScope(section, OracleSupport
                        .resolveSubjectQuota(section.subjectQuota(), section.questionCount()));
                problem.scopes.add(scope);
                int[] req = OracleSupport.groupUnitRequirements(section);
                int sum = 0;
                for (int i = 0; i < section.groups().size(); i++) {
                    GroupQuota group = section.groups().get(i);
                    sum += req[i];
                    if (req[i] < 0) {
                        feasible = false; // phần còn lại âm: tổng nhóm cố định vượt số câu mục
                    }
                    scope.groupIdx.add(problem.groups.size());
                    problem.groups.add(group);
                    problem.required.add(req[i]);
                    allGroups.add(group);
                    groupSubject.put(group, problem);
                    groupScope.put(group, scope);
                }
                if (sum != section.questionCount()) {
                    // nhóm của mục phải lấp đúng số câu của mục: nhóm "lấy phần còn lại" tiêu
                    // thụ phần chênh; thiếu nó mà còn dư thì mục không thể đủ câu (R2-21)
                    feasible = false;
                }
                if (scope.quota.answerQuotas().restTarget() < 0) {
                    feasible = false;
                }
                int topicCellMinSum = 0;
                for (TopicCell cell : section.subjectQuota().topicMatrix()) {
                    topicCellMinSum += cell.min();
                }
                if (topicCellMinSum > section.questionCount()) {
                    feasible = false;
                }
                if (section.setTotal() != null && section.setTotal().min() > 0) {
                    boolean hasSetGroup = false;
                    for (GroupQuota group : section.groups()) {
                        if (OracleSupport.isSetGroup(group)) {
                            hasSetGroup = true;
                            break;
                        }
                    }
                    if (!hasSetGroup) {
                        feasible = false;
                    }
                }
            }
            this.feasible = feasible;
        }

        boolean search() {
            if (!feasible || !uniqueGroupIds()) {
                return false;
            }
            for (GroupQuota group : allGroups) {
                List<Assignment> sets = enumeratePickSets(group);
                if (sets.isEmpty()) {
                    return false;
                }
                pickSets.put(group, sets);
            }
            Map<SectionScope, SectionState> states = new LinkedHashMap<>();
            for (SubjectProblem problem : problems.values()) {
                for (SectionScope scope : problem.scopes) {
                    states.put(scope, new SectionState(scope));
                }
            }
            return dfs(0, new HashSet<>(), states);
        }

        private boolean uniqueGroupIds() {
            Set<String> seen = new HashSet<>();
            for (GroupQuota g : allGroups) {
                if (!seen.add(g.groupId())) {
                    return false;
                }
            }
            return true;
        }

        // ---- duyệt tập chọn của một nhóm

        private List<Assignment> enumeratePickSets(GroupQuota group) {
            SubjectProblem problem = groupSubject.get(group);
            SectionScope scope = groupScope.get(group);
            int req = problem.required.get(problem.groups.indexOf(group));
            ResolvedQuota groupQuota = OracleSupport.resolveGroupQuota(group, req);
            List<TopicCap> applicableCaps = new ArrayList<>();
            for (TopicCap cap : scope.section.subjectQuota().caps()) {
                if (OracleSupport.capAppliesToGroup(cap, group)) {
                    applicableCaps.add(cap);
                }
            }
            List<PathCandidate> eligible = new ArrayList<>();
            for (PathCandidate c : source.candidatesFor(group)) {
                // ứng viên lặp định danh trong chính nó không bao giờ vào đề (spec 5.4, R2-18)
                if (OracleSupport.hasInternalIdentityRepeat(c)
                        || !OracleSupport.eligibleForGroup(group, c)) {
                    continue;
                }
                boolean admissible = true;
                for (CountingUnit u : c.units()) {
                    // chỉ tiêu cấp môn chặt theo mục sở hữu của nhóm, không theo môn gộp
                    if (!OracleSupport.admissibleInSubject(List.of(scope.quota), u)
                            || !OracleSupport.admissibleInSubject(List.of(groupQuota), u)) {
                        admissible = false;
                        break;
                    }
                }
                if (admissible && exceedsSingleCandidateCap(applicableCaps, c)) {
                    admissible = false;
                }
                if (admissible) {
                    eligible.add(c);
                }
            }
            List<Assignment> out = new ArrayList<>();
            if (req == 0 && group.kind() != GroupQuota.GroupKind.SET
                    && group.kind() != GroupQuota.GroupKind.RANGED_SET) {
                out.add(new Assignment(List.of()));
                return out;
            }
            enumerate(group, eligible, 0, req, 0, new HashSet<>(), new ArrayDeque<>(), out);
            return out;
        }

        private boolean exceedsSingleCandidateCap(List<TopicCap> caps, PathCandidate c) {
            for (TopicCap cap : caps) {
                int matched = 0;
                for (CountingUnit u : c.units()) {
                    if (OracleSupport.unitMatchesCap(cap, u)) {
                        matched++;
                    }
                }
                if (matched > cap.max()) {
                    return true;
                }
            }
            return false;
        }

        private void enumerate(GroupQuota group, List<PathCandidate> eligible, int idx, int req,
                int taken, Set<String> usedIds, Deque<PathCandidate> chosen,
                List<Assignment> out) {
            if (out.size() > 65_536) {
                throw new IllegalStateException("pick-set enumeration over budget");
            }
            if (group.kind() == GroupQuota.GroupKind.RANGED_SET) {
                GroupQuota.SetRange range = group.setRange();
                if (taken == req) {
                    if (chosen.size() >= range.minSets() && chosen.size() <= range.maxSets()) {
                        Assignment a = new Assignment(List.copyOf(chosen));
                        if (satisfiesGroupQuotas(group, a)) {
                            out.add(a);
                        }
                    }
                    return;
                }
            } else if (group.kind() != GroupQuota.GroupKind.SET) {
                if (taken == req) {
                    Assignment a = new Assignment(List.copyOf(chosen));
                    if (satisfiesGroupQuotas(group, a)) {
                        out.add(a);
                    }
                    return;
                }
            } else if (taken == group.setCount()) {
                Assignment a = new Assignment(List.copyOf(chosen));
                if (satisfiesGroupQuotas(group, a)) {
                    out.add(a);
                }
                return;
            }
            if (idx >= eligible.size()) {
                return;
            }
            PathCandidate c = eligible.get(idx);
            int units = OracleSupport.unitCount(c);
            boolean fits = switch (group.kind()) {
                case SET -> taken + 1 <= group.setCount();
                case RANGED_SET -> taken + units <= req
                        && chosen.size() + 1 <= group.setRange().maxSets();
                case SINGLE, FLEXIBLE_SET -> taken + units <= req;
            };
            if (fits) {
                Set<String> ids = OracleSupport.occupiedIds(c);
                if (usedIds.stream().noneMatch(ids::contains)) {
                    usedIds.addAll(ids);
                    chosen.addLast(c);
                    enumerate(group, eligible, idx + 1, req,
                            taken + (group.kind() != GroupQuota.GroupKind.SET ? units : 1),
                            usedIds, chosen, out);
                    chosen.removeLast();
                    ids.forEach(usedIds::remove);
                }
            }
            enumerate(group, eligible, idx + 1, req, taken, usedIds, chosen, out);
        }

        /** Chỉ tiêu riêng của nhóm phải khớp đúng trên tập chọn (spec 5.4, javadoc MatrixQuota). */
        private boolean satisfiesGroupQuotas(GroupQuota group, Assignment a) {
            SubjectProblem problem = groupSubject.get(group);
            int req = problem.required.get(problem.groups.indexOf(group));
            ResolvedQuota quota = OracleSupport.resolveGroupQuota(group, req);
            Map<String, Integer> counts = contribution(a, group);
            if (!exactCounts(quota.grades(), counts, "G:")) {
                return false;
            }
            if (!exactCounts(quota.difficulties(), counts, "D:")) {
                return false;
            }
            if (!exactCounts(quota.cells(), counts, "C:")) {
                return false;
            }
            for (CompetencyQuota q : group.competencies()) {
                if (counts.getOrDefault("P:" + q.competencyCode(), 0) != q.quota()) {
                    return false;
                }
            }
            for (MapidGroupQuota q : group.mapidGroups()) {
                int n = 0;
                for (PathCandidate c : a.candidates()) {
                    for (CountingUnit u : c.units()) {
                        if (u.mapidIds().stream().anyMatch(q.nodeIds()::contains)) {
                            n++;
                        }
                    }
                }
                if (n != q.quota()) {
                    return false;
                }
            }
            return true;
        }

        private boolean exactCounts(Map<String, Integer> target, Map<String, Integer> counts,
                String prefix) {
            for (Map.Entry<String, Integer> e : target.entrySet()) {
                if (counts.getOrDefault(prefix + e.getKey(), 0) != e.getValue()) {
                    return false;
                }
            }
            return true;
        }

        private Map<String, Integer> contribution(Assignment a, GroupQuota group) {
            Map<String, Integer> counts = new HashMap<>();
            for (PathCandidate c : a.candidates()) {
                for (CountingUnit u : c.units()) {
                    counts.merge("A:" + u.answerType(), 1, Integer::sum);
                    if (u.gradeCode() != null) {
                        counts.merge("G:" + u.gradeCode(), 1, Integer::sum);
                    }
                    if (u.difficultyCode() != null) {
                        counts.merge("D:" + u.difficultyCode(), 1, Integer::sum);
                    }
                    if (u.gradeCode() != null && u.difficultyCode() != null) {
                        counts.merge("C:" + OracleSupport.cellKey(u.gradeCode(),
                                u.difficultyCode()), 1, Integer::sum);
                    }
                    for (String comp : u.competencyCodes()) {
                        counts.merge("P:" + comp, 1, Integer::sum);
                    }
                }
            }
            return counts;
        }

        // ---- duyệt chung trên mọi nhóm của mọi môn

        private boolean dfs(int groupIdx, Set<String> usedIds,
                Map<SectionScope, SectionState> states) {
            if (++nodes > MAX_NODES) {
                throw new IllegalStateException("oracle search over budget (" + MAX_NODES + ")");
            }
            if (groupIdx == allGroups.size()) {
                for (SectionState state : states.values()) {
                    if (!state.matchesAll()) {
                        return false;
                    }
                }
                return true;
            }
            GroupQuota group = allGroups.get(groupIdx);
            SectionScope scope = groupScope.get(group);
            SectionState state = states.get(scope);
            for (Assignment a : pickSets.get(group)) {
                Set<String> ids = new HashSet<>();
                for (PathCandidate c : a.candidates()) {
                    ids.addAll(OracleSupport.occupiedIds(c));
                }
                if (usedIds.stream().anyMatch(ids::contains)) {
                    continue;
                }
                int prevUnits = state.pickedUnits.size();
                Map<String, Integer> delta = applyToState(state, group, a);
                if (!state.exceeds()) {
                    usedIds.addAll(ids);
                    if (dfs(groupIdx + 1, usedIds, states)) {
                        return true;
                    }
                    ids.forEach(usedIds::remove);
                }
                revertState(state, group, a, delta, prevUnits);
            }
            return false;
        }

        private Map<String, Integer> applyToState(SectionState state, GroupQuota group,
                Assignment a) {
            Map<String, Integer> delta = new HashMap<>();
            if (OracleSupport.isSetGroup(group)) {
                state.setCount += a.candidates().size();
            }
            List<TopicCap> caps = state.scope.section.subjectQuota().caps();
            OracleSupport.ResolvedAnswerQuotas aq = state.scope.quota.answerQuotas();
            for (PathCandidate c : a.candidates()) {
                for (CountingUnit u : c.units()) {
                    state.pickedUnits.add(u);
                    if (u.gradeCode() != null) {
                        delta.merge("G:" + u.gradeCode(), 1, Integer::sum);
                    }
                    if (u.difficultyCode() != null) {
                        delta.merge("D:" + u.difficultyCode(), 1, Integer::sum);
                    }
                    if (u.gradeCode() != null && u.difficultyCode() != null) {
                        delta.merge("C:" + OracleSupport.cellKey(u.gradeCode(),
                                u.difficultyCode()), 1, Integer::sum);
                    }
                    if (!aq.isEmpty()) {
                        UnitAnswerClass cls = OracleSupport.classifyUnitForAnswer(aq, u);
                        if (cls.exactIndex() >= 0) {
                            state.exactAnswerCounts[cls.exactIndex()]++;
                        } else if (cls.eligibleForRest()) {
                            state.restAnswerCount++;
                        }
                        for (int idx : cls.matchedAtLeastIndices()) {
                            state.atLeastAnswerCounts[idx]++;
                        }
                    }
                    for (int i = 0; i < caps.size(); i++) {
                        TopicCap cap = caps.get(i);
                        if (OracleSupport.capAppliesToGroup(cap, group)
                                && OracleSupport.unitMatchesCap(cap, u)) {
                            state.capCounts[i]++;
                        }
                    }
                }
            }
            delta.forEach((k, v) -> state.counts.merge(k, v, Integer::sum));
            return delta;
        }

        private void revertState(SectionState state, GroupQuota group, Assignment a,
                Map<String, Integer> delta, int prevUnits) {
            delta.forEach((k, v) -> state.counts.merge(k, -v, Integer::sum));
            while (state.pickedUnits.size() > prevUnits) {
                state.pickedUnits.remove(state.pickedUnits.size() - 1);
            }
            if (OracleSupport.isSetGroup(group)) {
                state.setCount -= a.candidates().size();
            }
            List<TopicCap> caps = state.scope.section.subjectQuota().caps();
            OracleSupport.ResolvedAnswerQuotas aq = state.scope.quota.answerQuotas();
            for (PathCandidate c : a.candidates()) {
                for (CountingUnit u : c.units()) {
                    if (!aq.isEmpty()) {
                        UnitAnswerClass cls = OracleSupport.classifyUnitForAnswer(aq, u);
                        if (cls.exactIndex() >= 0) {
                            state.exactAnswerCounts[cls.exactIndex()]--;
                        } else if (cls.eligibleForRest()) {
                            state.restAnswerCount--;
                        }
                        for (int idx : cls.matchedAtLeastIndices()) {
                            state.atLeastAnswerCounts[idx]--;
                        }
                    }
                    for (int i = 0; i < caps.size(); i++) {
                        TopicCap cap = caps.get(i);
                        if (OracleSupport.capAppliesToGroup(cap, group)
                                && OracleSupport.unitMatchesCap(cap, u)) {
                            state.capCounts[i]--;
                        }
                    }
                }
            }
        }

        private final class SectionState {
            final SectionScope scope;
            final Map<String, Integer> counts = new HashMap<>();
            final int[] exactAnswerCounts;
            final int[] atLeastAnswerCounts;
            final int[] capCounts;
            final List<CountingUnit> pickedUnits = new ArrayList<>();
            int restAnswerCount;
            int setCount;

            SectionState(SectionScope scope) {
                this.scope = scope;
                int aqSize = scope.quota.answerQuotas().items().size();
                this.exactAnswerCounts = new int[aqSize];
                this.atLeastAnswerCounts = new int[aqSize];
                this.capCounts = new int[scope.section.subjectQuota().caps().size()];
            }

            boolean exceeds() {
                ResolvedQuota q = scope.quota;
                if (over(q.grades(), counts, "G:") || over(q.difficulties(), counts, "D:")
                        || over(q.cells(), counts, "C:")) {
                    return true;
                }
                SectionOnPath.SetTotal setTotal = scope.section.setTotal();
                if (setTotal != null && setCount > setTotal.max()) {
                    return true;
                }
                if (!q.answerQuotas().isEmpty()) {
                    if (restAnswerCount > q.answerQuotas().restTarget()) {
                        return true;
                    }
                    for (ResolvedAnswerItem item : q.answerQuotas().items()) {
                        if (!item.atLeast()
                                && exactAnswerCounts[item.index()] > item.target()) {
                            return true;
                        }
                    }
                }
                List<TopicCap> caps = scope.section.subjectQuota().caps();
                for (int i = 0; i < caps.size(); i++) {
                    if (capCounts[i] > caps.get(i).max()) {
                        return true;
                    }
                }
                return false;
            }

            boolean matchesAll() {
                ResolvedQuota q = scope.quota;
                if (!exactCounts(q.grades(), counts, "G:")
                        || !exactCounts(q.difficulties(), counts, "D:")
                        || !exactCounts(q.cells(), counts, "C:")) {
                    return false;
                }
                SectionOnPath.SetTotal setTotal = scope.section.setTotal();
                if (setTotal != null && (setCount < setTotal.min() || setCount > setTotal.max())) {
                    return false;
                }
                if (!q.answerQuotas().isEmpty()) {
                    if (restAnswerCount != q.answerQuotas().restTarget()) {
                        return false;
                    }
                    for (ResolvedAnswerItem item : q.answerQuotas().items()) {
                        if (item.atLeast()) {
                            if (item.target() > 0
                                    && atLeastAnswerCounts[item.index()] < item.target()) {
                                return false;
                            }
                        } else if (exactAnswerCounts[item.index()] != item.target()) {
                            return false;
                        }
                    }
                }
                List<TopicCap> caps = scope.section.subjectQuota().caps();
                for (int i = 0; i < caps.size(); i++) {
                    if (capCounts[i] > caps.get(i).max()) {
                        return false;
                    }
                }
                return OracleSupport.satisfiesTopicMatrix(scope.section.subjectQuota().topicMatrix(),
                        pickedUnits);
            }
        }

        private boolean over(Map<String, Integer> target, Map<String, Integer> counts,
                String prefix) {
            for (Map.Entry<String, Integer> e : target.entrySet()) {
                if (counts.getOrDefault(prefix + e.getKey(), 0) > e.getValue()) {
                    return true;
                }
            }
            return false;
        }
    }

    /** Một tập ứng viên đủ điều kiện của một nhóm (đã qua kiểm chỉ tiêu riêng của nhóm). */
    private record Assignment(List<PathCandidate> candidates) {
    }
}
