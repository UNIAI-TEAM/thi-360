package vn.unicom.thi360.exam.application;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import vn.unicom.thi360.exam.api.ExamErrorCodes;
import vn.unicom.thi360.exam.api.ExamOverviewRequest;
import vn.unicom.thi360.exam.domain.DisplaySegment;
import vn.unicom.thi360.exam.domain.ExamPart;
import vn.unicom.thi360.exam.domain.ExamPartOption;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;
import vn.unicom.thi360.exam.domain.OptionKind;
import vn.unicom.thi360.exam.domain.ParticipationMode;
import vn.unicom.thi360.shared.api.BusinessRuleException;

/** Applies partial overview changes without replacing blocks or quotas. */
final class ExamOverview {
    private ExamOverview() { }

    record Change(ExamOverviewRequest.Row row, boolean countChanged, boolean durationChanged,
                  boolean pointsChanged, Integer provenanceOrder, Integer literatureCount, BigDecimal literaturePoints) {
        Change(ExamOverviewRequest.Row row, boolean countChanged, boolean durationChanged, boolean pointsChanged,
                Integer provenanceOrder) {
            this(row, countChanged, durationChanged, pointsChanged, provenanceOrder, null, null);
        }
    }

    static ExamStructureDocument apply(ExamStructureDocument document, List<ExamOverviewRequest.Row> rows) {
        return applyChanges(document, rows.stream().map(row -> row == null ? null
                : new Change(row, row.questionCount() != null, row.durationMinutes() != null,
                        row.maxPoints() != null, null)).toList(), true);
    }

    static ExamStructureDocument applyChanges(ExamStructureDocument document, List<Change> changes) {
        return applyChanges(document, changes, false);
    }

    private static ExamStructureDocument applyChanges(ExamStructureDocument document, List<Change> changes,
                                                       boolean propagateCount) {
        Map<String, Change> parts = new HashMap<>();
        Map<String, Change> sections = new HashMap<>();
        for (var change : changes) {
            var row = change == null ? null : change.row();
            if (row == null || row.partId() == null || row.partId().isBlank()) {
                throw invalid();
            }
            Map<String, Change> target = row.sectionId() == null ? parts : sections;
            String key = row.sectionId() == null ? row.partId() : row.partId() + "\u0000" + row.sectionId();
            if (target.putIfAbsent(key, change) != null || row.questionCount() != null && row.questionCount() < 0
                    || row.durationMinutes() != null && row.durationMinutes() < 0
                    || row.maxPoints() != null && row.maxPoints().signum() <= 0) {
                throw invalid();
            }
        }
        Set<String> matched = new HashSet<>();
        var result = document.parts().stream().map(part -> {
            var change = parts.get(part.id());
            var row = change == null ? null : change.row();
            if (row != null) matched.add(part.id());
            var fixed = part.sections().stream().map(s -> updateSection(part.id(), s, sections, matched)).toList();
            var pool = part.subjectPool().stream().map(s -> updateSection(part.id(), s, sections, matched)).toList();
            final boolean initialPartCountChanged = change != null && change.countChanged();
            final Integer initialCount = initialPartCountChanged ? row.questionCount() : part.questionCount();
            int commonCount = fixed.stream().mapToInt(s -> s.questionCount() == null ? 0 : s.questionCount()).sum();
            boolean anyOptionSectionRow = part.options().stream()
                    .flatMap(o -> o.sections().stream())
                    .anyMatch(s -> sections.containsKey(part.id() + "\u0000" + s.id()));
            var options = part.options().stream().map(o -> {
                List<ExamSection> updated = o.sections().stream()
                        .map(s -> updateSection(part.id(), s, sections, matched)).toList();
                List<Integer> nextCountsByPick = o.countsByPick();
                if (propagateCount && part.codeSource() == null && initialPartCountChanged
                        && initialCount != null && !anyOptionSectionRow) {
                    int optionTarget = Math.max(0, initialCount - commonCount);
                    if (o.kind() == OptionKind.SUBJECT_CHOICE) {
                        int k = o.chooseSubjects() != null && o.chooseSubjects() > 0
                                ? o.chooseSubjects()
                                : Math.max(1, o.countsByPick() == null ? 1 : o.countsByPick().size());
                        nextCountsByPick = splitEvenly(optionTarget, k);
                        int high = nextCountsByPick.isEmpty() ? 0 : nextCountsByPick.getFirst();
                        updated = updated.stream().map(s -> withQuestionCount(s, high)).toList();
                    } else if (!updated.isEmpty()) {
                        List<Integer> split = splitEvenly(optionTarget, updated.size());
                        List<ExamSection> nextSections = new ArrayList<>(updated.size());
                        for (int i = 0; i < updated.size(); i++) {
                            nextSections.add(withQuestionCount(updated.get(i), split.get(i)));
                        }
                        updated = List.copyOf(nextSections);
                    }
                }
                return new ExamPartOption(o.id(), o.kind(), o.code(), o.name(), o.chooseSubjects(), nextCountsByPick,
                        updated, o.blocks(), propagateCount && countsChanged(o.sections(), updated)
                                && Boolean.TRUE.equals(o.expertConfirmed()) ? Boolean.FALSE : o.expertConfirmed());
            }).toList();
            boolean partCountChanged = initialPartCountChanged;
            Integer count = initialCount;
            if (propagateCount && partCountChanged && fixed.size() == 1
                    && part.subjectPool().isEmpty() && part.options().isEmpty()
                    && !sections.containsKey(part.id() + "\u0000" + fixed.getFirst().id())) {
                fixed = List.of(withQuestionCount(fixed.getFirst(), count));
            } else if (propagateCount && !partCountChanged && fixed.size() > 1
                    && part.subjectPool().isEmpty() && part.options().isEmpty()
                    && countsChanged(part.sections(), fixed)
                    && fixed.stream().allMatch(section -> section.questionCount() != null)) {
                // Multi-section FIXED part (e.g. V-ACT Language / Science): Step 1 edits child subject counts directly
                // while the part row displays their sum, so part.questionCount must track the new sum (UNI-1769).
                count = fixed.stream().mapToInt(ExamSection::questionCount).sum();
                partCountChanged = true;
            }
            boolean pointsChanged = change != null && change.pointsChanged();
            BigDecimal maxPoints = pointsChanged ? row.maxPoints() : part.maxPoints();
            Integer nextOnPaper = onPaper(part, partCountChanged, count, commonCount, options);
            return new ExamPart(part.id(), part.order(), part.name(),
                    change != null && change.durationChanged() ? row.durationMinutes() : part.durationMinutes(),
                    count, nextOnPaper, required(part, partCountChanged, count, nextOnPaper),
                    part.participation(),
                    maxPoints, fixed, options,
                    pool, part.codeSource(),
                    syncDisplaySegments(part.displaySegments(), partCountChanged, count, pointsChanged, maxPoints));
        }).toList();
        if (matched.size() != parts.size() + sections.size()) throw invalid();
        return new ExamStructureDocument(result, document.examQuotas());
    }

