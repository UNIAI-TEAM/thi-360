package vn.unicom.thi360.exam.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import vn.unicom.thi360.exam.domain.AnswerQuotaOperator;
import vn.unicom.thi360.exam.domain.AnswerQuotaPlan;
import vn.unicom.thi360.exam.domain.AnswerQuotaRoute;
import vn.unicom.thi360.exam.domain.BlockCounts;
import vn.unicom.thi360.exam.domain.BlockMatrix;
import vn.unicom.thi360.exam.domain.Exam;
import vn.unicom.thi360.exam.domain.ExamKindStructureRules;
import vn.unicom.thi360.exam.domain.ExamPart;
import vn.unicom.thi360.exam.domain.ExamPartOption;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;
import vn.unicom.thi360.exam.domain.MatrixMode;
import vn.unicom.thi360.exam.domain.QuestionBlock;
import vn.unicom.thi360.exam.domain.QuotaBasis;
import vn.unicom.thi360.exam.domain.QuotaEnforcement;
import vn.unicom.thi360.exam.domain.ResolvedCounts;
import vn.unicom.thi360.exam.domain.solver.AnswerTerm;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort;
import vn.unicom.thi360.exam.domain.solver.CountingUnit;
import vn.unicom.thi360.exam.domain.solver.GroupQuota;
import vn.unicom.thi360.exam.domain.solver.PathCandidate;
import vn.unicom.thi360.exam.domain.solver.PathResult;
import vn.unicom.thi360.exam.domain.solver.SectionOnPath;
import vn.unicom.thi360.exam.domain.solver.SelectionResult;
import vn.unicom.thi360.exam.domain.solver.SolveStatus;
import vn.unicom.thi360.exam.domain.solver.SubjectPick;

/** Presents the solver's proved paths and individual subject-choice outcomes. */
final class ExamCheckPathPresenter {
    private final ObjectMapper mapper;
    private final Exam exam;
    private final ExamStructureDocument document;
    private final ExamCheckIssues issues;
    private final ExamCheckSolverIssues solverIssues;
    private final ExamCheckSources sources;
    private final ExamKindStructureRules structureRules;
    private final Map<String, SectionInfo> sections = new LinkedHashMap<>();
    private final Map<String, ExamPart> parts = new LinkedHashMap<>();
    private final Map<String, ExamPartOption> options = new LinkedHashMap<>();

    ExamCheckPathPresenter(ObjectMapper mapper, Exam exam, ExamStructureDocument document,
                           ExamCheckIssues issues, ExamCheckSolverIssues solverIssues,
                           ExamCheckSources sources) {
        this(mapper, exam, document, issues, solverIssues, sources, null);
    }

    ExamCheckPathPresenter(ObjectMapper mapper, Exam exam, ExamStructureDocument document,
                           ExamCheckIssues issues, ExamCheckSolverIssues solverIssues,
                           ExamCheckSources sources, ExamKindStructureRules structureRules) {
        this.mapper = mapper;
        this.exam = exam;
        this.document = document;
        this.issues = issues;
        this.solverIssues = solverIssues;
        this.sources = sources;
        this.structureRules = structureRules;
        for (ExamPart part : document.parts()) {
            parts.put(part.id(), part);
            for (ExamSection section : part.subjectPool()) sections.put(section.id(), new SectionInfo(part, null, section));
            for (ExamSection section : part.sections()) sections.put(section.id(), new SectionInfo(part, null, section));
            for (ExamPartOption option : part.options()) {
                options.put(option.id(), option);
                for (ExamSection section : option.sections()) sections.put(section.id(), new SectionInfo(part, option.id(), section));
                if (!option.blocks().isEmpty()) {
                    ExamSection synthetic = ExamCheckRules.syntheticDirectSection(option);
                    sections.put(synthetic.id(), new SectionInfo(part, option.id(), synthetic));
                }
            }
        }
    }

