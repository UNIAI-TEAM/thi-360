package vn.unicom.thi360.exam.domain.solver;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * Giải một bài toán con theo môn (spec 5.4): chuẩn bị ({@link Prep}), kiểm nguồn thiếu rõ ràng,
 * rồi mạng luồng hai lớp ({@link MaxFlow}) khi áp dụng được hoặc quay lui trên lớp đóng góp
 * ({@link PathSearch}) cho phần còn lại.
 */
final class SubproblemSolver {

    private final Runnable deadlineCheck;

    SubproblemSolver(Runnable deadlineCheck) {
        this.deadlineCheck = deadlineCheck;
    }

    /** Kết quả của một bài toán con. */
    record Outcome(SolveStatus status, SolveReason reason, String groupId,
            List<GroupWitness> witness, QuotaRef failingQuota) {

        static Outcome valid(List<GroupWitness> witness) {
            return new Outcome(SolveStatus.VALID, null, null, witness, null);
        }

        static Outcome invalid(SolveReason reason, String groupId) {
            return new Outcome(SolveStatus.INVALID, reason, groupId, List.of(), null);
        }

        static Outcome invalid(SolveReason reason, String groupId, QuotaRef quota) {
            return new Outcome(SolveStatus.INVALID, reason, groupId, List.of(), quota);
        }

        static Outcome unconfirmed(SolveReason reason, String groupId) {
            return new Outcome(SolveStatus.UNCONFIRMED, reason, groupId, List.of(), null);
        }
    }

    /**
     * Giải một bài toán con.
     *
     * @param problem           các môn đã gộp (cùng subjectCode, count đã quyết)
     * @param candidatesByGroup song song các nhóm của problem (mọi {@link SectionOnPath} theo thứ tự)
     * @param apportioner       quy chỉ tiêu tỉ lệ
     */
    Outcome solve(Prep.Subproblem problem, List<List<PathCandidate>> candidatesByGroup,
            QuotaApportioner apportioner) {
        deadlineCheck.run();
        String[] failReason = new String[1];
        String[] failGroup = new String[1];
        Prep.SubproblemContext ctx = Prep.prepare(problem, candidatesByGroup, apportioner,
                deadlineCheck, failReason, failGroup);
        if (ctx == null) {
            // chỉ tiêu không khớp số câu / nhóm đơn vị cần không có nguồn usable nào
            return Outcome.invalid(SolveReason.INSUFFICIENT_SOURCE, failGroup[0]);
        }
        Shortage shortage = insufficiencyReason(ctx);
        if (shortage != null) {
            return Outcome.invalid(SolveReason.INSUFFICIENT_SOURCE, shortage.groupId(),
                    shortage.quota());
        }
        List<List<Integer>> picked;
        MaxFlow flow = new MaxFlow(deadlineCheck);
        if (flow.applies(ctx)) {
            picked = flow.solve(ctx);
            if (picked == null && flow.inapplicable()) {
                picked = new PathSearch(ctx, deadlineCheck).solve();
            }
        } else {
            picked = new PathSearch(ctx, deadlineCheck).solve();
        }
        if (picked == null) {
            // phân biệt lý do: không nhóm nào có phân hoạch/chỉ tiêu riêng → thất bại do không
            // xếp được chỉ tiêu cấp môn trên hợp nguồn (B9); còn lại: từng nhóm đủ nguồn nhưng
            // không xếp đồng thời được trên cả đường
            boolean subjectOnly = true;
            for (int g = 0; g < ctx.groups().size(); g++) {
                if (hasOwnDims(ctx, g)) {
                    subjectOnly = false;
                    break;
                }
            }
            QuotaRef blamed = blamedCap(ctx);
            return Outcome.invalid(
                    subjectOnly ? SolveReason.SUBJECT_QUOTA_INFEASIBLE
                            : SolveReason.NO_JOINT_SOLUTION,
                    null, blamed != null ? blamed : blamedTsaConstraint(ctx));
        }
        var assignments = TopicAssignments.assign(ctx, picked, deadlineCheck);
        if (assignments == null) {
            throw new IllegalStateException("selected candidates do not satisfy topic quotas");
        }
        // đề chứng minh theo nhóm, theo thứ tự nhóm của problem
        List<GroupWitness> witness = new ArrayList<>(ctx.groups().size());
        for (int g = 0; g < ctx.groups().size(); g++) {
            List<QuestionPick> picks = new ArrayList<>();
            for (int i : picked.get(g)) {
                PathCandidate c = ctx.cands().get(g).get(i);
                picks.add(new QuestionPick(c.questionId(), c.versionNo(),
                        assignments.getOrDefault(new TopicAssignments.Pick(g, i), List.of())));
            }
            witness.add(new GroupWitness(ctx.groups().get(g).group().groupId(), picks));
        }
        return Outcome.valid(witness);
    }

