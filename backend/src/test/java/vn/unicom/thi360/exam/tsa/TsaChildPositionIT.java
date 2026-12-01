package vn.unicom.thi360.exam.tsa;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.exam.application.SolverInputBuilder;
import vn.unicom.thi360.exam.domain.ChildCondition;
import vn.unicom.thi360.exam.domain.ExamPart;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;
import vn.unicom.thi360.exam.domain.MapidMode;
import vn.unicom.thi360.exam.domain.MapidRule;
import vn.unicom.thi360.exam.domain.MapidRuleType;
import vn.unicom.thi360.exam.domain.QuestionBlock;
import vn.unicom.thi360.exam.domain.solver.GroupQuota;
import vn.unicom.thi360.exam.domain.solver.PathCandidate;
import vn.unicom.thi360.exam.domain.solver.SolvePart;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort.RejectionDimension;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort.SetRejection;
import vn.unicom.thi360.questionbank.spi.QuestionType;

@Transactional
class TsaChildPositionIT extends AbstractIntegrationTest {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private EntityManager entityManager;
    @Autowired private SolverInputBuilder builder;
    @Autowired private QuestionSourcePort source;

    private TsaSourceFixture fixture;

    @BeforeEach
    void setUp() {
        fixture = new TsaSourceFixture(jdbc, mapper, "TsaChildPositionIT");
    }

    @Test
    void readingSetRejectedWhenPositionTwoDifficultyMismatchesThenAcceptedWhenFixed() {
        UUID vanNode = fixture.knowledgeRoot("VAN_AC18", "Đọc hiểu AC-18");
        var set = insertReadingSet(vanNode, vanNode, "TH", QuestionType.MATCHING, null);

        ExamSection section = TsaStructureFixtures.readingSection("tsa-van", 10, MapidMode.MATRIX,
                List.of(new MapidRule("src-van", MapidRuleType.SOURCE, null, List.of(vanNode), null, null, null)),
                List.of(TsaStructureFixtures.readingSetBlock("tsa-van-set", "Đọc hiểu", 1, 10)));
        ExamStructureDocument doc = new ExamStructureDocument(
                List.of(TsaStructureFixtures.partOf("p-van", 1, "Tư duy Đọc hiểu", 30, section)));
        UUID tsaKindId = fixture.kindId("TSA");

        assertThat(candidateIds(builder.build(tsaKindId, doc)))
                .as("chùm có câu vị trí 2 mức TH phải bị loại khi vị trí 2 đòi NB")
                .doesNotContain(set.id());

        fixture.updateQuestionLevelAndReady(set.childIds().get(1), "NB");
        entityManager.clear();

        assertThat(candidateIds(builder.build(tsaKindId, doc)))
                .as("sau khi đổi câu vị trí 2 sang NB và READY thì chùm phải được chọn")
                .contains(set.id());
    }

    @Test
    void readingSetSourceRuleRequiresEveryChildUnderSameSourceNodeAndAllowsExtraOutsideCode() {
        UUID vanRoot = fixture.knowledgeRoot("VAN12-13282_AC80", "ĐGTD Bách Khoa");
        UUID vanSci = fixture.knowledgeChild(vanRoot, "VAN12-13283_AC80", "Văn bản khoa học – kỹ thuật");
        UUID vanLit = fixture.knowledgeChild(vanRoot, "VAN12-13284_AC80", "Văn bản văn học – báo chí");
        UUID outsideNode = fixture.knowledgeRoot("VAN_OUTSIDE_AC80", "Ngoài nhánh");

        // Chỉ đặt điều kiện answerType để tách biệt kiểm chứng nguồn chùm (xanh trước trên khung 70267e1d).
        var p = insertReadingSet(vanSci, vanSci, "NB", QuestionType.MATCHING, null);
        var q = insertReadingSet(vanSci, null, "NB", QuestionType.MATCHING, null);
        var r = insertReadingSetWithOneChildMissingKnowledge(vanSci);

        ExamStructureDocument singleRootDoc = readingTypeOnlyDoc(List.of(vanRoot));
        UUID tsaKindId = fixture.kindId("TSA");

        assertThat(candidateIds(builder.build(tsaKindId, singleRootDoc)))
                .containsExactly(p.id())
                .doesNotContain(q.id(), r.id());

        var s = insertSplitSourceReadingSet(vanSci, vanLit);
        ExamStructureDocument twoNodesDoc = readingTypeOnlyDoc(List.of(vanSci, vanLit));

        assertThat(candidateIds(builder.build(tsaKindId, twoNodesDoc)))
                .containsExactly(p.id())
                .doesNotContain(q.id(), r.id(), s.id());

        for (UUID childId : q.childIds()) {
            fixture.addKnowledge(childId, vanSci, true);
        }
        assertThat(candidateIds(builder.build(tsaKindId, twoNodesDoc)))
                .containsExactlyInAnyOrder(p.id(), q.id())
                .doesNotContain(r.id(), s.id());

        fixture.addKnowledge(p.childIds().getFirst(), outsideNode, false);
        assertThat(candidateIds(builder.build(tsaKindId, twoNodesDoc)))
                .containsExactlyInAnyOrder(p.id(), q.id());
    }

