package vn.unicom.thi360.exam.domain.solver;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiPredicate;
import java.util.function.IntFunction;
import java.util.function.IntUnaryOperator;

/** Assigns each selected counting unit to at most one quota per scope. */
final class TopicAssignments {
    private TopicAssignments() {}

    record Pick(int group, int candidate) {}
    private record Unit(Pick pick, int index, String groupId, List<CountingUnit> units) {}
    private record Scope(String level, String id, List<TopicQuota> quotas) {
        boolean perCandidate() {
            return !quotas.isEmpty() && quotas.stream().allMatch(TopicQuota::mapid);
        }
    }

    private static boolean matchesCandidate(TopicQuota quota, String groupId, PathCandidate candidate) {
        for (CountingUnit unit : candidate.units()) {
            if (quota.matches(groupId, unit)) return true;
        }
        return false;
    }

    static boolean hasQuotas(Prep.SubproblemContext ctx) {
        if (!ctx.caps().isEmpty()) return true;
        for (SectionOnPath section : ctx.sections()) {
            if (!section.subjectQuota().topicQuotas().isEmpty()
                    || !section.subjectQuota().examQuotas().isEmpty()
                    || !section.subjectQuota().topicMatrix().isEmpty()) return true;
        }
        for (Prep.ResolvedGroup resolved : ctx.groups()) {
            GroupQuota group = resolved.group();
            if (!group.topicQuotas().isEmpty()
                    || (group.slotParent() != null && !group.slotParent().topicQuotas().isEmpty())) return true;
        }
        return false;
    }

    /**
     * Chữ ký lớp đóng góp theo chủ đề của một ứng viên trong nhóm g (BE4B-R1-01): định danh phạm
     * vi (section + phạm vi chủ đề riêng của nhóm, tức id nhóm hoặc nhóm cha của slot) cộng với
     * mẫu bit khớp từng chỉ tiêu trên từng đơn vị. Hai phạm vi khác nhau phải khác lớp kể cả khi
     * mẫu bit giống nhau, vì nguồn tính vào chỉ tiêu tối thiểu của mỗi phạm vi là riêng — nếu
     * gộp, trạng thái thất bại của một cách phân phối giữa các phạm vi sẽ cắt nhầm cách phân phối
     * khác có cùng tập khóa đã chọn. {@code assign()} cũng dùng cùng cặp phạm vi này để gom đơn
     * vị vào từng scope.
     */
    static String signature(Prep.SubproblemContext ctx, int g, int index, PathCandidate candidate) {
        GroupQuota group = ctx.groups().get(g).group();
        String id = group.slotParent() == null ? group.groupId() : group.slotParent().parentGroupId();
        SectionOnPath section = ctx.sections().get(ctx.sectionOf()[g]);
        List<TopicQuota> sectionQuotas = section.subjectQuota().topicQuotas();
        List<TopicQuota> own = group.slotParent() == null ? group.topicQuotas() : group.slotParent().topicQuotas();
        StringBuilder signature = new StringBuilder();
        signature.append(section.sectionId()).append('@').append(id);
        // MAPID rules (UNI-1790) count fixed-count sets (and single-unit singles) per candidate; flexible and
        // variable-ranged sets count per child unit, as do legacy quotas.
        boolean mapidPerCandidate = group.kind() == GroupQuota.GroupKind.SINGLE || group.countsMapidPerSet();
        if (mapidPerCandidate) {
            signature.append('|');
            for (TopicQuota quota : sectionQuotas) if (quota.mapid()) signature.append(matchesCandidate(quota, id, candidate) ? '1' : '0');
            signature.append('/');
            for (TopicQuota quota : own) if (quota.mapid()) signature.append(matchesCandidate(quota, id, candidate) ? '1' : '0');
        }
        for (CountingUnit unit : candidate.units()) {
            signature.append('|');
            for (TopicQuota quota : sectionQuotas) if (!mapidPerCandidate || !quota.mapid()) signature.append(quota.matches(id, unit) ? '1' : '0');
            signature.append('/');
            for (TopicQuota quota : own) if (!mapidPerCandidate || !quota.mapid()) signature.append(quota.matches(id, unit) ? '1' : '0');
            if (!section.subjectQuota().examQuotas().isEmpty()) {
                signature.append(':').append(unit.gradeCode()).append(':').append(unit.difficultyCode());
            }
            if (!section.subjectQuota().topicMatrix().isEmpty()) {
                signature.append('#');
                for (TopicCell cell : section.subjectQuota().topicMatrix()) signature.append(cell.matches(unit) ? '1' : '0');
            }
        }
        if (!ctx.caps().isEmpty()) signature.append('#').append(java.util.Arrays.toString(ctx.capUse()[g][index]));
        return signature.toString();
    }