    ObjectNode render(PathResult result, List<ObjectNode> structuralIssues) {
        var path = result.path();
        ObjectNode out = mapper.createObjectNode();
        String pathId = path.chosen().isEmpty() ? "default"
                : String.join("+", path.chosen().stream().map(choice -> choice.optionId()).toList());
        out.put("pathId", pathId);
        ArrayNode choices = out.putArray("choices");
        for (var choice : path.chosen()) {
            ExamPartOption option = options.get(choice.optionId());
            ObjectNode item = choices.addObject();
            item.put("partId", choice.partId());
            item.put("optionId", choice.optionId());
            if (parts.get(choice.partId()) != null && parts.get(choice.partId()).codeSource() != null) {
                String prefix = choice.partId() + ":";
                String code = choice.optionId().startsWith(prefix) ? choice.optionId().substring(prefix.length()) : choice.optionId();
                item.put("kind", "COMBINATION");
                item.put("code", code);
                item.put("name", code);
            }
            if (option != null) {
                item.put("kind", option.kind() == null ? null : option.kind().name());
                item.put("code", option.code());
                item.put("name", option.name() == null ? option.code() : option.name());
            }
        }
        ArrayNode partIds = out.putArray("partIds");
        document.parts().forEach(part -> partIds.add(part.id()));

        Map<String, SectionOnPath> shown = new LinkedHashMap<>();
        path.sections().forEach(section -> shown.putIfAbsent(section.sectionId(), section));
        List<List<SubjectPick>> tuples = new ArrayList<>();
        if (!path.picks().isEmpty()) product(path.picks(), 0, new ArrayList<>(), tuples);
        for (List<SubjectPick> tuple : tuples) {
            for (SubjectPick pick : tuple) {
                for (SectionOnPath section : pick.resolvedSections()) shown.putIfAbsent(section.sectionId(), section);
            }
        }
        List<ObjectNode> structural = new ArrayList<>();
        for (ObjectNode issue : structuralIssues) {
            ObjectNode own = structureRules != null && SOLVER_SHORTAGES.contains(issue.path("code").asText())
                    ? tsa(issue.deepCopy(), shown.values()) : issue;
            if (own != null) structural.add(own);
        }
        LinkedHashMap<String, ObjectNode> allIssues = new LinkedHashMap<>();
        structural.forEach(issue -> add(allIssues, issue));
        ArrayNode selections = out.putArray("selections");
        Map<List<SubjectPick>, SelectionResult> evaluated = new LinkedHashMap<>();
        result.selections().forEach(selection -> evaluated.put(selection.picks(), selection));
        for (List<SubjectPick> tuple : tuples) {
            SelectionResult selection = evaluated.get(tuple);
            ObjectNode value = selections.addObject();
            ArrayNode codes = value.putArray("subjectCodes");
            ArrayNode counts = value.putArray("counts");
            for (SubjectPick pick : tuple) {
                pick.subjectCodes().forEach(codes::add);
                pick.counts().forEach(counts::add);
            }
            SolveStatus status = selection == null ? SolveStatus.UNCONFIRMED : selection.status();
            ArrayNode selectionIssues = value.putArray("issues");
            if (selection != null && status != SolveStatus.VALID) {
                ObjectNode issue = solverIssues.failure(selection.reason(), selection.subjectCode(),
                        selection.groupId(), selection.failingQuota(), tuple);
                if (selection.reason() != vn.unicom.thi360.exam.domain.solver.SolveReason.INSUFFICIENT_SOURCE
                        || selection.failingQuota() != null || !replacedBySpecificShortage(issue, structuralIssues)) {
                    diagnoseShortage(issue, tuple.stream().flatMap(pick -> pick.resolvedSections().stream()).toList());
                    issue = tsa(issue, tuple.stream().flatMap(pick -> pick.resolvedSections().stream()).toList());
                    if (issue != null) {
                        selectionIssues.add(issue);
                        add(allIssues, issue);
                    }
                }
            } else if (selection == null) {
                ObjectNode issue = solverIssues.failure(vn.unicom.thi360.exam.domain.solver.SolveReason.DEADLINE_EXCEEDED,
                        null, null, null, tuple);
                selectionIssues.add(issue);
                add(allIssues, issue);
            }
            for (ObjectNode issue : structural) {
                if (affectsSelection(issue, tuple)) selectionIssues.add(issue);
            }
            boolean selectionError = false, selectionUnconfirmed = false;
            for (var issue : selectionIssues) {
                selectionError |= "ERROR".equals(issue.path("severity").asText());
                selectionUnconfirmed |= "UNCONFIRMED".equals(issue.path("severity").asText());
            }
            value.put("result", selectionError || status == SolveStatus.INVALID ? "INVALID"
                    : selectionUnconfirmed || status == SolveStatus.UNCONFIRMED ? "UNCONFIRMED" : "VALID");
        }
        if (result.status() != SolveStatus.VALID && result.reason() != null && tuples.isEmpty()) {
            ObjectNode issue = solverIssues.failure(result.reason(), result.subjectCode(), result.groupId(),
                    result.failingQuota(), List.of());
            if (result.reason() != vn.unicom.thi360.exam.domain.solver.SolveReason.INSUFFICIENT_SOURCE
                    || result.failingQuota() != null || !replacedBySpecificShortage(issue, structuralIssues)) {
                diagnoseShortage(issue, path.sections());
                issue = tsa(issue, path.sections());
                if (issue != null) add(allIssues, issue);
            }
        }

        // Fetch each source once before resolving warnings, so the compact projection is copied only once.
        for (SectionOnPath section : shown.values()) for (GroupQuota group : section.groups()) sources.pool(group);
        Map<String, QuestionSourcePort.Candidate> served = new LinkedHashMap<>();
        sources.loadedCandidates().forEach((key, candidate) ->
                served.put(ExamCheckDistribution.candidateKey(key.questionId().toString(), key.versionNo()), candidate));
        List<String> pathCodes = new ArrayList<>();
        for (var choice : path.chosen()) {
            ExamPart codePart = parts.get(choice.partId());
            if (codePart != null && codePart.codeSource() != null) {
                String prefix = choice.partId() + ":";
                pathCodes.add(choice.optionId().startsWith(prefix)
                        ? choice.optionId().substring(prefix.length()) : choice.optionId());
            }
        }
        ExamCheckDistribution.Report distribution = ExamCheckDistribution.analyze(document,
                new ExamCheckDistribution.PathEvidence(result, pathId, pathCodes,
                        ExamCheckDistribution.pickedUnits(result, served)),
                mapper);
        distribution.issues().forEach(issue -> add(allIssues, issue));
        ArrayNode blocks = out.putArray("blocks");
        ArrayNode subjects = out.putArray("subjects");
        for (SectionOnPath section : shown.values()) {
            SectionInfo info = sections.get(section.sectionId());
            if (info == null) continue;
            int sectionCount = section.questionCount() == null ? 0 : section.questionCount();
            int fixed = section.groups().stream().mapToInt(ExamCheckPathPresenter::fixedCount).sum();
            Map<String, List<GroupQuota>> groupsByBlock = new LinkedHashMap<>();
            for (GroupQuota group : section.groups()) {
                String blockId = group.slotParent() == null ? group.groupId() : group.slotParent().parentGroupId();
                groupsByBlock.computeIfAbsent(blockId, ignored -> new ArrayList<>()).add(group);
            }
            for (var entry : groupsByBlock.entrySet()) {
                QuestionBlock block = info.section.blocks().stream().filter(candidate -> Objects.equals(candidate.id(), entry.getKey()))
                        .findFirst().orElse(null);
                if (block == null) continue;
                ObjectNode combined = null;
                for (GroupQuota group : entry.getValue()) {
                    int required = group.kind() == GroupQuota.GroupKind.SET ? fixedCount(group)
                            : group.questionCount() == null ? Math.max(0, sectionCount - fixed) : group.questionCount();
                    ObjectNode row = block(info, section, block, group, required, allIssues);
                    if (combined == null) combined = row;
                    else {
                        combined.put("required", combined.path("required").asInt() + required);
                        if ("NOT_FOUND".equals(row.path("result").asText())) combined.put("result", "NOT_FOUND");
                        else if ("UNCONFIRMED".equals(row.path("result").asText())
                                && !"NOT_FOUND".equals(combined.path("result").asText())) combined.put("result", "UNCONFIRMED");
                        ArrayNode existing = (ArrayNode) combined.path("issues");
                        for (var issue : row.path("issues")) {
                            boolean present = false;
                            for (var value : existing) if (value.path("key").equals(issue.path("key"))) present = true;
                            if (!present) existing.add(issue);
                        }
                    }
                }
                if (combined != null) {
                    if (sources.complete(entry.getValue())) {
                        combined.put("available", sources.union(entry.getValue()).size());
                        if (block.setSize() != null) {
                            long sets = entry.getValue().stream().flatMap(group -> sources.pool(group).candidates().stream())
                                    .filter(candidate -> candidate.setId() != null && candidate.units().size() == block.setSize())
                                    .map(candidate -> candidate.questionId()).distinct().count();
                            combined.put("availableSets", sets);
                        }
                    } else {
                        combined.putNull("available");
                        combined.putNull("availableSets");
                    }
                    blocks.add(combined);
                }
            }
            subjects.add(subject(info, section, sectionCount, distribution));
        }
        List<SectionOnPath> counted = new ArrayList<>(path.sections());
        if (!tuples.isEmpty()) for (SubjectPick pick : tuples.getFirst()) counted.addAll(pick.resolvedSections());
        int totalQuestions = 0;
        BigDecimal totalPoints = BigDecimal.ZERO;
        for (SectionOnPath section : counted) {
            SectionInfo info = sections.get(section.sectionId());
            if (info == null) continue;
            ExamPartOption option = info.optionId == null ? null : options.get(info.optionId);
            boolean subjectChoice = option != null && option.kind() == vn.unicom.thi360.exam.domain.OptionKind.SUBJECT_CHOICE;
            if (subjectChoice) totalQuestions += section.questionCount() == null ? 0 : section.questionCount();
            ResolvedCounts resolved = BlockCounts.resolve(info.section, section.questionCount());
            for (QuestionBlock block : info.section.blocks()) {
                if (Boolean.TRUE.equals(block.omitted())) continue;
                Integer resolvedCount = resolved.of(block.id());
                int count = resolvedCount == null ? 0 : resolvedCount;
                if (!subjectChoice) totalQuestions += count;
                if (block.requiredPointsPerQuestion() != null) {
                    totalPoints = totalPoints.add(block.requiredPointsPerQuestion().multiply(BigDecimal.valueOf(count)));
                }
            }
        }
        if (!tuples.isEmpty()) {
            for (SubjectPick pick : tuples.getFirst()) {
                ExamPartOption option = options.get(pick.optionId());
                if (option == null || option.countsByPick() == null) continue;
                int drop = pick.totalCount() - option.countsByPick().stream().mapToInt(Integer::intValue).sum();
                if (drop <= 0) continue;
                totalQuestions -= drop;
                long natural = pick.sections().stream().filter(section -> "NATURAL".equals(section.choiceGroup())).count();
                long social = pick.sections().stream().filter(section -> "SOCIAL".equals(section.choiceGroup())).count();
                String trimmedGroup = natural == 0 || social == 0 ? null : natural < social ? "NATURAL" : "SOCIAL";
                List<BigDecimal> singlePoints = pick.sections().stream()
                        .filter(section -> trimmedGroup == null || trimmedGroup.equals(section.choiceGroup()))
                        .map(section -> sections.get(section.sectionId())).filter(Objects::nonNull)
                        .flatMap(info -> info.section.blocks().stream())
                        .filter(block -> !Boolean.TRUE.equals(block.omitted())
                                && block.questionType() != vn.unicom.thi360.questionbank.spi.QuestionType.QUESTION_SET
                                && block.questionType() != vn.unicom.thi360.questionbank.spi.QuestionType.CLOZE)
                        .map(QuestionBlock::requiredPointsPerQuestion).filter(Objects::nonNull).distinct().toList();
                if (singlePoints.size() == 1) {
                    totalPoints = totalPoints.subtract(singlePoints.getFirst().multiply(BigDecimal.valueOf(drop)));
                }
            }
        }
        int minutes = document.parts().stream().mapToInt(part -> part.durationMinutes() == null ? 0 : part.durationMinutes()).sum();
        out.put("totalQuestions", totalQuestions);
        out.put("totalMinutes", "SHARED".equals(exam.getTiming()) && exam.getDurationMinutes() != null ? exam.getDurationMinutes() : minutes);
        out.put("totalPoints", totalPoints);
        ArrayNode pathIssues = out.putArray("issues");
        allIssues.values().forEach(pathIssues::add);
        boolean error = allIssues.values().stream().anyMatch(issue -> issue.path("severity").asText().equals("ERROR"));
        boolean uncertain = allIssues.values().stream().anyMatch(issue -> issue.path("severity").asText().equals("UNCONFIRMED"));
        out.put("result", error || result.status() == SolveStatus.INVALID ? "INVALID"
                : uncertain || result.status() == SolveStatus.UNCONFIRMED ? "UNCONFIRMED" : "VALID");
        return out;
    }