    @Test
    void explainSetsReportsPositionTenAnswerTypeMismatchForSetCAndNeverNamesSkill() {
        UUID vanRoot = fixture.knowledgeRoot("VAN12-13282_AC17", "ĐGTD Bách Khoa");
        UUID vanNode = fixture.knowledgeChild(vanRoot, "VAN12-13283_AC17", "Văn bản khoa học – kỹ thuật");

        var setA = insertReadingSet(vanNode, vanNode, "NB", QuestionType.MATCHING,
                "<p>Tóm tắt đoạn văn theo yêu cầu</p>");
        var setB = insertReadingSet(vanNode, vanNode, "NB", QuestionType.MATCHING,
                "<p>Câu hỏi nội dung khác hẳn nhãn kỹ năng tóm tắt</p>");
        var setC = insertReadingSet(vanNode, vanNode, "NB", QuestionType.SINGLE_CHOICE,
                "<p>Chùm C vị trí 10 là Một lựa chọn</p>");

        List<QuestionSourcePort.ChildCondition> conditions = TsaStructureFixtures.readingChildConditions().stream()
                .map(c -> new QuestionSourcePort.ChildCondition(
                        c.from(), c.to(), c.nodeIds(), c.answerType(),
                        c.itemShape() == null ? null : new QuestionSourcePort.ItemShape(
                                c.itemShape().statements(), c.itemShape().leftItems(), c.itemShape().rightItems(),
                                c.itemShape().options(), c.itemShape().statementsIn(), c.itemShape().optionsIn()),
                        c.difficultyCode()))
                .toList();

        var unitRules = new QuestionSourcePort.UnitRules(
                List.of(QuestionType.SINGLE_CHOICE, QuestionType.TRUE_FALSE,
                        QuestionType.SHORT_ANSWER, QuestionType.MATCHING),
                List.of(4), List.of(3, 4));

        var filter = new QuestionSourcePort.Filter(
                fixture.subjectId("VAN"),
                List.of(List.of(vanNode)),
                List.of(),
                QuestionType.QUESTION_SET,
                null,
                null,
                List.of(),
                List.of(),
                BigDecimal.ONE,
                null,
                List.of(),
                conditions,
                List.of(),
                List.of(),
                List.of(),
                null,
                List.of(),
                QuestionSourcePort.AudioRequirement.ANY,
                List.of(),
                Boolean.TRUE,
                List.of(),
                null,
                unitRules);

        List<SetRejection> rejections = source.explainSets(filter, 50);

        assertThat(rejections).filteredOn(r -> r.code().equals(setC.code()))
                .containsExactly(new SetRejection(
                        setC.code(), 10, RejectionDimension.ANSWER_TYPE, "MATCHING", "SINGLE_CHOICE"));
        assertThat(rejections).filteredOn(r -> r.code().equals(setA.code())).isEmpty();
        assertThat(rejections).filteredOn(r -> r.code().equals(setB.code())).isEmpty();

        List<String> skillLabels = TsaStructureFixtures.readingChildConditions().stream()
                .map(ChildCondition::label)
                .toList();
        assertThat(rejections).allSatisfy(r -> {
            for (String label : skillLabels) {
                assertThat(r.expected()).doesNotContain(label);
                if (r.actual() != null) {
                    assertThat(r.actual()).doesNotContain(label);
                }
            }
        });
        assertThat(source.explainSets(filter, 0)).isEmpty();
    }