    static int eligibilityScore(Prep.SubproblemContext ctx, int g, PathCandidate candidate) {
        GroupQuota group = ctx.groups().get(g).group();
        String id = group.slotParent() == null ? group.groupId() : group.slotParent().parentGroupId();
        List<TopicQuota> section = ctx.sections().get(ctx.sectionOf()[g]).subjectQuota().topicQuotas();
        List<TopicQuota> own = group.slotParent() == null ? group.topicQuotas() : group.slotParent().topicQuotas();
        boolean perSet = group.countsMapidPerSet();
        int score = 0;
        for (TopicQuota quota : section) {
            if (quota.count() <= 0) continue;
            if (quota.mapid() && perSet) {
                if (matchesCandidate(quota, id, candidate)) score++;
            } else {
                for (CountingUnit unit : candidate.units()) if (quota.matches(id, unit)) score++;
            }
        }
        for (TopicQuota quota : own) {
            if (quota.count() <= 0) continue;
            if (quota.mapid() && perSet) {
                if (matchesCandidate(quota, id, candidate)) score++;
            } else {
                for (CountingUnit unit : candidate.units()) if (quota.matches(id, unit)) score++;
            }
        }
        return score;
    }

    /** Null means the selected units cannot meet all quotas. */
    static Map<Pick, List<TopicAssignment>> assign(Prep.SubproblemContext ctx,
            List<List<Integer>> selected, Runnable deadline) {
        return assign(ctx, selected, deadline, PathSearch.Relaxation.NONE);
    }

    /** Id of the topic scope of a group: the block itself, or the parent block for the slots of a slot parent. */
    static String scopeId(GroupQuota group) {
        return group.slotParent() == null ? group.groupId() : group.slotParent().parentGroupId();
    }

    /**
     * The caps the selection exceeds: the final witness check of the upper bounds. {@code relaxed} (nullable)
     * marks caps to ignore, used only to find which cap makes a section infeasible.
     */
    private static boolean capsMet(Prep.SubproblemContext ctx, List<List<Integer>> selected, boolean[] relaxed) {
        int caps = ctx.caps().size();
        if (caps == 0) return true;
        int[] used = new int[caps];
        for (int g = 0; g < ctx.groups().size(); g++) {
            for (int i : selected.get(g)) {
                int[] use = ctx.capUse()[g][i];
                for (int k = 0; k < caps; k++) used[k] += use[k];
            }
        }
        for (int k = 0; k < caps; k++) {
            if ((relaxed == null || !relaxed[k]) && used[k] > ctx.caps().get(k).cap().max()) return false;
        }
        return true;
    }