    /** Drops template displaySegments when overview count or maxPoints no longer match their coverage/points (UNI-1769). */
    private static List<DisplaySegment> syncDisplaySegments(List<DisplaySegment> segments, boolean countChanged,
            Integer count, boolean pointsChanged, BigDecimal maxPoints) {
        if (segments.isEmpty() || (!countChanged && !pointsChanged)) return segments;
        if (countChanged) {
            Integer lastTo = segments.getLast().toPosition();
            if (count == null || lastTo == null || !lastTo.equals(count)) return List.of();
        }
        if (pointsChanged) {
            if (maxPoints == null) return List.of();
            BigDecimal total = BigDecimal.ZERO;
            for (DisplaySegment segment : segments) {
                if (segment.maxPoints() == null) return List.of();
                total = total.add(segment.maxPoints());
            }
            if (total.compareTo(maxPoints) != 0) return List.of();
        }
        return segments;
    }

    /**
     * The printed count of a FIXED (ALL) part follows an overview count that grows past it; a CHOICE part without
     * codeSource mirrors {@code syncChoicePartCounts} (printed branch sections for BRANCH parts, or the new count for
     * SUBJECT / SUBJECT_CHOICE) so {@code questionCountOnPaper >= questionCountRequired}; a coded (QDA/BCA) part keeps
     * the stored value.
     */
    private static Integer onPaper(ExamPart part, boolean countChanged, Integer count, int commonCount,
            List<ExamPartOption> options) {
        Integer onPaper = part.questionCountOnPaper();
        if (!countChanged || count == null || part.codeSource() != null) {
            return onPaper;
        }
        boolean choice = part.participation() != null && part.participation().mode() == ParticipationMode.CHOICE;
        if (!choice) {
            return onPaper != null && onPaper < count ? count : onPaper;
        }
        if (onPaper == null) {
            return null;
        }
        boolean hasBranch = options.stream().anyMatch(o -> o.kind() == OptionKind.BRANCH);
        if (hasBranch) {
            int branchSections = options.stream()
                    .flatMap(o -> o.sections().stream())
                    .mapToInt(s -> s.questionCount() == null ? 0 : s.questionCount())
                    .sum();
            return Math.max(count, commonCount + branchSections);
        }
        boolean allMatch = !options.isEmpty() && options.stream().allMatch(o -> {
            int optTotal = o.kind() == OptionKind.SUBJECT_CHOICE
                    ? (o.countsByPick() == null ? 0 : o.countsByPick().stream().mapToInt(Integer::intValue).sum())
                    : o.sections().stream().mapToInt(s -> s.questionCount() == null ? 0 : s.questionCount()).sum();
            return commonCount + optTotal == count;
        });
        return allMatch ? count : Math.max(onPaper, count);
    }