    /** Add only shortages directly demonstrated by a complete source projection. */
    private void diagnoseShortage(ObjectNode issue, List<SectionOnPath> sectionsOnPath) {
        if (!"CELL_SHORTAGE".equals(issue.path("code").asText())) return;
        String blockId = issue.path("blockId").asText(null);
        for (SectionOnPath section : sectionsOnPath) {
            SectionInfo info = sections.get(section.sectionId());
            if (info == null) continue;
            int fixed = section.groups().stream().mapToInt(ExamCheckPathPresenter::fixedCount).sum();
            for (GroupQuota group : section.groups()) {
                if (!Objects.equals(blockId, group.groupId())) continue;
                QuestionBlock block = info.section.blocks().stream()
                        .filter(candidate -> Objects.equals(blockId, candidate.id())).findFirst().orElse(null);
                if (block == null) return;
                ExamCheckSources.Pool pool = sources.pool(group);
                if (!pool.complete()) return;
                int target = group.kind() == GroupQuota.GroupKind.SET ? fixedCount(group)
                        : group.questionCount() == null
                        ? Math.max(0, (section.questionCount() == null ? 0 : section.questionCount()) - fixed)
                        : group.questionCount();
                ObjectNode requirements = requirement(block.matrix(), target);
                if (requirements != null) {
                    List<CountingUnit> units = sources.union(List.of(group));
                    for (var cell : requirements.path("cells")) {
                        String grade = cell.path("gradeCode").asText();
                        String difficulty = cell.path("difficultyCode").asText();
                        int required = cell.path("required").asInt();
                        long available = units.stream().filter(unit -> grade.equals(unit.gradeCode())
                                && difficulty.equals(unit.difficultyCode())).count();
                        if (available < required) {
                            issue.put("gradeCode", grade); issue.put("difficultyCode", difficulty);
                            issue.put("required", required); issue.put("available", available);
                            issues.key(issue);
                            return;
                        }
                    }
                }
                if (group.kind() == GroupQuota.GroupKind.SINGLE && pool.units() < target) {
                    issue.put("required", target); issue.put("available", pool.units());
                }
                return;
            }
        }
    }

    private ObjectNode block(SectionInfo info, SectionOnPath section, QuestionBlock block, GroupQuota group, int required,
                             Map<String, ObjectNode> pathIssues) {
        ObjectNode out = mapper.createObjectNode();
        out.put("partId", info.part.id()); out.put("partName", info.part.name());
        if (info.part.order() == null) out.putNull("partOrder"); else out.put("partOrder", info.part.order());
        out.put("sectionId", info.section.id()); out.put("subjectCode", info.section.subjectCode());
        out.put("optionId", info.optionId); out.put("blockId", block.id()); out.put("blockName", block.name());
        out.put("questionType", block.questionType() == null ? null : block.questionType().name());
        out.put("required", required);
        if (block.setCount() == null) out.putNull("setCount"); else out.put("setCount", block.setCount());
        if (block.setSize() == null) out.putNull("setSize"); else out.put("setSize", block.setSize());
        ExamCheckSources.Pool pool = sources.pool(group);
        if (pool.complete()) out.put("available", pool.units()); else out.putNull("available");
        if (group.kind() == GroupQuota.GroupKind.SET && block.setSize() != null && pool.complete()) out.put("availableSets", pool.sets(block.setSize()));
        else out.putNull("availableSets");
        out.set("requirement", requirement(block.matrix(), required));
        ArrayNode blockIssues = out.putArray("issues");
        for (ObjectNode issue : pathIssues.values()) {
            if (Objects.equals(block.id(), issue.path("blockId").asText(null))) blockIssues.add(issue);
        }
        if (!pool.complete()) {
            ObjectNode issue = solverIssues.failure(vn.unicom.thi360.exam.domain.solver.SolveReason.DEADLINE_EXCEEDED,
                    info.section.subjectCode(), group.groupId(), null, List.of());
            addBlockIssue(pathIssues, blockIssues, issue);
        } else {
            boolean set = group.kind() == GroupQuota.GroupKind.SET;
            long available = set ? pool.sets(group.setSize()) : pool.units();
            int target = set ? group.setCount() : required;
            if (available < target) {
                ObjectNode issue = solverIssues.failure(vn.unicom.thi360.exam.domain.solver.SolveReason.INSUFFICIENT_SOURCE,
                        info.section.subjectCode(), group.groupId(), null, List.of());
                if (!replacedBySpecificShortage(issue, pathIssues.values())) {
                    issue.put("required", target);
                    issue.put("available", available);
                    if (set && hasSourceRule(info.section, block)) {
                        // "Chùm cuối cần 1 chùm có 3 câu con cùng chủ đề. Hiện có 6 câu đơn và 0 chùm phù hợp."
                        issue.put("requiredSets", target);
                        issue.put("availableSets", available);
                        long singles = sources.singles(group);
                        if (singles >= 0) issue.put("availableSingles", singles);
                    }
                    issue = tsa(issue, List.of(section));
                    if (issue != null) addBlockIssue(pathIssues, blockIssues, issue);
                }
            }
        }
        if (block.expectedScoring() != null && pool.complete()) {
            ExamCheckSources.Mismatches mismatch = sources.mismatchedCodes(group, block.expectedScoring());
            if (!mismatch.complete()) {
                ObjectNode issue = solverIssues.failure(vn.unicom.thi360.exam.domain.solver.SolveReason.DEADLINE_EXCEEDED,
                        info.section.subjectCode(), block.id(), null, List.of());
                addBlockIssue(pathIssues, blockIssues, issue);
            } else if (!mismatch.codes().isEmpty()) {
                ObjectNode issue = context(issues.create("SCORING_MISMATCH", "POINTS", "WARNING"), info, block);
                issue.put("available", mismatch.codes().size());
                issue.set("questionCodes", mapper.valueToTree(mismatch.codes()));
                issues.key(issue); blockIssues.add(issue); add(pathIssues, issue);
            }
        }
        boolean invalid = false, uncertain = !pool.complete();
        for (var issue : blockIssues) {
            invalid |= issue.path("severity").asText().equals("ERROR");
            uncertain |= issue.path("severity").asText().equals("UNCONFIRMED");
        }
        out.put("result", invalid ? "NOT_FOUND" : uncertain ? "UNCONFIRMED" : "FOUND");
        return out;
    }

