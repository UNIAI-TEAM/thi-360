package vn.unicom.thi360.exam.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import vn.unicom.thi360.catalog.spi.CatalogItemView;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.exam.domain.*;
import vn.unicom.thi360.exam.domain.solver.*;
import vn.unicom.thi360.questionbank.spi.AnswerFormat;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort;
import vn.unicom.thi360.questionbank.spi.QuestionType;

class SolverInputBuilderTest {
    @Test
    void expandsInheritedScopeAndPassesSetQuotasAndCandidateLimit() {
        var catalog = mock(CatalogLookup.class);
        var source = mock(QuestionSourcePort.class);
        UUID root = UUID.randomUUID();
        UUID child = UUID.randomUUID();
        UUID subjectId = UUID.randomUUID();
        CatalogItemView parentNode = mock(CatalogItemView.class);
        CatalogItemView childNode = mock(CatalogItemView.class);
        CatalogItemView subject = mock(CatalogItemView.class);
        when(parentNode.id()).thenReturn(root);
        when(parentNode.path()).thenReturn("/root/");
        when(childNode.id()).thenReturn(child);
        when(childNode.path()).thenReturn("/root/child/");
        when(subject.id()).thenReturn(subjectId);
        when(catalog.listActiveGroupItems("KNOWLEDGE")).thenReturn(List.of(parentNode, childNode));
        when(catalog.findActiveItem("SUBJECT", "TOAN")).thenReturn(Optional.of(subject));
        when(source.findCandidates(any(), eq(8))).thenReturn(List.of());
        var scope = new KnowledgeScope(List.of(root), List.of("C1"), true);
        var matrix = new BlockMatrix(MatrixMode.COMBINED, MatrixUnit.PERCENT,
                List.of(new MatrixCell("G10", "NB", BigDecimal.valueOf(100))),
                List.of(), List.of(), List.of(new MatrixDimensionValue("C1", BigDecimal.valueOf(100))));
        var block = new QuestionBlock("set", "Set", QuestionType.QUESTION_SET, 2, 1, 2,
                null, matrix, null, null, false, BigDecimal.ONE, List.of("TAG"),
                new BlockExpectedScoring(null, null, "ALL_OR_NOTHING"), true, false, List.of(),
                List.of(), null, List.of(),List.of(), null);
        var section = new ExamSection("math", "TOAN", 2, scope, null, null, null, List.of(block));
        var part = new ExamPart("p", 1, "Part", 20, 2, 2, 2,
                new PartParticipation(ParticipationMode.ALL, null), null, List.of(section), List.of());
        var builder = new SolverInputBuilder(catalog, source, new SolverLimits(200, 7, Duration.ofSeconds(30), 8));
        var input = builder.build(UUID.randomUUID(), new ExamStructureDocument(List.of(part)));
        var fixed = (SolvePart.Fixed) input.parts().getFirst();
        GroupQuota group = fixed.sections().getFirst().groups().getFirst();
        assertThat(group.matrix()).isInstanceOf(MatrixQuota.Combined.class);
        assertThat(group.competencies()).containsExactly(new CompetencyQuota("C1", 100, QuotaUnit.PERCENT));
        input.candidates().candidatesFor(group);
        var filter = ArgumentCaptor.forClass(QuestionSourcePort.Filter.class);
        verify(source).findCandidates(filter.capture(), eq(8));
        assertThat(filter.getValue().subjectId()).isEqualTo(subjectId);
        assertThat(filter.getValue().knowledgeGroups().getFirst()).containsExactlyInAnyOrder(root, child);
        assertThat(filter.getValue().tagCodes()).containsExactly("TAG");
        assertThat(filter.getValue().competencyCodes()).containsExactly("C1");
        assertThat(filter.getValue().everyChildInScope()).isTrue();
    }

    @Test
    void buildsChooseKAndSubjectChoiceWithoutResolvingSubjectCounts() {
        var catalog = mock(CatalogLookup.class);
        var source = mock(QuestionSourcePort.class);
        when(catalog.listActiveGroupItems("KNOWLEDGE")).thenReturn(List.of());
        when(catalog.findActiveItem(eq("SUBJECT"), any())).thenReturn(Optional.empty());
        var a = new ExamSection("a", "LY", null, null, null, null, ChoiceGroup.NATURAL, List.of());
        var b = new ExamSection("b", "HOA", null, null, null, null, ChoiceGroup.NATURAL, List.of());
        var choice = new ExamPartOption("science", OptionKind.SUBJECT_CHOICE, "SCIENCE", "Science",
                1, List.of(1), List.of(a, b), List.of(), true);
        var branch = new ExamPartOption("branch", OptionKind.BRANCH, "BRANCH", "Branch",
                null, null, List.of(), List.of(), true);
        var part = new ExamPart("p", 1, "Part", 20, 1, 1, 1,
                new PartParticipation(ParticipationMode.CHOICE, 2), null, List.of(), List.of(choice, branch));
        var input = new SolverInputBuilder(catalog, source, SolverLimits.defaults())
                .build(UUID.randomUUID(), new ExamStructureDocument(List.of(part)));
        var solveChoice = (SolvePart.Choice) input.parts().getFirst();
        assertThat(solveChoice.choose()).isEqualTo(2);
        assertThat(solveChoice.options()).hasSize(2);
        var subjectChoice = (SubjectChoice) solveChoice.options().getFirst();
        assertThat(subjectChoice.choose()).isEqualTo(1);
        assertThat(subjectChoice.sections()).extracting(SectionOnPath::questionCount).containsOnlyNulls();
    }
    @Test
    void buildsCodePathsInCatalogSubjectOrderAndReusesSubproblems() {
        var catalog = mock(CatalogLookup.class);
        var source = mock(QuestionSourcePort.class);
        UUID kind = UUID.randomUUID();
        List<ExamSection> pool = new java.util.ArrayList<>();
        var candidates = new java.util.HashMap<UUID, QuestionSourcePort.Candidate>();
        for (int i = 0; i < 6; i++) {
            UUID subjectId = UUID.randomUUID();
            UUID questionId = UUID.randomUUID();
            var subject = mock(CatalogItemView.class);
            when(subject.id()).thenReturn(subjectId);
            when(catalog.findActiveItem("SUBJECT", "S" + i)).thenReturn(Optional.of(subject));
            var unit = new QuestionSourcePort.Unit(questionId, null, QuestionType.SINGLE_CHOICE,
                    null, null, List.of(), List.of(), BigDecimal.ONE);
            candidates.put(subjectId, new QuestionSourcePort.Candidate(questionId, 1, null, List.of(unit), null));
            var block = new QuestionBlock("b" + i, "B", QuestionType.SINGLE_CHOICE, 1, null, null,
                    null, null, null, null, false, null, List.of(), null,
                    true, false, List.of(), List.of(), null, List.of(),List.of(), null);
            pool.add(new ExamSection("s" + i, "S" + i, 1, null, null, null, null, List.of(block)));
        }
        when(source.findCandidates(any(), eq(20001))).thenAnswer(call -> {
            QuestionSourcePort.Filter filter = call.getArgument(0);
            return List.of(candidates.get(filter.subjectId()));
        });
        int[][] members = {{0, 1}, {1, 2}, {2, 3}, {3, 4}, {5}};
        var combinations = new java.util.ArrayList<vn.unicom.thi360.catalog.spi.CatalogCombinationView>();
        for (int i = 0; i < members.length; i++) {
            var combination = mock(vn.unicom.thi360.catalog.spi.CatalogCombinationView.class);
            when(combination.itemCode()).thenReturn("QD0" + (i + 1));
            when(combination.subjectCodes()).thenReturn(java.util.Arrays.stream(members[i]).mapToObj(n -> "S" + n).toList());
            combinations.add(combination);
        }
        when(catalog.listCombinations(kind)).thenReturn(combinations);
        var part = new ExamPart("p3", 1, "Part", null, null, null, null, null, null,
                List.of(), List.of(), pool, new CodeSource("GLOBAL_LIST", null));
        var input = new SolverInputBuilder(catalog, source, SolverLimits.defaults())
                .build(kind, new ExamStructureDocument(List.of(part)));
        var choice = (SolvePart.Choice) input.parts().getFirst();
        assertThat(choice.options()).hasSize(5);
        var second = (SolveOption.Sections) choice.options().get(1);
        assertThat(second.optionId()).isEqualTo("p3:QD02");
        assertThat(second.sections()).extracting(SectionOnPath::subjectCode).containsExactly("S1", "S2");
        var outcome = new PaperSolver().solveAll(input.parts(), input.candidates(), SolveMode.check());
        assertThat(outcome.status()).isEqualTo(SolveStatus.VALID);
        assertThat(outcome.results()).hasSize(5);
        assertThat(outcome.stats().subproblemsSolved()).isEqualTo(6);
    }