    private ExamStructureDocument readingTypeOnlyDoc(List<UUID> sourceNodes) {
        List<ChildCondition> typeOnlyConditions = TsaStructureFixtures.readingChildConditions().stream()
                .map(c -> new ChildCondition(c.from(), c.to(), List.of(), c.answerType(), null, null, null))
                .toList();
        QuestionBlock block = new QuestionBlock("tsa-van-set", "Đọc hiểu", QuestionType.QUESTION_SET, 10, 1, 10,
                null, null, null, null, null, BigDecimal.ONE, null, null, null, null, null,
                typeOnlyConditions, null, null, null, null, null, null, null, null, null, null);
        ExamSection section = TsaStructureFixtures.readingSection("tsa-van", 10, MapidMode.MATRIX,
                List.of(new MapidRule("src-van", MapidRuleType.SOURCE, null, sourceNodes, null, null, null)),
                List.of(block));
        return new ExamStructureDocument(
                List.of(TsaStructureFixtures.partOf("p-van", 1, "Tư duy Đọc hiểu", 30, section)));
    }

    private TsaSourceFixture.InsertedSet insertReadingSet(UUID rootKnowledge, UUID childKnowledge,
            String pos2Level, QuestionType pos10Type, String pos10Content) {
        TsaSourceFixture.SetBuilder set = fixture.set("VAN");
        if (rootKnowledge != null) {
            set.knowledge(rootKnowledge);
        }
        List<QuestionType> types = readingTenTypes(pos10Type);
        for (int i = 0; i < types.size(); i++) {
            int pos = i + 1;
            QuestionType type = types.get(i);
            String level = pos == 2 ? pos2Level : defaultReadingLevel(pos);
            set.addChild(c -> {
                c.type(type).level(level);
                if (childKnowledge != null) {
                    c.knowledge(childKnowledge);
                }
                if (pos == 10 && pos10Content != null) {
                    c.content(pos10Content);
                }
                configureReadingChildShape(c, type);
            });
        }
        return set.insert();
    }

    private TsaSourceFixture.InsertedSet insertReadingSetWithOneChildMissingKnowledge(UUID node) {
        TsaSourceFixture.SetBuilder set = fixture.set("VAN").knowledge(node);
        List<QuestionType> types = readingTenTypes(QuestionType.MATCHING);
        for (int i = 0; i < types.size(); i++) {
            int pos = i + 1;
            QuestionType type = types.get(i);
            set.addChild(c -> {
                c.type(type).level(defaultReadingLevel(pos));
                if (pos < 10) {
                    c.knowledge(node);
                }
                configureReadingChildShape(c, type);
            });
        }
        return set.insert();
    }

    private TsaSourceFixture.InsertedSet insertSplitSourceReadingSet(UUID firstFiveNode, UUID lastFiveNode) {
        TsaSourceFixture.SetBuilder set = fixture.set("VAN").knowledge(firstFiveNode);
        List<QuestionType> types = readingTenTypes(QuestionType.MATCHING);
        for (int i = 0; i < types.size(); i++) {
            int pos = i + 1;
            QuestionType type = types.get(i);
            set.addChild(c -> {
                c.type(type).level(defaultReadingLevel(pos))
                        .knowledge(pos <= 5 ? firstFiveNode : lastFiveNode);
                configureReadingChildShape(c, type);
            });
        }
        return set.insert();
    }

    private static List<QuestionType> readingTenTypes(QuestionType pos10Type) {
        List<QuestionType> list = new ArrayList<>(List.of(
                QuestionType.SINGLE_CHOICE,
                QuestionType.SINGLE_CHOICE,
                QuestionType.TRUE_FALSE,
                QuestionType.SINGLE_CHOICE,
                QuestionType.SINGLE_CHOICE,
                QuestionType.SINGLE_CHOICE,
                QuestionType.SINGLE_CHOICE,
                QuestionType.TRUE_FALSE,
                QuestionType.SINGLE_CHOICE));
        list.add(pos10Type);
        return list;
    }