    private ObjectNode subject(SectionInfo info, SectionOnPath section, int count,
                               ExamCheckDistribution.Report distribution) {
        ObjectNode out = mapper.createObjectNode();
        out.put("sectionId", section.sectionId()); out.put("subjectCode", section.subjectCode());
        out.put("optionId", info.optionId); out.put("questionCount", count);
        ArrayNode answers = out.putArray("answerQuotas");
        ArrayNode grades = out.putArray("byGrade");
        ArrayNode difficulties = out.putArray("byDifficulty");
        List<CountingUnit> units = sources.union(section.groups());
        boolean complete = sources.complete(section.groups());
        ExamCheckDistribution.BasisCounts paper = distribution == null ? null
                : distribution.sectionActuals().getOrDefault(section.sectionId(), Map.of()).get(count);
        var quota = info.section.answerQuotas();
        if (quota != null) {
            AnswerQuotaRoute route = AnswerQuotaRoute.of(quota, structureRules);
            if (route.hasTerms()) {
                AnswerQuotaPlan.Result resolved = ExamCheckQuantities.resolveAnswerQuotas(quota, route, count);
                if (resolved != null && resolved.error() == null) {
                    for (AnswerQuotaPlan.ResolvedAnswerQuota item : resolved.items()) {
                        BigDecimal witnessHave = paper == null ? null
                                : paper.basis(QuotaBasis.QUESTION).answerTypes().getOrDefault(item.key(), BigDecimal.ZERO);
                        ObjectNode entry = answers.addObject();
                        entry.put("answerType", item.answerType().name());
                        entry.put("required", item.required());
                        if (witnessHave != null) entry.put("achieved", witnessHave);
                        else if (complete) entry.put("achieved", Math.min(item.required(), rowHave(item, section, units)));
                        else entry.putNull("achieved");
                        entry.put("key", item.key());
                        if (item.operator() == AnswerQuotaOperator.AT_LEAST) {
                            entry.put("operator", item.operator().name());
                        }
                        if (!item.formats().isEmpty()) {
                            ArrayNode formats = entry.putArray("answerFormats");
                            item.formats().stream().map(Enum::name).sorted().forEach(formats::add);
                        }
                    }
                }
            } else {
                int[] values = ExamCheckQuantities.answerQuotas(quota, route, count);
                if (values != null) for (int i = 0; i < values.length; i++) {
                    String type = quota.items().get(i).answerType().name();
                    BigDecimal witnessHave = paper == null ? null : paper.basis(QuotaBasis.QUESTION).answerTypes().getOrDefault(type, BigDecimal.ZERO);
                    ObjectNode entry = answers.addObject(); entry.put("answerType", type); entry.put("required", values[i]);
                    if (witnessHave != null) entry.put("achieved", witnessHave);
                    else if (complete) entry.put("achieved", Math.min(values[i], rowHave(type, section, units)));
                    else entry.putNull("achieved");
                }
            }
        }
        ObjectNode matrix = requirement(info.section.matrix(), count, paper);
        if (matrix != null) {
            QuotaBasis basis = info.section.matrix() == null || info.section.matrix().basis() == null
                    ? QuotaBasis.QUESTION : info.section.matrix().basis();
            ExamCheckDistribution.DimensionCounts actual = paper == null ? null : paper.basis(basis);
            if ("COMBINED".equals(matrix.path("mode").asText())) {
                Map<String, BigDecimal> gradeTotals = new LinkedHashMap<>(), difficultyTotals = new LinkedHashMap<>();
                for (var cell : matrix.path("cells")) {
                    gradeTotals.merge(cell.path("gradeCode").asText(), cell.path("required").decimalValue(), BigDecimal::add);
                    difficultyTotals.merge(cell.path("difficultyCode").asText(), cell.path("required").decimalValue(), BigDecimal::add);
                }
                dimensions(grades, gradeTotals, units, true, complete && basis == QuotaBasis.QUESTION, actual);
                dimensions(difficulties, difficultyTotals, units, false, complete && basis == QuotaBasis.QUESTION, actual);
            } else {
                Map<String, BigDecimal> gradeTotals = dimensionMap(matrix.path("byGrade"));
                Map<String, BigDecimal> difficultyTotals = dimensionMap(matrix.path("byDifficulty"));
                dimensions(grades, gradeTotals, units, true, complete && basis == QuotaBasis.QUESTION, actual);
                dimensions(difficulties, difficultyTotals, units, false, complete && basis == QuotaBasis.QUESTION, actual);
            }
        }
        return out;
    }

    /**
     * Stock a quota row can draw on; the Bộ câu hỏi row asks the set groups for their capacity (what they can
     * take, not the raw child stock), so it is computed only when the row actually renders it.
     */
    private long rowHave(String type, SectionOnPath section, List<CountingUnit> units) {
        return AnswerQuotaCounting.QUESTION_SET.equals(type)
                ? sources.setRowCapacity(section.groups())
                : units.stream().filter(unit -> type.equals(unit.quotaAnswerType())).count();
    }

    private long rowHave(AnswerQuotaPlan.ResolvedAnswerQuota item, SectionOnPath section, List<CountingUnit> units) {
        if (AnswerQuotaCounting.QUESTION_SET.equals(item.answerType().name()) && item.formats().isEmpty()) {
            return sources.setRowCapacity(section.groups());
        }
        Set<String> formats = new LinkedHashSet<>();
        item.formats().forEach(format -> formats.add(format.name()));
        return units.stream()
                .filter(unit -> AnswerTerm.matches(item.answerType().name(), formats,
                        unit.quotaAnswerType(), unit.answerFormat()))
                .count();
    }

    private void dimensions(ArrayNode out, Map<String, BigDecimal> values, List<CountingUnit> units,
                            boolean grade, boolean complete, ExamCheckDistribution.DimensionCounts actual) {
        for (var value : values.entrySet()) {
            long have = units.stream().filter(unit -> value.getKey().equals(grade ? unit.gradeCode() : unit.difficultyCode())).count();
            BigDecimal witness = actual == null ? null
                    : (grade ? actual.grade() : actual.difficulty()).getOrDefault(value.getKey(), BigDecimal.ZERO);
            ObjectNode item = out.addObject(); item.put("code", value.getKey()); item.put("required", value.getValue());
            if (witness != null) item.put("achieved", witness);
            else if (complete) item.put("achieved", value.getValue().min(BigDecimal.valueOf(have)));
            else item.putNull("achieved");
        }
    }

