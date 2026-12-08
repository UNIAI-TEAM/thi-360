package vn.unicom.thi360.exam.domain.solver;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Quay lui có cắt nhánh cho một bài toán con theo môn (spec 5.4 bước 2), trên <b>lớp đóng góp</b>
 * chứ không trên từng câu.
 *
 * <p>Ba tầng theo spec, lồng vào một phép duyệt duy nhất để đảm bảo duyệt hết:
 * <ol>
 *   <li><b>Chùm trước</b>: cặp (nhóm, lớp) của ứng viên nhiều đơn vị được duyệt trước — mỗi chùm
 *       một vector, lấy nguyên.</li>
 *   <li><b>Số theo lớp</b>: với từng cặp (nhóm g, lớp c) quyết định số ứng viên lấy từ c. Cắt nhánh
 *       bằng cận cung còn lại của từng chỉ tiêu (suffix supply), số đơn vị còn thiếu của nhóm và số
 *       thành viên còn lại của lớp (thành viên dùng chung giữa các nhóm).</li>
 *   <li><b>Câu cụ thể</b>: ngay khi chốt số take của một cặp, duyệt tổ hợp thành viên của cặp đó
 *       không trùng khóa (questionId/childId) với thành viên đã chọn; thất bại thì quay lui ngay
 *       trong cặp trước khi thử số take khác — do đó kết quả là đầy đủ, không sót nghiệm vì xung
 *       đột khóa giữa các nhóm.</li>
 * </ol>
 *
 * <p>Thứ tự duyệt xác định: chùm trước, rồi theo nhóm và lớp; riêng bài toán con có cận MAPID
 * hoặc chỉ tiêu chủ đề do biên dịch MAPID MATRIX phát ra ({@link TopicQuota#mapid}) duyệt nhóm có
 * chỉ tiêu chủ đề MATRIX trước (R5-1: đề kế thừa phải giữ nguyên thứ tự và cùng một đề cho một hạt
 * giống, kể cả khi một section anh em cùng môn ở mode MATRIX nhưng không có luật nào). Thành viên
 * theo thứ tự ứng viên (cố định với CHECK, xáo với GENERATE).
 */
final class PathSearch {

    private final Prep.SubproblemContext ctx;
    private final Runnable deadlineCheck;

    // lớp đóng góp
    private final List<int[]> classVecs = new ArrayList<>();
    private final List<String> classTopicSets = new ArrayList<>();
    private final Map<String, Integer> classOf = new HashMap<>();
    private final List<List<int[]>> members = new ArrayList<>(); // members[c] = các (g, i)
    private int[] consumed; // số thành viên đã lấy của từng lớp

    // cặp (nhóm, lớp) theo thứ tự duyệt
    private int nPairs;
    private int[] pairGroup;
    private int[] pairClass;
    private List<int[]>[] pairMembers; // thành viên (g, c) theo thứ tự ứng viên
    private int[] pairUnits;   // đơn vị một thành viên của cặp
    private boolean[] independentPair; // fallback when keys are not a clean entity partition
    private boolean cleanIdentityPartition;
    private boolean[] usedEntity;
    private int[] pickedEntities;
    private int pickedLen;
    private int[][] memberEntity;
    private int[][] memberProfile;
    private int[] pairProfileCount;

    private int[][] pairVec;   // vector đóng góp của cặp
    private int[][] suffixMax; // suffixMax[p][r] cung tối đa còn lại của chỉ tiêu r từ cặp p trở đi
    private int[][] suffixUnits; // suffixUnits[p][g] đơn vị tối đa còn lấy của nhóm g từ cặp p

    private int[] rem;       // chỉ tiêu còn thiếu
    private int[] remUnits;  // đơn vị còn thiếu của từng nhóm
    private List<int[]>[] chosen; // thành viên đã chọn của từng cặp
    private final Set<String> usedKeys = new HashSet<>();
    private long steps;

    // upper bounds (TopicCap): cap vector of each class, cap budget still free, caps to ignore (diagnosis only)
    private final List<int[]> classCaps = new ArrayList<>();
    private int[] capRem;
    private final boolean[] relaxed;

    // Independent upper bounds for topic minima; active only when the sub-problem has a MAPID cap,
    // a MATRIX-compiled quota or a topic matrix cell (topicOpt). The final flow still enforces exclusive
    // assignment per scope.
    private record TopicNeed(int section, String groupScope, int count, boolean perCandidate,
            java.util.function.BiPredicate<String, CountingUnit> matches) {}
    private record TopicScope(int section, String id) {}
    private boolean topicOpt;
    private int[][] pairTopic;
    private long[][] suffixTopic;
    private int[] topicTarget;
    private int[] topicSelected;

    // Set counts (TSA R-5): sets[g] taken by set group g, within [minSets[g], maxSets[g]] for RANGED_SET; secSets[s]
    // taken over every set group of section s, within its SetTotal. Tracked only when some group is RANGED_SET or
    // some section has a SetTotal, so the search of every other sub-problem is unchanged.
    private boolean trackSets;
    private boolean[] setGroup;
    private int[] sets;
    private int[] minSets;
    private int[] maxSets;
    private int[] secSets;
    private int[] secMin;
    private int[] secMax;
    private int[][] suffixSets;
    private int[][] suffixSecSets;
    private boolean[] minimumReq;
    private static final int[] NONE = new int[0];

    PathSearch(Prep.SubproblemContext ctx, Runnable deadlineCheck) {
        this(ctx, deadlineCheck, Relaxation.NONE);
    }

    /** {@code relaxed[k]} true ignores cap k: only to tell which cap makes an infeasible section infeasible. */
    PathSearch(Prep.SubproblemContext ctx, Runnable deadlineCheck, boolean[] relaxed) {
        this(ctx, deadlineCheck, new Relaxation(relaxed, null, null, null));
    }

    /** A search that ignores the constraints {@code relaxation} names: only to tell which one makes a section infeasible. */
    PathSearch(Prep.SubproblemContext ctx, Runnable deadlineCheck, Relaxation relaxation) {
        this.ctx = ctx;
        this.deadlineCheck = deadlineCheck;
        this.relaxed = relaxation.caps();
        this.relaxation = relaxation;
    }

    /**
     * Constraints a diagnostic search ignores. Each array is nullable (nothing relaxed).
     *
     * @param caps     {@code caps[k]}: cap k of {@link Prep.SubproblemContext#caps()}
     * @param setTotals {@code setTotals[s]}: the {@link SectionOnPath.SetTotal} of section s
     * @param reqs     {@code reqs[r]}: the "Ít nhất" requirement r (only {@link Prep.Requirement#minimum()} ones)
     * @param cells    {@code cells[s][c]}: cell c of the topic matrix of section s
     */
    record Relaxation(boolean[] caps, boolean[] setTotals, boolean[] reqs, boolean[][] cells) {
        static final Relaxation NONE = new Relaxation(null, null, null, null);

        boolean setTotal(int section) {
            return setTotals != null && setTotals[section];
        }

        boolean cell(int section, int cell) {
            return cells != null && cells[section] != null && cells[section][cell];
        }
    }

    private final Relaxation relaxation;

    /**
     * Chạy tìm kiếm.
     *
     * @return đề chứng minh theo nhóm (chỉ số ứng viên mỗi nhóm), null khi duyệt hết mà không có
     *         lời giải
     */
    List<List<Integer>> solve() {
        buildClasses();
        buildPairs();
        int rCount = ctx.reqs().size();
        rem = new int[rCount];
        minimumReq = new boolean[rCount];
        for (int r = 0; r < rCount; r++) {
            Prep.Requirement req = ctx.reqs().get(r);
            minimumReq[r] = req.minimum();
            boolean dropped = req.minimum() && relaxation.reqs() != null && relaxation.reqs()[r];
            rem[r] = dropped ? 0 : req.quota();
        }
        remUnits = new int[ctx.groups().size()];
        for (int g = 0; g < remUnits.length; g++) {
            remUnits[g] = ctx.groups().get(g).units();
        }
        consumed = new int[classVecs.size()];
        capRem = new int[ctx.caps().size()];
        for (int k = 0; k < capRem.length; k++) {
            capRem[k] = relaxed != null && relaxed[k] ? Integer.MAX_VALUE / 2 : ctx.caps().get(k).cap().max();
        }
        @SuppressWarnings("unchecked")
        List<int[]>[] ch = new List[nPairs];
        chosen = ch;
        if (!search()) {
            return null;
        }
        List<List<Integer>> picked = new ArrayList<>(ctx.groups().size());
        for (int g = 0; g < ctx.groups().size(); g++) {
            picked.add(new ArrayList<>());
        }
        for (int p = 0; p < nPairs; p++) {
            if (chosen[p] != null) {
                for (int[] m : chosen[p]) {
                    picked.get(pairGroup[p]).add(m[1]);
                }
            }
        }
        return picked;
    }

    private List<List<Integer>> selectedIndices() {
        List<List<Integer>> selected = new ArrayList<>(ctx.groups().size());
        for (int g = 0; g < ctx.groups().size(); g++) selected.add(new ArrayList<>());
        for (int p = 0; p < nPairs; p++) {
            if (chosen[p] != null) {
                for (int[] member : chosen[p]) selected.get(pairGroup[p]).add(member[1]);
            }
        }
        return selected;
    }

    // ---------------------------------------------------------------- lớp đóng góp

    /** Gom ứng viên usable thành lớp theo vector đóng góp; thành viên = (nhóm, chỉ số ứng viên). */
    private void buildClasses() {
        int nG = ctx.groups().size();
        for (int g = 0; g < nG; g++) {
            List<PathCandidate> pool = ctx.cands().get(g);
            for (int i = 0; i < pool.size(); i++) {
                if ((i & 0x3FF) == 0) {
                    deadlineCheck.run();
                }
                if (!usable(g, i)) {
                    continue;
                }
                int[] vec = ctx.contrib()[g][i];
                String topicSet = TopicAssignments.signature(ctx, g, i, pool.get(i));
                String signature = topicSet + Arrays.toString(vec);
                Integer c = classOf.get(signature);
                if (c == null) {
                    c = classVecs.size();
                    classOf.put(signature, c);
                    classVecs.add(vec);
                    classTopicSets.add(topicSet);
                    classCaps.add(ctx.capUse()[g][i]);
                    members.add(new ArrayList<>());
                }
                members.get(c).add(new int[]{g, i});
            }
        }
    }

    /**
     * Usable for the search: a candidate that only a relaxed cap kept out of the pool counts as usable again,
     * so the diagnosis can tell whether that cap is what makes the section infeasible.
     */
    private boolean usable(int g, int i) {
        if (ctx.usable()[g][i]) {
            return true;
        }
        if (relaxed == null || ctx.capBlock()[g][i] < 0) {
            return false;
        }
        int[] use = ctx.capUse()[g][i];
        for (int k = 0; k < use.length; k++) {
            if (use[k] > ctx.caps().get(k).cap().max() && !relaxed[k]) {
                return false;
            }
        }
        return true;
    }

    /**
     * Cặp (nhóm, lớp): ứng viên nhiều đơn vị trước, rồi theo nhóm và lớp; khi {@link #topicOpt} bật,
     * nhóm có chỉ tiêu chủ đề tối thiểu được duyệt trước. Mỗi (g, c) xuất hiện đúng một lần.
     */
    @SuppressWarnings("unchecked")
    private void buildPairs() {
        List<int[]> pairs = new ArrayList<>();
        for (int c = 0; c < classVecs.size(); c++) {
            if ((c & 0x3FF) == 0) {
                deadlineCheck.run();
            }
            int lastG = -1;
            for (int[] m : members.get(c)) {
                if ((steps++ & 0x3FF) == 0) {
                    deadlineCheck.run();
                }
                if (m[0] != lastG) {
                    pairs.add(new int[]{m[0], c,
                            TopicAssignments.eligibilityScore(ctx, m[0], ctx.cands().get(m[0]).get(m[1]))});
                    lastG = m[0];
                }
            }
        }
        // R5-1 (chặt): ưu tiên nhóm có chỉ tiêu chủ đề và cận cung chủ đề chỉ khi bài toán con thật
        // sự có nội dung MAPID — một cận TopicCap hoặc một chỉ tiêu chủ đề do biên dịch MATRIX phát
        // ra (TopicQuota.mapid). Cờ mode của section anh em không đủ: một section MATRIX rỗng luật
        // không được đổi thứ tự duyệt của các nhóm kế thừa.
        topicOpt = !ctx.caps().isEmpty() || hasMatrixTopicMin() || hasTopicCells();
        boolean[] groupHasTopicMin = new boolean[ctx.groups().size()];
        for (int g = 0; topicOpt && g < groupHasTopicMin.length; g++) {
            GroupQuota group = ctx.groups().get(g).group();
            List<TopicQuota> own = group.slotParent() == null
                    ? group.topicQuotas() : group.slotParent().topicQuotas();
            for (TopicQuota quota : own) {
                if (isMatrixTopicMin(quota)) {
                    groupHasTopicMin[g] = true;
                    break;
                }
            }
        }
        pairs.sort((a, b) -> {
            int ua = unitsOfMember(a[0], a[1]);
            int ub = unitsOfMember(b[0], b[1]);
            if (ua != ub) {
                return Integer.compare(ub, ua);
            }
            if (groupHasTopicMin[a[0]] != groupHasTopicMin[b[0]]) {
                return groupHasTopicMin[a[0]] ? -1 : 1;
            }
            if (a[0] != b[0]) {
                return Integer.compare(a[0], b[0]);
            }
            int byEligibility = Integer.compare(b[2], a[2]);
            if (byEligibility != 0) return byEligibility;
            int byTopicSet = classTopicSets.get(a[1]).compareTo(classTopicSets.get(b[1]));
            if (byTopicSet != 0) return byTopicSet;
            return Integer.compare(a[1], b[1]);
        });
        nPairs = pairs.size();
        pairGroup = new int[nPairs];
        pairClass = new int[nPairs];
        pairMembers = new List[nPairs];
        pairUnits = new int[nPairs];
        pairVec = new int[nPairs][];
        int nG = ctx.groups().size();
        for (int p = 0; p < nPairs; p++) {
            if ((p & 0x3FF) == 0) {
                deadlineCheck.run();
            }
            int g = pairs.get(p)[0];
            int c = pairs.get(p)[1];
            pairGroup[p] = g;
            pairClass[p] = c;
            // vector charge của cặp: chỉ chỉ tiêu phía môn của section chứa nhóm + chỉ tiêu của
            // chính nhóm — đóng góp vào TỔNG của nhóm khác (matcher khớp mọi đơn vị) và chỉ tiêu
            // phía môn của section khác không được trừ ở cặp này (R2-3)
            int[] full = classVecs.get(c);
            int[] masked = new int[full.length];
            int[] blk = ctx.subjectBlocks()[ctx.sectionOf()[g]];
            int[] slot = ctx.slotBlocks()[g];
            for (int r = 0; r < full.length; r++) {
                if ((r >= blk[0] && r < blk[1]) || (r >= ctx.reqFrom()[g] && r < ctx.reqTo()[g])
                        || (r >= slot[0] && r < slot[1])) {
                    masked[r] = full[r];
                }
            }
            pairVec[p] = masked;
            List<int[]> ms = new ArrayList<>();
            for (int[] m : members.get(c)) {
                if ((steps++ & 0x3FF) == 0) {
                    deadlineCheck.run();
                }
                if (m[0] == g) {
                    ms.add(m);
                }
            }
            pairMembers[p] = ms;
            pairUnits[p] = unitsOfMember(g, c);
        }
        buildTopicBounds();
        buildSetBounds();
        buildIdentityProfiles();
        // cận cung còn lại: mỗi chỉ tiêu, tổng tối đa có thể cộng từ cặp p trở đi
        int rCount = ctx.reqs().size();
        suffixMax = new int[nPairs + 1][rCount];
        suffixUnits = new int[nPairs + 1][nG];
        for (int p = nPairs - 1; p >= 0; p--) {
            if ((p & 0x3FF) == 0) {
                deadlineCheck.run();
            }
            int[] vec = pairVec[p];
            for (int r = 0; r < rCount; r++) {
                if ((steps++ & 0x3FF) == 0) {
                    deadlineCheck.run();
                }
                int q = ctx.reqs().get(r).quota();
                suffixMax[p][r] = suffixMax[p + 1][r]
                        + (int) Math.min((long) vec[r] * pairMembers[p].size(), (long) q);
            }
            for (int g = 0; g < nG; g++) {
                if ((steps++ & 0x3FF) == 0) {
                    deadlineCheck.run();
                }
                suffixUnits[p][g] = suffixUnits[p + 1][g];
            }
            suffixUnits[p][pairGroup[p]] += pairUnits[p] * pairMembers[p].size();
        }
    }

    private static final class IntSlice {
        private static final IntSlice EMPTY = new IntSlice(new int[0], 0);
        private final int[] data;
        private final int from;
        private final int hash;

        IntSlice(int[] data, int from) {
            this.data = data;
            this.from = from;
            int h = 1;
            for (int i = from; i < data.length; i++) {
                h = 31 * h + data[i];
            }
            this.hash = h;
        }

        @Override
        public int hashCode() {
            return hash;
        }

        @Override
        public boolean equals(Object obj) {
            if (this == obj) return true;
            if (!(obj instanceof IntSlice o) || hash != o.hash) return false;
            int len = data.length - from;
            if (len != o.data.length - o.from) return false;
            return Arrays.equals(data, from, data.length, o.data, o.from, o.data.length);
        }
    }

    /**
     * Khi khóa danh tính chia sạch các ứng viên thành các thực thể rời nhau (trường hợp chuẩn của mọi
     * câu đơn và chùm câu thật), gán mã thực thể nguyên và gom các thành viên cùng cặp có cùng tập
     * xuất hiện ở các cặp phía sau ({@code q > p}) thành một hồ sơ đối xứng. Nếu gặp dữ liệu giả lập
     * chồng lấp một phần tập khóa thì quay về nhánh {@code usedKeys} + {@code independentPair}.
     */
    private void buildIdentityProfiles() {
        Map<Set<String>, Integer> setToEntity = new HashMap<>();
        Map<String, Integer> keyToEntity = new HashMap<>();
        boolean clean = true;
        int[][] mEntity = new int[nPairs][];
        for (int p = 0; p < nPairs && clean; p++) {
            int g = pairGroup[p];
            List<int[]> ms = pairMembers[p];
            mEntity[p] = new int[ms.size()];
            Set<Integer> seenInPair = new HashSet<>(ms.size() * 2);
            for (int m = 0; m < ms.size(); m++) {
                if ((steps++ & 0x3FF) == 0) {
                    deadlineCheck.run();
                }
                String[] ks = ctx.keys()[g][ms.get(m)[1]];
                if (ks.length == 0) {
                    clean = false;
                    break;
                }
                Set<String> keySet = ks.length == 1 ? Set.of(ks[0]) : new HashSet<>(Arrays.asList(ks));
                Integer eid = setToEntity.get(keySet);
                if (eid == null) {
                    for (String k : keySet) {
                        if (keyToEntity.containsKey(k)) {
                            clean = false;
                            break;
                        }
                    }
                    if (!clean) {
                        break;
                    }
                    eid = setToEntity.size();
                    setToEntity.put(keySet, eid);
                    for (String k : keySet) {
                        keyToEntity.put(k, eid);
                    }
                }
                if (!seenInPair.add(eid)) {
                    clean = false;
                    break;
                }
                mEntity[p][m] = eid;
            }
        }
        if (clean) {
            cleanIdentityPartition = true;
            int entityCount = setToEntity.size();
            usedEntity = new boolean[entityCount];
            pickedEntities = new int[entityCount];
            pickedLen = 0;
            memberEntity = mEntity;
            int[] occ = new int[entityCount];
            for (int p = 0; p < nPairs; p++) {
                for (int eid : mEntity[p]) {
                    occ[eid]++;
                }
            }
            int[][] occPairs = new int[entityCount][];
            int[] fill = new int[entityCount];
            for (int p = 0; p < nPairs; p++) {
                for (int eid : mEntity[p]) {
                    if (occ[eid] > 1) {
                        if (occPairs[eid] == null) {
                            occPairs[eid] = new int[occ[eid]];
                        }
                        occPairs[eid][fill[eid]++] = p;
                    }
                }
            }
            memberProfile = new int[nPairs][];
            pairProfileCount = new int[nPairs];
            Map<IntSlice, Integer> profileIds = new HashMap<>();
            for (int p = 0; p < nPairs; p++) {
                int len = mEntity[p].length;
                memberProfile[p] = new int[len];
                profileIds.clear();
                for (int m = 0; m < len; m++) {
                    if ((steps++ & 0x3FF) == 0) {
                        deadlineCheck.run();
                    }
                    int eid = mEntity[p][m];
                    IntSlice slice = IntSlice.EMPTY;
                    int[] pairsOfEntity = occPairs[eid];
                    if (pairsOfEntity != null) {
                        int idx = Arrays.binarySearch(pairsOfEntity, p);
                        if (idx + 1 < pairsOfEntity.length) {
                            slice = new IntSlice(pairsOfEntity, idx + 1);
                        }
                    }
                    Integer prof = profileIds.get(slice);
                    if (prof == null) {
                        prof = profileIds.size();
                        profileIds.put(slice, prof);
                    }
                    memberProfile[p][m] = prof;
                }
                pairProfileCount[p] = profileIds.size();
            }
            return;
        }
        cleanIdentityPartition = false;
        independentPair = new boolean[nPairs];
        Arrays.fill(independentPair, true);
        Map<String, Integer> keyOwner = new HashMap<>();
        for (int p = 0; p < nPairs; p++) {
            int g = pairGroup[p];
            for (int[] member : pairMembers[p]) {
                if ((steps++ & 0x3FF) == 0) {
                    deadlineCheck.run();
                }
                for (String key : ctx.keys()[g][member[1]]) {
                    if ((steps++ & 0x3FF) == 0) {
                        deadlineCheck.run();
                    }
                    Integer other = keyOwner.putIfAbsent(key, p);
                    if (other != null) {
                        independentPair[p] = false;
                        independentPair[other] = false;
                    }
                }
            }
        }
    }

    /** A minimum {@link TopicQuota} compiled from a MAPID MATRIX rule. */
    private static boolean isMatrixTopicMin(TopicQuota quota) {
        return quota.count() > 0 && quota.mapid();
    }

    /** The sub-problem carries at least one MATRIX-compiled topic minimum (section or group scope). */
    private boolean hasMatrixTopicMin() {
        for (int s = 0; s < ctx.sections().size(); s++) {
            for (TopicQuota quota : ctx.sections().get(s).subjectQuota().topicQuotas()) {
                if (isMatrixTopicMin(quota)) return true;
            }
        }
        for (int g = 0; g < ctx.groups().size(); g++) {
            GroupQuota group = ctx.groups().get(g).group();
            List<TopicQuota> own = group.slotParent() == null
                    ? group.topicQuotas() : group.slotParent().topicQuotas();
            for (TopicQuota quota : own) {
                if (isMatrixTopicMin(quota)) return true;
            }
        }
        return false;
    }

    /** Some section of the sub-problem has a topic matrix cell with a positive minimum. */
    private boolean hasTopicCells() {
        for (SectionOnPath section : ctx.sections()) {
            for (TopicCell cell : section.subjectQuota().topicMatrix()) {
                if (cell.min() > 0) return true;
            }
        }
        return false;
    }

    private void buildTopicBounds() {
        topicTarget = new int[0];
        topicSelected = new int[0];
        pairTopic = new int[0][];
        suffixTopic = new long[0][];
        if (!topicOpt) {
            return;
        }
        List<TopicNeed> needs = new ArrayList<>();
        for (int s = 0; s < ctx.sections().size(); s++) {
            for (TopicQuota quota : ctx.sections().get(s).subjectQuota().topicQuotas()) {
                if (quota.count() > 0) needs.add(new TopicNeed(s, null, quota.count(), quota.mapid(), quota::matches));
            }
            List<TopicCell> cells = ctx.sections().get(s).subjectQuota().topicMatrix();
            for (int c = 0; c < cells.size(); c++) {
                TopicCell cell = cells.get(c);
                if (cell.min() > 0 && !relaxation.cell(s, c)) {
                    needs.add(new TopicNeed(s, null, cell.min(), false, (scope, unit) -> cell.matches(unit)));
                }
            }
        }
        Set<TopicScope> seen = new HashSet<>();
        for (int g = 0; g < ctx.groups().size(); g++) {
            GroupQuota group = ctx.groups().get(g).group();
            String scope = TopicAssignments.scopeId(group);
            if (!seen.add(new TopicScope(ctx.sectionOf()[g], scope))) continue;
            List<TopicQuota> quotas = group.slotParent() == null
                    ? group.topicQuotas() : group.slotParent().topicQuotas();
            for (TopicQuota quota : quotas) {
                if (quota.count() > 0) needs.add(new TopicNeed(ctx.sectionOf()[g], scope, quota.count(), quota.mapid(), quota::matches));
            }
        }
        int nQ = needs.size();
        topicTarget = new int[nQ];
        topicSelected = new int[nQ];
        if (nQ == 0) {
            return;
        }
        for (int q = 0; q < nQ; q++) topicTarget[q] = needs.get(q).count();
        pairTopic = new int[nPairs][nQ];
        for (int p = 0; p < nPairs; p++) {
            int g = pairGroup[p];
            GroupQuota group = ctx.groups().get(g).group();
            boolean perSet = group.countsMapidPerSet();
            String scope = TopicAssignments.scopeId(group);
            PathCandidate candidate = ctx.cands().get(g).get(pairMembers[p].getFirst()[1]);
            for (int q = 0; q < nQ; q++) {
                if ((steps++ & 0x3FF) == 0) deadlineCheck.run();
                TopicNeed need = needs.get(q);
                if (need.section() != ctx.sectionOf()[g]
                        || (need.groupScope() != null && !need.groupScope().equals(scope))) continue;
                for (CountingUnit unit : candidate.units()) {
                    if (need.matches().test(scope, unit)) {
                        pairTopic[p][q]++;
                        if (need.perCandidate() && perSet) break;
                    }
                }
            }
        }
        suffixTopic = new long[nPairs + 1][nQ];
        for (int p = nPairs - 1; p >= 0; p--) {
            long size = pairMembers[p].size();
            for (int q = 0; q < nQ; q++) {
                suffixTopic[p][q] = suffixTopic[p + 1][q] + size * pairTopic[p][q];
            }
        }
    }

    /** Set count bounds (TSA R-5): per RANGED_SET group and per section with a {@link SectionOnPath.SetTotal}. */
    private void buildSetBounds() {
        int nG = ctx.groups().size();
        int nS = ctx.sections().size();
        for (int g = 0; g < nG && !trackSets; g++) {
            trackSets = ctx.groups().get(g).group().kind() == GroupQuota.GroupKind.RANGED_SET;
        }
        for (int s = 0; s < nS && !trackSets; s++) {
            trackSets = !relaxation.setTotal(s) && ctx.sections().get(s).setTotal() != null;
        }
        sets = NONE;
        secSets = NONE;
        if (!trackSets) {
            return;
        }
        setGroup = new boolean[nG];
        sets = new int[nG];
        minSets = new int[nG];
        maxSets = new int[nG];
        for (int g = 0; g < nG; g++) {
            GroupQuota group = ctx.groups().get(g).group();
            setGroup[g] = group.kind() != GroupQuota.GroupKind.SINGLE;
            maxSets[g] = Integer.MAX_VALUE;
            if (group.kind() == GroupQuota.GroupKind.RANGED_SET) {
                minSets[g] = group.setRange().minSets();
                maxSets[g] = group.setRange().maxSets();
            }
        }
        secSets = new int[nS];
        secMin = new int[nS];
        secMax = new int[nS];
        for (int s = 0; s < nS; s++) {
            SectionOnPath.SetTotal total = relaxation.setTotal(s) ? null : ctx.sections().get(s).setTotal();
            secMin[s] = total == null ? 0 : total.min();
            secMax[s] = total == null ? Integer.MAX_VALUE : total.max();
        }
        suffixSets = new int[nPairs + 1][nG];
        suffixSecSets = new int[nPairs + 1][nS];
        for (int p = nPairs - 1; p >= 0; p--) {
            int g = pairGroup[p];
            suffixSets[p] = suffixSets[p + 1].clone();
            suffixSecSets[p] = suffixSecSets[p + 1].clone();
            if (setGroup[g]) {
                suffixSets[p][g] += pairMembers[p].size();
                suffixSecSets[p][ctx.sectionOf()[g]] += pairMembers[p].size();
            }
        }
    }

    /** Largest take of pair {@code p} that the set count bounds still allow. */
    private int setTakeLimit(int p) {
        int g = pairGroup[p];
        if (!trackSets || !setGroup[g]) {
            return Integer.MAX_VALUE;
        }
        int s = ctx.sectionOf()[g];
        return Math.min(maxSets[g] - sets[g], secMax[s] - secSets[s]);
    }

    /** The set count minima can still be reached from pair {@code p} on (all reached at {@code p == nPairs}). */
    private boolean setsReachable(int p) {
        if (!trackSets) {
            return true;
        }
        for (int g = 0; g < sets.length; g++) {
            if (sets[g] + suffixSets[p][g] < minSets[g]) return false;
        }
        for (int s = 0; s < secSets.length; s++) {
            if (secSets[s] + suffixSecSets[p][s] < secMin[s]) return false;
        }
        return true;
    }

    private void takeSets(int p, int t) {
        int g = pairGroup[p];
        if (trackSets && setGroup[g]) {
            sets[g] += t;
            secSets[ctx.sectionOf()[g]] += t;
        }
    }

    /** {@link #rem} for state signatures: a satisfied "Ít nhất" requirement is 0 however far past its minimum. */
    private int[] remKey() {
        int[] key = rem.clone();
        for (int r = 0; r < key.length; r++) {
            if (minimumReq[r] && key[r] < 0) key[r] = 0;
        }
        return key;
    }

    /**
     * A necessary bound only: it may count the same remaining unit for several minima and may reuse a cap budget
     * between pairs. Both relaxations overestimate supply, so a failed bound cannot discard a valid assignment.
     */
    private boolean topicsPossible(int p) {
        for (int q = 0; q < topicTarget.length; q++) {
            int target = topicTarget[q];
            long supply = topicSelected[q];
            if (supply >= target) {
                continue;
            }
            if (supply + suffixTopic[p][q] < target) {
                return false;
            }
            for (int j = p; j < nPairs && supply < target; j++) {
                if ((steps++ & 0x3FF) == 0) deadlineCheck.run();
                int pt = pairTopic[j][q];
                if (pt == 0) continue;
                int max = Math.min(pairMembers[j].size(), remUnits[pairGroup[j]] / pairUnits[j]);
                int[] caps = classCaps.get(pairClass[j]);
                for (int k = 0; k < caps.length; k++) {
                    if (caps[k] > 0) max = Math.min(max, capRem[k] / caps[k]);
                }
                supply += (long) max * pt;
            }
            if (supply < target) return false;
        }
        return true;
    }

    private int unitsOfMember(int g, int c) {
        for (int[] m : members.get(c)) {
            if ((steps++ & 0x3FF) == 0) {
                deadlineCheck.run();
            }
            if (m[0] == g) {
                return ctx.units()[g][m[1]];
            }
        }
        return 0;
    }

    // ---------------------------------------------------------------- duyệt số theo lớp + câu cụ thể

    /**
     * Chữ ký trạng thái cụ thể của một nhánh duyệt (R2-10): đầy đủ trạng thái ảnh hưởng tới tính
     * khả thi của cây con — cặp/vị trí duyệt, chỉ tiêu và đơn vị còn thiếu, số thành viên đã dùng
     * của từng lớp, cận/chủ đề đã chọn, và tập thực thể/khóa đã chiếm. Một trạng thái đã chứng minh
     * bất khả thi không bao giờ được duyệt lại.
     */
    private static final class StateSig {
        private final int pair;
        private final int pos;
        private final int need;
        private final int[] rem;
        private final int[] remUnits;
        private final int[] consumed;
        private final int[] capRem;
        private final int[] topicSelected;
        private final int[] setCounts;
        private final int[] usedEntities;
        private final boolean[] deadProfile;
        private final Set<String> usedKeysFallback;
        private final int hash;

        StateSig(int pair, int pos, int need, int[] rem, int[] remUnits, int[] consumed,
                int[] capRem, int[] topicSelected, int[] setCounts, int[] usedEntities, boolean[] deadProfile,
                Set<String> usedKeysFallback) {
            this.pair = pair;
            this.pos = pos;
            this.need = need;
            this.rem = rem;
            this.remUnits = remUnits;
            this.consumed = consumed;
            this.capRem = capRem;
            this.topicSelected = topicSelected;
            this.setCounts = setCounts;
            this.usedEntities = usedEntities;
            this.deadProfile = deadProfile;
            this.usedKeysFallback = usedKeysFallback;
            int h = pair;
            h = 31 * h + pos;
            h = 31 * h + need;
            h = 31 * h + Arrays.hashCode(rem);
            h = 31 * h + Arrays.hashCode(remUnits);
            h = 31 * h + Arrays.hashCode(consumed);
            h = 31 * h + Arrays.hashCode(capRem);
            h = 31 * h + Arrays.hashCode(topicSelected);
            h = 31 * h + Arrays.hashCode(setCounts);
            h = 31 * h + Arrays.hashCode(usedEntities);
            h = 31 * h + Arrays.hashCode(deadProfile);
            h = 31 * h + (usedKeysFallback == null ? 0 : usedKeysFallback.hashCode());
            this.hash = h;
        }

        @Override
        public int hashCode() {
            return hash;
        }

        @Override
        public boolean equals(Object obj) {
            return obj instanceof StateSig o
                    && hash == o.hash
                    && pair == o.pair
                    && pos == o.pos
                    && need == o.need
                    && Arrays.equals(rem, o.rem)
                    && Arrays.equals(remUnits, o.remUnits)
                    && Arrays.equals(consumed, o.consumed)
                    && Arrays.equals(capRem, o.capRem)
                    && Arrays.equals(topicSelected, o.topicSelected)
                    && Arrays.equals(setCounts, o.setCounts)
                    && Arrays.equals(usedEntities, o.usedEntities)
                    && Arrays.equals(deadProfile, o.deadProfile)
                    && java.util.Objects.equals(usedKeysFallback, o.usedKeysFallback);
        }
    }

    private static final class FeasibleSig {
        private final int p;
        private final int[] rem;
        private final int[] remUnits;
        private final int[] capRem;
        private final int[] topicSelected;
        private final int[] setCounts;
        private final int hash;

        FeasibleSig(int p, int[] rem, int[] remUnits, int[] capRem, int[] topicSelected, int[] setCounts) {
            this.p = p;
            this.rem = rem;
            this.remUnits = remUnits.clone();
            this.capRem = capRem.clone();
            this.topicSelected = topicSelected.clone();
            this.setCounts = setCounts;
            int h = p;
            h = 31 * h + Arrays.hashCode(this.rem);
            h = 31 * h + Arrays.hashCode(this.remUnits);
            h = 31 * h + Arrays.hashCode(this.capRem);
            h = 31 * h + Arrays.hashCode(this.topicSelected);
            h = 31 * h + Arrays.hashCode(this.setCounts);
            this.hash = h;
        }

        @Override
        public int hashCode() {
            return hash;
        }

        @Override
        public boolean equals(Object obj) {
            return obj instanceof FeasibleSig o
                    && hash == o.hash
                    && p == o.p
                    && Arrays.equals(rem, o.rem)
                    && Arrays.equals(remUnits, o.remUnits)
                    && Arrays.equals(capRem, o.capRem)
                    && Arrays.equals(topicSelected, o.topicSelected)
                    && Arrays.equals(setCounts, o.setCounts);
        }
    }

    /** Trạng thái đã duyệt hết mà không có lời giải. */
    private final Set<StateSig> failed = new HashSet<>();
    private final Set<FeasibleSig> feasibleFailed = new HashSet<>();

    private StateSig sig(int pair, int pos, int need, boolean[] entryDead) {
        int[] usedEnt = null;
        Set<String> keysCopy = null;
        if (cleanIdentityPartition) {
            usedEnt = Arrays.copyOf(pickedEntities, pickedLen);
            Arrays.sort(usedEnt);
        } else {
            keysCopy = Set.copyOf(usedKeys);
        }
        return new StateSig(
                pair,
                pos,
                need,
                remKey(),
                remUnits.clone(),
                consumed.clone(),
                capRem.clone(),
                topicSelected.clone(),
                setKey(),
                usedEnt,
                entryDead,
                keysCopy);
    }

    /** Set counts taken so far, for state signatures; empty when set counts are not tracked. */
    private int[] setKey() {
        if (!trackSets) {
            return NONE;
        }
        int[] key = Arrays.copyOf(sets, sets.length + secSets.length);
        System.arraycopy(secSets, 0, key, sets.length, secSets.length);
        return key;
    }

    /** Khung duyệt một cặp (nhóm, lớp): thử số take từ lớn xuống, nhớ số take đang áp để thu hồi. */
    private final class PairsFrame {
        final int p;
        final int g;
        final int c;
        final int[] vec;
        final int perUnits;
        final int[] capVec;
        int nextT;      // số take sẽ thử tiếp (giảm dần), -1 khi khung hết nhánh
        int appliedT;   // số take đã áp lên trạng thái mà chưa thu hồi

        PairsFrame(int p) {
            this.p = p;
            this.g = pairGroup[p];
            this.c = pairClass[p];
            this.vec = pairVec[p];
            this.perUnits = pairUnits[p];
            this.capVec = classCaps.get(pairClass[p]);
            // số take tối đa: theo thành viên của cặp, thành viên còn lại của lớp, đơn vị còn
            // thiếu của nhóm và từng chỉ tiêu còn thiếu
            int maxTake = Math.min(pairMembers[p].size(), remUnits[g] / perUnits);
            for (int r = 0; r < vec.length; r++) {
                if (vec[r] > 0 && !minimumReq[r]) {
                    maxTake = Math.min(maxTake, rem[r] / vec[r]);
                }
            }
            for (int k = 0; k < capVec.length; k++) {
                if (capVec[k] > 0) {
                    maxTake = Math.min(maxTake, capRem[k] / capVec[k]);
                }
            }
            maxTake = Math.min(maxTake, setTakeLimit(p));
            this.nextT = Math.min(maxTake, members.get(c).size() - consumed[c]);
        }

        void apply(int t) {
            for (int r = 0; r < vec.length; r++) {
                rem[r] -= vec[r] * t;
            }
            for (int k = 0; k < capVec.length; k++) {
                capRem[k] -= capVec[k] * t;
            }
            for (int q = 0; q < topicSelected.length; q++) {
                topicSelected[q] += pairTopic[p][q] * t;
            }
            remUnits[g] -= perUnits * t;
            consumed[c] += t;
            takeSets(p, t);
            appliedT = t;
        }

        void undo() {
            if (appliedT <= 0) {
                return;
            }
            for (int r = 0; r < vec.length; r++) {
                rem[r] += vec[r] * appliedT;
            }
            for (int k = 0; k < capVec.length; k++) {
                capRem[k] += capVec[k] * appliedT;
            }
            for (int q = 0; q < topicSelected.length; q++) {
                topicSelected[q] -= pairTopic[p][q] * appliedT;
            }
            remUnits[g] += perUnits * appliedT;
            consumed[c] -= appliedT;
            takeSets(p, -appliedT);
            appliedT = 0;
        }
    }

    /**
     * Khung duyệt tổ hợp thành viên của một cặp: chọn {@code need} thành viên từ vị trí
     * {@code pos} trở đi, không trùng khóa đã dùng. Thành viên bị bỏ qua (nhánh skip) không được
     * chọn lại trong cùng lần duyệt; các thành viên rảnh có cùng hồ sơ xuất hiện ở các cặp phía sau
     * hoàn toàn đẳng cấu nên khi một đại diện thất bại, cả hồ sơ đó bị đánh dấu không thể dùng.
     */
    private final class EnumFrame {
        final int p;
        final int startPos;
        int pos;
        final int need;
        final boolean[] entryDead;
        final boolean[] deadProfile;
        int deadCount;
        int pendingPos = -1; // chỉ số thành viên đã lấy đang chờ kết quả nhánh con để hoàn tác

        EnumFrame(int p, int pos, int need, boolean[] inheritedDead, int inheritedDeadCount) {
            this.p = p;
            this.startPos = pos;
            this.pos = pos;
            this.need = need;
            if (cleanIdentityPartition) {
                int nProf = pairProfileCount[p];
                this.entryDead = inheritedDead == null ? new boolean[nProf] : inheritedDead.clone();
                this.deadProfile = this.entryDead.clone();
                this.deadCount = inheritedDeadCount;
            } else {
                this.entryDead = null;
                this.deadProfile = null;
                this.deadCount = 0;
            }
        }
    }

    private void pushPairs(Deque<Object> stack, int p) {
        if (!setsReachable(p)) return;
        if (!topicsPossible(p)) return;
        if (p == nPairs) {
            // đích: mọi chỉ tiêu còn thiếu đã về 0 và đơn vị của từng nhóm đủ đúng
            for (int v : rem) {
                if (v > 0) {
                    return;
                }
            }
            for (int v : remUnits) {
                if (v != 0) {
                    return;
                }
            }
            if (TopicAssignments.hasQuotas(ctx)
                    && TopicAssignments.assign(ctx, selectedIndices(), deadlineCheck, relaxation) == null) {
                return;
            }
            terminalOk = true;
            stack.clear();
            return;
        }
        for (int r = 0; r < rem.length; r++) {
            if (rem[r] > suffixMax[p][r]) {
                return;
            }
        }
        for (int g = 0; g < remUnits.length; g++) {
            if (remUnits[g] > suffixUnits[p][g]) {
                return;
            }
        }
        if (failed.contains(sig(p, -1, 0, null))) {
            return;
        }
        stack.push(new PairsFrame(p));
    }

    private void pushEnum(Deque<Object> stack, int p, int pos, int need,
            boolean[] inheritedDead, int inheritedDeadCount) {
        if (pairMembers[p].size() - pos < need) {
            return;
        }
        if (cleanIdentityPartition && inheritedDeadCount >= pairProfileCount[p]) {
            return;
        }
        EnumFrame frame = new EnumFrame(p, pos, need, inheritedDead, inheritedDeadCount);
        if (failed.contains(sig(p, pos, need, frame.entryDead))) {
            return;
        }
        stack.push(frame);
    }

    /** Necessary feasibility check on contribution counts, ignoring identity conflicts. */
    private boolean classFeasible(int p) {
        if ((steps++ & 0x3FF) == 0) {
            deadlineCheck.run();
        }
        if (!topicsPossible(p) || !setsReachable(p)) return false;
        if (p == nPairs) {
            for (int v : rem) {
                if (v > 0) {
                    return false;
                }
            }
            for (int v : remUnits) {
                if (v != 0) {
                    return false;
                }
            }
            return true;
        }
        for (int r = 0; r < rem.length; r++) {
            if (rem[r] > suffixMax[p][r]) {
                return false;
            }
        }
        int g = pairGroup[p];
        if (remUnits[g] > suffixUnits[p][g]) {
            return false;
        }
        FeasibleSig fs = new FeasibleSig(p, remKey(), remUnits, capRem, topicSelected, setKey());
        if (feasibleFailed.contains(fs)) {
            return false;
        }
        int[] vec = pairVec[p];
        int max = Math.min(pairMembers[p].size(), remUnits[g] / pairUnits[p]);
        for (int r = 0; r < vec.length; r++) {
            if (vec[r] > 0 && !minimumReq[r]) {
                max = Math.min(max, rem[r] / vec[r]);
            }
        }
        int[] caps = classCaps.get(pairClass[p]);
        for (int k = 0; k < caps.length; k++) {
            if (caps[k] > 0) {
                max = Math.min(max, capRem[k] / caps[k]);
            }
        }
        max = Math.min(max, setTakeLimit(p));
        for (int t = max; t >= 0; t--) {
            for (int r = 0; r < vec.length; r++) {
                rem[r] -= vec[r] * t;
            }
            for (int k = 0; k < caps.length; k++) {
                capRem[k] -= caps[k] * t;
            }
            for (int q = 0; q < topicSelected.length; q++) {
                topicSelected[q] += pairTopic[p][q] * t;
            }
            remUnits[g] -= pairUnits[p] * t;
            takeSets(p, t);
            boolean feasible = classFeasible(p + 1);
            takeSets(p, -t);
            for (int q = 0; q < topicSelected.length; q++) {
                topicSelected[q] -= pairTopic[p][q] * t;
            }
            remUnits[g] += pairUnits[p] * t;
            for (int k = 0; k < caps.length; k++) {
                capRem[k] += caps[k] * t;
            }
            for (int r = 0; r < vec.length; r++) {
                rem[r] += vec.length == 0 ? 0 : vec[r] * t;
            }
            if (feasible) {
                return true;
            }
        }
        feasibleFailed.add(fs);
        return false;
    }

    /**
     * Máy duyệt không đệ quy (R2-10): khung trên stack heap thay cho lời gọi đệ quy, nên độ sâu
     * duyệt theo số thành viên của lớp không còn giới hạn bởi stack Java. Trạng thái đã thất bại
     * được nhớ theo chữ ký đầy đủ để không liệt kê lặp các tổ hợp tương đương của một lớp.
     *
     * @return true khi tìm được phân công khớp mọi chỉ tiêu và đơn vị
     */
    private boolean search() {
        if (!classFeasible(0)) {
            return false;
        }
        Deque<Object> stack = new ArrayDeque<>();
        pushPairs(stack, 0);
        while (!stack.isEmpty()) {
            if ((steps++ & 0x3FF) == 0) {
                deadlineCheck.run();
            }
            Object top = stack.peek();
            if (top instanceof PairsFrame f) {
                if (f.appliedT > 0) {
                    // nhánh enum vừa thất bại: thu hồi rồi thử số take kế tiếp
                    f.undo();
                    chosen[f.p] = null;
                }
                if (f.nextT < 0) {
                    stack.pop();
                    failed.add(sig(f.p, -1, 0, null));
                    continue;
                }
                int t = f.nextT--;
                if (t == 0) {
                    f.nextT = -1;
                    pushPairs(stack, f.p + 1);
                } else {
                    f.apply(t);
                    chosen[f.p] = new ArrayList<>(t);
                    pushEnum(stack, f.p, 0, t, null, 0);
                }
                continue;
            }
            EnumFrame f = (EnumFrame) top;
            List<int[]> ms = pairMembers[f.p];
            if (f.pendingPos >= 0) {
                // nhánh con của thành viên đã lấy thất bại: hoàn tác rồi đi tiếp đuôi skip
                if (cleanIdentityPartition) {
                    int eid = memberEntity[f.p][f.pendingPos];
                    usedEntity[eid] = false;
                    pickedLen--;
                    int prof = memberProfile[f.p][f.pendingPos];
                    if (!f.deadProfile[prof]) {
                        f.deadProfile[prof] = true;
                        f.deadCount++;
                    }
                    f.pos = f.deadCount >= pairProfileCount[f.p] ? ms.size() : f.pendingPos + 1;
                } else {
                    int g = pairGroup[f.p];
                    int i = ms.get(f.pendingPos)[1];
                    for (String k : ctx.keys()[g][i]) {
                        usedKeys.remove(k);
                    }
                    f.pos = independentPair[f.p] ? ms.size() : f.pendingPos + 1;
                }
                List<int[]> ch = chosen[f.p];
                ch.remove(ch.size() - 1);
                f.pendingPos = -1;
            }
            int limit = ms.size();
            if (cleanIdentityPartition) {
                int[] profs = memberProfile[f.p];
                int[] ents = memberEntity[f.p];
                while (f.pos < limit && limit - f.pos >= f.need
                        && (f.deadProfile[profs[f.pos]] || usedEntity[ents[f.pos]])) {
                    if ((steps++ & 0x3FF) == 0) {
                        deadlineCheck.run();
                    }
                    f.pos++;
                }
                if (f.need == 0 || limit - f.pos < f.need) {
                    stack.pop();
                    failed.add(sig(f.p, f.startPos, f.need, f.entryDead));
                    continue;
                }
                int eid = ents[f.pos];
                usedEntity[eid] = true;
                pickedEntities[pickedLen++] = eid;
                chosen[f.p].add(ms.get(f.pos));
                f.pendingPos = f.pos;
                if (f.need == 1) {
                    pushPairs(stack, f.p + 1);
                } else {
                    pushEnum(stack, f.p, f.pos + 1, f.need - 1, f.deadProfile, f.deadCount);
                }
            } else {
                if (f.need == 0 || limit - f.pos < f.need) {
                    stack.pop();
                    failed.add(sig(f.p, f.startPos, f.need, null));
                    continue;
                }
                int g = pairGroup[f.p];
                int i = ms.get(f.pos)[1];
                String[] ks = ctx.keys()[g][i];
                boolean free = true;
                for (String k : ks) {
                    if (usedKeys.contains(k)) {
                        free = false;
                        break;
                    }
                }
                if (free) {
                    for (String k : ks) {
                        usedKeys.add(k);
                    }
                    chosen[f.p].add(ms.get(f.pos));
                    f.pendingPos = f.pos;
                    if (f.need == 1) {
                        pushPairs(stack, f.p + 1);
                    } else {
                        pushEnum(stack, f.p, f.pos + 1, f.need - 1, null, 0);
                    }
                } else {
                    f.pos++;
                }
            }
        }
        return terminalOk;
    }

    /** Cờ đích: mọi chỉ tiêu và đơn vị khớp đúng khi duyệt hết các cặp. */
    private boolean terminalOk;
}
