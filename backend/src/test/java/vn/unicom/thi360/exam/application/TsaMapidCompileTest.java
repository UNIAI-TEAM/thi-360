package vn.unicom.thi360.exam.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import vn.unicom.thi360.catalog.spi.CatalogItemView;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.exam.domain.ExamPart;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;
import vn.unicom.thi360.exam.domain.MapidMode;
import vn.unicom.thi360.exam.domain.MapidRule;
import vn.unicom.thi360.exam.domain.MapidRuleType;
import vn.unicom.thi360.exam.domain.QuestionBlock;
import vn.unicom.thi360.exam.domain.QuotaEnforcement;
import vn.unicom.thi360.exam.domain.TopicMatrixRow;
import vn.unicom.thi360.exam.domain.UnresolvedNode;
import vn.unicom.thi360.exam.domain.solver.GroupQuota;
import vn.unicom.thi360.exam.domain.solver.SolvePart;
import vn.unicom.thi360.exam.domain.solver.SolverLimits;
import vn.unicom.thi360.exam.domain.solver.SubjectQuota;
import vn.unicom.thi360.exam.domain.solver.TopicCell;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort;
import vn.unicom.thi360.questionbank.spi.QuestionType;

class TsaMapidCompileTest {
    private static final UUID ROOT_A = UUID.fromString("10000000-0000-7000-8000-000000000001");
    private static final UUID CHILD_A1 = UUID.fromString("10000000-0000-7000-8000-000000000002");
    private static final UUID ROOT_B = UUID.fromString("10000000-0000-7000-8000-000000000003");

    @Test
    void mapidCompilerKeepsTopicMatrixAlongsideMapidRules() {
        var requiredRow = new TopicMatrixRow("tm-1", "Chuyên đề 1", "G11", List.of(ROOT_A), List.of(),
                List.of(new TopicMatrixRow.Cell("NB", 2)), QuotaEnforcement.REQUIRED);
        var referenceRow = new TopicMatrixRow("tm-ref", "Chuyên đề tham khảo", "G12", List.of(ROOT_B), List.of(),
                List.of(new TopicMatrixRow.Cell("NB", 3)), QuotaEnforcement.REFERENCE);
        var block = singleBlock("g1", 5);
        var matrixSection = new ExamSection("s", "LY", 5, null, null, null, null, List.of(block),
                List.of(), null, MapidMode.MATRIX,
                List.of(new MapidRule("p1", MapidRuleType.PRESENT, null, List.of(ROOT_B), null, null, null)),
                null, null, List.of(requiredRow, referenceRow));
        var matrixCompiled = MapidRuleCompiler.compile(matrixSection);
        assertThat(matrixCompiled.effectiveSection().topicMatrix()).containsExactly(requiredRow, referenceRow);
        assertThat(matrixCompiled.effectiveSection().topicQuotas())
                .extracting(vn.unicom.thi360.exam.domain.TopicQuota::id)
                .containsExactly("p1");

        var allSection = new ExamSection("s-all", "LY", 5, null, null, null, null, List.of(block),
                List.of(), null, MapidMode.ALL, matrixSection.mapidRules(),
                null, null, List.of(requiredRow, referenceRow));
        var allCompiled = MapidRuleCompiler.compile(allSection);
        assertThat(allCompiled.effectiveSection().topicMatrix()).containsExactly(requiredRow, referenceRow);
    }