    /**
     * The cap that makes an infeasible section infeasible (UNI-2758): relax the caps one at a time, then
     * cumulatively, and name the first that lets the search succeed. Null when there are no caps, when the
     * section stays infeasible without them, or when the deadline hit while diagnosing (the proof stands).
     */
    private QuotaRef blamedCap(Prep.SubproblemContext ctx) {
        int caps = ctx.caps().size();
        if (caps == 0) {
            return null;
        }
        try {
            for (int k = 0; k < caps; k++) {
                boolean[] relaxed = new boolean[caps];
                relaxed[k] = true;
                if (new PathSearch(ctx, deadlineCheck, relaxed).solve() != null) {
                    return capRef(ctx, k);
                }
            }
            boolean[] relaxed = new boolean[caps];
            for (int k = 0; k < caps; k++) {
                relaxed[k] = true;
                if (new PathSearch(ctx, deadlineCheck, relaxed).solve() != null) {
                    return capRef(ctx, k);
                }
            }
        } catch (DeadlineHit e) {
            return null;
        }
        return null;
    }

    /**
     * The TSA constraint that makes an infeasible section infeasible (R-5 diagnosis): a set total, then an "Ít nhất"
     * item, then a topic matrix cell, each family through {@link #blame}. Null when no family is to blame, or when
     * the deadline hit while diagnosing (the proof of infeasibility stands).
     */
    private QuotaRef blamedTsaConstraint(Prep.SubproblemContext ctx) {
        int nS = ctx.sections().size();
        int rCount = ctx.reqs().size();
        List<Integer> totals = new ArrayList<>();
        for (int s = 0; s < nS; s++) {
            if (ctx.sections().get(s).setTotal() != null) totals.add(s);
        }
        List<Integer> minimums = new ArrayList<>();
        for (int r = 0; r < rCount; r++) {
            if (ctx.reqs().get(r).minimum()) minimums.add(r);
        }
        List<int[]> cells = new ArrayList<>();
        for (int s = 0; s < nS; s++) {
            List<TopicCell> declared = ctx.sections().get(s).subjectQuota().topicMatrix();
            for (int c = 0; c < declared.size(); c++) {
                if (declared.get(c).min() > 0) cells.add(new int[]{s, c});
            }
        }
        try {
            QuotaRef blamed = blame(ctx, totals.size(), mask -> {
                boolean[] relaxed = new boolean[nS];
                for (int i = 0; i < mask.length; i++) relaxed[totals.get(i)] = mask[i];
                return new PathSearch.Relaxation(null, relaxed, null, null);
            }, i -> setTotalRef(ctx, totals.get(i)));
            if (blamed == null) {
                blamed = blame(ctx, minimums.size(), mask -> {
                    boolean[] relaxed = new boolean[rCount];
                    for (int i = 0; i < mask.length; i++) relaxed[minimums.get(i)] = mask[i];
                    return new PathSearch.Relaxation(null, null, relaxed, null);
                }, i -> ctx.reqRefs().get(minimums.get(i)));
            }
            if (blamed == null) {
                blamed = blame(ctx, cells.size(), mask -> {
                    boolean[][] relaxed = new boolean[nS][];
                    for (int s = 0; s < nS; s++) {
                        relaxed[s] = new boolean[ctx.sections().get(s).subjectQuota().topicMatrix().size()];
                    }
                    for (int i = 0; i < mask.length; i++) relaxed[cells.get(i)[0]][cells.get(i)[1]] = mask[i];
                    return new PathSearch.Relaxation(null, null, null, relaxed);
                }, i -> cellRef(ctx, cells.get(i)[0],
                        ctx.sections().get(cells.get(i)[0]).subjectQuota().topicMatrix().get(cells.get(i)[1])));
            }
            return blamed;
        } catch (DeadlineHit e) {
            return null;
        }
    }

