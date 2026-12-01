package vn.unicom.thi360.exam.domain.solver.oracle;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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
import vn.unicom.thi360.exam.domain.solver.SubjectChoice;
import vn.unicom.thi360.exam.domain.solver.SubjectPick;
import vn.unicom.thi360.exam.domain.solver.SubjectQuota;
import vn.unicom.thi360.exam.domain.solver.TopicCap;
import vn.unicom.thi360.exam.domain.solver.TopicCell;

/**
 * Quy tắc chung của oracle độc lập (W-ORACLE), suy ra từ spec
 * {@code docs/specs/2026-11-16-be-pbi-03-04.md} mục 4.3, 5.2 (B9), 5.4 và các quyết định D22–D25 —
 * không đọc mã cài đặt của bộ giải.
 */
final class OracleSupport {

    private OracleSupport() {
    }

    // ------------------------------------------------------------ quy phần dư lớn nhất

    /**
     * Quy dãy tỉ lệ ra số câu nguyên theo phần dư lớn nhất (PBI-04 7.3), cùng quy tắc hòa của web
     * ({@code apportionByPercent} trong {@code apps/web-admin/src/features/exams/matrix.ts}):
     * giá trị lý thuyết làm tròn 1e-9, phần nguyên của {@code floor(t + 1e-9)}, phần thập phân
     * cũng làm tròn 1e-9 trước khi so — nên các phần dư bằng nhau về toán nhưng khác biểu diễn
     * nhị phân vẫn hòa và phân theo thứ tự khai báo.
     */
    static int[] apportion(List<Integer> percents, int total) {
        int n = percents.size();
        double[] theoretical = new double[n];
        int[] floors = new int[n];
        double theoSum = 0;
        int floorSum = 0;
        for (int i = 0; i < n; i++) {
            theoretical[i] = roundPrecision(percents.get(i) * total / 100.0);
            floors[i] = (int) Math.floor(theoretical[i] + 1e-9);
            theoSum += theoretical[i];
            floorSum += floors[i];
        }
        int target = (int) Math.round(theoSum);
        int missing = Math.max(0, target - floorSum);
        List<Integer> ranked = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            ranked.add(i);
        }
        ranked.sort((a, b) -> {
            double fa = roundPrecision(theoretical[a] - floors[a]);
            double fb = roundPrecision(theoretical[b] - floors[b]);
            if (fa != fb) {
                return Double.compare(fb, fa);
            }
            return Integer.compare(a, b);
        });
        int[] result = floors;
        for (int k = 0; k < Math.min(missing, n); k++) {
            result[ranked.get(k)]++;
        }
        return result;
    }

    /** {@code Math.round(v * 1e9) / 1e9} — chuẩn hóa số học thập phân của web trước khi so sánh. */
    private static double roundPrecision(double value) {
        return Math.round(value * 1e9) / 1e9;
    }

    // ------------------------------------------------------------ chỉ tiêu đã quy

    record ResolvedAnswerItem(
            int index,
            String code,
            Set<String> formats,
            boolean atLeast,
            int target) {
    }

    record ResolvedAnswerQuotas(
            List<ResolvedAnswerItem> items,
            Set<String> exactCodes,
            int exactSum,
            int restTarget) {

        static final ResolvedAnswerQuotas EMPTY =
                new ResolvedAnswerQuotas(List.of(), Set.of(), 0, 0);

        boolean isEmpty() {
            return items.isEmpty();
        }
    }

    record UnitAnswerClass(
            int exactIndex,
            boolean eligibleForRest,
            List<Integer> matchedAtLeastIndices) {
    }

    /**
     * Chỉ tiêu đã quy ra số câu nguyên (PERCENT → COUNT bằng {@link #apportion}). Ô hoặc mã không
     * khai là chỉ tiêu 0 (javadoc {@link MatrixQuota}: đơn vị khớp vào đó không thể được chọn).
     */
    record ResolvedQuota(
            ResolvedAnswerQuotas answerQuotas,
            Map<String, Integer> grades,
            Map<String, Integer> difficulties,
            Map<String, Integer> cells) {

        static final ResolvedQuota EMPTY =
                new ResolvedQuota(ResolvedAnswerQuotas.EMPTY, Map.of(), Map.of(), Map.of());
    }

    static boolean answerTermMatches(String code, Set<String> formats, String unitQuotaType,
            String unitFormat) {
        if (!Objects.equals(code, unitQuotaType)) {
            return false;
        }
        if (formats == null || formats.isEmpty()) {
            return true;
        }
        return unitFormat != null && formats.contains(unitFormat);
    }

    /** Chỉ tiêu dạng trả lời của môn đã quy ({@link SubjectQuota.AnswerQuotas}); rỗng khi null. */
    static ResolvedAnswerQuotas resolveAnswerQuotas(SubjectQuota.AnswerQuotas quotas, int total) {
        if (quotas == null || quotas.items().isEmpty()) {
            return ResolvedAnswerQuotas.EMPTY;
        }
        List<DimensionQuota> rawItems = quotas.items();
        int[] values = quotas.unit() == QuotaUnit.PERCENT
                ? apportion(rawItems.stream().map(DimensionQuota::quota).toList(), total)
                : rawItems.stream().mapToInt(DimensionQuota::quota).toArray();
        List<ResolvedAnswerItem> items = new ArrayList<>(rawItems.size());
        Set<String> exactCodes = new HashSet<>();
        int exactSum = 0;
        boolean hasAtLeast = false;
        for (int i = 0; i < rawItems.size(); i++) {
            DimensionQuota dq = rawItems.get(i);
            AnswerTerm term = quotas.terms().get(i);
            ResolvedAnswerItem item = new ResolvedAnswerItem(
                    i, dq.code(), term.formats(), term.atLeast(), values[i]);
            items.add(item);
            if (!term.atLeast()) {
                exactCodes.add(dq.code());
                exactSum += values[i];
            } else {
                hasAtLeast = true;
            }
        }
        // Đặc tả R-5: danh sách chỉ có "Đúng" phải có tổng bằng số câu (REST = 0); lệch là bất khả thi (REST âm).
        int restTarget = hasAtLeast ? total - exactSum : (exactSum == total ? 0 : -1);
        return new ResolvedAnswerQuotas(List.copyOf(items), Set.copyOf(exactCodes), exactSum, restTarget);
    }

    static UnitAnswerClass classifyUnitForAnswer(ResolvedAnswerQuotas aq, CountingUnit unit) {
        if (aq.isEmpty()) {
            return new UnitAnswerClass(-1, false, List.of());
        }
        int exactIndex = -1;
        List<Integer> matchedAtLeast = new ArrayList<>();
        for (ResolvedAnswerItem item : aq.items()) {
            if (!answerTermMatches(item.code(), item.formats(), unit.quotaAnswerType(),
                    unit.answerFormat())) {
                continue;
            }
            if (!item.atLeast()) {
                if (exactIndex < 0) {
                    exactIndex = item.index();
                }
            } else {
                matchedAtLeast.add(item.index());
            }
        }
        boolean eligibleForRest = false;
        if (exactIndex < 0) {
            eligibleForRest = !matchedAtLeast.isEmpty()
                    || !aq.exactCodes().contains(unit.quotaAnswerType());
        }
        return new UnitAnswerClass(exactIndex, eligibleForRest, List.copyOf(matchedAtLeast));
    }

    /** Ma trận đã quy: COMBINED → các ô; SEPARATE → hai chiều lớp và độ khó. */
    static ResolvedQuota resolveMatrix(MatrixQuota matrix, int total) {
        if (matrix == null) {
            return ResolvedQuota.EMPTY;
        }
        return switch (matrix) {
            case MatrixQuota.Combined c -> new ResolvedQuota(ResolvedAnswerQuotas.EMPTY, Map.of(),
                    Map.of(), resolveCells(c.cells(), c.unit(), total));
            case MatrixQuota.Separate s -> new ResolvedQuota(ResolvedAnswerQuotas.EMPTY,
                    resolve(s.grades(), s.unit(), total),
                    resolve(s.difficulties(), s.unit(), total), Map.of());
        };
    }

    private static Map<String, Integer> resolve(List<DimensionQuota> items, QuotaUnit unit,
            int total) {
        if (items == null || items.isEmpty()) {
            return Map.of();
        }
        int[] values;
        if (unit == QuotaUnit.PERCENT) {
            values = apportion(items.stream().map(DimensionQuota::quota).toList(), total);
        } else {
            values = items.stream().mapToInt(DimensionQuota::quota).toArray();
        }
        Map<String, Integer> out = new LinkedHashMap<>();
        for (int i = 0; i < items.size(); i++) {
            out.put(items.get(i).code(), values[i]);
        }
        return out;
    }

    private static Map<String, Integer> resolveCells(List<CellQuota> cells, QuotaUnit unit,
            int total) {
        if (cells == null || cells.isEmpty()) {
            return Map.of();
        }
        int[] values;
        if (unit == QuotaUnit.PERCENT) {
            values = apportion(cells.stream().map(CellQuota::quota).toList(), total);
        } else {
            values = cells.stream().mapToInt(CellQuota::quota).toArray();
        }
        Map<String, Integer> out = new LinkedHashMap<>();
        for (int i = 0; i < cells.size(); i++) {
            CellQuota cell = cells.get(i);
            out.put(cellKey(cell.gradeCode(), cell.difficultyCode()), values[i]);
        }
        return out;
    }

    /**
     * Khóa một ô Combined: tiền tố độ dài mã lớp phân biệt mọi cặp mã, kể cả mã chứa dấu cách.
     * Dùng chung bởi chỉ tiêu đã quy, bộ lọc và bộ đếm của oracle lẫn validator (R3-3).
     */
    static String cellKey(String gradeCode, String difficultyCode) {
        return gradeCode.length() + ":" + gradeCode + difficultyCode;
    }

    /** Quy bộ chỉ tiêu cấp môn của một {@link SectionOnPath} theo số câu đã quyết của môn. */
    static ResolvedQuota resolveSubjectQuota(SubjectQuota quota, int subjectCount) {
        if (quota == null) {
            return ResolvedQuota.EMPTY;
        }
        ResolvedQuota matrix = resolveMatrix(quota.matrix(), subjectCount);
        return new ResolvedQuota(resolveAnswerQuotas(quota.answerQuotas(), subjectCount),
                matrix.grades(), matrix.difficulties(), matrix.cells());
    }

    /** Quy chỉ tiêu riêng của nhóm (ma trận nhóm) theo tổng đơn vị của nhóm. */
    static ResolvedQuota resolveGroupQuota(GroupQuota group, int groupUnits) {
        return resolveMatrix(group.matrix(), groupUnits);
    }

    /** Các id mà một ứng viên chiếm trên đường: id câu cộng mọi childId khác null (B9, spec 5.4). */
    static Set<String> occupiedIds(PathCandidate candidate) {
        Set<String> ids = new HashSet<>();
        ids.add(candidate.questionId());
        for (CountingUnit unit : candidate.units()) {
            if (unit.childId() != null) {
                ids.add(unit.childId());
            }
        }
        return ids;
    }

    /**
     * Ứng viên lặp định danh ngay trong chính nó (id câu trùng một childId, hoặc một childId
     * xuất hiện hai lần): "mỗi câu con chỉ dùng một lần trên cả đường" (spec 5.4) nên ứng viên
     * như vậy không bao giờ vào được đề — kiểm trước khi gom {@link #occupiedIds} thành Set.
     */
    static boolean hasInternalIdentityRepeat(PathCandidate candidate) {
        Set<String> ids = new HashSet<>();
        ids.add(candidate.questionId());
        for (CountingUnit unit : candidate.units()) {
            if (unit.childId() != null && !ids.add(unit.childId())) {
                return true;
            }
        }
        return false;
    }

    static int unitCount(PathCandidate candidate) {
        return candidate.units().size();
    }

    // ------------------------------------------------------------ điều kiện nguồn của nhóm

    /**
     * Ứng viên đủ điều kiện của nhóm theo spec 5.4/5.2: quy tắc chấm mong đợi, điểm từng đơn vị,
     * dạng trả lời (SINGLE) / dạng câu con và kích thước chùm (SET). Lọc phạm vi MAPID/dạng bài do
     * {@code CandidateSource} đảm nhận; oracle không lọc lại.
     */
    static boolean eligibleForGroup(GroupQuota group, PathCandidate candidate) {
        if (group.expectedScoringRule() != null
                && !group.expectedScoringRule().equals(candidate.scoringRule())) {
            return false;
        }
        if (group.requiredPointsPerUnit() != null) {
            for (CountingUnit unit : candidate.units()) {
                if (unit.points() == null
                        || unit.points().compareTo(group.requiredPointsPerUnit()) != 0) {
                    return false;
                }
            }
        }
        return switch (group.kind()) {
            case SINGLE -> {
                if (group.answerType() != null) {
                    for (CountingUnit unit : candidate.units()) {
                        if (!group.answerType().equals(unit.answerType())) {
                            yield false;
                        }
                    }
                }
                yield true;
            }
            case SET, FLEXIBLE_SET, RANGED_SET -> {
                if (candidate.setId() == null
                        || (group.kind() == GroupQuota.GroupKind.SET && unitCount(candidate) != group.setSize())
                        || (group.kind() == GroupQuota.GroupKind.FLEXIBLE_SET && unitCount(candidate) > group.questionCount())
                        || (group.kind() == GroupQuota.GroupKind.RANGED_SET
                                && (unitCount(candidate) < group.setRange().minSize()
                                        || unitCount(candidate) > group.setRange().maxSize()))) {
                    yield false;
                }
                if (group.childAnswerType() != null) {
                    for (CountingUnit unit : candidate.units()) {
                        if (!group.childAnswerType().equals(unit.answerType())) {
                            yield false;
                        }
                    }
                }
                yield true;
            }
        };
    }

    /**
     * Đơn vị có được phép nằm trong môn không: khi môn khai chỉ tiêu dạng trả lời thì mọi đơn vị
     * phải khớp một mục EXACT hoặc đủ điều kiện vào REST (khi REST > 0); khi khai ma trận thì mọi
     * đơn vị phải rơi đúng ô/chỉ tiêu đã khai (ô không khai = chỉ tiêu 0). Kiểm theo từng mục chỉ
     * tiêu đã khai của các môn trong bài toán con.
     */
    static boolean admissibleInSubject(List<ResolvedQuota> quotas, CountingUnit unit) {
        for (ResolvedQuota q : quotas) {
            if (!q.answerQuotas().isEmpty()) {
                if (q.answerQuotas().restTarget() < 0) {
                    return false;
                }
                UnitAnswerClass cls = classifyUnitForAnswer(q.answerQuotas(), unit);
                if (cls.exactIndex() < 0
                        && (!cls.eligibleForRest() || q.answerQuotas().restTarget() <= 0)) {
                    return false;
                }
            }
            if (!q.grades().isEmpty()
                    && (unit.gradeCode() == null || !q.grades().containsKey(unit.gradeCode()))) {
                return false;
            }
            if (!q.difficulties().isEmpty() && (unit.difficultyCode() == null
                    || !q.difficulties().containsKey(unit.difficultyCode()))) {
                return false;
            }
            if (!q.cells().isEmpty() && (unit.gradeCode() == null || unit.difficultyCode() == null
                    || !q.cells().containsKey(cellKey(unit.gradeCode(),
                            unit.difficultyCode())))) {
                return false;
            }
        }
        return true;
    }

    static boolean isSetGroup(GroupQuota group) {
        return group.kind() == GroupQuota.GroupKind.SET
                || group.kind() == GroupQuota.GroupKind.FLEXIBLE_SET
                || group.kind() == GroupQuota.GroupKind.RANGED_SET;
    }

    static boolean capAppliesToGroup(TopicCap cap, GroupQuota group) {
        if (cap.groupId() == null || cap.groupId().equals(group.groupId())) {
            return true;
        }
        return group.slotParent() != null
                && cap.groupId().equals(group.slotParent().parentGroupId());
    }

    static boolean unitMatchesCap(TopicCap cap, CountingUnit unit) {
        for (String id : unit.mapidIds()) {
            if (cap.nodeIds().contains(id)) {
                return true;
            }
        }
        return false;
    }

    static boolean topicCellMatches(TopicCell cell, CountingUnit unit) {
        if (unit.ownGradeCode() == null || !cell.gradeCode().equals(unit.ownGradeCode())) {
            return false;
        }
        if (unit.ownDifficultyCode() == null
                || !cell.difficultyCode().equals(unit.ownDifficultyCode())) {
            return false;
        }
        for (String id : unit.mapidIds()) {
            if (cell.nodeIds().contains(id)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Bảng chuyên đề đạt khi tồn tại phép ghép cặp hai phía gán mỗi đơn vị cho tối đa một ô sao
     * cho mọi ô {@code min > 0} đều nhận đủ {@code min} đơn vị khớp.
     */
    static boolean satisfiesTopicMatrix(List<TopicCell> cells, List<CountingUnit> units) {
        if (cells == null || cells.isEmpty()) {
            return true;
        }
        List<TopicCell> active = new ArrayList<>();
        int totalRequired = 0;
        for (TopicCell cell : cells) {
            if (cell.min() > 0) {
                active.add(cell);
                totalRequired += cell.min();
            }
        }
        if (active.isEmpty()) {
            return true;
        }
        if (totalRequired > units.size()) {
            return false;
        }
        int uCount = units.size();
        boolean[][] adj = new boolean[active.size()][uCount];
        for (int c = 0; c < active.size(); c++) {
            TopicCell cell = active.get(c);
            int matched = 0;
            for (int u = 0; u < uCount; u++) {
                if (topicCellMatches(cell, units.get(u))) {
                    adj[c][u] = true;
                    matched++;
                }
            }
            if (matched < cell.min()) {
                return false;
            }
        }
        int[] slotToCell = new int[totalRequired];
        int s = 0;
        for (int c = 0; c < active.size(); c++) {
            for (int k = 0; k < active.get(c).min(); k++) {
                slotToCell[s++] = c;
            }
        }
        int[] unitMatch = new int[uCount];
        Arrays.fill(unitMatch, -1);
        boolean[] visited = new boolean[uCount];
        for (int slot = 0; slot < totalRequired; slot++) {
            Arrays.fill(visited, false);
            if (!augmentTopicSlot(slot, slotToCell, adj, unitMatch, visited)) {
                return false;
            }
        }
        return true;
    }

    private static boolean augmentTopicSlot(int slot, int[] slotToCell, boolean[][] adj,
            int[] unitMatch, boolean[] visited) {
        int cellIdx = slotToCell[slot];
        for (int u = 0; u < unitMatch.length; u++) {
            if (!adj[cellIdx][u] || visited[u]) {
                continue;
            }
            visited[u] = true;
            if (unitMatch[u] < 0
                    || augmentTopicSlot(unitMatch[u], slotToCell, adj, unitMatch, visited)) {
                unitMatch[u] = slot;
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------ số câu nhóm / cách chọn

    /**
     * Số đơn vị đếm mà mỗi nhóm của một môn phải chiếm, theo {@link GroupQuota#resolvedUnitCount}:
     * nhóm "lấy phần còn lại" nhận {@code số câu môn - tổng cố định}.
     */
    static int[] groupUnitRequirements(SectionOnPath section) {
        if (section.questionCount() == null) {
            throw new IllegalArgumentException(
                    "section " + section.sectionId() + " has unresolved questionCount");
        }
        List<GroupQuota> groups = section.groups();
        int fixed = fixedUnits(section);
        int remainder = section.questionCount() - fixed;
        int[] req = new int[groups.size()];
        for (int i = 0; i < groups.size(); i++) {
            req[i] = groups.get(i).resolvedUnitCount(remainder);
        }
        return req;
    }

    /** Số câu tổng cố định của một môn (phần không thuộc nhóm "lấy phần còn lại"). */
    static int fixedUnits(SectionOnPath section) {
        int fixed = 0;
        for (GroupQuota g : section.groups()) {
            fixed += g.resolvedUnitCount(0);
        }
        return fixed;
    }


    /** Check each selected subject at the full count before the paper allocation is trimmed. */
    static List<List<Integer>> solveAllocationsOf(SubjectChoice choice, List<SectionOnPath> picked) {
        int full = choice.countsByPick().stream().mapToInt(Integer::intValue).max().orElseThrow();
        return List.of(java.util.Collections.nCopies(picked.size(), full));
    }

    /**
     * Mọi cách chọn {@code choose} môn của phương án, theo thứ tự tổ hợp ổn định (từ điển trên
     * chỉ số theo thứ tự cấu trúc), mỗi cách chọn sinh một {@link SubjectPick} với
     * số câu đầy đủ theo {@link #solveAllocationsOf}.
     */
    static List<SubjectPick> picksOf(SubjectChoice choice) {
        List<SectionOnPath> sections = choice.sections();
        int n = sections.size();
        int k = choice.choose();
        List<SubjectPick> out = new ArrayList<>();
        int[] idx = new int[k];
        for (int i = 0; i < k; i++) {
            idx[i] = i;
        }
        while (idx[0] <= n - k) {
            List<SectionOnPath> picked = new ArrayList<>(k);
            for (int i : idx) {
                picked.add(sections.get(i));
            }
            for (List<Integer> counts : solveAllocationsOf(choice, picked)) {
                out.add(new SubjectPick(choice.optionId(), picked, counts));
            }
            int p = k - 1;
            while (p >= 0 && idx[p] == n - k + p) {
                p--;
            }
            if (p < 0) {
                break;
            }
            idx[p]++;
            for (int j = p + 1; j < k; j++) {
                idx[j] = idx[j - 1] + 1;
            }
        }
        return out;
    }

    /** Khóa chuỗi của một cách chọn: {@code S1=c1+S2=c2}, đủ để đối chiếu selections. */
    static String pickKey(SubjectPick pick) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < pick.sections().size(); i++) {
            if (i > 0) {
                sb.append('+');
            }
            sb.append(pick.sections().get(i).subjectCode()).append('=').append(pick.counts().get(i));
        }
        return sb.toString();
    }
}