    private static Map<String, BigDecimal> dimensionMap(com.fasterxml.jackson.databind.JsonNode nodes) {
        Map<String, BigDecimal> values = new LinkedHashMap<>();
        nodes.forEach(node -> values.put(node.path("code").asText(), node.path("required").decimalValue()));
        return values;
    }

    private ObjectNode requirement(BlockMatrix matrix, int count) {
        return requirement(matrix, count, null);
    }

    private ObjectNode requirement(BlockMatrix matrix, int count, ExamCheckDistribution.BasisCounts paper) {
        if (matrix == null || matrix.mode() == null) return null;
        BigDecimal total = paper == null ? BigDecimal.valueOf(count) : paper.basis(matrix.basis()).total();
        ObjectNode out = mapper.createObjectNode(); out.put("mode", matrix.mode().name());
        ArrayNode cells = out.putArray("cells"), grades = out.putArray("byGrade"),
                difficulties = out.putArray("byDifficulty"), competencies = out.putArray("byCompetency");
        if (matrix.mode() == MatrixMode.COMBINED) {
            BigDecimal[] amounts = amounts(matrix.cells().stream().map(cell -> cell.value()).toList(),
                    matrix, count, total, matrix.gradeEnforcement());
            if (amounts == null) return null;
            for (int i = 0; i < amounts.length; i++) {
                var cell = matrix.cells().get(i); ObjectNode value = cells.addObject();
                value.put("gradeCode", cell.gradeCode()); value.put("difficultyCode", cell.difficultyCode()); value.put("required", amounts[i]);
            }
        } else {
            dimension(grades, matrix.byGrade(), matrix, count, total, matrix.gradeEnforcement());
            dimension(difficulties, matrix.byDifficulty(), matrix, count, total, matrix.difficultyEnforcement());
        }
        dimension(competencies, matrix.byCompetency(), matrix, count, total, QuotaEnforcement.REQUIRED);
        return out;
    }

    private static void dimension(ArrayNode out, List<vn.unicom.thi360.exam.domain.MatrixDimensionValue> items,
                                  BlockMatrix matrix, int count, BigDecimal total, QuotaEnforcement enforcement) {
        if (items.isEmpty()) return;
        var values = items.stream().map(item -> item.value()).toList();
        BigDecimal[] amounts = amounts(values, matrix, count, total, enforcement);
        if (amounts == null) return;
        for (int i = 0; i < amounts.length; i++) { ObjectNode value = out.addObject(); value.put("code", items.get(i).code()); value.put("required", amounts[i]); }
    }

    private static BigDecimal[] amounts(List<BigDecimal> values, BlockMatrix matrix, int count,
                                        BigDecimal total, QuotaEnforcement enforcement) {
        if (enforcement == QuotaEnforcement.REFERENCE) {
            return ExamCheckDistribution.resolve(values, matrix.unit(), total, matrix.basis());
        }
        int[] resolved = ExamCheckQuantities.resolve(values, matrix.unit(), count);
        return resolved == null ? null : java.util.Arrays.stream(resolved).mapToObj(BigDecimal::valueOf).toArray(BigDecimal[]::new);
    }

    private static ObjectNode context(ObjectNode issue, SectionInfo info, QuestionBlock block) {
        issue.put("partId", info.part.id()); issue.put("partName", info.part.name()); issue.put("sectionId", info.section.id());
        issue.put("subjectCode", info.section.subjectCode()); issue.put("optionId", info.optionId);
        issue.put("blockId", block.id()); issue.put("blockName", block.name()); return issue;
    }

    private static boolean affectsSelection(ObjectNode issue, List<SubjectPick> tuple) {
        if (issue.has("selection")) {
            for (var entry : issue.path("selection")) {
                boolean matched = false;
                for (SubjectPick pick : tuple) {
                    for (int i = 0; i < pick.sections().size(); i++) {
                        if (Objects.equals(entry.path("sectionId").asText(), pick.sections().get(i).sectionId())
                                && entry.path("count").asInt() == pick.counts().get(i)) matched = true;
                    }
                }
                if (!matched) return false;
            }
            return true;
        }
        String sectionId = issue.path("sectionId").asText(null);
        String optionId = issue.path("optionId").asText(null);
        if (sectionId == null && optionId == null) return false;
        for (SubjectPick pick : tuple) {
            if (optionId != null && !optionId.equals(pick.optionId())) continue;
            if (sectionId == null) return true;
            for (int i = 0; i < pick.sections().size(); i++) {
                if (sectionId.equals(pick.sections().get(i).sectionId())
                        && (issue.path("subjectCount").isNull()
                            || issue.path("subjectCount").asInt() == pick.counts().get(i))) return true;
            }
        }
        return false;
    }

    private static boolean replacedBySpecificShortage(ObjectNode generic, java.util.Collection<ObjectNode> issues) {
        boolean plainShortage = switch (generic.path("code").asText()) {
            case "SOURCE_SHORTAGE", "SET_SHORTAGE", "CELL_SHORTAGE", "SLOT_SOURCE_SHORTAGE" -> true;
            default -> false;
        };
        if (!plainShortage || !generic.hasNonNull("blockId")) return false;
        for (ObjectNode specific : issues) {
            boolean filterShortage = switch (specific.path("code").asText()) {
                case "ITEM_SHAPE_SHORTAGE", "ANSWER_FORMAT_SHORTAGE", "CHILD_CONDITION_SHORTAGE",
                        "AUDIO_SHORTAGE", "POINTS_SHORTAGE" -> true;
                default -> false;
            };
            boolean sameSection = specific.path("sectionId").equals(generic.path("sectionId"));
            if (!sameSection && generic.hasNonNull("optionId") && !generic.hasNonNull("sectionId")) {
                sameSection = (generic.path("optionId").asText() + ":blocks").equals(specific.path("sectionId").asText());
            }
            if (filterShortage && specific.path("blockId").equals(generic.path("blockId"))
                    && sameSection && specific.path("partId").equals(generic.path("partId"))
                    && specific.path("location").path("slotIndex").equals(generic.path("location").path("slotIndex"))) {
                return true;
            }
        }
        return false;
    }

    private static void addBlockIssue(Map<String, ObjectNode> issues, ArrayNode blockIssues, ObjectNode issue) {
        ObjectNode existing = issues.putIfAbsent(issue.path("key").asText(), issue);
        if (existing == null) {
            blockIssues.add(issue);
        } else {
            if (!issue.path("required").isNull()) existing.set("required", issue.path("required"));
            if (!issue.path("available").isNull()) existing.set("available", issue.path("available"));
            for (String field : List.of("requiredSets", "availableSets", "availableSingles")) {
                if (issue.hasNonNull(field)) existing.set(field, issue.get(field));
            }
        }
    }

    /** A SOURCE rule of the section's MAPID matrix limits this group (its own rule or the subject's). */
    private static boolean hasSourceRule(ExamSection section, QuestionBlock block) {
        return section.mapidMode() == vn.unicom.thi360.exam.domain.MapidMode.MATRIX
                && section.mapidRules().stream().anyMatch(rule -> rule.type() == vn.unicom.thi360.exam.domain.MapidRuleType.SOURCE
                        && (rule.groupId() == null || rule.groupId().equals(block.id())));
    }