    /**
     * The one of {@code m} constraints of a family to blame, or null when ignoring all of them still leaves the
     * section infeasible. First a constraint whose relaxation alone suffices; when two or more fail together, the
     * earliest {@code i} such that relaxing constraints {@code i..m-1} suffices, so a constraint the section can
     * still meet together with the others before it is never named.
     */
    private QuotaRef blame(Prep.SubproblemContext ctx, int m,
            java.util.function.Function<boolean[], PathSearch.Relaxation> relax,
            java.util.function.IntFunction<QuotaRef> ref) {
        if (m == 0) {
            return null;
        }
        boolean[] all = new boolean[m];
        java.util.Arrays.fill(all, true);
        if (new PathSearch(ctx, deadlineCheck, relax.apply(all)).solve() == null) {
            return null;
        }
        for (int i = 0; i < m; i++) {
            boolean[] one = new boolean[m];
            one[i] = true;
            if (new PathSearch(ctx, deadlineCheck, relax.apply(one)).solve() != null) {
                return ref.apply(i);
            }
        }
        boolean[] suffix = new boolean[m];
        suffix[m - 1] = true;
        for (int i = m - 2; i >= 1; i--) {
            suffix[i] = true;
            if (new PathSearch(ctx, deadlineCheck, relax.apply(suffix)).solve() != null) {
                return ref.apply(i);
            }
        }
        return ref.apply(0);
    }

    private static QuotaRef setTotalRef(Prep.SubproblemContext ctx, int s) {
        SectionOnPath section = ctx.sections().get(s);
        return new QuotaRef(ctx.subjectCode(), section.sectionId(), "SET_TOTAL",
                section.setTotal().min() + "-" + section.setTotal().max());
    }

    private static QuotaRef cellRef(Prep.SubproblemContext ctx, int s, TopicCell cell) {
        return new QuotaRef(ctx.subjectCode(), ctx.sections().get(s).sectionId(), "TOPIC_CELL", cell.id());
    }

    private static QuotaRef capRef(Prep.SubproblemContext ctx, int k) {
        Prep.ScopedCap cap = ctx.caps().get(k);
        return new QuotaRef(ctx.subjectCode(), ctx.sections().get(cap.section()).sectionId(), "TOPIC_CAP",
                cap.cap().id());
    }

    /**
     * A group short of usable units: names the cap whose relaxation ALONE would close the gap, that is, whose
     * blocked candidates are not over another cap as well. The count only proposes it (individual availability);
     * the cap is named when relaxing it alone lets the whole section be solved (sufficient) and, with every other
     * cap relaxed, enforcing it alone keeps the section infeasible (necessary): at most two bounded searches per
     * proposed cap. Null when no single cap does (the shortage is the source's, several caps hold the same
     * candidates, or the others must be relaxed too), or when the deadline hit while verifying (UNI-2758 R2-3).
     */
    private QuotaRef capShortage(Prep.SubproblemContext ctx, int groupUnits, long units, long[] blocked) {
        try {
            for (int k = 0; k < blocked.length; k++) {
                if (units + blocked[k] >= groupUnits && aloneNecessaryAndSufficient(ctx, k)) {
                    return capRef(ctx, k);
                }
            }
        } catch (DeadlineHit e) {
            return null;
        }
        return null;
    }

    private boolean aloneNecessaryAndSufficient(Prep.SubproblemContext ctx, int k) {
        int caps = ctx.caps().size();
        boolean[] onlyK = new boolean[caps];
        onlyK[k] = true;
        if (new PathSearch(ctx, deadlineCheck, onlyK).solve() == null) {
            return false;
        }
        if (caps == 1) {
            return true; // the shortage itself proves the section infeasible with this cap enforced
        }
        boolean[] others = new boolean[caps];
        java.util.Arrays.fill(others, true);
        others[k] = false;
        return new PathSearch(ctx, deadlineCheck, others).solve() == null;
    }

    /** The only cap candidate {@code i} of group {@code g} is over, or -1 when two or more caps hold it out. */
    private static int soleBlockingCap(Prep.SubproblemContext ctx, int g, int i) {
        int[] use = ctx.capUse()[g][i];
        int sole = -1;
        for (int k = 0; k < use.length; k++) {
            if (use[k] > ctx.caps().get(k).cap().max()) {
                if (sole >= 0) {
                    return -1;
                }
                sole = k;
            }
        }
        return sole;
    }

