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
import vn.unicom.thi360.exam.api.ExamPreviewController.PreviewItem;
import vn.unicom.thi360.exam.api.ExamPreviewController.PreviewResult;
import vn.unicom.thi360.exam.api.ExamPreviewController.PreviewTarget;
import vn.unicom.thi360.exam.application.ExamCheckScope;
import vn.unicom.thi360.exam.application.ExamCheckSnapshotReader;
import vn.unicom.thi360.exam.application.ExamChecker;
import vn.unicom.thi360.exam.application.ExamPreviewService;
import vn.unicom.thi360.exam.domain.AnswerQuota;
import vn.unicom.thi360.exam.domain.AnswerQuotas;
import vn.unicom.thi360.exam.domain.ExamPart;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.KnowledgeScope;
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
import vn.unicom.thi360.questionbank.spi.QuestionType;

@Transactional
class TsaPointsIT extends AbstractIntegrationTest {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private EntityManager entityManager;
    @Autowired private ExamChecker checker;
    @Autowired private ExamCheckSnapshotReader snapshots;
    @Autowired private ExamPreviewService previewService;
    @Autowired private PaperSolverPort paperPort;

    private TsaSourceFixture fixture;

    @BeforeEach
    void setUp() {
        fixture = new TsaSourceFixture(jdbc, mapper, "TsaPointsIT");
    }