    private static void add(Map<String, ObjectNode> issues, ObjectNode issue) { issues.putIfAbsent(issue.path("key").asText(), issue); }
    private static void product(List<List<SubjectPick>> choices, int index, List<SubjectPick> prefix, List<List<SubjectPick>> out) {
        if (index == choices.size()) { out.add(List.copyOf(prefix)); return; }
        for (SubjectPick pick : choices.get(index)) { prefix.add(pick); product(choices, index + 1, prefix, out); prefix.removeLast(); }
    }
    private static int fixedCount(GroupQuota group) {
        if (group.kind() == GroupQuota.GroupKind.SET) return group.setCount() * group.setSize();
        return group.questionCount() == null ? 0 : group.questionCount();
    }
    private record SectionInfo(ExamPart part, String optionId, ExamSection section) { }

    private static final Set<String> ROW_SHORTAGES = Set.of("CELL_SHORTAGE", "SET_SHORTAGE", "SLOT_SOURCE_SHORTAGE",
            "ITEM_SHAPE_SHORTAGE", "ANSWER_FORMAT_SHORTAGE", "CHILD_CONDITION_SHORTAGE", "AUDIO_SHORTAGE", "POINTS_SHORTAGE");
    /** Shortages that reach the presenter from the solver or the source evidence, so the kind's own codes apply to them. */
    private static final Set<String> SOLVER_SHORTAGES = java.util.stream.Stream.concat(ROW_SHORTAGES.stream(),
            Set.of("SUBJECT_QUOTA_INFEASIBLE", "TOPIC_CELL_SHORTAGE", "ANSWER_AT_LEAST_SHORTAGE", "SET_TOTAL_SHORTAGE")
                    .stream()).collect(java.util.stream.Collectors.toUnmodifiableSet());

    /**
     * The shortages of a kind with structure rules in its own codes (plan T11): a row's in ROW_SHORTAGE, rows that
     * share one short source in SHARED_SOURCE_SHORTAGE, and the counts of the TSA quota the solver blamed. A row that
     * waits for MAPID reports MAPID_PENDING only (one issue per row), so its shortage is dropped: null.
     */
    private ObjectNode tsa(ObjectNode issue, java.util.Collection<SectionOnPath> onPath) {
        if (structureRules == null) return issue;
        String code = issue.path("code").asText();
        SectionOnPath section = sectionOf(issue, onPath);
        SectionInfo info = section == null ? null : sections.get(section.sectionId());
        if (info == null) return issue;
        Set<String> waiting = ExamCheckRules.mapidPending(info.section);
        String blockId = issue.path("blockId").asText(null);
        if (blockId != null && waiting.contains(blockId)) return null;
        if ("TOPIC_CELL_SHORTAGE".equals(code) && waiting.contains(issue.path("rowId").asText())) return null;
        if (SOLVER_SHORTAGES.contains(code) && info.section.mapidRules().stream()
                .anyMatch(rule -> rule.groupId() == null && !rule.unresolved().isEmpty())) return null;
        if (ROW_SHORTAGES.contains(code) && blockId != null) {
            QuestionBlock block = info.section.blocks().stream().filter(b -> blockId.equals(b.id())).findFirst().orElse(null);
            if (block != null) rowShortage(issue, info, section, block);
        } else if ("SUBJECT_QUOTA_INFEASIBLE".equals(code) && !issue.hasNonNull("ruleId")
                && !issue.hasNonNull("dimension")) {
            sharedSource(issue, info, section);
        } else if ("TOPIC_CELL_SHORTAGE".equals(code)) {
            topicCell(issue, section);
        } else if ("ANSWER_AT_LEAST_SHORTAGE".equals(code)) {
            answerAtLeast(issue, info, section);
        } else if ("SET_TOTAL_SHORTAGE".equals(code)) {
            issue.put("required", section.questionCount() == null ? 0 : section.questionCount());
        }
        if (!issue.has("target") && Set.of("ROW_SHORTAGE", "SHARED_SOURCE_SHORTAGE", "TOPIC_CELL_SHORTAGE",
                "ANSWER_AT_LEAST_SHORTAGE", "SET_TOTAL_SHORTAGE").contains(issue.path("code").asText())) {
            issues.target(issue, null);
        }
        return issue;
    }

    private SectionOnPath sectionOf(ObjectNode issue, java.util.Collection<SectionOnPath> onPath) {
        String sectionId = issue.path("sectionId").asText(null);
        String subjectCode = issue.path("subjectCode").asText(null);
        for (SectionOnPath section : onPath) {
            if (sectionId != null ? sectionId.equals(section.sectionId()) : Objects.equals(subjectCode, section.subjectCode())) {
                return section;
            }
        }
        return null;
    }

    private List<GroupQuota> groupsOf(SectionOnPath section, String blockId) {
        return section.groups().stream().filter(group -> blockId.equals(group.slotParent() == null ? group.groupId()
                : group.slotParent().parentGroupId())).toList();
    }

    /**
     * A set row counts the sets it can take, any other row the numbered units it can draw on. The row is the target:
     * the cell, answer type and slot a shortage was first reported at are not part of it.
     */
    private void rowShortage(ObjectNode issue, SectionInfo info, SectionOnPath section, QuestionBlock block) {
        issue.put("code", "ROW_SHORTAGE");
        issue.put("group", "SOURCE");
        issue.put("sectionId", info.section.id());
        issue.put("subjectCode", info.section.subjectCode());
        issue.put("blockName", block.name());
        issue.remove(List.of("dimension", "gradeCode", "difficultyCode", "answerType"));
        if (issue.get("location") instanceof ObjectNode location) location.remove("slotIndex");
        List<GroupQuota> groups = groupsOf(section, block.id());
        if (!groups.isEmpty() && sources.complete(groups)) {
            int sets = groups.stream().mapToInt(ExamCheckPathPresenter::sets).sum();
            int required;
            long available;
            if (sets > 0) {
                required = sets;
                available = groups.stream().flatMap(group -> usable(section, group).stream())
                        .map(PathCandidate::questionId).distinct().count();
            } else {
                Integer resolved = BlockCounts.resolve(info.section, section.questionCount()).of(block.id());
                required = resolved == null ? 0 : resolved;
                available = units(section, groups).size();
            }
            issue.put("required", required);
            // Enough on the row's own terms: the row is short with the subject's other quotas, not of its source.
            if (available < required) issue.put("available", available);
        }
        issues.key(issue);
        issues.target(issue, null);
    }

    /** The sets a fixed set group takes; 0 for any other group, counted in questions. */
    private static int sets(GroupQuota group) {
        return group.kind() == GroupQuota.GroupKind.SET && group.setCount() != null ? group.setCount() : 0;
    }

    /**
     * The candidates of a group the solver can place in it (Prep#usableFor): the set shape, the answer types and the
     * grades and difficulties the group's matrix and the subject's matrix ask for, percentages apportioned as the
     * solver does. The subject's answer quotas and topic caps are not repeated here.
     */
    private List<PathCandidate> usable(SectionOnPath section, GroupQuota group) {
        int count = section.questionCount() == null ? 0 : section.questionCount();
        int fixed = section.groups().stream().filter(other -> other.kind() != GroupQuota.GroupKind.SINGLE
                || other.questionCount() != null).mapToInt(other -> unitsOf(other, 0)).sum();
        int groupUnits = unitsOf(group, Math.max(0, count - fixed));
        var subjectMatrix = section.subjectQuota() == null ? null : section.subjectQuota().matrix();
        return sources.pool(group).candidates().stream().filter(candidate -> fits(group, candidate)
                && candidate.units().stream().allMatch(unit -> inMatrix(group.matrix(), groupUnits, unit)
                        && inMatrix(subjectMatrix, count, unit))).toList();
    }