    /**
     * Nguồn thiếu rõ ràng trước khi giải (spec 5.4): tổng nguồn usable của một nhóm nhỏ hơn số
     * đơn vị của nó, hoặc nguồn usable của một chỉ tiêu nhỏ hơn quota. Trả id nhóm thiếu (cho
     * {@link PathResult#groupId}), null khi đủ.
     */
    private record Shortage(String groupId, QuotaRef quota) {}

    private Shortage insufficiencyReason(Prep.SubproblemContext ctx) {
        int nG = ctx.groups().size();
        List<Prep.Requirement> reqs = ctx.reqs();
        int rCount = reqs.size();
        long[] supply = new long[rCount];
        java.util.Set<String> countedForSubject = new java.util.HashSet<>();
        int scans = 0;
        boolean[][] setCounts = new boolean[nG][];
        for (int g = 0; g < nG; g++) {
            deadlineCheck.run();
            int groupUnits = ctx.groups().get(g).units();
            long units = 0;
            long[] blocked = new long[ctx.caps().size()];
            for (int i = 0; i < ctx.cands().get(g).size(); i++) {
                if ((scans++ & 0x3FF) == 0) {
                    deadlineCheck.run();
                }
                if (ctx.usable()[g][i]) {
                    units += ctx.units()[g][i];
                    int[] vec = ctx.contrib()[g][i];
                    // chỉ tiêu của nhóm (kể cả TỔNG): chỉ tính trên ứng viên usable của chính nhóm
                    for (int r = ctx.reqFrom()[g]; r < ctx.reqTo()[g]; r++) {
                        if ((scans++ & 0x3FF) == 0) {
                            deadlineCheck.run();
                        }
                        supply[r] += vec[r];
                    }
                    int[] slot = ctx.slotBlocks()[g];
                    for (int r = slot[0]; r < slot[1]; r++) {
                        supply[r] += vec[r];
                    }
                    // chỉ tiêu phía môn của section chứa nhóm g: hợp nguồn của các nhóm cùng
                    // section, mỗi ứng viên (theo khóa) đếm một lần (R2-3)
                    if (countedForSubject.add(ctx.sectionOf()[g] + ":"
                            + java.util.Arrays.toString(ctx.keys()[g][i]))) {
                        int[] blk = ctx.subjectBlocks()[ctx.sectionOf()[g]];
                        for (int r = blk[0]; r < blk[1]; r++) {
                            if ((scans++ & 0x3FF) == 0) {
                                deadlineCheck.run();
                            }
                            supply[r] += vec[r];
                        }
                    }
                } else if (ctx.capBlock()[g][i] >= 0) {
                    int sole = soleBlockingCap(ctx, g, i);
                    if (sole >= 0) {
                        blocked[sole] += ctx.units()[g][i];
                    }
                }
            }
            if (units < groupUnits) {
                return new Shortage(ctx.groups().get(g).group().groupId(), capShortage(ctx, groupUnits, units, blocked));
            }
            if (ctx.groups().get(g).group().kind() == GroupQuota.GroupKind.FLEXIBLE_SET) {
                boolean[] reachable = new boolean[groupUnits + 1];
                reachable[0] = true;
                for (int i = 0; i < ctx.cands().get(g).size(); i++) {
                    if ((scans++ & 0x3FF) == 0) deadlineCheck.run();
                    if (!ctx.usable()[g][i]) continue;
                    int size = ctx.units()[g][i];
                    for (int sum = groupUnits; sum >= size; sum--) {
                        reachable[sum] |= reachable[sum - size];
                    }
                }
                if (!reachable[groupUnits]) {
                    return new Shortage(ctx.groups().get(g).group().groupId(), null);
                }
            }
            if (ctx.groups().get(g).group().kind() == GroupQuota.GroupKind.RANGED_SET) {
                GroupQuota.SetRange range = ctx.groups().get(g).group().setRange();
                boolean[] counts = setCounts(ctx, g, setCounts);
                boolean fits = false;
                for (int k = range.minSets(); k <= range.maxSets() && k < counts.length; k++) {
                    fits |= counts[k];
                }
                if (!fits) {
                    return new Shortage(ctx.groups().get(g).group().groupId(), null);
                }
            }
        }
        // a short "Ít nhất" item is named before the free share (REST) it leaves unfillable
        for (int r = 0; r < rCount; r++) {
            if (reqs.get(r).minimum() && supply[r] < reqs.get(r).quota()) {
                return new Shortage(null, ctx.reqRefs().get(r));
            }
        }
        for (int r = 0; r < rCount; r++) {
            if (supply[r] < reqs.get(r).quota()) {
                // tìm nhóm sở hữu chỉ tiêu để báo (chỉ tiêu phía môn không có nhóm riêng)
                String owner = null;
                for (int g = 0; g < nG; g++) {
                    if (r >= ctx.reqFrom()[g] && r < ctx.reqTo()[g]) {
                        owner = ctx.groups().get(g).group().groupId();
                        break;
                    }
                }
                return new Shortage(owner, ctx.reqRefs().get(r));
            }
        }
        QuotaRef sets = setTotalShortage(ctx, setCounts);
        if (sets != null) {
            return new Shortage(null, sets);
        }
        QuotaRef cell = cellShortage(ctx);
        if (cell != null) {
            return new Shortage(null, cell);
        }
        return null;
    }

