package vn.unicom.thi360.exam.tsa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.exam.application.ExamCheckScope;
import vn.unicom.thi360.exam.application.ExamCheckSnapshotReader;
import vn.unicom.thi360.exam.application.ExamChecker;
import vn.unicom.thi360.exam.api.ExamPreviewController.PreviewItem;
import vn.unicom.thi360.exam.api.ExamPreviewController.PreviewResult;
import vn.unicom.thi360.exam.api.ExamPreviewController.PreviewTarget;
import vn.unicom.thi360.exam.application.ExamPreviewService;
import vn.unicom.thi360.exam.domain.AnswerQuota;
import vn.unicom.thi360.exam.domain.AnswerQuotaOperator;
import vn.unicom.thi360.exam.domain.AnswerQuotas;
import vn.unicom.thi360.exam.domain.ExamPart;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.MapidMode;
import vn.unicom.thi360.exam.domain.MapidRule;
import vn.unicom.thi360.exam.domain.MapidRuleType;
import vn.unicom.thi360.exam.domain.MatrixUnit;
import vn.unicom.thi360.exam.domain.QuestionBlock;
import vn.unicom.thi360.exam.domain.SectionLayout;
import vn.unicom.thi360.exam.spi.PaperGenerationException;
import vn.unicom.thi360.exam.spi.PaperSolverPort;
import vn.unicom.thi360.exam.spi.PaperSolverPort.GeneratedPaper;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.questionbank.spi.AnswerFormat;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort;
import vn.unicom.thi360.questionbank.spi.QuestionType;

@Transactional
class TsaSourceFilterIT extends AbstractIntegrationTest {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private EntityManager entityManager;
    @Autowired private ExamChecker checker;
    @Autowired private ExamCheckSnapshotReader snapshots;
    @Autowired private ExamPreviewService previewService;
    @Autowired private PaperSolverPort paperPort;
    @Autowired private QuestionSourcePort source;

    private TsaSourceFixture fixture;

    @BeforeEach
    void setUp() {
        fixture = new TsaSourceFixture(jdbc, mapper, "TsaSourceFilterIT");
    }

    @Test
    void readingSetPositionAcceptsOnlyThreeOrFourStatementsAcrossAllThreePaths() throws Exception {
        UUID vanNode = fixture.knowledgeRoot("VAN_AC82", "Đọc hiểu AC-82");
        var set2 = insertReadingSetWithPos3Statements(vanNode, 2);
        var set3 = insertReadingSetWithPos3Statements(vanNode, 3);
        var set4 = insertReadingSetWithPos3Statements(vanNode, 4);
        var set5 = insertReadingSetWithPos3Statements(vanNode, 5);

        ExamSection section = TsaStructureFixtures.readingSection("tsa-van", 20, MapidMode.MATRIX,
                List.of(new MapidRule("src-van", MapidRuleType.SOURCE, null, List.of(vanNode), null, null, null)),
                List.of(TsaStructureFixtures.readingSetBlock("tsa-van-set", "Đọc hiểu", 2, 10)));
        List<ExamPart> parts = List.of(TsaStructureFixtures.partOf("p-van", 1, "Tư duy Đọc hiểu", 30, section));

        UUID examId = TsaStructureFixtures.insertSubjectExam(jdbc, "VAN", 30, new BigDecimal("20"));
        long rev = structureRevision(examId);
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId, rev, parts)
                .andExpect(status().isOk());
        entityManager.clear();
        fixture.insertPublishedVersionFromWorkingCopy(examId, 1);

        Set<UUID> expected = Set.of(set3.id(), set4.id());

        var evaluation = checker.check(snapshots.read(examId), Instant.now().plusSeconds(30),
                Duration.ofSeconds(30), ExamCheckScope.from(null, null, null));
        assertThat(unitProofStatus(evaluation)).isEqualTo("VALID");
        assertThat(pickedIdsFromEvaluation(evaluation)).containsExactlyInAnyOrderElementsOf(expected);
        JsonNode checkResponse = postCheck(examId);
        assertThat(checkResponse.path("paths").get(0).path("result").asText()).isEqualTo("VALID");