    @Test
    void topicMatrixRequiredPositiveCellsBecomeSubjectTopicCellsAlongsideMapidMode() {
        var catalog = mockCatalog("LY");
        var source = mock(QuestionSourcePort.class);
        var requiredRow = new TopicMatrixRow("tm-1", "Cơ học", "G11", List.of(ROOT_A), List.of(),
                List.of(new TopicMatrixRow.Cell("NB", 2),
                        new TopicMatrixRow.Cell("TH", 0),
                        new TopicMatrixRow.Cell("VD", null),
                        new TopicMatrixRow.Cell("VDC", 1)),
                QuotaEnforcement.REQUIRED);
        var referenceRow = new TopicMatrixRow("tm-ref", "Quang học", "G12", List.of(ROOT_B), List.of(),
                List.of(new TopicMatrixRow.Cell("NB", 3)),
                QuotaEnforcement.REFERENCE);
        var section = new ExamSection("s", "LY", 5, null, null, null, null, List.of(singleBlock("g1", 5)),
                List.of(), null, MapidMode.MATRIX,
                List.of(new MapidRule("p1", MapidRuleType.PRESENT, null, List.of(ROOT_B), null, null, null)),
                null, null, List.of(requiredRow, referenceRow));
        var input = new SolverInputBuilder(catalog, source, SolverLimits.defaults())
                .build(UUID.randomUUID(), document(section));
        SubjectQuota subjectQuota = ((SolvePart.Fixed) input.parts().getFirst())
                .sections().getFirst().subjectQuota();
        assertThat(subjectQuota.mapidMatrix()).isTrue();
        assertThat(subjectQuota.topicQuotas())
                .extracting(vn.unicom.thi360.exam.domain.solver.TopicQuota::id)
                .containsExactly("p1");
        assertThat(subjectQuota.topicMatrix()).containsExactlyInAnyOrder(
                new TopicCell("tm-1", Set.of(ROOT_A.toString(), CHILD_A1.toString()), "G11", "NB", 2),
                new TopicCell("tm-1", Set.of(ROOT_A.toString(), CHILD_A1.toString()), "G11", "VDC", 1));
        assertThat(subjectQuota.topicMatrix()).extracting(TopicCell::id)
                .containsExactlyInAnyOrder("tm-1/NB", "tm-1/VDC");
    }

    @Test
    void unresolvedOnlySubjectSourceRuleMatchesNoQuestion() {
        var catalog = mockCatalog("TOAN");
        var source = mock(QuestionSourcePort.class);
        var candidate = candidateWithNodes(ROOT_A);
        when(source.findCandidates(any(), eq(20001))).thenAnswer(call -> {
            QuestionSourcePort.Filter filter = call.getArgument(0);
            return matchesKnowledgeConstraints(filter, Set.of(ROOT_A)) ? List.of(candidate) : List.of();
        });
        var unresolvedSource = new MapidRule("src-unresolved", MapidRuleType.SOURCE, null, List.of(),
                null, null, null, List.of(new UnresolvedNode("2D1", "Hàm số")));
        var section = new ExamSection("s", "TOAN", 1, null, null, null, null, List.of(singleBlock("g1", 1)),
                List.of(), null, MapidMode.MATRIX, List.of(unresolvedSource), null, null, List.of());
        var input = new SolverInputBuilder(catalog, source, SolverLimits.defaults())
                .build(UUID.randomUUID(), document(section));
        GroupQuota group = ((SolvePart.Fixed) input.parts().getFirst()).sections().getFirst().groups().getFirst();
        var result = input.candidates().candidatesFor(group);
        assertThat(result).isEmpty();
        var filterCaptor = ArgumentCaptor.forClass(QuestionSourcePort.Filter.class);
        verify(source).findCandidates(filterCaptor.capture(), eq(20001));
        QuestionSourcePort.Filter sent = filterCaptor.getValue();
        assertThat(hasKnowledgeConstraint(sent)).isTrue();
        assertThat(matchesKnowledgeConstraints(sent, Set.of(ROOT_A))).isFalse();
    }

    @Test
    void unresolvedOnlyGroupSourceRuleBlocksOnlyTargetGroup() {
        var catalog = mockCatalog("TOAN");
        var source = mock(QuestionSourcePort.class);
        var candidate = candidateWithNodes(ROOT_A);
        when(source.findCandidates(any(), eq(20001))).thenAnswer(call -> {
            QuestionSourcePort.Filter filter = call.getArgument(0);
            return matchesKnowledgeConstraints(filter, Set.of(ROOT_A)) ? List.of(candidate) : List.of();
        });
        var groupUnresolved = new MapidRule("src-g1", MapidRuleType.SOURCE, "g1", List.of(),
                null, null, null, List.of(new UnresolvedNode("2D1", "Hàm số")));
        var section = new ExamSection("s", "TOAN", 2, null, null, null, null,
                List.of(singleBlock("g1", 1), singleBlock("g2", 1)),
                List.of(), null, MapidMode.MATRIX, List.of(groupUnresolved), null, null, List.of());
        var input = new SolverInputBuilder(catalog, source, SolverLimits.defaults())
                .build(UUID.randomUUID(), document(section));
        var groups = ((SolvePart.Fixed) input.parts().getFirst()).sections().getFirst().groups();
        GroupQuota g1 = groups.get(0);
        GroupQuota g2 = groups.get(1);

        assertThat(input.candidates().candidatesFor(g1)).isEmpty();
        assertThat(input.candidates().candidatesFor(g2)).hasSize(1);

        var filterCaptor = ArgumentCaptor.forClass(QuestionSourcePort.Filter.class);
        verify(source, org.mockito.Mockito.times(2)).findCandidates(filterCaptor.capture(), eq(20001));
        QuestionSourcePort.Filter g1Filter = filterCaptor.getAllValues().get(0);
        QuestionSourcePort.Filter g2Filter = filterCaptor.getAllValues().get(1);
        assertThat(hasKnowledgeConstraint(g1Filter)).isTrue();
        assertThat(matchesKnowledgeConstraints(g1Filter, Set.of(ROOT_A))).isFalse();
        assertThat(hasKnowledgeConstraint(g2Filter)).isFalse();
    }

