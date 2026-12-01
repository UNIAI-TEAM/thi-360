package vn.unicom.thi360.exam.domain.solver;

import static org.assertj.core.api.Assertions.assertThat;
import static vn.unicom.thi360.exam.domain.solver.SolverTestFixtures.G10;
import static vn.unicom.thi360.exam.domain.solver.SolverTestFixtures.G11;
import static vn.unicom.thi360.exam.domain.solver.SolverTestFixtures.G12;
import static vn.unicom.thi360.exam.domain.solver.SolverTestFixtures.NB;
import static vn.unicom.thi360.exam.domain.solver.SolverTestFixtures.SC;
import static vn.unicom.thi360.exam.domain.solver.SolverTestFixtures.TH;
import static vn.unicom.thi360.exam.domain.solver.SolverTestFixtures.VD;
import static vn.unicom.thi360.exam.domain.solver.SolverTestFixtures.path;
import static vn.unicom.thi360.exam.domain.solver.SolverTestFixtures.set;
import static vn.unicom.thi360.exam.domain.solver.SolverTestFixtures.source;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class TopicMatrixTest {

    private final PaperSolver solver = new PaperSolver();

    private static CountingUnit unitWithOwn(String childId, String inheritedGrade, String inheritedDiff,
            String ownGrade, String ownDiff, String... nodes) {
        return new CountingUnit(childId, SC, inheritedGrade, inheritedDiff, List.of(nodes), List.of(), null,
                SC, null, ownGrade, ownDiff);
    }

    private static PathCandidate singleOwn(String id, String ownGrade, String ownDiff, String... nodes) {
        return new PathCandidate(id, 1, null, null,
                List.of(unitWithOwn(null, ownGrade, ownDiff, ownGrade, ownDiff, nodes)));
    }

    private static SectionOnPath sectionWithMatrix(String subjectCode, int count, List<TopicCell> cells,
            GroupQuota... groups) {
        return sectionWithQuotas(subjectCode, count, List.of(), List.of(), cells, groups);
    }

    private static SectionOnPath sectionWithQuotas(String subjectCode, int count,
            List<TopicQuota> topicQuotas, List<TopicCap> caps, List<TopicCell> cells, GroupQuota... groups) {
        SubjectQuota quota = new SubjectQuota(null, null, topicQuotas, List.of(), caps, false, cells);
        return new SectionOnPath(subjectCode, subjectCode + "-S", count, quota, List.of(groups));
    }

    private static List<TopicAssignment> matrixAssignments(QuestionPick pick) {
        return pick.topicAssignments().stream()
                .filter(a -> "TOPIC_MATRIX".equals(a.level()))
                .toList();
    }

    private static List<TopicAssignment> allMatrixAssignments(PathResult result) {
        return result.witness().stream()
                .flatMap(sw -> sw.groups().stream())
                .flatMap(gw -> gw.picks().stream())
                .flatMap(p -> matrixAssignments(p).stream())
                .toList();
    }

    private static <T> List<List<T>> permutations(List<T> items) {
        List<List<T>> out = new ArrayList<>();
        permute(new ArrayList<>(items), 0, out);
        return out;
    }

    private static <T> void permute(List<T> items, int start, List<List<T>> out) {
        if (start == items.size()) {
            out.add(List.copyOf(items));
            return;
        }
        for (int i = start; i < items.size(); i++) {
            java.util.Collections.swap(items, start, i);
            permute(items, start + 1, out);
            java.util.Collections.swap(items, start, i);
        }
    }

    @Test
    void twoRowsSameNodeRequireTwoDistinctQuestions() {
        List<TopicCell> cells = List.of(
                new TopicCell("row-thuc-vat", Set.of("SINH11-12819"), G11, TH, 1),
                new TopicCell("row-dong-vat", Set.of("SINH11-12819"), G11, TH, 1));
        SectionOnPath sec = sectionWithMatrix("SINH", 2, cells, GroupQuota.single("g", 2));

        PathCandidate q1 = singleOwn("q1", G11, TH, "SINH11-12819");
        PathCandidate other = singleOwn("other", G11, TH, "OTHER");
        PathResult impossible = solver.solvePath(path(sec), source(List.of(q1, other)), SolveMode.check());

        assertThat(impossible.status()).isEqualTo(SolveStatus.INVALID);
        assertThat(impossible.failingQuota()).isNotNull();
        assertThat(impossible.failingQuota().subjectCode()).isEqualTo("SINH");
        assertThat(impossible.failingQuota().sectionId()).isEqualTo("SINH-S");
        assertThat(impossible.failingQuota().kind()).isEqualTo("TOPIC_CELL");
        assertThat(impossible.failingQuota().key())
                .isIn("row-thuc-vat/" + TH, "row-dong-vat/" + TH);

        PathCandidate q2 = singleOwn("q2", G11, TH, "SINH11-12819");
        PathResult valid = solver.solvePath(path(sec), source(List.of(q1, q2, other)), SolveMode.check());

        assertThat(valid.status()).isEqualTo(SolveStatus.VALID);
        List<QuestionPick> picks = valid.witness().getFirst().groups().getFirst().picks();
        assertThat(picks).extracting(QuestionPick::questionId).containsExactlyInAnyOrder("q1", "q2");
        assertThat(picks).allSatisfy(p -> assertThat(matrixAssignments(p)).hasSize(1));
        List<TopicAssignment> assigned = allMatrixAssignments(valid);
        assertThat(assigned).allMatch(a -> "SINH-S".equals(a.scopeId()));
        assertThat(assigned).extracting(TopicAssignment::quotaId)
                .containsExactlyInAnyOrder("row-thuc-vat/" + TH, "row-dong-vat/" + TH);
    }

    @Test
    void contentionXYValidForAllPermutationsOfCellsAndCandidates() {
        TopicCell cellA = new TopicCell("row-a", Set.of("NODE_X", "NODE_Y"), G10, NB, 1);
        TopicCell cellB = new TopicCell("row-b", Set.of("NODE_X"), G10, NB, 1);
        PathCandidate x = singleOwn("X", G10, NB, "NODE_X");
        PathCandidate y = singleOwn("Y", G10, NB, "NODE_Y");
        PathCandidate z = singleOwn("Z", G10, NB, "NODE_Z");

        List<SolveMode> modes = List.of(SolveMode.check(), SolveMode.generate(1L), SolveMode.generate(42L));
        for (List<TopicCell> cellPerm : permutations(List.of(cellA, cellB))) {
            SectionOnPath sec = sectionWithMatrix("SINH", 2, cellPerm, GroupQuota.single("g", 2));
            for (List<PathCandidate> candPerm : permutations(List.of(x, y, z))) {
                for (SolveMode mode : modes) {
                    PathResult result = solver.solvePath(path(sec), source(candPerm), mode);
                    assertThat(result.status())
                            .as("cells=%s cands=%s mode=%s", cellPerm, candPerm, mode)
                            .isEqualTo(SolveStatus.VALID);
                    List<QuestionPick> picks = result.witness().getFirst().groups().getFirst().picks();
                    assertThat(picks).extracting(QuestionPick::questionId).containsExactlyInAnyOrder("X", "Y");
                    for (QuestionPick pick : picks) {
                        List<TopicAssignment> ma = matrixAssignments(pick);
                        assertThat(ma).hasSize(1);
                        String expectedQuota = "X".equals(pick.questionId()) ? "row-b/" + NB : "row-a/" + NB;
                        assertThat(ma.getFirst().quotaId()).isEqualTo(expectedQuota);
                        assertThat(ma.getFirst().scopeId()).isEqualTo("SINH-S");
                    }
                }
            }
        }
    }

    @Test
    void differentOwnGradeDoesNotCount() {
        TopicCell cell = new TopicCell("row-11", Set.of("SINH11-12819"), G11, TH, 1);
        SectionOnPath sec = sectionWithMatrix("SINH", 1, List.of(cell), GroupQuota.single("g", 1));

        PathCandidate wrongOwnGrade = new PathCandidate("q-wrong", 1, null, null,
                List.of(unitWithOwn(null, G11, TH, G10, TH, "SINH11-12819")));
        PathResult invalid = solver.solvePath(path(sec), source(List.of(wrongOwnGrade)), SolveMode.check());

        assertThat(invalid.status()).isEqualTo(SolveStatus.INVALID);
        assertThat(invalid.failingQuota()).isEqualTo(new QuotaRef("SINH", "SINH-S", "TOPIC_CELL", "row-11/" + TH));

        PathCandidate rightOwnGrade = singleOwn("q-right", G11, TH, "SINH11-12819");
        PathResult valid = solver.solvePath(path(sec), source(List.of(rightOwnGrade)), SolveMode.check());
        assertThat(valid.status()).isEqualTo(SolveStatus.VALID);
    }

    @Test
    void setChildMissingOwnGradeOrDifficultyDoesNotCountDespiteInheritedMatch() {
        TopicCell cell = new TopicCell("row-10", Set.of("LY10-01"), G10, NB, 1);
        SectionOnPath sec = sectionWithMatrix("LY", 2, List.of(cell), GroupQuota.set("sets", 1, 2, null));
        CountingUnit filler = unitWithOwn("c1", G10, NB, G10, NB, "OTHER");

        List<CountingUnit> missingOwnUnits = List.of(
                unitWithOwn("c0", G10, NB, null, NB, "LY10-01"),
                unitWithOwn("c0", G10, NB, G10, null, "LY10-01"),
                unitWithOwn("c0", G10, NB, null, null, "LY10-01"));

        for (CountingUnit badChild : missingOwnUnits) {
            PathCandidate cand = set("set-bad", badChild, filler);
            PathResult invalid = solver.solvePath(path(sec), source(List.of(cand)), SolveMode.check());
            assertThat(invalid.status()).isEqualTo(SolveStatus.INVALID);
            assertThat(invalid.failingQuota()).isEqualTo(new QuotaRef("LY", "LY-S", "TOPIC_CELL", "row-10/" + NB));
        }

        PathCandidate goodSet = set("set-good",
                unitWithOwn("c0", G10, NB, G10, NB, "LY10-01"),
                filler);
        PathResult valid = solver.solvePath(path(sec), source(List.of(goodSet)), SolveMode.check());
        assertThat(valid.status()).isEqualTo(SolveStatus.VALID);
        List<TopicAssignment> assigned = allMatrixAssignments(valid);
        assertThat(assigned).containsExactly(new TopicAssignment("TOPIC_MATRIX", "LY-S", "row-10/" + NB, 0));
    }

    @Test
    void zeroMinCellNeitherRequiresNorForbidsQuestions() {
        TopicCell zeroCell = new TopicCell("row-zero", Set.of("NODE_Z"), G10, NB, 0);
        SectionOnPath sec = sectionWithMatrix("SINH", 2, List.of(zeroCell), GroupQuota.single("g", 2));

        List<PathCandidate> withoutNode = List.of(
                singleOwn("a0", G10, NB, "OTHER_1"),
                singleOwn("a1", G10, NB, "OTHER_2"));
        PathResult resWithout = solver.solvePath(path(sec), source(withoutNode), SolveMode.check());
        assertThat(resWithout.status()).isEqualTo(SolveStatus.VALID);
        assertThat(allMatrixAssignments(resWithout)).isEmpty();

        List<PathCandidate> withNode = List.of(
                singleOwn("z0", G10, NB, "NODE_Z"),
                singleOwn("z1", G10, NB, "NODE_Z"));
        PathResult resWith = solver.solvePath(path(sec), source(withNode), SolveMode.check());
        assertThat(resWith.status()).isEqualTo(SolveStatus.VALID);
        assertThat(allMatrixAssignments(resWith))
                .noneMatch(a -> ("row-zero/" + NB).equals(a.quotaId()));
    }

    @Test
    void shortageInOneCellAmongManyReportsExactMissingCell() {
        List<TopicCell> cells = List.of(
                new TopicCell("row-1", Set.of("N1"), G10, NB, 1),
                new TopicCell("row-2", Set.of("N2"), G11, TH, 2),
                new TopicCell("row-3", Set.of("N3"), G12, VD, 1));
        SectionOnPath sec = sectionWithMatrix("HOA", 4, cells, GroupQuota.single("g", 4));

        List<PathCandidate> pool = List.of(
                singleOwn("n1a", G10, NB, "N1"),
                singleOwn("n1b", G10, NB, "N1"),
                singleOwn("n2only", G11, TH, "N2"),
                singleOwn("n3a", G12, VD, "N3"),
                singleOwn("n3b", G12, VD, "N3"));

        PathResult result = solver.solvePath(path(sec), source(pool), SolveMode.check());

        assertThat(result.status()).isEqualTo(SolveStatus.INVALID);
        assertThat(result.failingQuota()).isEqualTo(new QuotaRef("HOA", "HOA-S", "TOPIC_CELL", "row-2/" + TH));
    }

    @Test
    void topicMatrixCountsSetChildrenSeparately() {
        List<TopicCell> twoDifferentCells = List.of(
                new TopicCell("cell-a", Set.of("NODE_A"), G10, NB, 1),
                new TopicCell("cell-b", Set.of("NODE_B"), G11, TH, 1));
        SectionOnPath secValid = sectionWithMatrix("HOA", 2, twoDifferentCells, GroupQuota.set("sets", 1, 2, null));
        PathCandidate mixedSet = set("s1",
                unitWithOwn("s1:0", G10, NB, G10, NB, "NODE_A"),
                unitWithOwn("s1:1", G11, TH, G11, TH, "NODE_B"));

        PathResult valid = solver.solvePath(path(secValid), source(List.of(mixedSet)), SolveMode.check());
        assertThat(valid.status()).isEqualTo(SolveStatus.VALID);
        assertThat(allMatrixAssignments(valid)).containsExactlyInAnyOrder(
                new TopicAssignment("TOPIC_MATRIX", "HOA-S", "cell-a/" + NB, 0),
                new TopicAssignment("TOPIC_MATRIX", "HOA-S", "cell-b/" + TH, 1));

        List<TopicCell> twoSameCells = List.of(
                new TopicCell("cell-1", Set.of("NODE_A"), G10, NB, 1),
                new TopicCell("cell-2", Set.of("NODE_A"), G10, NB, 1));
        SectionOnPath secInvalid = sectionWithMatrix("HOA", 2, twoSameCells, GroupQuota.set("sets", 1, 2, null));
        PathResult invalid = solver.solvePath(path(secInvalid), source(List.of(mixedSet)), SolveMode.check());
        assertThat(invalid.status()).isEqualTo(SolveStatus.INVALID);
    }

    @Test
    void topicMatrixCoexistsWithLegacyTopicQuotasAndTopicCaps() {
        TopicQuota legacyQuota = new TopicQuota("legacy-q", List.of("NODE_SHARED"), 1, List.of(), List.of(), List.of());
        TopicCell matrixCell = new TopicCell("mat-row", Set.of("NODE_SHARED"), G10, NB, 1);
        SectionOnPath sharedSec = sectionWithQuotas("SINH", 1,
                List.of(legacyQuota), List.of(), List.of(matrixCell), GroupQuota.single("g", 1));

        PathCandidate sharedCand = singleOwn("q-shared", G10, NB, "NODE_SHARED");
        PathResult coexisting = solver.solvePath(path(sharedSec), source(List.of(sharedCand)), SolveMode.check());

        assertThat(coexisting.status()).isEqualTo(SolveStatus.VALID);
        QuestionPick pick = coexisting.witness().getFirst().groups().getFirst().picks().getFirst();
        assertThat(pick.topicAssignments()).containsExactlyInAnyOrder(
                new TopicAssignment("SECTION", "SINH-S", "legacy-q", 0),
                new TopicAssignment("TOPIC_MATRIX", "SINH-S", "mat-row/" + NB, 0));

        SectionOnPath legacyMissingSec = sectionWithQuotas("SINH", 1,
                List.of(new TopicQuota("legacy-other", List.of("NODE_OTHER"), 1, List.of(), List.of(), List.of())),
                List.of(), List.of(matrixCell), GroupQuota.single("g", 1));
        assertThat(solver.solvePath(path(legacyMissingSec), source(List.of(sharedCand)), SolveMode.check()).status())
                .isEqualTo(SolveStatus.INVALID);

        SectionOnPath matrixMissingSec = sectionWithQuotas("SINH", 1,
                List.of(legacyQuota), List.of(),
                List.of(new TopicCell("mat-other", Set.of("NODE_OTHER"), G10, NB, 1)),
                GroupQuota.single("g", 1));
        assertThat(solver.solvePath(path(matrixMissingSec), source(List.of(sharedCand)), SolveMode.check()).status())
                .isEqualTo(SolveStatus.INVALID);

        TopicCell needTwo = new TopicCell("row-x", Set.of("NODE_X"), G10, NB, 2);
        List<PathCandidate> twoX = List.of(
                singleOwn("x0", G10, NB, "NODE_X"),
                singleOwn("x1", G10, NB, "NODE_X"));

        SectionOnPath cappedTooTight = sectionWithQuotas("SINH", 2,
                List.of(), List.of(new TopicCap("cap-x", null, List.of("NODE_X"), 1)),
                List.of(needTwo), GroupQuota.single("g", 2));
        assertThat(solver.solvePath(path(cappedTooTight), source(twoX), SolveMode.check()).status())
                .isEqualTo(SolveStatus.INVALID);

        SectionOnPath capAllowsTwo = sectionWithQuotas("SINH", 2,
                List.of(), List.of(new TopicCap("cap-x", null, List.of("NODE_X"), 2)),
                List.of(needTwo), GroupQuota.single("g", 2));
        assertThat(solver.solvePath(path(capAllowsTwo), source(twoX), SolveMode.check()).status())
                .isEqualTo(SolveStatus.VALID);
    }

    @Test
    void jointFailureOfTwoLaterCellsNeverBlamesASatisfiedEarlierCell() {
        List<TopicCell> cells = List.of(
                new TopicCell("row-0", Set.of("n0"), "G10", "NB", 1),
                new TopicCell("row-1", Set.of("n1"), "G10", "NB", 1),
                new TopicCell("row-2", Set.of("n2"), "G10", "NB", 1));
        SubjectQuota quota = new SubjectQuota(null, new MatrixQuota.Separate(
                List.of(new DimensionQuota("G10", 1), new DimensionQuota("G11", 1)),
                List.of(new DimensionQuota("NB", 2)), QuotaUnit.COUNT),
                List.of(), List.of(), List.of(), false, cells);
        SectionOnPath section = new SectionOnPath("HOA", "HOA-S", 2, quota,
                List.of(GroupQuota.single("ga", 1), GroupQuota.single("gb", 1)));
        java.util.Map<String, List<PathCandidate>> pools = java.util.Map.of(
                "ga", List.of(ownUnit("q0", "G10", "n0")),
                "gb", List.of(ownUnit("qOther", "G11", "nOther"), ownUnit("q1", "G10", "n1"), ownUnit("q2", "G10", "n2")));

        PathResult result = new PaperSolver().solvePath(path(section), g -> pools.get(g.groupId()), SolveMode.check());

        assertThat(result.status()).isEqualTo(SolveStatus.INVALID);
        assertThat(result.failingQuota()).isEqualTo(new QuotaRef("HOA", "HOA-S", "TOPIC_CELL", "row-1/NB"));
    }

    private static PathCandidate ownUnit(String id, String grade, String node) {
        return new PathCandidate(id, 1, null, null, List.of(new CountingUnit(null, "SINGLE_CHOICE", grade, "NB",
                List.of(node), List.of(), null, null, null, grade, "NB")));
    }
}