    /** The questions a group takes (GroupQuota#resolvedUnitCount), 0 when it states none. */
    private static int unitsOf(GroupQuota group, int remainder) {
        if (group.kind() == GroupQuota.GroupKind.SET) return group.setCount() == null || group.setSize() == null ? 0
                : group.setCount() * group.setSize();
        return group.questionCount() != null ? group.questionCount() : group.kind() == GroupQuota.GroupKind.SINGLE ? remainder : 0;
    }

    private static boolean fits(GroupQuota group, PathCandidate candidate) {
        List<CountingUnit> units = candidate.units();
        if (units.isEmpty()) return false;
        int size = units.size();
        switch (group.kind()) {
            case SET -> { if (group.setSize() != null && size != group.setSize()) return false; }
            case RANGED_SET -> {
                var range = group.setRange();
                if (candidate.setId() == null || range != null && (size < range.minSize() || size > range.maxSize())
                        || group.questionCount() != null && size > group.questionCount()) return false;
            }
            case FLEXIBLE_SET -> {
                if (candidate.setId() == null || group.questionCount() != null && size > group.questionCount()) return false;
            }
            default -> { }
        }
        for (CountingUnit unit : units) {
            if (group.kind() != GroupQuota.GroupKind.SINGLE && group.childAnswerType() != null
                    && !group.childAnswerType().equals(unit.answerType())) return false;
            if (group.answerType() != null && !group.answerType().equals(unit.answerType())) return false;
        }
        return true;
    }

    /** A unit must match a positive entry of each dimension of a matrix; percentages count as apportioned on total. */
    private static boolean inMatrix(vn.unicom.thi360.exam.domain.solver.MatrixQuota matrix, int total, CountingUnit unit) {
        if (matrix instanceof vn.unicom.thi360.exam.domain.solver.MatrixQuota.Combined combined) {
            if (combined.cells().isEmpty()) return true;
            int[] values = values(combined.cells().stream().map(vn.unicom.thi360.exam.domain.solver.CellQuota::quota).toList(),
                    combined.unit(), total);
            for (int i = 0; i < values.length; i++) {
                var cell = combined.cells().get(i);
                if (values[i] > 0 && cell.gradeCode().equals(unit.gradeCode()) && cell.difficultyCode().equals(unit.difficultyCode())) {
                    return true;
                }
            }
            return false;
        }
        if (matrix instanceof vn.unicom.thi360.exam.domain.solver.MatrixQuota.Separate separate) {
            return positive(separate.grades(), separate.unit(), total, unit.gradeCode())
                    && positive(separate.difficulties(), separate.unit(), total, unit.difficultyCode());
        }
        return true;
    }

    private static boolean positive(List<vn.unicom.thi360.exam.domain.solver.DimensionQuota> quotas,
            vn.unicom.thi360.exam.domain.solver.QuotaUnit unit, int total, String code) {
        if (quotas.isEmpty()) return true;
        int[] values = values(quotas.stream().map(vn.unicom.thi360.exam.domain.solver.DimensionQuota::quota).toList(), unit, total);
        for (int i = 0; i < values.length; i++) if (values[i] > 0 && quotas.get(i).code().equals(code)) return true;
        return false;
    }

    private static int[] values(List<Integer> quotas, vn.unicom.thi360.exam.domain.solver.QuotaUnit unit, int total) {
        if (unit == vn.unicom.thi360.exam.domain.solver.QuotaUnit.PERCENT) {
            return new vn.unicom.thi360.exam.domain.solver.LargestRemainderApportioner().apportion(quotas, total);
        }
        return quotas.stream().mapToInt(Integer::intValue).toArray();
    }

    /** The usable units of the groups, a shared child counted once. */
    private List<CountingUnit> units(SectionOnPath section, List<GroupQuota> groups) {
        Map<String, CountingUnit> distinct = new LinkedHashMap<>();
        for (GroupQuota group : groups) {
            for (PathCandidate candidate : usable(section, group)) {
                for (CountingUnit unit : candidate.units()) {
                    distinct.putIfAbsent(unit.childId() == null ? candidate.questionId() : unit.childId(), unit);
                }
            }
        }
        return List.copyOf(distinct.values());
    }

    /**
     * Rows of single questions that together need more questions than they can draw on (Hall's condition): the rows
     * of the first short component, with the questions they reach. One row alone short is its own row shortage.
     */
    private void sharedSource(ObjectNode issue, SectionInfo info, SectionOnPath section) {
        ResolvedCounts counts = BlockCounts.resolve(info.section, section.questionCount());
        List<QuestionBlock> rows = new ArrayList<>();
        List<Integer> needs = new ArrayList<>();
        List<List<Integer>> reach = new ArrayList<>();
        Map<String, Integer> questions = new LinkedHashMap<>();
        for (QuestionBlock block : info.section.blocks()) {
            if (Boolean.TRUE.equals(block.omitted()) || block.questionType() == vn.unicom.thi360.questionbank.spi.QuestionType.QUESTION_SET) continue;
            List<GroupQuota> groups = groupsOf(section, block.id());
            if (groups.isEmpty()) continue;
            if (!sources.complete(groups)) return;
            Set<Integer> ids = new LinkedHashSet<>();
            groups.forEach(group -> usable(section, group).forEach(candidate ->
                    ids.add(questions.computeIfAbsent(candidate.questionId(), ignored -> questions.size()))));
            Integer count = counts.of(block.id());
            rows.add(block);
            needs.add(count == null ? 0 : count);
            reach.add(List.copyOf(ids));
        }
        Shortfall shortfall = shortfall(needs, reach, -1);
        if (shortfall == null || shortfall.demands().size() < 2) return;
        List<QuestionBlock> sharing = shortfall.demands().stream().map(rows::get).toList();
        issue.put("code", "SHARED_SOURCE_SHORTAGE");
        issue.put("sectionId", info.section.id());
        issue.put("subjectCode", info.section.subjectCode());
        issue.putNull("blockId");
        issue.putNull("blockName");
        issue.put("required", shortfall.demands().stream().mapToInt(needs::get).sum());
        issue.put("available", shortfall.units());
        ArrayNode ids = issue.putArray("blockIds");
        sharing.forEach(block -> ids.add(block.id()));
        issues.key(issue);
        issue.put("key", issue.path("key").asText() + "|rows:" + String.join(",",
                sharing.stream().map(QuestionBlock::id).toList()));
        issues.target(issue, null);
    }