    /**
     * Null means the selected units cannot meet all quotas, or exceed a cap, that {@code relaxation} does not ignore.
     * The topic matrix of each section is its own scope ({@code TOPIC_MATRIX}): every selected unit of the section
     * fills at most one cell, independently of the topic quota scopes.
     */
    static Map<Pick, List<TopicAssignment>> assign(Prep.SubproblemContext ctx,
            List<List<Integer>> selected, Runnable deadline, PathSearch.Relaxation relaxation) {
        if (!capsMet(ctx, selected, relaxation.caps())) return null;
        if (!examQuotasMet(ctx, selected, deadline)) return null;
        Map<Scope, List<Unit>> scopes = new LinkedHashMap<>();
        List<List<Unit>> cellUnits = new ArrayList<>();
        for (int s = 0; s < ctx.sections().size(); s++) {
            SectionOnPath section = ctx.sections().get(s);
            if (!section.subjectQuota().topicQuotas().isEmpty()) {
                scopes.put(new Scope("SECTION", section.sectionId(), section.subjectQuota().topicQuotas()),
                        new ArrayList<>());
            }
            cellUnits.add(new ArrayList<>());
        }
        for (int g = 0; g < ctx.groups().size(); g++) {
            GroupQuota group = ctx.groups().get(g).group();
            String id = group.slotParent() == null ? group.groupId() : group.slotParent().parentGroupId();
            List<TopicQuota> quotas = group.slotParent() == null ? group.topicQuotas() : group.slotParent().topicQuotas();
            Scope own = new Scope("GROUP", id, quotas);
            Scope section = new Scope("SECTION", ctx.sections().get(ctx.sectionOf()[g]).sectionId(),
                    ctx.sections().get(ctx.sectionOf()[g]).subjectQuota().topicQuotas());
            if (!quotas.isEmpty()) scopes.computeIfAbsent(own, ignored -> new ArrayList<>());
            boolean perSet = group.countsMapidPerSet();
            for (int i : selected.get(g)) {
                PathCandidate candidate = ctx.cands().get(g).get(i);
                Pick pick = new Pick(g, i);
                if (scopes.containsKey(section)) {
                    if (section.perCandidate() && perSet) {
                        scopes.get(section).add(new Unit(pick, 0, id, candidate.units()));
                    } else {
                        for (int u = 0; u < candidate.units().size(); u++) {
                            scopes.get(section).add(new Unit(pick, u, id, List.of(candidate.units().get(u))));
                        }
                    }
                }
                if (!quotas.isEmpty()) {
                    if (own.perCandidate() && perSet) {
                        scopes.get(own).add(new Unit(pick, 0, id, candidate.units()));
                    } else {
                        for (int u = 0; u < candidate.units().size(); u++) {
                            scopes.get(own).add(new Unit(pick, u, id, List.of(candidate.units().get(u))));
                        }
                    }
                }
                for (int u = 0; u < candidate.units().size(); u++) {
                    cellUnits.get(ctx.sectionOf()[g]).add(new Unit(pick, u, id, List.of(candidate.units().get(u))));
                }
            }
        }
        Map<Pick, List<TopicAssignment>> result = solveScopes(scopes, deadline);
        for (int s = 0; result != null && s < ctx.sections().size(); s++) {
            List<TopicCell> declared = ctx.sections().get(s).subjectQuota().topicMatrix();
            List<TopicCell> cells = new ArrayList<>();
            for (int c = 0; c < declared.size(); c++) {
                if (declared.get(c).min() > 0 && !relaxation.cell(s, c)) cells.add(declared.get(c));
            }
            if (!cells.isEmpty() && !fill("TOPIC_MATRIX", ctx.sections().get(s).sectionId(), cellUnits.get(s),
                    cells.size(), q -> cells.get(q).id(), q -> cells.get(q).min(),
                    (q, unit) -> cells.get(q).matches(unit.units().getFirst()), result, deadline)) {
                return null;
            }
        }
        return result;
    }