    private static String defaultReadingLevel(int pos) {
        return switch (pos) {
            case 2, 4 -> "NB";
            case 6, 7, 8, 10 -> "VD";
            default -> "TH";
        };
    }

    private static void configureReadingChildShape(TsaSourceFixture.ChildBuilder c, QuestionType type) {
        if (type == QuestionType.SINGLE_CHOICE) {
            c.options(4);
        } else if (type == QuestionType.TRUE_FALSE) {
            c.statements(4);
        } else if (type == QuestionType.MATCHING) {
            c.matching(3, 3);
        }
    }


    @Test
    void explainSetsNamesEveryFailingDimensionWithCatalogCodesNeverInternalIds() {
        UUID wanted = fixture.knowledgeRoot("VAN_EXPLAIN_A", "Nguồn cần");
        UUID other = fixture.knowledgeRoot("VAN_EXPLAIN_B", "Nguồn khác");
        String wantedCode = jdbc.queryForObject("SELECT code FROM catalog.catalog_item WHERE id = ?", String.class, wanted);
        String otherCode = jdbc.queryForObject("SELECT code FROM catalog.catalog_item WHERE id = ?", String.class, other);
        var set = fixture.set("VAN").knowledge(wanted)
                .addChild(c -> c.type(QuestionType.SINGLE_CHOICE).options(3).level("TH").knowledge(other))
                .addChild(c -> c.type(QuestionType.TRUE_FALSE).statements(5).level("NB").knowledge(wanted))
                .addChild(c -> c.type(QuestionType.ESSAY).level("NB").knowledge(wanted))
                .addChild(c -> c.type(QuestionType.SINGLE_CHOICE).options(4).level("NB").points(BigDecimal.valueOf(2))
                        .knowledge(wanted))
                .addChild(c -> c.type(QuestionType.SINGLE_CHOICE).options(4).level("NB"))
                .insert();
        var conditions = List.of(
                new QuestionSourcePort.ChildCondition(1, 1, List.of(wanted), QuestionType.SINGLE_CHOICE,
                        new QuestionSourcePort.ItemShape(null, null, null, null, null, List.of(4)), "NB"),
                new QuestionSourcePort.ChildCondition(5, 5, List.of(wanted), null, null, null));
        var unitRules = new QuestionSourcePort.UnitRules(
                List.of(QuestionType.SINGLE_CHOICE, QuestionType.TRUE_FALSE, QuestionType.SHORT_ANSWER,
                        QuestionType.MATCHING), List.of(4), List.of(3, 4));
        var filter = new QuestionSourcePort.Filter(fixture.subjectId("VAN"), List.of(List.of(wanted)), List.of(),
                QuestionType.QUESTION_SET, null, null, List.of(), List.of(), BigDecimal.ONE, null, List.of(),
                conditions, List.of(), List.of(), List.of(), null, List.of(), QuestionSourcePort.AudioRequirement.ANY,
                List.of(), null, List.of(), null, unitRules);

        assertThat(source.explainSets(filter, 50)).filteredOn(r -> r.code().equals(set.code()))
                .containsExactlyInAnyOrder(
                        new SetRejection(set.code(), 1, RejectionDimension.DIFFICULTY, "NB", "TH"),
                        new SetRejection(set.code(), 1, RejectionDimension.KNOWLEDGE, wantedCode, otherCode),
                        new SetRejection(set.code(), 1, RejectionDimension.OPTIONS, "4", "3"),
                        new SetRejection(set.code(), 2, RejectionDimension.STATEMENTS, "3,4", "5"),
                        new SetRejection(set.code(), 3, RejectionDimension.UNIT_TYPE,
                                "SINGLE_CHOICE,TRUE_FALSE,SHORT_ANSWER,MATCHING", "ESSAY"),
                        new SetRejection(set.code(), 4, RejectionDimension.POINTS, "1", "2"),
                        new SetRejection(set.code(), 5, RejectionDimension.KNOWLEDGE, wantedCode, null));
    }

    private static List<UUID> candidateIds(SolverInputBuilder.SolverInput input) {
        GroupQuota group = ((SolvePart.Fixed) input.parts().getFirst()).sections().getFirst().groups().getFirst();
        return input.candidates().candidatesFor(group).stream()
                .map(PathCandidate::questionId)
                .map(UUID::fromString)
                .toList();
    }
}