    /**
     * {@code counts[k]}: k usable candidates of set group {@code g} have exactly the group's units together, so the
     * group can be filled with k sets on its own (bounded knapsack over set sizes, identity ignored). Kept in
     * {@code memo[g]}.
     */
    private boolean[] setCounts(Prep.SubproblemContext ctx, int g, boolean[][] memo) {
        if (memo[g] != null) {
            return memo[g];
        }
        GroupQuota group = ctx.groups().get(g).group();
        int units = ctx.groups().get(g).units();
        int maxK = group.kind() == GroupQuota.GroupKind.SET ? group.setCount()
                : group.kind() == GroupQuota.GroupKind.RANGED_SET ? Math.min(units, group.setRange().maxSets()) : units;
        int[] freq = new int[units + 1];
        for (int i = 0; i < ctx.cands().get(g).size(); i++) {
            if ((i & 0x3FF) == 0) deadlineCheck.run();
            int size = ctx.units()[g][i];
            if (ctx.usable()[g][i] && size >= 1 && size <= units) freq[size]++;
        }
        boolean[][] reach = new boolean[maxK + 1][units + 1];
        reach[0][0] = true;
        int steps = 0;
        for (int size = 1; size <= units; size++) {
            int copies = Math.min(freq[size], Math.min(maxK, units / size));
            for (int copy = 0; copy < copies; copy++) {
                for (int k = maxK; k >= 1; k--) {
                    for (int sum = units; sum >= size; sum--) {
                        if ((steps++ & 0x3FF) == 0) deadlineCheck.run();
                        reach[k][sum] |= reach[k - 1][sum - size];
                    }
                }
            }
        }
        boolean[] counts = new boolean[maxK + 1];
        for (int k = 0; k <= maxK; k++) counts[k] = reach[k][units];
        memo[g] = counts;
        return counts;
    }

    /** A section whose set groups cannot together take a number of sets within its {@link SectionOnPath.SetTotal}. */
    private QuotaRef setTotalShortage(Prep.SubproblemContext ctx, boolean[][] memo) {
        for (int s = 0; s < ctx.sections().size(); s++) {
            SectionOnPath.SetTotal total = ctx.sections().get(s).setTotal();
            if (total == null) continue;
            boolean[] totals = {true};
            for (int g = 0; g < ctx.groups().size(); g++) {
                GroupQuota group = ctx.groups().get(g).group();
                if (ctx.sectionOf()[g] != s || group.kind() == GroupQuota.GroupKind.SINGLE) continue;
                boolean[] counts = setCounts(ctx, g, memo).clone();
                if (group.kind() == GroupQuota.GroupKind.RANGED_SET) {
                    for (int k = 0; k < counts.length; k++) {
                        counts[k] &= k >= group.setRange().minSets();
                    }
                }
                boolean[] next = new boolean[totals.length + counts.length - 1];
                for (int a = 0; a < totals.length; a++) {
                    for (int k = 0; totals[a] && k < counts.length; k++) {
                        next[a + k] |= counts[k];
                    }
                }
                totals = next;
            }
            boolean fits = false;
            for (int k = total.min(); k <= total.max() && k < totals.length; k++) {
                fits |= totals[k];
            }
            if (!fits) {
                return setTotalRef(ctx, s);
            }
        }
        return null;
    }