    @Test
    void unresolvedSourceRuleCombinedWithResolvedSourceStillMatchesNoQuestion() {
        var catalog = mockCatalog("TOAN");
        var source = mock(QuestionSourcePort.class);
        var candidate = candidateWithNodes(ROOT_A);
        when(source.findCandidates(any(), eq(20001))).thenAnswer(call -> {
            QuestionSourcePort.Filter filter = call.getArgument(0);
            return matchesKnowledgeConstraints(filter, Set.of(ROOT_A)) ? List.of(candidate) : List.of();
        });
        var resolved = new MapidRule("src-resolved", MapidRuleType.SOURCE, null, List.of(ROOT_A),
                null, null, null, List.of());
        var unresolved = new MapidRule("src-unresolved", MapidRuleType.SOURCE, null, List.of(),
                null, null, null, List.of(new UnresolvedNode("2D2", "Mũ - Logarit")));
        var section = new ExamSection("s", "TOAN", 1, null, null, null, null, List.of(singleBlock("g1", 1)),
                List.of(), null, MapidMode.MATRIX, List.of(resolved, unresolved), null, null, List.of());
        var input = new SolverInputBuilder(catalog, source, SolverLimits.defaults())
                .build(UUID.randomUUID(), document(section));
        GroupQuota group = ((SolvePart.Fixed) input.parts().getFirst()).sections().getFirst().groups().getFirst();
        assertThat(input.candidates().candidatesFor(group)).isEmpty();
        var filterCaptor = ArgumentCaptor.forClass(QuestionSourcePort.Filter.class);
        verify(source).findCandidates(filterCaptor.capture(), eq(20001));
        assertThat(matchesKnowledgeConstraints(filterCaptor.getValue(), Set.of(ROOT_A))).isFalse();
    }

    @Test
    void sourceRuleWithBothResolvedNodesAndUnresolvedUsesResolvedNodesOnly() {
        var catalog = mockCatalog("TOAN");
        var source = mock(QuestionSourcePort.class);
        var matchingChild = candidateWithNodes(CHILD_A1);
        var unrelated = candidateWithNodes(ROOT_B);
        when(source.findCandidates(any(), eq(20001))).thenAnswer(call -> {
            QuestionSourcePort.Filter filter = call.getArgument(0);
            List<QuestionSourcePort.Candidate> matched = new java.util.ArrayList<>();
            if (matchesKnowledgeConstraints(filter, Set.of(CHILD_A1))) matched.add(matchingChild);
            if (matchesKnowledgeConstraints(filter, Set.of(ROOT_B))) matched.add(unrelated);
            return List.copyOf(matched);
        });
        var mixedRule = new MapidRule("src-both", MapidRuleType.SOURCE, null, List.of(ROOT_A),
                null, null, null, List.of(new UnresolvedNode("2D9", "Chưa giải")));
        var section = new ExamSection("s", "TOAN", 1, null, null, null, null, List.of(singleBlock("g1", 1)),
                List.of(), null, MapidMode.MATRIX, List.of(mixedRule), null, null, List.of());

        var compiled = MapidRuleCompiler.compile(section);
        assertThat(compiled.sourcesOf("g1")).containsExactly(List.of(ROOT_A));

        var input = new SolverInputBuilder(catalog, source, SolverLimits.defaults())
                .build(UUID.randomUUID(), document(section));
        GroupQuota group = ((SolvePart.Fixed) input.parts().getFirst()).sections().getFirst().groups().getFirst();
        var found = input.candidates().candidatesFor(group);
        assertThat(found).singleElement()
                .satisfies(c -> assertThat(c.questionId()).isEqualTo(matchingChild.questionId().toString()));
        var filterCaptor = ArgumentCaptor.forClass(QuestionSourcePort.Filter.class);
        verify(source).findCandidates(filterCaptor.capture(), eq(20001));
        assertThat(filterCaptor.getValue().knowledgeGroups()).containsExactly(List.of(ROOT_A, CHILD_A1));
    }