    @Test
    void includesEssayBlocksAndExcludesReferenceGradeWhilePassingNewFilters() {
        var catalog = mock(CatalogLookup.class);
        var source = mock(QuestionSourcePort.class);
        var subject = mock(CatalogItemView.class);
        when(subject.id()).thenReturn(UUID.randomUUID());
        when(catalog.findActiveItem("SUBJECT", "EN")).thenReturn(Optional.of(subject));
        var matrix = new BlockMatrix(MatrixMode.SEPARATE, MatrixUnit.COUNT, List.of(),
                List.of(new MatrixDimensionValue("G12", BigDecimal.ONE)),
                List.of(new MatrixDimensionValue("NB", BigDecimal.TWO)), List.of(),
                QuotaEnforcement.REFERENCE, QuotaEnforcement.REQUIRED, QuotaBasis.QUESTION);
        var block = new QuestionBlock("b", "B", QuestionType.SHORT_ANSWER, 1, null, null,
                null, null, null, null, false, null, List.of("A", "B"), null,
                true, false, List.of(), List.of(), new ItemShape(null, null, null),
                List.of("INTEGER"),List.of(), null);
        var essay = new QuestionBlock("o", "O", QuestionType.ESSAY, 1, null, null,
                null, null, null, null, false, null, List.of(), null,
                true, false, List.of(), List.of(), null, List.of(),List.of(), null);
        var section = new ExamSection("s", "EN", 2, null, null, matrix, null, List.of(block, essay));
        var part = new ExamPart("p", 1, "Part", null, null, null, null, null, null, List.of(section), List.of());
        var input = new SolverInputBuilder(catalog, source, SolverLimits.defaults())
                .build(UUID.randomUUID(), new ExamStructureDocument(List.of(part)));
        var result = ((SolvePart.Fixed) input.parts().getFirst()).sections().getFirst();
        assertThat(result.groups()).extracting(GroupQuota::groupId).containsExactly("b", "o");
        var quota = (MatrixQuota.Separate) result.subjectQuota().matrix();
        assertThat(quota.grades()).isEmpty();
        assertThat(quota.difficulties()).containsExactly(new DimensionQuota("NB", 2));
        input.candidates().candidatesFor(result.groups().getFirst());
        var filter = ArgumentCaptor.forClass(QuestionSourcePort.Filter.class);
        verify(source).findCandidates(filter.capture(), eq(20001));
        assertThat(filter.getValue().tagCodes()).containsExactly("A", "B");
        assertThat(filter.getValue().answerFormats()).containsExactly(vn.unicom.thi360.questionbank.spi.AnswerFormat.INTEGER);
        UUID id = UUID.randomUUID();
        var unit = new QuestionSourcePort.Unit(id, null, QuestionType.SHORT_ANSWER, null, "NB",
                List.of(), List.of(), BigDecimal.ONE);
        UUID essayId = UUID.randomUUID();
        var essayUnit = new QuestionSourcePort.Unit(essayId, null, QuestionType.ESSAY, null, "NB",
                List.of(), List.of(), BigDecimal.ONE);
        when(source.findCandidates(any(), eq(20001))).thenAnswer(inv -> {
            QuestionSourcePort.Filter f = inv.getArgument(0);
            if (f.questionType() == QuestionType.ESSAY) {
                return List.of(new QuestionSourcePort.Candidate(essayId, 1, null, List.of(essayUnit), null));
            }
            return List.of(new QuestionSourcePort.Candidate(id, 1, null, List.of(unit), null));
        });
        var solveInput = new SolverInputBuilder(catalog, source, SolverLimits.defaults())
                .build(UUID.randomUUID(), new ExamStructureDocument(List.of(part)));
        var outcome = new PaperSolver().solveAll(solveInput.parts(), solveInput.candidates(), SolveMode.check());
        assertThat(outcome.status()).isEqualTo(SolveStatus.VALID);
    }

    @Test
    void slotsHaveIndependentFiltersAndShareParentQuota() {
        var catalog = mock(CatalogLookup.class);
        var source = mock(QuestionSourcePort.class);
        var subject = mock(CatalogItemView.class);
        when(subject.id()).thenReturn(UUID.randomUUID());
        when(catalog.findActiveItem("SUBJECT", "LIT")).thenReturn(Optional.of(subject));
        UUID parentNode = UUID.randomUUID();
        UUID slotNode = UUID.randomUUID();
        var parentItem = mock(CatalogItemView.class);
        var slotItem = mock(CatalogItemView.class);
        when(parentItem.id()).thenReturn(parentNode);
        when(parentItem.path()).thenReturn("/parent/");
        when(slotItem.id()).thenReturn(slotNode);
        when(slotItem.path()).thenReturn("/slot/");
        when(catalog.listActiveGroupItems("KNOWLEDGE")).thenReturn(List.of(parentItem, slotItem));
        var matrix = new BlockMatrix(MatrixMode.SEPARATE, MatrixUnit.COUNT, List.of(),
                List.of(new MatrixDimensionValue("G12", BigDecimal.valueOf(10))), List.of(), List.of());
        var slots = java.util.stream.IntStream.rangeClosed(1, 5)
                .mapToObj(i -> new BlockSlot(i, new KnowledgeScope(List.of(slotNode), List.of("SLOT"), true), List.of("TAG" + i))).toList();
        var block = new QuestionBlock("literature", "Literature", QuestionType.QUESTION_SET, 10, 5, 2,
                new KnowledgeScope(List.of(parentNode), List.of("PARENT")), matrix, QuestionType.SINGLE_CHOICE, null, false, null, List.of("PARENT"), null,
                true, false, slots, List.of(), null, List.of(),List.of(), null);
        var section = new ExamSection("s", "LIT", 10, null, null, null, null, List.of(block));
        var part = new ExamPart("p", 1, "Part", null, null, null, null, null, null, List.of(section), List.of());
        var input = new SolverInputBuilder(catalog, source, SolverLimits.defaults())
                .build(UUID.randomUUID(), new ExamStructureDocument(List.of(part)));
        var groups = ((SolvePart.Fixed) input.parts().getFirst()).sections().getFirst().groups();
        assertThat(groups).hasSize(5);
        assertThat(groups).extracting(GroupQuota::slotParent).containsOnly(groups.getFirst().slotParent());
        assertThat(groups.getFirst().slotParent().matrix()).isNotNull();
        assertThat(groups).allSatisfy(g -> assertThat(g.matrix()).isNull());
        for (var group : groups) input.candidates().candidatesFor(group);
        var filters = ArgumentCaptor.forClass(QuestionSourcePort.Filter.class);
        verify(source, org.mockito.Mockito.times(5)).findCandidates(filters.capture(), eq(20001));
        assertThat(filters.getAllValues()).allSatisfy(f -> assertThat(f.tagCodes()).containsExactly("PARENT"));
        assertThat(filters.getAllValues()).allSatisfy(f -> {
            assertThat(f.knowledgeGroups()).containsExactly(List.of(parentNode));
            assertThat(f.additionalKnowledgeGroups()).containsExactly(List.of(List.of(slotNode)));
            assertThat(f.additionalEveryChildInScope()).containsExactly(true);
            assertThat(f.competencyCodes()).containsExactly("PARENT");
            assertThat(f.additionalCompetencyGroups()).containsExactly(List.of("SLOT"));
        });
        assertThat(filters.getAllValues()).extracting(QuestionSourcePort.Filter::additionalTagGroups)
                .containsExactly(List.of(List.of("TAG1")), List.of(List.of("TAG2")), List.of(List.of("TAG3")),
                        List.of(List.of("TAG4")), List.of(List.of("TAG5")));
    }

    @Test
    void childConditionsRequireBothBounds() {
        var catalog = mock(CatalogLookup.class);
        var source = mock(QuestionSourcePort.class);
        var subject = mock(CatalogItemView.class);
        when(subject.id()).thenReturn(UUID.randomUUID());
        when(catalog.findActiveItem("SUBJECT", "LIT")).thenReturn(Optional.of(subject));
        var builder = new SolverInputBuilder(catalog, source, SolverLimits.defaults());
        for (var condition : List.of(new ChildCondition(null, 1, List.of()),
                new ChildCondition(1, null, List.of()))) {
            var block = new QuestionBlock("set", "Set", QuestionType.QUESTION_SET, 1, 1, 1,
                    null, null, null, null, false, null, List.of(), null,
                    true, false, List.of(), List.of(condition), null, List.of(),List.of(), null);
            var section = new ExamSection("s", "LIT", 1, null, null, null, null, List.of(block));
            var part = new ExamPart("p", 1, "Part", null, null, null, null, null, null, List.of(section), List.of());
            assertThatThrownBy(() -> builder.build(UUID.randomUUID(), new ExamStructureDocument(List.of(part))))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("from and to");
        }
        var block = new QuestionBlock("set", "Set", QuestionType.QUESTION_SET, 1, 1, 1,
                null, null, null, null, false, null, List.of(), null,
                true, false, List.of(), List.of(new ChildCondition(1, 1, List.of())), null, List.of(),List.of(), null);
        var section = new ExamSection("s", "LIT", 1, null, null, null, null, List.of(block));
        var part = new ExamPart("p", 1, "Part", null, null, null, null, null, null, List.of(section), List.of());
        var input = builder.build(UUID.randomUUID(), new ExamStructureDocument(List.of(part)));
        input.candidates().candidatesFor(((SolvePart.Fixed) input.parts().getFirst()).sections().getFirst().groups().getFirst());
        var filter = ArgumentCaptor.forClass(QuestionSourcePort.Filter.class);
        verify(source).findCandidates(filter.capture(), eq(20001));
        assertThat(filter.getValue().childConditions()).containsExactly(new QuestionSourcePort.ChildCondition(1, 1, List.of()));
    }