    private static ExamSection withQuestionCount(ExamSection s, Integer count) {
        return new ExamSection(s.id(), s.subjectCode(), count, s.knowledgeScope(), s.answerQuotas(),
                s.matrix(), s.choiceGroup(), s.blocks(), s.topicQuotas(), s.audioRequirement(),
                s.mapidMode(), s.mapidRules(), s.mixBlocks(), s.layoutMode(), s.topicMatrix());
    }

    private static List<Integer> splitEvenly(int total, int parts) {
        if (parts <= 0) return List.of();
        int base = total / parts;
        int rem = total % parts;
        List<Integer> out = new ArrayList<>(parts);
        for (int i = 0; i < parts; i++) {
            out.add(i < rem ? base + 1 : base);
        }
        return List.copyOf(out);
    }

    /**
     * Keeps {@code questionCountRequired} aligned with an edited overview count so preview and attempt generation do
     * not fail with {@code PART_TOTAL_MISMATCH} against the old template count (UNI-1769).
     */
    private static Integer required(ExamPart part, boolean countChanged, Integer count, Integer nextOnPaper) {
        if (!countChanged || count == null || part.questionCountRequired() == null) {
            return part.questionCountRequired();
        }
        return part.codeSource() == null || nextOnPaper == null || count <= nextOnPaper
                ? count : part.questionCountRequired();
    }

    static List<ExamOverviewRequest.Row> rows(ExamStructureDocument document) {
        List<ExamOverviewRequest.Row> result = new ArrayList<>();
        for (ExamPart part : document.parts()) {
            result.add(new ExamOverviewRequest.Row(part.id(), null, null, null,
                    part.questionCount(), part.durationMinutes(), part.maxPoints()));
            List<ExamSection> sections = new ArrayList<>(part.sections());
            sections.addAll(part.subjectPool());
            part.options().forEach(option -> sections.addAll(option.sections()));
            sections.forEach(section -> result.add(new ExamOverviewRequest.Row(part.id(), section.id(), null,
                    section.subjectCode(), section.questionCount(), null, null)));
        }
        return result;
    }

    static List<Change> changes(ExamStructureDocument current, ExamStructureDocument baseline) {
        return changes(current, baseline, false);
    }

    /**
     * With {@code literatureRowsFree} the counts and points that come from the common Ngữ văn rows (FTM R-17) are no
     * edits: they are left out of both sides, and {@link #presentIn} adds those of the loaded rows. Points that were typed
     * in and do not match the rows are kept as they are (R2-13).
     */
    static List<Change> changes(ExamStructureDocument current, ExamStructureDocument baseline, boolean literatureRowsFree) {
        List<Change> changes = new ArrayList<>();
        for (ExamPart part : current.parts()) {
            List<ExamPart> matches = baseline.parts().stream()
                    .filter(old -> part.id() != null && part.id().equals(old.id())).toList();
            if (matches.isEmpty() && part.order() != null) {
                matches = baseline.parts().stream()
                        .filter(old -> part.order().equals(old.order())).toList();
            }
            ExamPart before = matches.size() == 1 ? matches.getFirst() : null;
            if (before == null || before.order() == null) {
                changes.add(new Change(new ExamOverviewRequest.Row(part.id(), null, null, null,
                        part.questionCount(), part.durationMinutes(), part.maxPoints()), true, true, true, null));
                continue;
            }
            Integer literature = literatureRowsFree ? ExamCheckRules.literatureCount(part) : null;
            BigDecimal literaturePoints = literatureRowsFree && LiteratureScale.matchesRows(part)
                    ? LiteratureScale.literature(part) : null;
            boolean count = !java.util.Objects.equals(plus(part.questionCount(), literature == null ? 0 : -literature),
                    plus(before.questionCount(), literatureRowsFree ? -ExamCheckRules.literatureCount(before) : 0));
            boolean duration = !java.util.Objects.equals(part.durationMinutes(), before.durationMinutes());
            boolean points = part.maxPoints() == null || before.maxPoints() == null
                    ? !java.util.Objects.equals(part.maxPoints(), before.maxPoints())
                    : literatureRowsFree ? !LiteratureScale.followsRows(part, before)
                            : part.maxPoints().compareTo(before.maxPoints()) != 0;
            if (count || duration || points) {
                changes.add(new Change(new ExamOverviewRequest.Row(part.id(), null, null, null,
                        part.questionCount(), part.durationMinutes(), part.maxPoints()), count, duration, points,
                        before.order(), literature, literaturePoints));
            }
            List<ExamSection> sections = new ArrayList<>(before.sections());
            sections.addAll(before.subjectPool());
            before.options().forEach(o -> sections.addAll(o.sections()));
            List<ExamSection> actual = new ArrayList<>(part.sections());
            if (literatureRowsFree) actual.removeIf(section -> LiteratureScale.SUBJECT.equals(section.subjectCode()));
            actual.addAll(part.subjectPool());
            part.options().forEach(o -> actual.addAll(o.sections()));
            for (ExamSection section : actual) {
                List<ExamSection> matching = sections.stream()
                        .filter(old -> section.id() != null && section.id().equals(old.id())).toList();
                if (matching.isEmpty() && section.subjectCode() != null) {
                    matching = sections.stream()
                            .filter(old -> section.subjectCode().equals(old.subjectCode())).toList();
                }
                ExamSection old = matching.size() == 1 ? matching.getFirst() : null;
                if (old == null || !java.util.Objects.equals(section.questionCount(), old.questionCount())) {
                    changes.add(new Change(new ExamOverviewRequest.Row(part.id(), section.id(), null,
                            old == null ? section.subjectCode() : old.subjectCode(), section.questionCount(), null, null),
                            true, false, false, before.order()));
                }
            }
        }
        return changes;
    }