    @Test
    void tsaExcludesTwoPointStandaloneQuestionsWhenRequiredPointsMissingAcrossAllThreePaths() throws Exception {
        UUID toanNode = fixture.knowledgeRoot("TOAN_AC11_S", "Toán AC-11 câu đơn");
        var tf1 = fixture.single("TOAN").type(QuestionType.TRUE_FALSE).statements(4)
                .points(BigDecimal.ONE).knowledge(toanNode).insert();
        var mc1 = fixture.single("TOAN").type(QuestionType.MATCHING).matching(3, 3)
                .points(BigDecimal.ONE).knowledge(toanNode).insert();
        fixture.insertTwoPointStandaloneTrueFalse("TOAN", List.of(toanNode));
        fixture.insertTwoPointStandaloneMatching("TOAN", List.of(toanNode));

        QuestionBlock tfBlock = blockNoRequiredPoints("toan-tf", "Đúng/Sai", QuestionType.TRUE_FALSE, 1, null, null);
        QuestionBlock mcBlock = blockNoRequiredPoints("toan-mc", "Ghép đôi", QuestionType.MATCHING, 1, null, null);
        ExamSection section = TsaStructureFixtures.mathSection(
                "tsa-toan", 2, null,
                new AnswerQuotas(MatrixUnit.COUNT, List.of(
                        new AnswerQuota(QuestionType.TRUE_FALSE, BigDecimal.ONE),
                        new AnswerQuota(QuestionType.MATCHING, BigDecimal.ONE))),
                MapidMode.MATRIX,
                List.of(new MapidRule("src-toan", MapidRuleType.SOURCE, null, List.of(toanNode), null, null, null)),
                SectionLayout.CUSTOM,
                List.of(tfBlock, mcBlock));
        List<ExamPart> parts = List.of(TsaStructureFixtures.partOf("p-toan", 1, "Tư duy Toán học", 30, section));

        UUID examId = TsaStructureFixtures.insertSubjectExam(jdbc, "TOAN", 30, null);
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY),
                        examId, structureRevision(examId), parts)
                .andExpect(status().isOk());
        entityManager.clear();
        fixture.insertPublishedVersionFromWorkingCopy(examId, 1);

        Set<UUID> expectedOnePt = Set.of(tf1.id(), mc1.id());
        assertAllThreePathsPickOnly(examId, "p-toan", expectedOnePt);

        fixture.retireQuestions(expectedOnePt);
        entityManager.clear();

        assertAllThreePathsFail(examId, "p-toan");
    }

    // Đọc hiểu: Hóa TSA bắt 2–3 chùm cỡ 3–5 cho cả môn (R-5), chùm cỡ 2 của ca này chỉ hợp luật ở môn không có giới hạn đó.
    @Test
    void tsaExcludesQuestionSetWithTwoPointChildWhenRequiredPointsMissingAcrossAllThreePaths() throws Exception {
        UUID hoaNode = fixture.knowledgeRoot("HOA_AC11_SET", "Hóa AC-11 chùm");
        int setSize = 2;
        TsaSourceFixture.SetBuilder onePtBuilder = fixture.set("VAN")
                .points(BigDecimal.valueOf(setSize))
                .knowledge(hoaNode);
        for (int i = 0; i < setSize; i++) {
            onePtBuilder.addChild(c -> c.type(QuestionType.SINGLE_CHOICE).options(4)
                    .points(BigDecimal.ONE).knowledge(hoaNode));
        }
        var onePointSet = onePtBuilder.insert();
        var twoPointSet = fixture.insertTwoPointQuestionSet("VAN", List.of(hoaNode));
        assertThat(twoPointSet.childIds()).hasSize(setSize);

        QuestionBlock setBlock = blockNoRequiredPoints("hoa-set", "Chùm Hóa", QuestionType.QUESTION_SET,
                setSize, 1, setSize);
        ExamSection section = new ExamSection(
                "tsa-hoa", "VAN", setSize, null, null, null, null, List.of(setBlock), List.of(), null,
                MapidMode.MATRIX,
                List.of(new MapidRule("src-hoa", MapidRuleType.SOURCE, null, List.of(hoaNode), null, null, null)));
        List<ExamPart> parts = List.of(TsaStructureFixtures.partOf("p-hoa", 1, "Hóa học", 20, section));

        UUID examId = TsaStructureFixtures.insertSubjectExam(jdbc, "VAN", 20, null);
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY),
                        examId, structureRevision(examId), parts)
                .andExpect(status().isOk());
        entityManager.clear();
        fixture.insertPublishedVersionFromWorkingCopy(examId, 1);

        Set<UUID> expected = Set.of(onePointSet.id());
        assertAllThreePathsPickOnly(examId, "p-hoa", expected);

        fixture.retireQuestions(expected);
        entityManager.clear();

        assertAllThreePathsFail(examId, "p-hoa");
    }

    @Test
    void hsaWithoutRequiredPointsStillSelectsTwoPointStandaloneAndSetQuestions() throws Exception {
        UUID hsaNode = fixture.knowledgeRoot("HSA_AC11", "Toán HSA AC-11");
        var tf2 = fixture.insertTwoPointStandaloneTrueFalse("TOAN", List.of(hsaNode));
        var set2Pt = fixture.insertTwoPointQuestionSet("TOAN", List.of(hsaNode));
        int setSize = set2Pt.childIds().size();
        int totalCount = 1 + setSize;

        QuestionBlock tfBlock = blockNoRequiredPoints("hsa-tf", "Đúng/Sai HSA", QuestionType.TRUE_FALSE, 1, null, null);
        QuestionBlock setBlock = blockNoRequiredPoints("hsa-set", "Chùm HSA", QuestionType.QUESTION_SET,
                setSize, 1, setSize);
        ExamSection section = new ExamSection(
                "s-hsa-toan", "TOAN", totalCount, new KnowledgeScope(List.of(hsaNode), List.of()),
                null, null, null, List.of(tfBlock, setBlock), List.of());
        List<ExamPart> parts = List.of(TsaStructureFixtures.partOf("p-hsa-toan", 1, "Toán HSA", null, section));

        UUID examId = TsaStructureFixtures.insertExam(
                jdbc, "HSA", "SUBJECT", null, "TOAN", "PER_PART", null, null);
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY),
                        examId, structureRevision(examId), parts)
                .andExpect(status().isOk());
        entityManager.clear();
        fixture.insertPublishedVersionFromWorkingCopy(examId, 1);

        assertAllThreePathsPickOnly(examId, "p-hsa-toan", Set.of(tf2.id(), set2Pt.id()));
    }

    private void assertAllThreePathsPickOnly(UUID examId, String partId, Set<UUID> expectedIds) throws Exception {
        var evaluation = checker.check(snapshots.read(examId), Instant.now().plusSeconds(30),
                Duration.ofSeconds(30), ExamCheckScope.from(null, null, null));
        assertThat(evaluation.units()).isNotEmpty();
        assertThat(evaluation.units().getFirst().witness().path("status").asText()).isEqualTo("VALID");
        assertThat(pickedIdsFromEvaluation(evaluation)).containsExactlyInAnyOrderElementsOf(expectedIds);
        assertThat(postCheck(examId).path("paths").get(0).path("result").asText()).isEqualTo("VALID");

        for (long seed : List.of(11L, 22L)) {
            PreviewResult preview = previewService.generate(examId, new ExamPreviewService.Command(
                    "default", seed, null, null, new PreviewTarget("EXAM", null, null, null, null), null, null));
            assertThat(preview.status()).isEqualTo("GENERATED");
            assertThat(pickedIdsFromPreview(preview)).containsExactlyInAnyOrderElementsOf(expectedIds);

            GeneratedPaper paper = paperPort.generate(examId, 1, List.of(partId), List.of(), seed, Set.of());
            assertThat(pickedIdsFromPaper(paper)).containsExactlyInAnyOrderElementsOf(expectedIds);
        }
    }

    private void assertAllThreePathsFail(UUID examId, String partId) throws Exception {
        assertThat(postCheck(examId).path("paths").get(0).path("result").asText()).isEqualTo("INVALID");
        PreviewResult failedPreview = previewService.generate(examId, new ExamPreviewService.Command(
                "default", 11L, null, null, new PreviewTarget("EXAM", null, null, null, null), null, null));
        assertThat(failedPreview.status()).isEqualTo("FAILED");
        assertThatThrownBy(() -> paperPort.generate(examId, 1, List.of(partId), List.of(), 11L, Set.of()))
                .isInstanceOf(PaperGenerationException.class)
                .extracting(e -> ((PaperGenerationException) e).reason())
                .isEqualTo(PaperGenerationException.Reason.GENERATION_FAILED);
    }

    private static QuestionBlock blockNoRequiredPoints(String id, String name, QuestionType type,
            int questionCount, Integer setCount, Integer setSize) {
        return new QuestionBlock(id, name, type, questionCount, setCount, setSize,
                null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null);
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