    @Test
    void flexibleSetFilterCountsComposeWholeSetsInChildUnits() {
        var catalog = mock(CatalogLookup.class);
        var source = mock(QuestionSourcePort.class);
        var subject = mock(CatalogItemView.class);
        when(subject.id()).thenReturn(UUID.randomUUID());
        when(catalog.findActiveItem("SUBJECT", "LIT")).thenReturn(Optional.of(subject));
        when(catalog.listActiveGroupItems("KNOWLEDGE")).thenReturn(List.of());
        var block = new QuestionBlock("flex", "Flex", QuestionType.QUESTION_SET, 3, null, null,
                null, null, null, null, false, null, List.of(), null,
                true, false, List.of(), List.of(new ChildCondition(1, 1, List.of(UUID.randomUUID()))),
                null, List.of(),List.of(), null);
        var section = new ExamSection("s", "LIT", 3, null, null, null, null, List.of(block));
        var part = new ExamPart("p", 1, "Part", null, null, null, null, null, null, List.of(section), List.of());
        var input = new SolverInputBuilder(catalog, source, SolverLimits.defaults())
                .build(UUID.randomUUID(), new ExamStructureDocument(List.of(part)));
        var group = ((SolvePart.Fixed) input.parts().getFirst()).sections().getFirst().groups().getFirst();
        assertThat(group.kind()).isEqualTo(GroupQuota.GroupKind.FLEXIBLE_SET);
        var matching = setOf(3);
        when(source.findCandidates(any(), org.mockito.ArgumentMatchers.anyInt())).thenReturn(List.of(matching));
        // One 3-child set composes the target; the child-unit count (3) meets the required count.
        assertThat(input.candidates().filterCounts(group, 3, () -> false)).isEmpty();
        var uncomposable = setOf(4);
        org.mockito.Mockito.doAnswer(invocation -> {
            var filter = (QuestionSourcePort.Filter) invocation.getArgument(0);
            return filter.childConditions().isEmpty() ? List.of(uncomposable, matching) : List.of(uncomposable);
        }).when(source).findCandidates(any(), org.mockito.ArgumentMatchers.anyInt());
        // The filtered pool cannot compose 3; relaxing the condition can, so it is blamed.
        assertThat(input.candidates().filterCounts(group, 3, () -> false)).singleElement().satisfies(count -> {
            assertThat(count.dimension())
                    .isEqualTo(SolverInputBuilder.SolverCandidates.FilterDimension.CHILD_CONDITION);
            assertThat(count.required()).isEqualTo(3);
            assertThat(count.withFilter()).isZero();
            assertThat(count.withoutFilter()).isEqualTo(3);
        });
        // The relaxed pool fails to compose too, so no filter takes the blame.
        org.mockito.Mockito.doAnswer(invocation -> {
            var filter = (QuestionSourcePort.Filter) invocation.getArgument(0);
            return filter.childConditions().isEmpty() ? List.of(setOf(2), setOf(2)) : List.of();
        }).when(source).findCandidates(any(), org.mockito.ArgumentMatchers.anyInt());
        assertThat(input.candidates().filterCounts(group, 3, () -> false)).isEmpty();
    }

    @Test
    void flexibleFilterCountsStayBoundedWhenTheTargetFarExceedsTheSupply() {
        var catalog = mock(CatalogLookup.class);
        var source = mock(QuestionSourcePort.class);
        var subject = mock(CatalogItemView.class);
        when(subject.id()).thenReturn(UUID.randomUUID());
        when(catalog.findActiveItem("SUBJECT", "LIT")).thenReturn(Optional.of(subject));
        when(catalog.listActiveGroupItems("KNOWLEDGE")).thenReturn(List.of());
        var block = new QuestionBlock("flex", "Flex", QuestionType.QUESTION_SET, 3, null, null,
                null, null, null, null, false, null, List.of(), null,
                true, false, List.of(), List.of(new ChildCondition(1, 1, List.of(UUID.randomUUID()))),
                null, List.of(),List.of(), null);
        var section = new ExamSection("s", "LIT", 3, null, null, null, null, List.of(block));
        var part = new ExamPart("p", 1, "Part", null, null, null, null, null, null, List.of(section), List.of());
        var input = new SolverInputBuilder(catalog, source, SolverLimits.defaults())
                .build(UUID.randomUUID(), new ExamStructureDocument(List.of(part)));
        var group = ((SolvePart.Fixed) input.parts().getFirst()).sections().getFirst().groups().getFirst();
        int[] targets = {1_000_000_000, Integer.MAX_VALUE};
        org.junit.jupiter.api.Assertions.assertTimeout(java.time.Duration.ofSeconds(5), () -> {
            for (int target : targets) {
                when(source.findCandidates(any(), org.mockito.ArgumentMatchers.anyInt())).thenReturn(List.of());
                assertThat(input.candidates().filterCounts(group, target, () -> false)).isEmpty();
                when(source.findCandidates(any(), org.mockito.ArgumentMatchers.anyInt()))
                        .thenReturn(List.of(setOf(3), setOf(2)));
                assertThat(input.candidates().filterCounts(group, target, () -> false)).isEmpty();
                // A truncated source cannot establish a shortfall; it is rejected before any counting.
                org.mockito.Mockito.clearInvocations(source);
                when(source.findCandidates(any(), org.mockito.ArgumentMatchers.anyInt()))
                        .thenReturn(java.util.Collections.nCopies(20001, setOf(1)));
                assertThat(input.candidates().filterCounts(group, target, () -> false)).isEmpty();
                verify(source, org.mockito.Mockito.times(1)).findCandidates(any(), org.mockito.ArgumentMatchers.anyInt());
            }
        });
    }

    private static QuestionSourcePort.Candidate setOf(int children) {
        List<QuestionSourcePort.Unit> units = new java.util.ArrayList<>();
        for (int i = 0; i < children; i++) {
            units.add(new QuestionSourcePort.Unit(UUID.randomUUID(), null, QuestionType.SINGLE_CHOICE,
                    null, null, List.of(), List.of(), null, null, 0, null, null, null, null, false));
        }
        return new QuestionSourcePort.Candidate(UUID.randomUUID(), 1, UUID.randomUUID(), units,
                null);
    }

    @Test
    void pronunciationAndStressGroupsStaySeparateAcrossSeeds() {
        var catalog = mock(CatalogLookup.class);
        var source = mock(QuestionSourcePort.class);
        var subject = mock(CatalogItemView.class);
        when(subject.id()).thenReturn(UUID.randomUUID());
        when(catalog.findActiveItem("SUBJECT", "EN")).thenReturn(Optional.of(subject));
        UUID pronunciation = UUID.randomUUID();
        UUID stress = UUID.randomUUID();
        var first = new QuestionSourcePort.Candidate(pronunciation, 1, null, List.of(
                new QuestionSourcePort.Unit(pronunciation, null, QuestionType.SINGLE_CHOICE, null, null,
                        List.of(), List.of(), BigDecimal.ONE)), null);
        var second = new QuestionSourcePort.Candidate(stress, 1, null, List.of(
                new QuestionSourcePort.Unit(stress, null, QuestionType.SINGLE_CHOICE, null, null,
                        List.of(), List.of(), BigDecimal.ONE)), null);
        when(source.findCandidates(any(), eq(20001))).thenAnswer(call -> {
            QuestionSourcePort.Filter filter = call.getArgument(0);
            if (filter.tagCodes().equals(List.of("PRONUNCIATION"))) return List.of(first);
            if (filter.tagCodes().equals(List.of("STRESS"))) return List.of(second);
            return List.of(first, second);
        });
        var b46 = new QuestionBlock("q46", "46", QuestionType.SINGLE_CHOICE, 1, null, null,
                null, null, null, null, false, null, List.of("PRONUNCIATION"), null,
                true, false, List.of(), List.of(), null, List.of(),List.of(), null);
        var b47 = new QuestionBlock("q47", "47", QuestionType.SINGLE_CHOICE, 1, null, null,
                null, null, null, null, false, null, List.of("STRESS"), null,
                true, false, List.of(), List.of(), null, List.of(),List.of(), null);
        var section = new ExamSection("s", "EN", 2, null, null, null, null, List.of(b46, b47));
        var part = new ExamPart("p", 1, "Part", null, null, null, null, null, null, List.of(section), List.of());
        var input = new SolverInputBuilder(catalog, source, SolverLimits.defaults())
                .build(UUID.randomUUID(), new ExamStructureDocument(List.of(part)));
        for (int seed = 0; seed < 200; seed++) {
            var outcome = new PaperSolver().solveAll(input.parts(), input.candidates(), SolveMode.generate(seed));
            assertThat(outcome.status()).isEqualTo(SolveStatus.VALID);
            var groups = outcome.results().getFirst().witness().getFirst().groups();
            assertThat(groups).filteredOn(g -> g.groupId().equals("q46")).singleElement()
                    .satisfies(g -> assertThat(g.picks()).extracting(QuestionPick::questionId).containsExactly(pronunciation.toString()));
            assertThat(groups).filteredOn(g -> g.groupId().equals("q47")).singleElement()
                    .satisfies(g -> assertThat(g.picks()).extracting(QuestionPick::questionId).containsExactly(stress.toString()));
        }
    }

