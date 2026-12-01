package vn.unicom.thi360.exam.tsa;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.exam.application.SolverInputBuilder;
import vn.unicom.thi360.exam.domain.BlockMatrix;
import vn.unicom.thi360.exam.domain.CountRange;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;
import vn.unicom.thi360.exam.domain.KnowledgeScope;
import vn.unicom.thi360.exam.domain.MapidMode;
import vn.unicom.thi360.exam.domain.MapidRule;
import vn.unicom.thi360.exam.domain.MapidRuleType;
import vn.unicom.thi360.exam.domain.MatrixDimensionValue;
import vn.unicom.thi360.exam.domain.MatrixMode;
import vn.unicom.thi360.exam.domain.MatrixUnit;
import vn.unicom.thi360.exam.domain.QuestionBlock;
import vn.unicom.thi360.exam.domain.QuotaEnforcement;
import vn.unicom.thi360.exam.domain.TopicMatrixRow;
import vn.unicom.thi360.exam.domain.solver.PaperSolver;
import vn.unicom.thi360.exam.domain.solver.SolveMode;
import vn.unicom.thi360.exam.domain.solver.SolveStatus;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort.Candidate;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort.ChildCondition;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort.Filter;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort.Unit;
import vn.unicom.thi360.questionbank.spi.QuestionType;

@Transactional
class TsaOwnAttributeIT extends AbstractIntegrationTest {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private EntityManager entityManager;
    @Autowired private SolverInputBuilder builder;
    @Autowired private QuestionSourcePort source;

    private TsaSourceFixture fixture;

    @BeforeEach
    void setUp() {
        fixture = new TsaSourceFixture(jdbc, mapper, "TsaOwnAttributeIT");
    }

    @Test
    void childDifficultyConditionAndUnitOwnFieldsReadOwnValuesAcrossAllQueries() {
        UUID vanNode = fixture.knowledgeRoot("VAN_AC10", "Đọc hiểu AC-10");
        var setInheritOnly = insertSingleChildSet(vanNode, "G10", "NB", null, null);
        var setChildOverridesParent = insertSingleChildSet(vanNode, "G11", "TH", "G10", "NB");
        var setBothMatch = insertSingleChildSet(vanNode, "G10", "NB", "G10", "NB");
        var setChildDiffers = insertSingleChildSet(vanNode, "G10", "NB", "G12", "TH");

        UUID vanSubjectId = fixture.subjectId("VAN");
        Filter baseFilter = vanSetFilter(vanSubjectId, vanNode, List.of());

        Map<UUID, Unit> unitBySetId = new LinkedHashMap<>();
        for (Candidate candidate : source.findCandidates(baseFilter, 50)) {
            unitBySetId.put(candidate.questionId(), candidate.units().getFirst());
        }

        assertUnitFields(unitBySetId.get(setInheritOnly.id()), "G10", "NB", null, null);
        assertUnitFields(unitBySetId.get(setChildOverridesParent.id()), "G10", "NB", "G10", "NB");
        assertUnitFields(unitBySetId.get(setBothMatch.id()), "G10", "NB", "G10", "NB");
        assertUnitFields(unitBySetId.get(setChildDiffers.id()), "G12", "TH", "G12", "TH");

        Filter pos1DifficultyNbFilter = vanSetFilter(vanSubjectId, vanNode,
                List.of(new ChildCondition(1, 1, List.of(), null, null, "NB")));
        Set<UUID> allSetIds = Set.of(
                setInheritOnly.id(), setChildOverridesParent.id(), setBothMatch.id(), setChildDiffers.id());
        Set<UUID> expected = Set.of(setChildOverridesParent.id(), setBothMatch.id());

        List<UUID> foundIds = source.findCandidates(pos1DifficultyNbFilter, 50).stream()
                .map(Candidate::questionId)
                .toList();
        assertThat(foundIds).containsExactlyInAnyOrderElementsOf(expected);
        assertThat(source.matching(pos1DifficultyNbFilter, allSetIds))
                .containsExactlyInAnyOrderElementsOf(expected);
        assertThat(source.countUnion(List.of(pos1DifficultyNbFilter)).total()).isEqualTo(2);
    }