    /**
     * A topic matrix cell the usable source of its section cannot fill: alone (fewer matching units than its
     * minimum), or jointly (every unit fills at most one cell): then a cell whose removal lets the others fit, else
     * the earliest {@code i} such that removing cells {@code i..m-1} does, as {@link #blame}. Each candidate counts
     * once per section.
     */
    private QuotaRef cellShortage(Prep.SubproblemContext ctx) {
        for (int s = 0; s < ctx.sections().size(); s++) {
            List<TopicCell> cells = new ArrayList<>();
            for (TopicCell cell : ctx.sections().get(s).subjectQuota().topicMatrix()) {
                if (cell.min() > 0) cells.add(cell);
            }
            if (cells.isEmpty()) continue;
            List<CountingUnit> units = new ArrayList<>();
            java.util.Set<String> seen = new java.util.HashSet<>();
            for (int g = 0; g < ctx.groups().size(); g++) {
                if (ctx.sectionOf()[g] != s) continue;
                for (int i = 0; i < ctx.cands().get(g).size(); i++) {
                    if ((i & 0x3FF) == 0) deadlineCheck.run();
                    if (ctx.usable()[g][i] && seen.add(java.util.Arrays.toString(ctx.keys()[g][i]))) {
                        units.addAll(ctx.cands().get(g).get(i).units());
                    }
                }
            }
            int m = cells.size();
            boolean[][] matches = new boolean[m][units.size()];
            int steps = 0;
            for (int c = 0; c < m; c++) {
                int supply = 0;
                for (int u = 0; u < units.size(); u++) {
                    if ((steps++ & 0x3FF) == 0) deadlineCheck.run();
                    matches[c][u] = cells.get(c).matches(units.get(u));
                    if (matches[c][u]) supply++;
                }
                if (supply < cells.get(c).min()) {
                    return cellRef(ctx, s, cells.get(c));
                }
            }
            boolean[] dropped = new boolean[m];
            if (cellsFit(cells, matches, units.size(), dropped)) continue;
            int blamed = 0;
            for (int c = 0; c < m && blamed == 0; c++) {
                boolean[] one = new boolean[m];
                one[c] = true;
                if (cellsFit(cells, matches, units.size(), one)) blamed = c + 1;
            }
            for (int c = m - 1; c >= 1 && blamed == 0; c--) {
                dropped[c] = true;
                if (c < m - 1 && cellsFit(cells, matches, units.size(), dropped)) blamed = c + 1;
            }
            return cellRef(ctx, s, cells.get(Math.max(blamed - 1, 0)));
        }
        return null;
    }

    /** The cells not {@code dropped} can all reach their minimum together, every unit filling at most one cell. */
    private boolean cellsFit(List<TopicCell> cells, boolean[][] matches, int units, boolean[] dropped) {
        int cellBase = 1 + units;
        int sink = cellBase + cells.size();
        MaxFlow.Dinic flow = new MaxFlow.Dinic(sink + 1);
        long need = 0;
        for (int c = 0; c < cells.size(); c++) {
            if (dropped[c]) continue;
            need += cells.get(c).min();
            flow.addEdge(cellBase + c, sink, cells.get(c).min());
        }
        for (int u = 0; u < units; u++) {
            if ((u & 0x3FF) == 0) deadlineCheck.run();
            flow.addEdge(0, 1 + u, 1);
            for (int c = 0; c < cells.size(); c++) {
                if (!dropped[c] && matches[c][u]) flow.addEdge(1 + u, cellBase + c, 1);
            }
        }
        return flow.maxFlow(0, sink, deadlineCheck) == need;
    }

    /** Nhóm g có ít nhất một chỉ tiêu riêng (ô, năng lực, nhóm MAPID, chủ đề) ngoài TỔNG/phân hoạch môn. */
    private boolean hasOwnDims(Prep.SubproblemContext ctx, int g) {
        GroupQuota q = ctx.groups().get(g).group();
        return q.matrix() != null || !q.competencies().isEmpty()
                || !q.mapidGroups().isEmpty() || !q.topicQuotas().isEmpty()
                || (q.slotParent() != null && !q.slotParent().topicQuotas().isEmpty());
    }
}