    /**
     * The Required cells that cannot all be met with the blamed cell: the cells of its short component (with every
     * cell competing for the same questions), their minimums and the questions they reach. The same whatever the
     * order of the rows: two rows on one node and difficulty need two questions.
     */
    private void topicCell(ObjectNode issue, SectionOnPath section) {
        String id = issue.path("rowId").asText() + "/" + issue.path("difficultyCode").asText();
        var cells = section.subjectQuota().topicMatrix().stream().filter(cell -> cell.min() > 0).toList();
        int blamed = -1;
        for (int c = 0; c < cells.size(); c++) if (cells.get(c).id().equals(id)) blamed = c;
        if (blamed < 0 || !sources.complete(section.groups())) return;
        List<CountingUnit> units = units(section, section.groups());
        List<Integer> needs = cells.stream().map(vn.unicom.thi360.exam.domain.solver.TopicCell::min).toList();
        List<List<Integer>> reach = new ArrayList<>();
        for (var cell : cells) {
            List<Integer> matching = new ArrayList<>();
            for (int u = 0; u < units.size(); u++) if (cell.matches(units.get(u))) matching.add(u);
            reach.add(matching);
        }
        Shortfall shortfall = shortfall(needs, reach, blamed);
        List<Integer> named = shortfall == null ? List.of(blamed) : shortfall.demands();
        Set<String> rowIds = new LinkedHashSet<>();
        named.forEach(c -> rowIds.add(cells.get(c).rowId()));
        int required = named.stream().mapToInt(needs::get).sum();
        int available = shortfall == null ? reach.get(blamed).size() : shortfall.units();
        issue.put("required", required);
        // Enough for the cell alone: it is short with the subject's other quotas, not of its source.
        if (available < required) issue.put("available", available);
        ArrayNode ids = issue.putArray("rowIds");
        rowIds.forEach(ids::add);
    }

    /** Demands (in their order) that cannot all be met and the units they can reach. */
    record Shortfall(List<Integer> demands, int units) { }

    /**
     * Hall's condition between demands and the units each can take (one unit serves one demand): null when a maximum
     * flow meets every demand, else the short component of its residual forest (Dulmage–Mendelsohn, so the same for
     * any maximum flow and any order of the demands) that holds {@code prefer}, or its first short demand. Units the
     * same demands can take are one class with a capacity, so the flow network has demands plus classes as nodes and
     * never recurses: its size does not grow with the number of units.
     */
    static Shortfall shortfall(List<Integer> needs, List<List<Integer>> reach, int prefer) {
        int n = needs.size();
        Map<Integer, List<Integer>> takers = new LinkedHashMap<>();
        for (int d = 0; d < n; d++) for (int u : reach.get(d)) takers.computeIfAbsent(u, ignored -> new ArrayList<>()).add(d);
        Map<List<Integer>, Integer> classOf = new LinkedHashMap<>();
        List<int[]> members = new ArrayList<>();
        List<Integer> sizes = new ArrayList<>();
        for (List<Integer> demands : takers.values()) {
            Integer k = classOf.get(demands);
            if (k == null) {
                classOf.put(demands, members.size());
                members.add(demands.stream().mapToInt(Integer::intValue).toArray());
                sizes.add(1);
            } else {
                sizes.set(k, sizes.get(k) + 1);
            }
        }
        int classes = members.size();
        List<List<Integer>> classesOf = new ArrayList<>();
        for (int d = 0; d < n; d++) classesOf.add(new ArrayList<>());
        for (int k = 0; k < classes; k++) for (int d : members.get(k)) classesOf.get(d).add(k);
        int[][] flow = new int[classes][];
        for (int k = 0; k < classes; k++) flow[k] = new int[members.get(k).length];
        int[] used = new int[classes];
        int[] load = new int[n];
        int[] parentDemand = new int[classes];
        int[] parentClass = new int[n];
        java.util.ArrayDeque<Integer> queue = new java.util.ArrayDeque<>();
        while (true) {
            boolean[] seenDemand = new boolean[n];
            boolean[] seenClass = new boolean[classes];
            queue.clear();
            for (int d = 0; d < n; d++) {
                if (load[d] < needs.get(d)) { seenDemand[d] = true; parentClass[d] = -1; queue.add(d); }
            }
            int end = -1;
            while (!queue.isEmpty() && end < 0) {
                int d = queue.poll();
                for (int k : classesOf.get(d)) {
                    if (seenClass[k]) continue;
                    seenClass[k] = true;
                    parentDemand[k] = d;
                    if (used[k] < sizes.get(k)) { end = k; break; }
                    for (int j = 0; j < members.get(k).length; j++) {
                        int e = members.get(k)[j];
                        if (flow[k][j] > 0 && !seenDemand[e]) { seenDemand[e] = true; parentClass[e] = k; queue.add(e); }
                    }
                }
            }
            if (end < 0) break;
            int delta = sizes.get(end) - used[end];
            for (int k = end; ; ) {
                int d = parentDemand[k];
                if (parentClass[d] < 0) { delta = Math.min(delta, needs.get(d) - load[d]); break; }
                k = parentClass[d];
                delta = Math.min(delta, flow[k][indexOf(members.get(k), d)]);
            }
            used[end] += delta;
            for (int k = end; ; ) {
                int d = parentDemand[k];
                flow[k][indexOf(members.get(k), d)] += delta;
                if (parentClass[d] < 0) { load[d] += delta; break; }
                k = parentClass[d];
                flow[k][indexOf(members.get(k), d)] -= delta;
            }
        }
        boolean[] inForest = new boolean[n];
        boolean[] reached = new boolean[classes];
        int start = -1;
        for (int d = 0; d < n; d++) {
            if (load[d] < needs.get(d)) { inForest[d] = true; queue.add(d); if (start < 0) start = d; }
        }
        if (start < 0) return null;
        while (!queue.isEmpty()) {
            int d = queue.poll();
            for (int k : classesOf.get(d)) {
                if (reached[k]) continue;
                reached[k] = true;
                for (int j = 0; j < members.get(k).length; j++) {
                    int e = members.get(k)[j];
                    if (flow[k][j] > 0 && !inForest[e]) { inForest[e] = true; queue.add(e); }
                }
            }
        }
        if (prefer >= 0 && inForest[prefer]) start = prefer;
        boolean[] component = new boolean[n];
        boolean[] counted = new boolean[classes];
        int units = 0;
        component[start] = true;
        queue.add(start);
        while (!queue.isEmpty()) {
            int d = queue.poll();
            for (int k : classesOf.get(d)) {
                if (counted[k]) continue;
                counted[k] = true;
                units += sizes.get(k);
                for (int e : members.get(k)) if (inForest[e] && !component[e]) { component[e] = true; queue.add(e); }
            }
        }
        List<Integer> demands = new ArrayList<>();
        for (int d = 0; d < n; d++) if (component[d]) demands.add(d);
        return new Shortfall(demands, units);
    }

    private static int indexOf(int[] values, int value) {
        for (int i = 0; i < values.length; i++) if (values[i] == value) return i;
        throw new IllegalStateException("demand " + value + " does not take this class");
    }

    private void answerAtLeast(ObjectNode issue, SectionInfo info, SectionOnPath section) {
        var quotas = info.section.answerQuotas();
        if (quotas == null) return;
        int count = section.questionCount() == null ? 0 : section.questionCount();
        AnswerQuotaPlan.Result resolved = ExamCheckQuantities.resolveAnswerQuotas(quotas,
                AnswerQuotaRoute.of(quotas, structureRules), count);
        if (resolved == null || resolved.error() != null) return;
        for (AnswerQuotaPlan.ResolvedAnswerQuota item : resolved.items()) {
            if (!item.key().equals(issue.path("answerType").asText())) continue;
            issue.put("required", item.required());
            if (sources.complete(section.groups())) {
                long available = rowHave(item, section, units(section, section.groups()));
                if (available < item.required()) issue.put("available", available);
            }
        }
    }
}