    @Test
    void topicMatrixSolverUsesOwnGradeAndDifficultyNotInheritedFromSetRoot() {
        UUID sinhRoot = fixture.knowledgeRoot("SINH_AC84", "Sinh học AC-84");
        UUID sinh11 = fixture.knowledgeChild(sinhRoot, "SINH11_AC84", "Chuyên đề lớp 11");

        // Filler 4-child set outside sinh11 so a 2-set solution always pairs with the variant under test
        fixture.set("SINH").grade("G10").level("NB").knowledge(sinhRoot)
                .addChild(c -> c.type(QuestionType.SINGLE_CHOICE).options(4).grade("G10").level("NB").knowledge(sinhRoot))
                .addChild(c -> c.type(QuestionType.SINGLE_CHOICE).options(4).grade("G10").level("NB").knowledge(sinhRoot))
                .addChild(c -> c.type(QuestionType.SINGLE_CHOICE).options(4).grade("G10").level("NB").knowledge(sinhRoot))
                .addChild(c -> c.type(QuestionType.SINGLE_CHOICE).options(4).grade("G10").level("NB").knowledge(sinhRoot))
                .insert();

        QuestionBlock setBlock = new QuestionBlock(
                "sinh-set", "Sinh chùm", QuestionType.QUESTION_SET, 8, null, null,
                null, null, null, null, null, BigDecimal.ONE, null, null, null, null, null,
                null, null, null, null, null, null, null, new CountRange(2, 2), new CountRange(4, 4), null, null);
        TopicMatrixRow topicRow = new TopicMatrixRow(
                "row-sinh11", "Chuyên đề 11", "G11", List.of(sinh11), List.of(),
                List.of(new TopicMatrixRow.Cell("TH", 2)), QuotaEnforcement.REQUIRED);
        ExamSection section = new ExamSection(
                "tsa-sinh", "SINH", 8, null, null, null, null, List.of(setBlock), List.of(), null,
                MapidMode.MATRIX,
                List.of(new MapidRule("src-sinh", MapidRuleType.SOURCE, null, List.of(sinhRoot), null, null, null)),
                null, null, List.of(topicRow));
        ExamStructureDocument doc = new ExamStructureDocument(
                List.of(TsaStructureFixtures.partOf("p-sinh", 1, "Sinh học", 20, section)));
        UUID tsaKindId = fixture.kindId("TSA");

        // (1) Root G11/TH, children null/null -> must NOT inherit from set root
        assertThat(solveVariant(tsaKindId, doc, sinh11, "G11", "TH",
                List.of(new ChildAttr(null, null), new ChildAttr(null, null),
                        new ChildAttr(null, null), new ChildAttr(null, null))))
                .as("câu con thiếu lớp/độ khó riêng không được thừa kế từ ngữ liệu cho ma trận chuyên đề TSA")
                .isEqualTo(SolveStatus.INVALID);

        // (2) Root G11/TH, children G12/TH -> grade G12 does not match row G11
        assertThat(solveVariant(tsaKindId, doc, sinh11, "G11", "TH",
                List.of(new ChildAttr("G12", "TH"), new ChildAttr("G12", "TH"),
                        new ChildAttr("G10", "NB"), new ChildAttr("G10", "NB"))))
                .isEqualTo(SolveStatus.INVALID);

        // (3) Root G10/NB, 2 children G11/TH -> children's own attributes satisfy row even when parent differs
        assertThat(solveVariant(tsaKindId, doc, sinh11, "G10", "NB",
                List.of(new ChildAttr("G11", "TH"), new ChildAttr("G11", "TH"),
                        new ChildAttr("G10", "NB"), new ChildAttr("G10", "NB"))))
                .isEqualTo(SolveStatus.VALID);

        // (4) Root G11/TH, 2 children G11/TH -> valid
        assertThat(solveVariant(tsaKindId, doc, sinh11, "G11", "TH",
                List.of(new ChildAttr("G11", "TH"), new ChildAttr("G11", "TH"),
                        new ChildAttr("G10", "NB"), new ChildAttr("G10", "NB"))))
                .isEqualTo(SolveStatus.VALID);
    }