    static Map<Pick, List<TopicAssignment>> reassign(SectionOnPath section, SubjectWitness witness,
            Map<String, PathCandidate> candidates, QuestionPick dropped) {
        boolean hasTopics = !section.subjectQuota().topicQuotas().isEmpty()
                || section.groups().stream().anyMatch(group -> !group.topicQuotas().isEmpty()
                        || (group.slotParent() != null && !group.slotParent().topicQuotas().isEmpty()));
        if (!hasTopics) return Map.of();
        Map<String, GroupQuota> groups = new HashMap<>();
        for (GroupQuota group : section.groups()) groups.put(group.groupId(), group);
        Map<Scope, List<Unit>> scopes = new LinkedHashMap<>();
        Scope sectionScope = new Scope("SECTION", section.sectionId(), section.subjectQuota().topicQuotas());
        if (!sectionScope.quotas().isEmpty()) scopes.put(sectionScope, new ArrayList<>());
        for (int g = 0; g < witness.groups().size(); g++) {
            GroupWitness groupWitness = witness.groups().get(g);
            GroupQuota group = groups.get(groupWitness.groupId());
            String id = group.slotParent() == null ? group.groupId() : group.slotParent().parentGroupId();
            List<TopicQuota> quotas = group.slotParent() == null ? group.topicQuotas() : group.slotParent().topicQuotas();
            Scope own = new Scope("GROUP", id, quotas);
            if (!quotas.isEmpty()) scopes.computeIfAbsent(own, ignored -> new ArrayList<>());
            boolean perSet = group.countsMapidPerSet();
            for (int i = 0; i < groupWitness.picks().size(); i++) {
                QuestionPick pick = groupWitness.picks().get(i);
                if (pick.equals(dropped)) continue;
                PathCandidate candidate = candidates.get(pick.questionId());
                Pick target = new Pick(g, i);
                if (scopes.containsKey(sectionScope)) {
                    if (sectionScope.perCandidate() && perSet) {
                        scopes.get(sectionScope).add(new Unit(target, 0, id, candidate.units()));
                    } else {
                        for (int u = 0; u < candidate.units().size(); u++) {
                            scopes.get(sectionScope).add(new Unit(target, u, id, List.of(candidate.units().get(u))));
                        }
                    }
                }
                if (!quotas.isEmpty()) {
                    if (own.perCandidate() && perSet) {
                        scopes.get(own).add(new Unit(target, 0, id, candidate.units()));
                    } else {
                        for (int u = 0; u < candidate.units().size(); u++) {
                            scopes.get(own).add(new Unit(target, u, id, List.of(candidate.units().get(u))));
                        }
                    }
                }
            }
        }
        return solveScopes(scopes, () -> {});
    }

    private static Map<Pick, List<TopicAssignment>> solveScopes(Map<Scope, List<Unit>> scopes,
            Runnable deadline) {
        return solveTopicScopes(scopes, deadline);
    }

    private static boolean examQuotasMet(Prep.SubproblemContext ctx, List<List<Integer>> selected,
            Runnable deadline) {
        List<ExamDimensionQuota> quotas = ctx.sections().stream()
                .flatMap(s -> s.subjectQuota().examQuotas().stream()).distinct().toList();
        if (quotas.isEmpty()) return true;
        List<CountingUnit> units = new ArrayList<>();
        for (int g = 0; g < ctx.groups().size(); g++) {
            for (int i : selected.get(g)) units.addAll(ctx.cands().get(g).get(i).units());
        }
        for (ExamDimensionQuota quota : quotas) {
            int n = quota.buckets().size();
            int[] counts = new int[n];
            java.math.BigDecimal[] fractions = new java.math.BigDecimal[n];
            java.math.BigDecimal sum = java.math.BigDecimal.ZERO;
            int floors = 0;
            for (int i = 0; i < n; i++) {
                var bucket = quota.buckets().get(i);
                if ((bucket.count() == null) == (bucket.percent() == null)) return false;
                java.math.BigDecimal value = bucket.count() != null
                        ? java.math.BigDecimal.valueOf(bucket.count())
                        : bucket.percent().multiply(java.math.BigDecimal.valueOf(units.size())).movePointLeft(2);
                counts[i] = value.intValue();
                fractions[i] = value.subtract(java.math.BigDecimal.valueOf(counts[i]));
                sum = sum.add(value);
                floors += counts[i];
            }
            int target = sum.setScale(0, java.math.RoundingMode.HALF_UP).intValue();
            if (target != units.size()) return false;
            List<Integer> order = new ArrayList<>();
            for (int i = 0; i < n; i++) order.add(i);
            order.sort((a, b) -> fractions[b].compareTo(fractions[a]));
            for (int i = 0; i < target - floors; i++) counts[order.get(i)]++;
            int sink = 1 + units.size() + n;
            MaxFlow.Dinic flow = new MaxFlow.Dinic(sink + 1);
            for (int i = 0; i < units.size(); i++) {
                if ((i & 1023) == 0) deadline.run();
                flow.addEdge(0, 1 + i, 1);
                String code = quota.dimension() == ExamDimensionQuota.Dimension.GRADE
                        ? units.get(i).gradeCode() : units.get(i).difficultyCode();
                for (int b = 0; b < n; b++) {
                    if (code != null && quota.buckets().get(b).codes().contains(code)) {
                        flow.addEdge(1 + i, 1 + units.size() + b, 1);
                    }
                }
            }
            for (int b = 0; b < n; b++) flow.addEdge(1 + units.size() + b, sink, counts[b]);
            if (flow.maxFlow(0, sink, deadline) != units.size()) return false;
        }
        return true;
    }