        for (long seed : List.of(11L, 22L)) {
            PreviewResult preview = previewService.generate(examId, new ExamPreviewService.Command(
                    "default", seed, null, null, new PreviewTarget("EXAM", null, null, null, null), null, null));
            assertThat(preview.status()).isEqualTo("GENERATED");
            assertThat(pickedIdsFromPreview(preview)).containsExactlyInAnyOrderElementsOf(expected);

            GeneratedPaper paper = paperPort.generate(examId, 1, List.of("p-van"), List.of(), seed, Set.of());
            assertThat(pickedIdsFromPaper(paper)).containsExactlyInAnyOrderElementsOf(expected);
        }

        fixture.retireQuestions(expected);
        entityManager.clear();

        assertThat(postCheck(examId).path("paths").get(0).path("result").asText()).isEqualTo("INVALID");
        PreviewResult failedPreview = previewService.generate(examId, new ExamPreviewService.Command(
                "default", 11L, null, null, new PreviewTarget("EXAM", null, null, null, null), null, null));
        assertThat(failedPreview.status()).isEqualTo("FAILED");
        assertThatThrownBy(() -> paperPort.generate(examId, 1, List.of("p-van"), List.of(), 11L, Set.of()))
                .isInstanceOf(PaperGenerationException.class);
    }

    @Test
    void scienceMixedSetRejectsForbiddenChildTypeAndInvalidShapesAcrossAllThreePaths() throws Exception {
        UUID hoaNode = fixture.knowledgeRoot("HOA_AC94", "Hóa học AC-94");
        var validA = fixture.set("HOA").knowledge(hoaNode)
                .addChild(c -> c.type(QuestionType.SINGLE_CHOICE).options(4).knowledge(hoaNode))
                .addChild(c -> c.type(QuestionType.TRUE_FALSE).statements(4).knowledge(hoaNode))
                .addChild(c -> c.type(QuestionType.SHORT_ANSWER).answerFormat(AnswerFormat.DECIMAL).knowledge(hoaNode))
                .addChild(c -> c.type(QuestionType.MATCHING).matching(3, 3).knowledge(hoaNode))
                .insert();
        var validB = fixture.set("HOA").knowledge(hoaNode)
                .addChild(c -> c.type(QuestionType.SINGLE_CHOICE).options(4).knowledge(hoaNode))
                .addChild(c -> c.type(QuestionType.TRUE_FALSE).statements(3).knowledge(hoaNode))
                .addChild(c -> c.type(QuestionType.SHORT_ANSWER).answerFormat(AnswerFormat.INTEGER).knowledge(hoaNode))
                .addChild(c -> c.type(QuestionType.MATCHING).matching(3, 3).knowledge(hoaNode))
                .insert();
        fixture.set("HOA").knowledge(hoaNode)
                .addChild(c -> c.type(QuestionType.ESSAY).knowledge(hoaNode))
                .addChild(c -> c.type(QuestionType.SINGLE_CHOICE).options(4).knowledge(hoaNode))
                .addChild(c -> c.type(QuestionType.SHORT_ANSWER).answerFormat(AnswerFormat.DECIMAL).knowledge(hoaNode))
                .addChild(c -> c.type(QuestionType.MATCHING).matching(3, 3).knowledge(hoaNode))
                .insert();
        fixture.set("HOA").knowledge(hoaNode)
                .addChild(c -> c.type(QuestionType.SINGLE_CHOICE).options(3).knowledge(hoaNode))
                .addChild(c -> c.type(QuestionType.TRUE_FALSE).statements(4).knowledge(hoaNode))
                .addChild(c -> c.type(QuestionType.SHORT_ANSWER).answerFormat(AnswerFormat.DECIMAL).knowledge(hoaNode))
                .addChild(c -> c.type(QuestionType.MATCHING).matching(3, 3).knowledge(hoaNode))
                .insert();
        fixture.set("HOA").knowledge(hoaNode)
                .addChild(c -> c.type(QuestionType.SINGLE_CHOICE).options(4).knowledge(hoaNode))
                .addChild(c -> c.type(QuestionType.TRUE_FALSE).statements(5).knowledge(hoaNode))
                .addChild(c -> c.type(QuestionType.SHORT_ANSWER).answerFormat(AnswerFormat.DECIMAL).knowledge(hoaNode))
                .addChild(c -> c.type(QuestionType.MATCHING).matching(3, 3).knowledge(hoaNode))
                .insert();

        ExamSection section = TsaStructureFixtures.scienceSection("tsa-hoa", "HOA", 8,
                TsaStructureFixtures.scienceDefaultAnswerQuotas(), MapidMode.MATRIX,
                List.of(new MapidRule("src-hoa", MapidRuleType.SOURCE, null, List.of(hoaNode), null, null, null)),
                List.of());
        List<ExamPart> parts = List.of(TsaStructureFixtures.partOf("p-hoa", 1, "Hóa học", 20, section));

        UUID examId = TsaStructureFixtures.insertSubjectExam(jdbc, "HOA", 20, new BigDecimal("8"));
        long rev = structureRevision(examId);
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId, rev, parts)
                .andExpect(status().isOk());
        entityManager.clear();
        fixture.insertPublishedVersionFromWorkingCopy(examId, 1);

        Set<UUID> expected = Set.of(validA.id(), validB.id());

        var evaluation = checker.check(snapshots.read(examId), Instant.now().plusSeconds(30),
                Duration.ofSeconds(30), ExamCheckScope.from(null, null, null));
        assertThat(unitProofStatus(evaluation)).isEqualTo("VALID");
        assertThat(pickedIdsFromEvaluation(evaluation)).containsExactlyInAnyOrderElementsOf(expected);

        for (long seed : List.of(101L, 202L)) {
            PreviewResult preview = previewService.generate(examId, new ExamPreviewService.Command(
                    "default", seed, null, null, new PreviewTarget("EXAM", null, null, null, null), null, null));
            assertThat(preview.status()).isEqualTo("GENERATED");
            assertThat(pickedIdsFromPreview(preview)).containsExactlyInAnyOrderElementsOf(expected);

            GeneratedPaper paper = paperPort.generate(examId, 1, List.of("p-hoa"), List.of(), seed, Set.of());
            assertThat(pickedIdsFromPaper(paper)).containsExactlyInAnyOrderElementsOf(expected);
        }

        fixture.retireQuestions(expected);
        entityManager.clear();

        var failedEval = checker.check(snapshots.read(examId), Instant.now().plusSeconds(30),
                Duration.ofSeconds(30), ExamCheckScope.from(null, null, null));
        assertThat(unitProofStatus(failedEval)).isEqualTo("INVALID");
        assertThat(postCheck(examId).path("paths").get(0).path("result").asText()).isEqualTo("INVALID");

        PreviewResult failedPreview = previewService.generate(examId, new ExamPreviewService.Command(
                "default", 101L, null, null, new PreviewTarget("EXAM", null, null, null, null), null, null));
        assertThat(failedPreview.status()).isEqualTo("FAILED");
        assertThatThrownBy(() -> paperPort.generate(examId, 1, List.of("p-hoa"), List.of(), 101L, Set.of()))
                .isInstanceOf(PaperGenerationException.class);
    }

    @Test
    void standaloneQuestionsRejectForbiddenTypesAndInvalidShapesAcrossAllThreePaths() throws Exception {
        UUID openNode = fixture.knowledgeRoot("TOAN_OPEN", "Toán câu đơn mở");
        var sc4 = fixture.single("TOAN").type(QuestionType.SINGLE_CHOICE).options(4).knowledge(openNode).insert();
        var tf4 = fixture.single("TOAN").type(QuestionType.TRUE_FALSE).statements(4).knowledge(openNode).insert();
        fixture.single("TOAN").type(QuestionType.ESSAY).knowledge(openNode).insert();
        fixture.single("TOAN").type(QuestionType.MULTIPLE_CHOICE).options(4).knowledge(openNode).insert();
        fixture.single("TOAN").type(QuestionType.SINGLE_CHOICE).options(3).knowledge(openNode).insert();
        fixture.single("TOAN").type(QuestionType.TRUE_FALSE).statements(2).knowledge(openNode).insert();
        fixture.single("TOAN").type(QuestionType.TRUE_FALSE).statements(5).knowledge(openNode).insert();

        AnswerQuotas atLeastSingle = new AnswerQuotas(MatrixUnit.COUNT, List.of(
                new AnswerQuota(QuestionType.SINGLE_CHOICE, BigDecimal.ONE, AnswerQuotaOperator.AT_LEAST, Set.of())
        ));
        QuestionBlock openBlock = TsaStructureFixtures.singleBlock("toan-open", "Câu đơn mở", null, 2);
        ExamSection openSection = TsaStructureFixtures.mathSection("sec-open", 2, null, atLeastSingle,
                MapidMode.MATRIX,
                List.of(new MapidRule("src-open", MapidRuleType.SOURCE, null, List.of(openNode), null, null, null)),
                SectionLayout.CUSTOM, List.of(openBlock));
        List<ExamPart> openParts = List.of(TsaStructureFixtures.partOf("p-open", 1, "Toán mở", 20, openSection));

        UUID openExamId = TsaStructureFixtures.insertSubjectExam(jdbc, "TOAN", 20, new BigDecimal("2"));
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), openExamId,
                structureRevision(openExamId), openParts).andExpect(status().isOk());
        entityManager.clear();
        fixture.insertPublishedVersionFromWorkingCopy(openExamId, 1);

        Set<UUID> expectedOpen = Set.of(sc4.id(), tf4.id());
        var openEval = checker.check(snapshots.read(openExamId), Instant.now().plusSeconds(30),
                Duration.ofSeconds(30), ExamCheckScope.from(null, null, null));
        assertThat(unitProofStatus(openEval)).isEqualTo("VALID");
        assertThat(pickedIdsFromEvaluation(openEval)).containsExactlyInAnyOrderElementsOf(expectedOpen);

        PreviewResult openPreview = previewService.generate(openExamId, new ExamPreviewService.Command(
                "default", 33L, null, null, new PreviewTarget("EXAM", null, null, null, null), null, null));
        assertThat(openPreview.status()).isEqualTo("GENERATED");
        assertThat(pickedIdsFromPreview(openPreview)).containsExactlyInAnyOrderElementsOf(expectedOpen);

        GeneratedPaper openPaper = paperPort.generate(openExamId, 1, List.of("p-open"), List.of(), 33L, Set.of());
        assertThat(pickedIdsFromPaper(openPaper)).containsExactlyInAnyOrderElementsOf(expectedOpen);

        fixture.retireQuestions(expectedOpen);
        entityManager.clear();

        var retiredOpenEval = checker.check(snapshots.read(openExamId), Instant.now().plusSeconds(30),
                Duration.ofSeconds(30), ExamCheckScope.from(null, null, null));
        assertThat(unitProofStatus(retiredOpenEval)).isEqualTo("INVALID");
        assertThat(previewService.generate(openExamId, new ExamPreviewService.Command(
                "default", 33L, null, null, new PreviewTarget("EXAM", null, null, null, null), null, null)).status())
                .isEqualTo("FAILED");
        assertThatThrownBy(() -> paperPort.generate(openExamId, 1, List.of("p-open"), List.of(), 33L, Set.of()))
                .isInstanceOf(PaperGenerationException.class);

        UUID scNode = fixture.knowledgeRoot("TOAN_SC3", "Toán SC 3 phương án");
        var sc4Only = fixture.single("TOAN").type(QuestionType.SINGLE_CHOICE).options(4).knowledge(scNode).insert();
        fixture.single("TOAN").type(QuestionType.SINGLE_CHOICE).options(3).knowledge(scNode).insert();

        ExamSection scSection = TsaStructureFixtures.mathSection("sec-sc", 1, null, null,
                MapidMode.MATRIX,
                List.of(new MapidRule("src-sc", MapidRuleType.SOURCE, null, List.of(scNode), null, null, null)),
                SectionLayout.CUSTOM,
                List.of(TsaStructureFixtures.singleBlock("toan-sc", "Một lựa chọn", QuestionType.SINGLE_CHOICE, 1)));
        List<ExamPart> scParts = List.of(TsaStructureFixtures.partOf("p-sc", 1, "Toán SC", 10, scSection));

        UUID scExamId = TsaStructureFixtures.insertSubjectExam(jdbc, "TOAN", 10, BigDecimal.ONE);
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), scExamId,
                structureRevision(scExamId), scParts).andExpect(status().isOk());
        entityManager.clear();
        fixture.insertPublishedVersionFromWorkingCopy(scExamId, 1);

        assertThat(postCheck(scExamId).path("paths").get(0).path("result").asText()).isEqualTo("VALID");
        PreviewResult scPreview = previewService.generate(scExamId, new ExamPreviewService.Command(
                "default", 44L, null, null, new PreviewTarget("EXAM", null, null, null, null), null, null));
        assertThat(scPreview.status()).isEqualTo("GENERATED");
        assertThat(pickedIdsFromPreview(scPreview)).containsExactly(sc4Only.id());
        assertThat(pickedIdsFromPaper(paperPort.generate(scExamId, 1, List.of("p-sc"), List.of(), 44L, Set.of())))
                .containsExactly(sc4Only.id());

        fixture.retireQuestions(List.of(sc4Only.id()));
        entityManager.clear();
        assertThat(postCheck(scExamId).path("paths").get(0).path("result").asText()).isEqualTo("INVALID");
        assertThat(previewService.generate(scExamId, new ExamPreviewService.Command(
                "default", 44L, null, null, new PreviewTarget("EXAM", null, null, null, null), null, null)).status())
                .isEqualTo("FAILED");
        assertThatThrownBy(() -> paperPort.generate(scExamId, 1, List.of("p-sc"), List.of(), 44L, Set.of()))
                .isInstanceOf(PaperGenerationException.class);
    }

    @Test
    void unitRulesHandlesEmptyListsAndTwoHundredCandidates() {
        UUID limitNode = fixture.knowledgeRoot("TOAN_200", "Toán biên 200");
        var seed4 = fixture.single("TOAN").type(QuestionType.SINGLE_CHOICE).options(4).knowledge(limitNode).insert();
        fixture.cloneQuestions(List.of(seed4.id()), 204);
        for (int i = 0; i < 10; i++) {
            fixture.single("TOAN").type(QuestionType.SINGLE_CHOICE).options(3).knowledge(limitNode).insert();
        }
        UUID mathId = fixture.subjectId("TOAN");

        var emptyUnitRules = new QuestionSourcePort.UnitRules(List.of(), List.of(), List.of());
        var openFilter = new QuestionSourcePort.Filter(
                mathId, List.of(List.of(limitNode)), List.of(), null, null, null,
                List.of(), List.of(), BigDecimal.ONE, null, List.of(), List.of(),
                List.of(), List.of(), List.of(), null, List.of(),
                QuestionSourcePort.AudioRequirement.ANY, List.of(), null, List.of(), null,
                emptyUnitRules);
        assertThat(source.findCandidates(openFilter, 300)).hasSize(215);

        var tsaUnitRules = new QuestionSourcePort.UnitRules(
                List.of(QuestionType.SINGLE_CHOICE, QuestionType.TRUE_FALSE,
                        QuestionType.SHORT_ANSWER, QuestionType.MATCHING),
                List.of(4), List.of(3, 4));
        var tsaFilter = new QuestionSourcePort.Filter(
                mathId, List.of(List.of(limitNode)), List.of(), null, null, null,
                List.of(), List.of(), BigDecimal.ONE, null, List.of(), List.of(),
                List.of(), List.of(), List.of(), null, List.of(),
                QuestionSourcePort.AudioRequirement.ANY, List.of(), null, List.of(), null,
                tsaUnitRules);
        List<QuestionSourcePort.Candidate> limited = source.findCandidates(tsaFilter, 200);
        assertThat(limited).hasSize(200);

        List<QuestionSourcePort.Candidate> allValid = source.findCandidates(tsaFilter, 300);
        assertThat(allValid).hasSize(205);
    }

    private TsaSourceFixture.InsertedSet insertReadingSetWithPos3Statements(UUID vanNode, int pos3Statements) {
        TsaSourceFixture.SetBuilder set = fixture.set("VAN").knowledge(vanNode);
        List<QuestionType> types = List.of(
                QuestionType.SINGLE_CHOICE,
                QuestionType.SINGLE_CHOICE,
                QuestionType.TRUE_FALSE,
                QuestionType.SINGLE_CHOICE,
                QuestionType.SINGLE_CHOICE,
                QuestionType.SINGLE_CHOICE,
                QuestionType.SINGLE_CHOICE,
                QuestionType.TRUE_FALSE,
                QuestionType.SINGLE_CHOICE,
                QuestionType.MATCHING);
        for (int i = 0; i < types.size(); i++) {
            int position = i + 1;
            QuestionType type = types.get(i);
            String level = switch (position) {
                case 2, 4 -> "NB";
                case 6, 7, 8, 10 -> "VD";
                default -> "TH";
            };
            set.addChild(c -> {
                c.type(type).level(level).knowledge(vanNode);
                if (type == QuestionType.SINGLE_CHOICE) {
                    c.options(4);
                } else if (type == QuestionType.TRUE_FALSE) {
                    c.statements(position == 3 ? pos3Statements : 4);
                } else if (type == QuestionType.MATCHING) {
                    c.matching(3, 3);
                }
            });
        }
        return set.insert();
    }

    private long structureRevision(UUID examId) {
        return jdbc.queryForObject("SELECT revision FROM exam.exam WHERE id = ?", Long.class, examId);
    }

    private JsonNode postCheck(UUID examId) throws Exception {
        String raw = mockMvc.perform(post("/api/v1/admin/exams/{id}/check", examId)
                        .with(asUser(Permissions.EXAM_MODIFY)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return mapper.readTree(raw);
    }

    private static String unitProofStatus(ExamChecker.Evaluation evaluation) {
        assertThat(evaluation.units()).isNotEmpty();
        return evaluation.units().getFirst().witness().path("status").asText();
    }

    private static Set<UUID> pickedIdsFromEvaluation(ExamChecker.Evaluation evaluation) {
        Set<UUID> ids = new LinkedHashSet<>();
        for (var unit : evaluation.units()) {
            for (JsonNode witness : unit.witness().path("witnesses")) {
                for (JsonNode group : witness.path("groups")) {
                    for (JsonNode pick : group.path("picks")) {
                        ids.add(UUID.fromString(pick.path("questionId").asText()));
                    }
                }
            }
        }
        return ids;
    }

    private static Set<UUID> pickedIdsFromPreview(PreviewResult preview) {
        Set<UUID> ids = new LinkedHashSet<>();
        preview.paper().parts().forEach(part -> part.blocks().forEach(block -> {
            for (PreviewItem item : block.items()) {
                if ("SET".equals(item.kind())) {
                    ids.add(UUID.fromString(item.setId()));
                } else if (item.question() != null) {
                    ids.add(UUID.fromString(item.question().questionId()));
                }
            }
        }));
        return ids;
    }

    private static Set<UUID> pickedIdsFromPaper(GeneratedPaper paper) {
        Set<UUID> ids = new LinkedHashSet<>();
        paper.parts().forEach(part -> part.sections().forEach(section -> section.groups()
                .forEach(group -> group.questions().forEach(q -> ids.add(q.questionId())))));
        return ids;
    }
}