    @Test
    void legacyNineKindsMatrixStillInheritsSetRootGradeAndDifficulty() {
        UUID hsaKindId = fixture.kindId("HSA");
        UUID vanNode = fixture.knowledgeRoot("HSA_VAN_AC10", "Ngữ văn HSA AC-10");

        fixture.set("VAN").grade("G11").level("TH").knowledge(vanNode)
                .addChild(c -> c.type(QuestionType.SINGLE_CHOICE).options(4).grade(null).level(null).knowledge(vanNode))
                .addChild(c -> c.type(QuestionType.SINGLE_CHOICE).options(4).grade(null).level(null).knowledge(vanNode))
                .insert();
        entityManager.clear();

        QuestionBlock block = new QuestionBlock(
                "hsa-van-set", "Đọc hiểu HSA", QuestionType.QUESTION_SET, 2, 1, 2, null,
                new BlockMatrix(
                        MatrixMode.SEPARATE, MatrixUnit.COUNT, List.of(),
                        List.of(new MatrixDimensionValue("G11", BigDecimal.valueOf(2))),
                        List.of(new MatrixDimensionValue("TH", BigDecimal.valueOf(2))),
                        List.of()),
                QuestionType.SINGLE_CHOICE, null, null, BigDecimal.ONE, null, null, null, null, null,
                null, null, null, null, null, null);
        ExamSection section = new ExamSection(
                "s-hsa-van", "VAN", 2, new KnowledgeScope(List.of(vanNode), List.of()),
                null, null, null, List.of(block), List.of());
        ExamStructureDocument doc = new ExamStructureDocument(
                List.of(TsaStructureFixtures.partOf("p-hsa-van", 1, "Ngữ văn HSA", 30, section)));

        var input = builder.build(hsaKindId, doc);
        assertThat(new PaperSolver().solveAll(input.parts(), input.candidates(), SolveMode.check()).status())
                .isEqualTo(SolveStatus.VALID);
    }

    private SolveStatus solveVariant(UUID tsaKindId, ExamStructureDocument doc, UUID node,
            String parentGrade, String parentLevel, List<ChildAttr> children) {
        TsaSourceFixture.SetBuilder set = fixture.set("SINH").grade(parentGrade).level(parentLevel).knowledge(node);
        for (ChildAttr attr : children) {
            set.addChild(c -> c.type(QuestionType.SINGLE_CHOICE).options(4)
                    .grade(attr.grade()).level(attr.level()).knowledge(node));
        }
        var inserted = set.insert();
        entityManager.clear();
        try {
            var input = builder.build(tsaKindId, doc);
            return new PaperSolver().solveAll(input.parts(), input.candidates(), SolveMode.check()).status();
        } finally {
            fixture.retireQuestions(List.of(inserted.id()));
            entityManager.clear();
        }
    }

    private TsaSourceFixture.InsertedSet insertSingleChildSet(UUID node,
            String parentGrade, String parentLevel, String childGrade, String childLevel) {
        return fixture.set("VAN").grade(parentGrade).level(parentLevel).knowledge(node)
                .addChild(c -> c.type(QuestionType.SINGLE_CHOICE).options(4)
                        .grade(childGrade).level(childLevel).knowledge(node))
                .insert();
    }

    private static Filter vanSetFilter(UUID subjectId, UUID node, List<ChildCondition> childConditions) {
        return new Filter(
                subjectId, List.of(List.of(node)), List.of(), QuestionType.QUESTION_SET, null, null,
                List.of(), List.of(), BigDecimal.ONE, null, List.of(), childConditions,
                List.of(), List.of(), List.of(), null, List.of(),
                QuestionSourcePort.AudioRequirement.ANY, List.of(), null, List.of(), null, null);
    }

    private static void assertUnitFields(Unit unit, String grade, String diff, String ownGrade, String ownDiff) {
        assertThat(unit).isNotNull();
        assertThat(unit.gradeCode()).isEqualTo(grade);
        assertThat(unit.difficultyCode()).isEqualTo(diff);
        assertThat(unit.ownGradeCode()).isEqualTo(ownGrade);
        assertThat(unit.ownDifficultyCode()).isEqualTo(ownDiff);
    }

    private record ChildAttr(String grade, String level) {}
}