    static List<Change> presentIn(ExamStructureDocument destination, List<Change> changes) {
        List<Change> result = new ArrayList<>();
        for (var change : changes) {
            var row = change.row();
            if (change.provenanceOrder() == null) throw invalid();
            List<ExamPart> matches = destination.parts().stream()
                    .filter(part -> java.util.Objects.equals(part.order(), change.provenanceOrder()))
                    .toList();
            if (matches.size() != 1) continue;
            ExamPart part = matches.getFirst();
            String sectionId = null;
            if (row.sectionId() != null) {
                List<ExamSection> candidates = new ArrayList<>(part.sections());
                candidates.addAll(part.subjectPool());
                part.options().forEach(option -> candidates.addAll(option.sections()));
                List<ExamSection> matching = candidates.stream()
                        .filter(section -> row.subjectCode() != null
                                && java.util.Objects.equals(section.subjectCode(), row.subjectCode()))
                        .toList();
                if (matching.size() != 1) continue;
                sectionId = matching.getFirst().id();
            }
            Integer count = row.questionCount();
            BigDecimal points = row.maxPoints();
            if (change.literatureCount() != null) {
                int loaded = part.sections().stream().filter(section -> LiteratureScale.SUBJECT.equals(section.subjectCode()))
                        .mapToInt(ExamCheckRules::groupTotal).sum();
                count = change.countChanged() && count != null
                        ? Math.max(0, count + loaded - change.literatureCount()) : null;
                if (!change.pointsChanged()) {
                    points = null;
                } else if (points != null && change.literaturePoints() != null) {
                    points = points.add(LiteratureScale.literature(part)).subtract(change.literaturePoints());
                    if (points.signum() <= 0) points = part.maxPoints();
                }
            }
            result.add(new Change(new ExamOverviewRequest.Row(part.id(), sectionId, null, row.subjectCode(),
                    count, row.durationMinutes(), points),
                    change.countChanged(), change.durationChanged(), change.pointsChanged(), change.provenanceOrder()));
        }
        return result;
    }

    private static Integer plus(Integer count, int delta) {
        return count == null ? null : count + delta;
    }

    private static ExamSection updateSection(String partId, ExamSection section,
            Map<String, Change> rows, Set<String> matched) {
        String key = partId + "\u0000" + section.id();
        var change = rows.get(key);
        if (change == null) return section;
        var row = change.row();
        if (change.durationChanged() || change.pointsChanged()) throw invalid();
        matched.add(key);
        return new ExamSection(section.id(), section.subjectCode(),
                change.countChanged() ? row.questionCount() : section.questionCount(),
                section.knowledgeScope(), section.answerQuotas(), section.matrix(), section.choiceGroup(),
                section.blocks(), section.topicQuotas(), section.audioRequirement(), section.mapidMode(),
                section.mapidRules(), section.mixBlocks(), section.layoutMode(), section.topicMatrix());
    }

    /** A changed section count means the expert never saw the option as it now is. */
    private static boolean countsChanged(List<ExamSection> before, List<ExamSection> after) {
        for (int i = 0; i < before.size(); i++) {
            if (!java.util.Objects.equals(before.get(i).questionCount(), after.get(i).questionCount())) return true;
        }
        return false;
    }

    private static BusinessRuleException invalid() {
        return new BusinessRuleException(ExamErrorCodes.STRUCTURE_INVALID);
    }
}