    @Test
    void requiredExamQuotaAggregatesOneSubjectAcrossParts() {
        var catalog = mock(CatalogLookup.class);
        var source = mock(QuestionSourcePort.class);
        UUID subjectId = UUID.randomUUID();
        CatalogItemView subject = mock(CatalogItemView.class);
        when(subject.id()).thenReturn(subjectId);
        when(catalog.findActiveItem("SUBJECT", "TOAN")).thenReturn(Optional.of(subject));
        java.util.concurrent.atomic.AtomicBoolean secondIsHard = new java.util.concurrent.atomic.AtomicBoolean(false);
        when(source.findCandidates(any(), eq(20001))).thenAnswer(call -> {
            QuestionSourcePort.Filter filter = call.getArgument(0);
            UUID id = UUID.nameUUIDFromBytes(filter.tagCodes().getFirst().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            String difficulty = filter.tagCodes().contains("B") && secondIsHard.get() ? "HARD" : "EASY";
            var unit = new QuestionSourcePort.Unit(id, null, QuestionType.SINGLE_CHOICE,
                    "G12", difficulty, List.of(), List.of(), BigDecimal.ONE);
            return List.of(new QuestionSourcePort.Candidate(id, 1, null, List.of(unit), null));
        });
        var parts = new java.util.ArrayList<ExamPart>();
        for (int i = 0; i < 2; i++) {
            String tag = i == 0 ? "A" : "B";
            var block = new QuestionBlock("b" + i, "B", QuestionType.SINGLE_CHOICE, 1, null, null,
                    null, null, null, null, false, null, List.of(tag), null,
                    true, false, List.of(), List.of(), null, List.of(),List.of(), null);
            var section = new ExamSection("s" + i, "TOAN", 1, null, null, null, null, List.of(block));
            parts.add(new ExamPart("p" + i, i, "Part", null, 1, 1, 1, null, null,
                    List.of(section), List.of()));
        }
        var quota = new ExamQuota("q", "difficulty", ExamQuota.Dimension.DIFFICULTY,
                List.of(new ExamQuota.Bucket(List.of("EASY"), 1, null),
                        new ExamQuota.Bucket(List.of("HARD"), 1, null)),
                QuotaBasis.QUESTION, QuotaEnforcement.REQUIRED, List.of("TOAN"), List.of());
        var document = new ExamStructureDocument(parts, List.of(quota));
        var builder = new SolverInputBuilder(catalog, source, SolverLimits.defaults());
        var invalid = builder.build(UUID.randomUUID(), document);
        assertThat(new PaperSolver().solveAll(invalid.parts(), invalid.candidates(), SolveMode.check()).status())
                .isEqualTo(SolveStatus.INVALID);
        secondIsHard.set(true);
        var valid = builder.build(UUID.randomUUID(), document);
        assertThat(new PaperSolver().solveAll(valid.parts(), valid.candidates(), SolveMode.check()).status())
                .isEqualTo(SolveStatus.VALID);
        var percentage = new ExamQuota("percent", "difficulty", ExamQuota.Dimension.DIFFICULTY,
                List.of(new ExamQuota.Bucket(List.of("EASY"), null, BigDecimal.valueOf(50)),
                        new ExamQuota.Bucket(List.of("HARD"), null, BigDecimal.valueOf(50))),
                QuotaBasis.QUESTION, QuotaEnforcement.REQUIRED, List.of("TOAN"), List.of());
        var percentInput = builder.build(UUID.randomUUID(), new ExamStructureDocument(parts, List.of(percentage)));
        assertThat(new PaperSolver().solveAll(percentInput.parts(), percentInput.candidates(), SolveMode.check()).status())
                .isEqualTo(SolveStatus.VALID);
        secondIsHard.set(false);
        var reference = new ExamQuota("reference", "difficulty", ExamQuota.Dimension.DIFFICULTY,
                quota.buckets(), QuotaBasis.QUESTION, QuotaEnforcement.REFERENCE, List.of("TOAN"), List.of());
        var referenceInput = builder.build(UUID.randomUUID(), new ExamStructureDocument(parts, List.of(reference)));
        assertThat(new PaperSolver().solveAll(referenceInput.parts(), referenceInput.candidates(), SolveMode.check()).status())
                .isEqualTo(SolveStatus.VALID);
        var multiSubject = new ExamQuota("multi", "difficulty", ExamQuota.Dimension.DIFFICULTY,
                quota.buckets(), QuotaBasis.QUESTION, QuotaEnforcement.REFERENCE, List.of("TOAN", "LY"), List.of());
        var multiInput = builder.build(UUID.randomUUID(), new ExamStructureDocument(parts, List.of(multiSubject)));
        assertThat(new PaperSolver().solveAll(multiInput.parts(), multiInput.candidates(), SolveMode.check()).status())
                .isEqualTo(SolveStatus.VALID);
    }
    @Test
    void builderExpandsRequiredTopicNodesAndIgnoresReferenceTopics() {
        var catalog = mock(CatalogLookup.class);
        var source = mock(QuestionSourcePort.class);
        UUID root = UUID.randomUUID(), child = UUID.randomUUID();
        CatalogItemView rootItem = mock(CatalogItemView.class);
        CatalogItemView childItem = mock(CatalogItemView.class);
        when(rootItem.id()).thenReturn(root);
        when(rootItem.path()).thenReturn("/root/");
        when(childItem.id()).thenReturn(child);
        when(childItem.path()).thenReturn("/root/child/");
        when(catalog.listActiveGroupItems("KNOWLEDGE")).thenReturn(List.of(rootItem, childItem));
        var required = new vn.unicom.thi360.exam.domain.TopicQuota("required", "R", List.of(root), 1,
                QuotaBasis.QUESTION, QuotaEnforcement.REQUIRED, List.of("G12"), List.of("HARD"), List.of("g"));
        var reference = new vn.unicom.thi360.exam.domain.TopicQuota("reference", "R", List.of(root), 1,
                QuotaBasis.QUESTION, QuotaEnforcement.REFERENCE, List.of(), List.of(), List.of());
        var block = new QuestionBlock("g", "G", QuestionType.SINGLE_CHOICE, 1, null, null,
                null, null, null, null, false, null, List.of(), null,
                true, false, List.of(), List.of(), null, List.of(),List.of(), null);
        var section = new ExamSection("s", "TOAN", 1, null, null, null, null,
                List.of(block), List.of(required, reference));
        var part = new ExamPart("p", 1, "P", null, 1, 1, 1, null, null, List.of(section), List.of());
        var input = new SolverInputBuilder(catalog, source, SolverLimits.defaults())
                .build(UUID.randomUUID(), new ExamStructureDocument(List.of(part)));
        var quota = ((SolvePart.Fixed) input.parts().getFirst()).sections().getFirst()
                .subjectQuota().topicQuotas();
        assertThat(quota).singleElement().satisfies(q -> {
            assertThat(q.nodeIds()).containsExactlyInAnyOrder(root.toString(), child.toString());
            assertThat(q.gradeCodes()).containsExactly("G12");
            assertThat(q.difficultyCodes()).containsExactly("HARD");
            assertThat(q.groupIds()).containsExactly("g");
        });
    }

    @Test
    void requiredGradeExamQuotaGroupsBucketsAcrossBucket() {
        // BE4B-R1-03: chỉ tiêu cấp bài REQUIRED theo chiều GRADE với bucket gộp G10+G11
        // được solver thực thi; chứng minh phân phối theo nhóm bucket, không chỉ VALID.
        var catalog = mock(CatalogLookup.class);
        var source = mock(QuestionSourcePort.class);
        var subject = mock(CatalogItemView.class);
        when(subject.id()).thenReturn(UUID.randomUUID());
        when(catalog.findActiveItem("SUBJECT", "TOAN")).thenReturn(Optional.of(subject));
        Map<UUID, String> idToGrade = new HashMap<>();
        var grades = new java.util.concurrent.atomic.AtomicReference<List<String>>(List.of());
        when(source.findCandidates(any(), eq(20001))).thenAnswer(
                call -> candidatesWithGrades(grades.get(), idToGrade));
        var block = new QuestionBlock("b", "B", QuestionType.SINGLE_CHOICE, 3, null, null,
                null, null, null, null, false, null, List.of(), null,
                true, false, List.of(), List.of(), null, List.of(),List.of(), null);
        var section = new ExamSection("s", "TOAN", 3, null, null, null, null, List.of(block));
        var part = new ExamPart("p", 1, "Part", null, 1, 1, 1, null, null,
                List.of(section), List.of());
        var grade = new ExamQuota("g", "grade", ExamQuota.Dimension.GRADE,
                List.of(new ExamQuota.Bucket(List.of("G10", "G11"), 1, null),
                        new ExamQuota.Bucket(List.of("G12"), 2, null)),
                QuotaBasis.QUESTION, QuotaEnforcement.REQUIRED, List.of("TOAN"), List.of());
        var builder = new SolverInputBuilder(catalog, source, SolverLimits.defaults());
        var document = new ExamStructureDocument(List.of(part), List.of(grade));

        grades.set(List.of("G12", "G12", "G12", "G12"));
        var first = builder.build(UUID.randomUUID(), document);
        var invalid = new PaperSolver().solveAll(first.parts(), first.candidates(), SolveMode.check());
        assertThat(invalid.status()).isEqualTo(SolveStatus.INVALID);

        grades.set(List.of("G11", "G12", "G12", "G12"));
        var second = builder.build(UUID.randomUUID(), document);
        var valid = new PaperSolver().solveAll(second.parts(), second.candidates(), SolveMode.check());
        assertThat(valid.status()).as("result=%s", valid.results()).isEqualTo(SolveStatus.VALID);
        var picks = valid.results().getFirst().witness().getFirst().groups().getFirst().picks();
        Map<String, Long> byBucket = picks.stream().collect(java.util.stream.Collectors.groupingBy(
                p -> "G12".equals(idToGrade.get(UUID.fromString(p.questionId()))) ? "G12" : "G10+G11",
                java.util.stream.Collectors.counting()));
        assertThat(byBucket).containsEntry("G12", 2L).containsEntry("G10+G11", 1L);
    }

    @Test
    void requiredExamQuotaPercentUsesLargestRemainderWithDeclaredOrderTie() {
        // BE4B-R1-03: tổng không nguyên quy bằng phần dư lớn nhất; hòa phần dư thì bucket khai
        // trước được cộng (34/33/33 × 3 câu → sàn 1/0/0, dư 2 cho hai bucket hòa đầu → 1/1/1).
        var catalog = mock(CatalogLookup.class);
        var source = mock(QuestionSourcePort.class);
        var subject = mock(CatalogItemView.class);
        when(subject.id()).thenReturn(UUID.randomUUID());
        when(catalog.findActiveItem("SUBJECT", "TOAN")).thenReturn(Optional.of(subject));
        Map<UUID, String> idToGrade = new HashMap<>();
        var grades = new java.util.concurrent.atomic.AtomicReference<List<String>>(List.of());
        when(source.findCandidates(any(), eq(20001))).thenAnswer(
                call -> candidatesWithGrades(grades.get(), idToGrade));
        var block = new QuestionBlock("b", "B", QuestionType.SINGLE_CHOICE, 3, null, null,
                null, null, null, null, false, null, List.of(), null,
                true, false, List.of(), List.of(), null, List.of(),List.of(), null);
        var section = new ExamSection("s", "TOAN", 3, null, null, null, null, List.of(block));
        var part = new ExamPart("p", 1, "Part", null, 1, 1, 1, null, null,
                List.of(section), List.of());
        var percent = new ExamQuota("pct", "grade", ExamQuota.Dimension.GRADE,
                List.of(new ExamQuota.Bucket(List.of("G10"), null, BigDecimal.valueOf(34)),
                        new ExamQuota.Bucket(List.of("G11"), null, BigDecimal.valueOf(33)),
                        new ExamQuota.Bucket(List.of("G12"), null, BigDecimal.valueOf(33))),
                QuotaBasis.QUESTION, QuotaEnforcement.REQUIRED, List.of("TOAN"), List.of());
        var builder = new SolverInputBuilder(catalog, source, SolverLimits.defaults());
        var document = new ExamStructureDocument(List.of(part), List.of(percent));

        grades.set(List.of("G11", "G11", "G12", "G12"));
        var first = builder.build(UUID.randomUUID(), document);
        var invalid = new PaperSolver().solveAll(first.parts(), first.candidates(), SolveMode.check());
        assertThat(invalid.status()).isEqualTo(SolveStatus.INVALID);

        grades.set(List.of("G10", "G11", "G12", "G12"));
        var second = builder.build(UUID.randomUUID(), document);
        var valid = new PaperSolver().solveAll(second.parts(), second.candidates(), SolveMode.check());
        assertThat(valid.status()).isEqualTo(SolveStatus.VALID);
        var picks = valid.results().getFirst().witness().getFirst().groups().getFirst().picks();
        assertThat(picks.stream().map(p -> idToGrade.get(UUID.fromString(p.questionId()))).sorted()
                .toList()).containsExactly("G10", "G11", "G12");
    }

    @Test
    void requiredExamQuotaPercentTieBreaksByDeclaredOrder() {
        // BE4B-R2-01: hòa phần dư lớn nhất khi ghế còn ít hơn số bucket hòa — bucket khai trước
        // được cộng ghế. 25/25/50 × 2 câu → 0.5/0.5/1.0, sàn 0/0/1, còn 1 ghế cho một trong hai
        // bucket hòa → 1/0/1; đảo thứ tự khai hai bucket hòa thì đề chứng minh đổi tương ứng.
        var catalog = mock(CatalogLookup.class);
        var source = mock(QuestionSourcePort.class);
        var subject = mock(CatalogItemView.class);
        when(subject.id()).thenReturn(UUID.randomUUID());
        when(catalog.findActiveItem("SUBJECT", "TOAN")).thenReturn(Optional.of(subject));
        Map<UUID, String> idToGrade = new HashMap<>();
        var grades = new java.util.concurrent.atomic.AtomicReference<List<String>>(List.of());
        when(source.findCandidates(any(), eq(20001))).thenAnswer(
                call -> candidatesWithGrades(grades.get(), idToGrade));
        var block = new QuestionBlock("b", "B", QuestionType.SINGLE_CHOICE, 2, null, null,
                null, null, null, null, false, null, List.of(), null,
                true, false, List.of(), List.of(), null, List.of(),List.of(), null);
        var section = new ExamSection("s", "TOAN", 2, null, null, null, null, List.of(block));
        var part = new ExamPart("p", 1, "Part", null, 2, 2, 2, null, null,
                List.of(section), List.of());
        var builder = new SolverInputBuilder(catalog, source, SolverLimits.defaults());

        var g10First = new ExamQuota("pct", "grade", ExamQuota.Dimension.GRADE,
                List.of(new ExamQuota.Bucket(List.of("G10"), null, BigDecimal.valueOf(25)),
                        new ExamQuota.Bucket(List.of("G11"), null, BigDecimal.valueOf(25)),
                        new ExamQuota.Bucket(List.of("G12"), null, BigDecimal.valueOf(50))),
                QuotaBasis.QUESTION, QuotaEnforcement.REQUIRED, List.of("TOAN"), List.of());
        var firstDocument = new ExamStructureDocument(List.of(part), List.of(g10First));

        // Thiếu G10 (bucket thắng hòa) thì không giải được: chỉ tiêu được thực thi, không phải
        // đề chứng minh tình cờ trùng phần phối.
        grades.set(List.of("G11", "G11", "G12", "G12"));
        var missing = builder.build(UUID.randomUUID(), firstDocument);
        var invalid = new PaperSolver().solveAll(missing.parts(), missing.candidates(), SolveMode.check());
        assertThat(invalid.status()).isEqualTo(SolveStatus.INVALID);

        grades.set(List.of("G10", "G11", "G12"));
        var first = builder.build(UUID.randomUUID(), firstDocument);
        var valid = new PaperSolver().solveAll(first.parts(), first.candidates(), SolveMode.check());
        assertThat(valid.status()).as("result=%s", valid.results()).isEqualTo(SolveStatus.VALID);
        var picks = valid.results().getFirst().witness().getFirst().groups().getFirst().picks();
        assertThat(picks.stream().map(p -> idToGrade.get(UUID.fromString(p.questionId()))).sorted()
                .toList()).containsExactly("G10", "G12");

        var g11First = new ExamQuota("pct", "grade", ExamQuota.Dimension.GRADE,
                List.of(new ExamQuota.Bucket(List.of("G11"), null, BigDecimal.valueOf(25)),
                        new ExamQuota.Bucket(List.of("G10"), null, BigDecimal.valueOf(25)),
                        new ExamQuota.Bucket(List.of("G12"), null, BigDecimal.valueOf(50))),
                QuotaBasis.QUESTION, QuotaEnforcement.REQUIRED, List.of("TOAN"), List.of());
        var second = builder.build(UUID.randomUUID(),
                new ExamStructureDocument(List.of(part), List.of(g11First)));
        var reversed = new PaperSolver().solveAll(second.parts(), second.candidates(), SolveMode.check());
        assertThat(reversed.status()).as("result=%s", reversed.results()).isEqualTo(SolveStatus.VALID);
        var reversedPicks = reversed.results().getFirst().witness().getFirst().groups().getFirst().picks();
        assertThat(reversedPicks.stream().map(p -> idToGrade.get(UUID.fromString(p.questionId()))).sorted()
                .toList()).containsExactly("G11", "G12");
    }

    private static List<QuestionSourcePort.Candidate> candidatesWithGrades(List<String> grades,
            Map<UUID, String> idToGrade) {
        var out = new java.util.ArrayList<QuestionSourcePort.Candidate>();
        for (String grade : grades) {
            UUID id = UUID.randomUUID();
            idToGrade.put(id, grade);
            var unit = new QuestionSourcePort.Unit(id, null, QuestionType.SINGLE_CHOICE,
                    grade, "HARD", List.of(), List.of(), BigDecimal.ONE);
            out.add(new QuestionSourcePort.Candidate(id, 1, null, List.of(unit), null));
        }
        return List.copyOf(out);
    }

    @Test
    void answerFormatReachesCountingUnit() {
        var catalog = mock(CatalogLookup.class);
        var source = mock(QuestionSourcePort.class);
        var subject = mock(CatalogItemView.class);
        when(subject.id()).thenReturn(UUID.randomUUID());
        when(catalog.findActiveItem("SUBJECT", "HOA")).thenReturn(Optional.of(subject));
        UUID setId = UUID.randomUUID();
        var decimalChild = new QuestionSourcePort.Unit(UUID.randomUUID(), null, QuestionType.SHORT_ANSWER,
                "G11", "NB", List.of(), List.of(), BigDecimal.ONE, null, 1, null, null, null,
                AnswerFormat.DECIMAL, false);
        var plainChild = new QuestionSourcePort.Unit(UUID.randomUUID(), null, QuestionType.SHORT_ANSWER,
                "G11", "NB", List.of(), List.of(), BigDecimal.ONE, null, 1, null, null, null,
                null, false);
        when(source.findCandidates(any(), eq(20001))).thenReturn(List.of(
                new QuestionSourcePort.Candidate(setId, 1, setId, List.of(decimalChild, plainChild), null)));
        var block = new QuestionBlock("set", "Set", QuestionType.QUESTION_SET, null, 1, 2,
                null, null, null, null, false, BigDecimal.ONE, List.of(), null,
                true, false, List.of(), List.of(), null, List.of(),List.of(), null);
        var doc = singleSectionDocument("HOA", 2, null, null, null, List.of(block));
        var input = new SolverInputBuilder(catalog, source, SolverLimits.defaults())
                .build(UUID.randomUUID(), doc);
        GroupQuota group = ((SolvePart.Fixed) input.parts().getFirst()).sections().getFirst().groups().getFirst();
        List<PathCandidate> candidates = input.candidates().candidatesFor(group);
        assertThat(candidates).singleElement().satisfies(candidate -> {
            assertThat(candidate.units()).hasSize(2);
            assertThat(candidate.units().get(0).answerFormat()).isEqualTo("DECIMAL");
            assertThat(candidate.units().get(1).answerFormat()).isNull();
        });
    }

    @Test
    void exactFormatListsBecomeTerms() {
        var catalog = mock(CatalogLookup.class);
        var source = mock(QuestionSourcePort.class);
        var subject = mock(CatalogItemView.class);
        when(subject.id()).thenReturn(UUID.randomUUID());
        when(catalog.findActiveItem("SUBJECT", "TOAN")).thenReturn(Optional.of(subject));
        var answerQuotas = new AnswerQuotas(MatrixUnit.PERCENT, List.of(
                new AnswerQuota(QuestionType.SHORT_ANSWER, BigDecimal.valueOf(50),
                        AnswerQuotaOperator.EXACT, Set.of(AnswerFormat.INTEGER)),
                new AnswerQuota(QuestionType.SHORT_ANSWER, BigDecimal.valueOf(50),
                        AnswerQuotaOperator.EXACT, Set.of(AnswerFormat.DECIMAL))));
        var openBlock = singleBlock("open", null, 10);
        var doc = singleSectionDocument("TOAN", 10, answerQuotas, null, SectionLayout.CUSTOM, List.of(openBlock));
        var input = new SolverInputBuilder(catalog, source, SolverLimits.defaults())
                .build(UUID.randomUUID(), tsaRules(), doc, SolverLimits.defaults());
        SubjectQuota.AnswerQuotas answers = ((SolvePart.Fixed) input.parts().getFirst()).sections().getFirst()
                .subjectQuota().answerQuotas();
        assertThat(answers).isNotNull();
        assertThat(answers.unit()).isEqualTo(QuotaUnit.COUNT);
        assertThat(answers.items()).containsExactly(
                new DimensionQuota("SHORT_ANSWER", 5),
                new DimensionQuota("SHORT_ANSWER", 5));
        assertThat(answers.hasTerms()).isTrue();
        assertThat(answers.terms()).containsExactly(
                new AnswerTerm(Set.of("INTEGER"), false),
                new AnswerTerm(Set.of("DECIMAL"), false));
    }

    @Test
    void legacyQuotaNeverTakesNewPath() {
        var catalog = mock(CatalogLookup.class);
        var source = mock(QuestionSourcePort.class);
        UUID kindId = UUID.randomUUID();
        var kindItem = mock(CatalogItemView.class);
        when(kindItem.code()).thenReturn("BCA");
        when(catalog.findItem(kindId)).thenReturn(Optional.of(kindItem));
        var subject = mock(CatalogItemView.class);
        when(subject.id()).thenReturn(UUID.randomUUID());
        when(catalog.findActiveItem("SUBJECT", "TOAN")).thenReturn(Optional.of(subject));
        when(source.findCandidates(any(), eq(20001))).thenAnswer(ignored -> {
            List<QuestionSourcePort.Candidate> list = new java.util.ArrayList<>();
            for (int i = 0; i < 10; i++) {
                UUID qid = UUID.randomUUID();
                list.add(new QuestionSourcePort.Candidate(qid, 1, null, List.of(
                        new QuestionSourcePort.Unit(qid, null, QuestionType.SINGLE_CHOICE,
                                "G12", "NB", List.of(), List.of(), BigDecimal.ONE)), null));
            }
            return List.copyOf(list);
        });
        var openBlock = singleBlock("open", null, 10);
        var countDoc = singleSectionDocument("TOAN", 10,
                new AnswerQuotas(MatrixUnit.COUNT, List.of(
                        new AnswerQuota(QuestionType.SINGLE_CHOICE, BigDecimal.valueOf(7)),
                        new AnswerQuota(QuestionType.SHORT_ANSWER, BigDecimal.valueOf(3)))),
                null, null, List.of(openBlock));
        var percentDoc = singleSectionDocument("TOAN", 10,
                new AnswerQuotas(MatrixUnit.PERCENT, List.of(
                        new AnswerQuota(QuestionType.SINGLE_CHOICE, BigDecimal.valueOf(70)),
                        new AnswerQuota(QuestionType.SHORT_ANSWER, BigDecimal.valueOf(30)))),
                null, null, List.of(openBlock));
        var builder = new SolverInputBuilder(catalog, source, SolverLimits.defaults());
        try (var ignored = Mockito.mockStatic(AnswerQuotaPlan.class, invocation -> {
            throw new AssertionError("Legacy quota must not call AnswerQuotaPlan: " + invocation.getMethod());
        })) {
            var countInput = builder.build(kindId, null, countDoc, SolverLimits.defaults());
            SubjectQuota.AnswerQuotas countAnswers = ((SolvePart.Fixed) countInput.parts().getFirst())
                    .sections().getFirst().subjectQuota().answerQuotas();
            assertThat(countAnswers).isEqualTo(new SubjectQuota.AnswerQuotas(List.of(
                    new DimensionQuota("SINGLE_CHOICE", 7),
                    new DimensionQuota("SHORT_ANSWER", 3)), QuotaUnit.COUNT));
            assertThat(countAnswers.hasTerms()).isFalse();
            assertThat(countAnswers.terms()).containsExactly(AnswerTerm.EXACT_ANY, AnswerTerm.EXACT_ANY);
            for (int i = 0; i < countAnswers.items().size(); i++) {
                assertThat("ans:" + AnswerTerm.key(
                        countAnswers.items().get(i).code(), countAnswers.terms().get(i).formats()))
                        .isEqualTo("ans:" + countAnswers.items().get(i).code());
            }
            var outcome = new PaperSolver().solveAll(countInput.parts(), countInput.candidates(), SolveMode.check());
            assertThat(outcome.status()).isEqualTo(SolveStatus.INVALID);
            assertThat(outcome.results().getFirst().failingQuota())
                    .isEqualTo(new QuotaRef("TOAN", "s", "ANSWER", "SHORT_ANSWER"));

            var percentInput = builder.build(kindId, null, percentDoc, SolverLimits.defaults());
            SubjectQuota.AnswerQuotas percentAnswers = ((SolvePart.Fixed) percentInput.parts().getFirst())
                    .sections().getFirst().subjectQuota().answerQuotas();
            assertThat(percentAnswers).isEqualTo(new SubjectQuota.AnswerQuotas(List.of(
                    new DimensionQuota("SINGLE_CHOICE", 70),
                    new DimensionQuota("SHORT_ANSWER", 30)), QuotaUnit.PERCENT));
            assertThat(percentAnswers.hasTerms()).isFalse();
            assertThat(percentAnswers.terms()).containsExactly(AnswerTerm.EXACT_ANY, AnswerTerm.EXACT_ANY);
        }
    }

    @Test
    void atLeastAnswerQuotasDoNotRestrictOpenBlockFilterTypes() {
        var catalog = mock(CatalogLookup.class);
        var source = mock(QuestionSourcePort.class);
        var hoa = mock(CatalogItemView.class);
        when(hoa.id()).thenReturn(UUID.randomUUID());
        when(catalog.findActiveItem("SUBJECT", "HOA")).thenReturn(Optional.of(hoa));
        var toan = mock(CatalogItemView.class);
        when(toan.id()).thenReturn(UUID.randomUUID());
        when(catalog.findActiveItem("SUBJECT", "TOAN")).thenReturn(Optional.of(toan));
        var builder = new SolverInputBuilder(catalog, source, SolverLimits.defaults());

        var mixedDoc = singleSectionDocument("HOA", 13,
                new AnswerQuotas(MatrixUnit.COUNT, List.of(
                        new AnswerQuota(QuestionType.SINGLE_CHOICE, BigDecimal.valueOf(5)),
                        new AnswerQuota(QuestionType.SHORT_ANSWER, BigDecimal.ONE, AnswerQuotaOperator.AT_LEAST,
                                Set.of(AnswerFormat.INTEGER, AnswerFormat.DECIMAL, AnswerFormat.FRACTION)))),
                null, null, List.of(singleBlock("open-mixed", null, 13)));
        var mixedInput = builder.build(UUID.randomUUID(), tsaRules(), mixedDoc, SolverLimits.defaults());
        GroupQuota mixedGroup = ((SolvePart.Fixed) mixedInput.parts().getFirst())
                .sections().getFirst().groups().getFirst();
        mixedInput.candidates().candidatesFor(mixedGroup);

        var exactDoc = singleSectionDocument("TOAN", 10,
                new AnswerQuotas(MatrixUnit.COUNT, List.of(
                        new AnswerQuota(QuestionType.SINGLE_CHOICE, BigDecimal.valueOf(7)),
                        new AnswerQuota(QuestionType.SHORT_ANSWER, BigDecimal.valueOf(3)))),
                null, SectionLayout.CUSTOM, List.of(singleBlock("open-exact", null, 10)));
        var exactInput = builder.build(UUID.randomUUID(), tsaRules(), exactDoc, SolverLimits.defaults());
        GroupQuota exactGroup = ((SolvePart.Fixed) exactInput.parts().getFirst())
                .sections().getFirst().groups().getFirst();
        exactInput.candidates().candidatesFor(exactGroup);

        var filters = ArgumentCaptor.forClass(QuestionSourcePort.Filter.class);
        verify(source, Mockito.times(2)).findCandidates(filters.capture(), eq(20001));
        assertThat(filters.getAllValues().get(0).answerTypes()).isEmpty();
        assertThat(filters.getAllValues().get(1).answerTypes())
                .containsExactly(QuestionType.SINGLE_CHOICE, QuestionType.SHORT_ANSWER);
    }

    @Test
    void percentRowsFeedResolvedCounts() {
        var catalog = mock(CatalogLookup.class);
        var source = mock(QuestionSourcePort.class);
        var subject = mock(CatalogItemView.class);
        when(subject.id()).thenReturn(UUID.randomUUID());
        when(catalog.findActiveItem("SUBJECT", "TOAN")).thenReturn(Optional.of(subject));
        var rowA = percentBlock("row-a", QuestionType.SINGLE_CHOICE, BigDecimal.valueOf(50), null);
        var rowB = percentBlock("row-b", QuestionType.SINGLE_CHOICE, BigDecimal.valueOf(50), null);
        var builder = new SolverInputBuilder(catalog, source, SolverLimits.defaults());
        ExamKindStructureRules rules = tsaRules();

        var firstInput = builder.build(UUID.randomUUID(), rules,
                singleSectionDocument("TOAN", 9, null, null, SectionLayout.CUSTOM, List.of(rowA, rowB)),
                SolverLimits.defaults());
        Map<String, GroupQuota> firstById = ((SolvePart.Fixed) firstInput.parts().getFirst())
                .sections().getFirst().groups().stream()
                .collect(java.util.stream.Collectors.toMap(GroupQuota::groupId, g -> g));
        assertThat(firstById.get("row-a").questionCount()).isEqualTo(5);
        assertThat(firstById.get("row-b").questionCount()).isEqualTo(4);

        var reversedInput = builder.build(UUID.randomUUID(), rules,
                singleSectionDocument("TOAN", 9, null, null, SectionLayout.CUSTOM, List.of(rowB, rowA)),
                SolverLimits.defaults());
        Map<String, GroupQuota> reversedById = ((SolvePart.Fixed) reversedInput.parts().getFirst())
                .sections().getFirst().groups().stream()
                .collect(java.util.stream.Collectors.toMap(GroupQuota::groupId, g -> g));
        assertThat(reversedById.get("row-b").questionCount()).isEqualTo(5);
        assertThat(reversedById.get("row-a").questionCount()).isEqualTo(4);
    }

    @Test
    void integerPercentMatricesStayPercent() {
        var catalog = mock(CatalogLookup.class);
        var source = mock(QuestionSourcePort.class);
        var subject = mock(CatalogItemView.class);
        when(subject.id()).thenReturn(UUID.randomUUID());
        when(catalog.findActiveItem("SUBJECT", "TOAN")).thenReturn(Optional.of(subject));
        var wholeMatrix = new BlockMatrix(MatrixMode.SEPARATE, MatrixUnit.PERCENT, List.of(),
                List.of(new MatrixDimensionValue("G10", BigDecimal.valueOf(20)),
                        new MatrixDimensionValue("G11", BigDecimal.valueOf(30)),
                        new MatrixDimensionValue("G12", BigDecimal.valueOf(50))),
                List.of(new MatrixDimensionValue("NB", BigDecimal.valueOf(10)),
                        new MatrixDimensionValue("TH", BigDecimal.valueOf(40)),
                        new MatrixDimensionValue("VD", BigDecimal.valueOf(40)),
                        new MatrixDimensionValue("VDC", BigDecimal.valueOf(10))),
                List.of());
        var doc = singleSectionDocument("TOAN", 10, null, wholeMatrix, SectionLayout.CUSTOM,
                List.of(singleBlock("b", QuestionType.SINGLE_CHOICE, 10)));
        var builder = new SolverInputBuilder(catalog, source, SolverLimits.defaults());
        for (ExamKindStructureRules rules : java.util.Arrays.asList(tsaRules(), null)) {
            var input = builder.build(UUID.randomUUID(), rules, doc, SolverLimits.defaults());
            var matrix = (MatrixQuota.Separate) ((SolvePart.Fixed) input.parts().getFirst())
                    .sections().getFirst().subjectQuota().matrix();
            assertThat(matrix.unit()).isEqualTo(QuotaUnit.PERCENT);
            assertThat(matrix.grades()).containsExactly(
                    new DimensionQuota("G10", 20),
                    new DimensionQuota("G11", 30),
                    new DimensionQuota("G12", 50));
            assertThat(matrix.difficulties()).containsExactly(
                    new DimensionQuota("NB", 10),
                    new DimensionQuota("TH", 40),
                    new DimensionQuota("VD", 40),
                    new DimensionQuota("VDC", 10));
        }
    }

    @Test
    void decimalPercentQuotasBecomeCounts() {
        var catalog = mock(CatalogLookup.class);
        var source = mock(QuestionSourcePort.class);
        var subject = mock(CatalogItemView.class);
        when(subject.id()).thenReturn(UUID.randomUUID());
        when(catalog.findActiveItem("SUBJECT", "TOAN")).thenReturn(Optional.of(subject));
        var builder = new SolverInputBuilder(catalog, source, SolverLimits.defaults());
        ExamKindStructureRules rules = tsaRules();

        var subjectDiffMatrix = new BlockMatrix(MatrixMode.SEPARATE, MatrixUnit.PERCENT, List.of(),
                List.of(),
                List.of(new MatrixDimensionValue("NB", new BigDecimal("10")),
                        new MatrixDimensionValue("TH", new BigDecimal("42.5")),
                        new MatrixDimensionValue("VD", new BigDecimal("35")),
                        new MatrixDimensionValue("VDC", new BigDecimal("12.5"))),
                List.of(), QuotaEnforcement.REFERENCE, QuotaEnforcement.REQUIRED, QuotaBasis.QUESTION);

        var input40 = builder.build(UUID.randomUUID(), rules,
                singleSectionDocument("TOAN", 40, null, subjectDiffMatrix, SectionLayout.CUSTOM,
                        List.of(singleBlock("b40", QuestionType.SINGLE_CHOICE, 40))),
                SolverLimits.defaults());
        var matrix40 = (MatrixQuota.Separate) ((SolvePart.Fixed) input40.parts().getFirst())
                .sections().getFirst().subjectQuota().matrix();
        assertThat(matrix40.unit()).isEqualTo(QuotaUnit.COUNT);
        assertThat(matrix40.grades()).isEmpty();
        assertThat(matrix40.difficulties()).containsExactly(
                new DimensionQuota("NB", 4),
                new DimensionQuota("TH", 17),
                new DimensionQuota("VD", 14),
                new DimensionQuota("VDC", 5));

        var input30 = builder.build(UUID.randomUUID(), rules,
                singleSectionDocument("TOAN", 30, null, subjectDiffMatrix, SectionLayout.CUSTOM,
                        List.of(singleBlock("b30", QuestionType.SINGLE_CHOICE, 30))),
                SolverLimits.defaults());
        var matrix30 = (MatrixQuota.Separate) ((SolvePart.Fixed) input30.parts().getFirst())
                .sections().getFirst().subjectQuota().matrix();
        assertThat(matrix30.unit()).isEqualTo(QuotaUnit.COUNT);
        assertThat(matrix30.difficulties()).containsExactly(
                new DimensionQuota("NB", 3),
                new DimensionQuota("TH", 13),
                new DimensionQuota("VD", 10),
                new DimensionQuota("VDC", 4));

        var mixedDimMatrix = new BlockMatrix(MatrixMode.SEPARATE, MatrixUnit.PERCENT, List.of(),
                List.of(new MatrixDimensionValue("G10", BigDecimal.valueOf(20)),
                        new MatrixDimensionValue("G11", BigDecimal.valueOf(30)),
                        new MatrixDimensionValue("G12", BigDecimal.valueOf(50))),
                List.of(new MatrixDimensionValue("NB", new BigDecimal("12.5")),
                        new MatrixDimensionValue("TH", new BigDecimal("37.5")),
                        new MatrixDimensionValue("VD", new BigDecimal("37.5")),
                        new MatrixDimensionValue("VDC", new BigDecimal("12.5"))),
                List.of(), QuotaEnforcement.REQUIRED, QuotaEnforcement.REQUIRED, QuotaBasis.QUESTION);
        var input10 = builder.build(UUID.randomUUID(), rules,
                singleSectionDocument("TOAN", 10, null, mixedDimMatrix, SectionLayout.CUSTOM,
                        List.of(singleBlock("b10", QuestionType.SINGLE_CHOICE, 10))),
                SolverLimits.defaults());
        var matrix10 = (MatrixQuota.Separate) ((SolvePart.Fixed) input10.parts().getFirst())
                .sections().getFirst().subjectQuota().matrix();
        assertThat(matrix10.unit()).isEqualTo(QuotaUnit.COUNT);
        assertThat(matrix10.grades()).containsExactly(
                new DimensionQuota("G10", 2),
                new DimensionQuota("G11", 3),
                new DimensionQuota("G12", 5));
        assertThat(matrix10.difficulties()).containsExactly(
                new DimensionQuota("NB", 1),
                new DimensionQuota("TH", 4),
                new DimensionQuota("VD", 4),
                new DimensionQuota("VDC", 1));

        var rowMatrix = new BlockMatrix(MatrixMode.SEPARATE, MatrixUnit.PERCENT, List.of(),
                List.of(),
                List.of(new MatrixDimensionValue("NB", new BigDecimal("30.5")),
                        new MatrixDimensionValue("TH", new BigDecimal("69.5"))),
                List.of(new MatrixDimensionValue("C1", BigDecimal.valueOf(40)),
                        new MatrixDimensionValue("C2", BigDecimal.valueOf(60))),
                QuotaEnforcement.REFERENCE, QuotaEnforcement.REQUIRED, QuotaBasis.QUESTION);
        var rowA = percentBlock("row-a", QuestionType.SINGLE_CHOICE, BigDecimal.valueOf(50), rowMatrix);
        var rowB = percentBlock("row-b", QuestionType.SINGLE_CHOICE, BigDecimal.valueOf(50), null);
        var rowInput = builder.build(UUID.randomUUID(), rules,
                singleSectionDocument("TOAN", 9, null, null, SectionLayout.CUSTOM, List.of(rowA, rowB)),
                SolverLimits.defaults());
        GroupQuota groupA = ((SolvePart.Fixed) rowInput.parts().getFirst()).sections().getFirst()
                .groups().getFirst();
        var groupMatrix = (MatrixQuota.Separate) groupA.matrix();
        assertThat(groupMatrix.unit()).isEqualTo(QuotaUnit.COUNT);
        assertThat(groupMatrix.difficulties()).containsExactly(
                new DimensionQuota("NB", 2),
                new DimensionQuota("TH", 3));
        assertThat(groupA.competencies()).containsExactly(
                new CompetencyQuota("C1", 2, QuotaUnit.COUNT),
                new CompetencyQuota("C2", 3, QuotaUnit.COUNT));
    }

    @Test
    void exactFractionalListResolvesWithoutTerms() {
        var catalog = mock(CatalogLookup.class);
        var source = mock(QuestionSourcePort.class);
        var subject = mock(CatalogItemView.class);
        when(subject.id()).thenReturn(UUID.randomUUID());
        when(catalog.findActiveItem("SUBJECT", "TOAN")).thenReturn(Optional.of(subject));
        var answerQuotas = new AnswerQuotas(MatrixUnit.PERCENT, List.of(
                new AnswerQuota(QuestionType.SINGLE_CHOICE, new BigDecimal("50")),
                new AnswerQuota(QuestionType.SHORT_ANSWER, new BigDecimal("27.5")),
                new AnswerQuota(QuestionType.TRUE_FALSE, new BigDecimal("17.5")),
                new AnswerQuota(QuestionType.MATCHING, new BigDecimal("5"))));
        var doc = singleSectionDocument("TOAN", 40, answerQuotas, null, SectionLayout.CUSTOM,
                List.of(singleBlock("open", null, 40)));
        var input = new SolverInputBuilder(catalog, source, SolverLimits.defaults())
                .build(UUID.randomUUID(), tsaRules(), doc, SolverLimits.defaults());
        SubjectQuota.AnswerQuotas answers = ((SolvePart.Fixed) input.parts().getFirst())
                .sections().getFirst().subjectQuota().answerQuotas();
        assertThat(answers).isEqualTo(new SubjectQuota.AnswerQuotas(List.of(
                new DimensionQuota("SINGLE_CHOICE", 20),
                new DimensionQuota("SHORT_ANSWER", 11),
                new DimensionQuota("TRUE_FALSE", 7),
                new DimensionQuota("MATCHING", 2)), QuotaUnit.COUNT));
        assertThat(answers.unit()).isEqualTo(QuotaUnit.COUNT);
        assertThat(answers.hasTerms()).isFalse();
        assertThat(answers.terms()).containsExactly(
                AnswerTerm.EXACT_ANY, AnswerTerm.EXACT_ANY, AnswerTerm.EXACT_ANY, AnswerTerm.EXACT_ANY);
        for (int i = 0; i < answers.items().size(); i++) {
            assertThat("ans:" + AnswerTerm.key(answers.items().get(i).code(), answers.terms().get(i).formats()))
                    .isEqualTo("ans:" + answers.items().get(i).code());
        }
    }

    @Test
    void referenceCombinedFractionalMatrixNeedsNoCountAndLeavesCompetenciesInPercent() {
        var catalog = mock(CatalogLookup.class);
        var source = mock(QuestionSourcePort.class);
        var subject = mock(CatalogItemView.class);
        when(subject.id()).thenReturn(UUID.randomUUID());
        when(catalog.findActiveItem("SUBJECT", "TOAN")).thenReturn(Optional.of(subject));
        var reference = new BlockMatrix(MatrixMode.COMBINED, MatrixUnit.PERCENT,
                List.of(new MatrixCell("G10", "NB", new BigDecimal("37.5")),
                        new MatrixCell("G11", "TH", new BigDecimal("62.5"))),
                List.of(), List.of(),
                List.of(new MatrixDimensionValue("C1", BigDecimal.valueOf(40)),
                        new MatrixDimensionValue("C2", BigDecimal.valueOf(60))),
                QuotaEnforcement.REFERENCE, QuotaEnforcement.REFERENCE, QuotaBasis.POINTS);
        var block = new QuestionBlock("b", "b", QuestionType.SINGLE_CHOICE, 9, null, null, null, reference, null,
                null, false, BigDecimal.ONE, List.of(), null, true, false, List.of(), List.of(), null, List.of(),List.of(), null);
        var builder = new SolverInputBuilder(catalog, source, SolverLimits.defaults());

        var withCount = builder.build(UUID.randomUUID(), null,
                singleSectionDocument("TOAN", 9, null, null, null, List.of(block)), SolverLimits.defaults());
        var group = ((SolvePart.Fixed) withCount.parts().getFirst()).sections().getFirst().groups().getFirst();
        assertThat(group.matrix()).isNull();
        assertThat(group.competencies()).containsExactly(new CompetencyQuota("C1", 40, QuotaUnit.PERCENT),
                new CompetencyQuota("C2", 60, QuotaUnit.PERCENT));

        var choiceSection = new ExamSection("s", "TOAN", null, null, null, reference, null,
                List.of(singleBlock("rest", QuestionType.SINGLE_CHOICE, null)));
        var otherSection = new ExamSection("s2", "TOAN", null, null, null, null, null,
                List.of(singleBlock("rest2", QuestionType.SINGLE_CHOICE, null)));
        var option = new ExamPartOption("o", OptionKind.SUBJECT_CHOICE, "TOAN", "Toán", 1, List.of(9),
                List.of(choiceSection, otherSection), List.of(), null);
        var part = new ExamPart("p", 1, "Part", null, null, null, null,
                new PartParticipation(ParticipationMode.CHOICE, 1), null, List.of(), List.of(option));
        var choice = builder.build(UUID.randomUUID(), null, new ExamStructureDocument(List.of(part)),
                SolverLimits.defaults());
        var subjectChoice = (SubjectChoice) ((SolvePart.Choice) choice.parts().getFirst()).options().getFirst();
        assertThat(subjectChoice.sections().getFirst().subjectQuota().matrix()).isNull();
    }

    private static ExamKindStructureRules tsaRules() {
        var scienceRule = new ExamKindStructureRules.SectionRules(
                List.of(2, 3), List.of(3, 5), 1, Map.of("FULL", 13, "PART", 13));
        var physicsRule = new ExamKindStructureRules.SectionRules(
                List.of(2, 3), List.of(3, 5), 1, Map.of("FULL", 14, "PART", 14));
        return new ExamKindStructureRules(
                60, 20, 1,
                List.of(QuestionType.SINGLE_CHOICE, QuestionType.TRUE_FALSE,
                        QuestionType.SHORT_ANSWER, QuestionType.MATCHING),
                Map.of(QuestionType.SINGLE_CHOICE, new ExamKindStructureRules.UnitShape(List.of(4), null),
                        QuestionType.TRUE_FALSE, new ExamKindStructureRules.UnitShape(null, List.of(3, 4))),
                true, true,
                List.of("TOAN"), List.of("TOAN"), true,
                Map.of("LY", physicsRule, "HOA", scienceRule, "SINH", scienceRule));
    }

    private static ExamStructureDocument singleSectionDocument(String subjectCode, int questionCount,
            AnswerQuotas answerQuotas, BlockMatrix matrix, SectionLayout layoutMode, List<QuestionBlock> blocks) {
        var section = new ExamSection("s", subjectCode, questionCount, null, answerQuotas, matrix, null,
                blocks, List.of(), null, null, List.of(), null, layoutMode, List.of());
        var part = new ExamPart("p", 1, "Part", null, null, null, null, null, null, List.of(section), List.of());
        return new ExamStructureDocument(List.of(part));
    }

    private static QuestionBlock singleBlock(String id, QuestionType type, Integer count) {
        return new QuestionBlock(id, id, type, count, null, null, null, null, null, null, false,
                BigDecimal.ONE, List.of(), null, true, false, List.of(), List.of(), null, List.of(),List.of(), null);
    }

    private static QuestionBlock percentBlock(String id, QuestionType type, BigDecimal percent, BlockMatrix matrix) {
        return new QuestionBlock(id, id, type, null, null, null, null, matrix, null, null, false,
                BigDecimal.ONE, List.of(), null, true, false, List.of(), List.of(), null, List.of(),List.of(), null, percent, null, null, null, null);
    }
}