    private static CatalogLookup mockCatalog(String subjectCode) {
        var catalog = mock(CatalogLookup.class);
        var subject = mock(CatalogItemView.class);
        when(subject.id()).thenReturn(UUID.randomUUID());
        when(catalog.findActiveItem("SUBJECT", subjectCode)).thenReturn(Optional.of(subject));
        var nodeA = mock(CatalogItemView.class);
        when(nodeA.id()).thenReturn(ROOT_A);
        when(nodeA.path()).thenReturn("/ly/A/");
        var nodeA1 = mock(CatalogItemView.class);
        when(nodeA1.id()).thenReturn(CHILD_A1);
        when(nodeA1.path()).thenReturn("/ly/A/1/");
        var nodeB = mock(CatalogItemView.class);
        when(nodeB.id()).thenReturn(ROOT_B);
        when(nodeB.path()).thenReturn("/ly/B/");
        when(catalog.listActiveGroupItems("KNOWLEDGE")).thenReturn(List.of(nodeA, nodeA1, nodeB));
        return catalog;
    }

    private static boolean hasKnowledgeConstraint(QuestionSourcePort.Filter filter) {
        if (filter.knowledgeGroups() != null && !filter.knowledgeGroups().isEmpty()) {
            return true;
        }
        if (filter.additionalKnowledgeGroups() != null) {
            for (var extra : filter.additionalKnowledgeGroups()) {
                if (extra != null && !extra.isEmpty()) return true;
            }
        }
        return false;
    }

    /** Mirrors {@code QuestionSourceAdapter.addKnowledgeGroup}: an empty outer list imposes no filter; a non-empty outer list requires at least one inner group matching a node. */
    private static boolean matchesKnowledgeConstraints(QuestionSourcePort.Filter filter, Set<UUID> candidateNodes) {
        if (!matchesGroupList(filter.knowledgeGroups(), candidateNodes)) {
            return false;
        }
        if (filter.additionalKnowledgeGroups() != null) {
            for (var extra : filter.additionalKnowledgeGroups()) {
                if (!matchesGroupList(extra, candidateNodes)) return false;
            }
        }
        return true;
    }

    private static boolean matchesGroupList(List<List<UUID>> groups, Set<UUID> candidateNodes) {
        if (groups == null || groups.isEmpty()) {
            return true;
        }
        for (List<UUID> alternative : groups) {
            for (UUID id : alternative) {
                if (candidateNodes.contains(id)) return true;
            }
        }
        return false;
    }

    private static QuestionSourcePort.Candidate candidateWithNodes(UUID... nodeIds) {
        UUID id = UUID.randomUUID();
        var unit = new QuestionSourcePort.Unit(id, null, QuestionType.SINGLE_CHOICE,
                "G12", "NB", List.of(nodeIds), List.of(), BigDecimal.ONE);
        return new QuestionSourcePort.Candidate(id, 1, null, List.of(unit), null, null);
    }

    private static QuestionBlock singleBlock(String id, int count) {
        return new QuestionBlock(id, id, QuestionType.SINGLE_CHOICE, count, null, null, null, null, null, null,
                false, BigDecimal.ONE, List.of(), null, true, false, List.of(), List.of(), null, List.of(),
                false, List.of(), null);
    }

    private static ExamStructureDocument document(ExamSection section) {
        return new ExamStructureDocument(List.of(
                new ExamPart("p", 1, "Part", null, null, null, null, null, null, List.of(section), List.of())));
    }
}