    private static Map<Pick, List<TopicAssignment>> solveTopicScopes(Map<Scope, List<Unit>> scopes,
            Runnable deadline) {
        Map<Pick, List<TopicAssignment>> result = new HashMap<>();
        for (var entry : scopes.entrySet()) {
            Scope scope = entry.getKey();
            List<TopicQuota> quotas = scope.quotas();
            if (!fill(scope.level(), scope.id(), entry.getValue(), quotas.size(), q -> quotas.get(q).id(),
                    q -> quotas.get(q).count(),
                    (q, unit) -> unit.units().stream().anyMatch(u -> quotas.get(q).matches(unit.groupId(), u)),
                    result, deadline)) {
                return null;
            }
        }
        return result;
    }

    /**
     * Assigns every unit to at most one of {@code n} minimum quotas of one scope by max flow and records the
     * assignment in {@code result}; false when the minimums cannot all be met.
     */
    private static boolean fill(String level, String scopeId, List<Unit> units, int n, IntFunction<String> id,
            IntUnaryOperator count, BiPredicate<Integer, Unit> matches, Map<Pick, List<TopicAssignment>> result,
            Runnable deadline) {
        deadline.run();
        int source = 0, unitBase = 1, quotaBase = unitBase + units.size();
        int sink = quotaBase + n;
        MaxFlow.Dinic flow = new MaxFlow.Dinic(sink + 1);
        // Every unit fills at most one quota of a scope, so the minimums can never need more flow than there are
        // units; the sum is a long so several large counts cannot wrap an int to zero (UNI-2758 R1-7).
        long total = 0;
        for (int q = 0; q < n; q++) {
            int c = count.applyAsInt(q);
            total += c;
            flow.addEdge(quotaBase + q, sink, Math.min(c, units.size()));
        }
        if (total > units.size()) return false;
        List<int[]> edges = new ArrayList<>();
        for (int u = 0; u < units.size(); u++) {
            if ((u & 1023) == 0) deadline.run();
            flow.addEdge(source, unitBase + u, 1);
            for (int q = 0; q < n; q++) {
                if (matches.test(q, units.get(u))) {
                    edges.add(new int[]{u, q, flow.addEdge(unitBase + u, quotaBase + q, 1)});
                }
            }
        }
        if (flow.maxFlow(source, sink, deadline) != (int) total) return false;
        for (int[] edge : edges) {
            if (flow.flow(edge[2]) == 0) continue;
            Unit unit = units.get(edge[0]);
            result.computeIfAbsent(unit.pick(), ignored -> new ArrayList<>()).add(
                    new TopicAssignment(level, scopeId, id.apply(edge[1]), unit.index()));
        }
        return true;
    }
}
