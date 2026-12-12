package vn.unicom.thi360.exam.tsa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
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
import vn.unicom.thi360.exam.domain.ExamPart;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.KnowledgeScope;
import vn.unicom.thi360.exam.domain.QuestionBlock;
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
    void bankPointsNoLongerFilterSourcesTwoPointStandaloneAndSetAreSelected() throws Exception {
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

    /** Điểm của bản xem trước lấy từ biểu điểm của bài: quy tắc của dòng trước, rồi quy tắc chung của bài (UNI-3061). */
    @Test
    void previewPointsFollowTheScoringSheetRowBeforeExamRule() throws Exception {
        UUID hsaNode = fixture.knowledgeRoot("HSA_SHEET", "Toán HSA biểu điểm");
        fixture.insertTwoPointStandaloneTrueFalse("TOAN", List.of(hsaNode));
        var set = fixture.insertTwoPointQuestionSet("TOAN", List.of(hsaNode));
        int setSize = set.childIds().size();
        ExamSection section = new ExamSection(
                "s-hsa-toan", "TOAN", 1 + setSize, new KnowledgeScope(List.of(hsaNode), List.of()), null, null, null,
                List.of(blockNoRequiredPoints("hsa-tf", "Đúng/Sai HSA", QuestionType.TRUE_FALSE, 1, null, null),
                        blockNoRequiredPoints("hsa-set", "Chùm HSA", QuestionType.QUESTION_SET, setSize, 1, setSize)),
                List.of());
        UUID examId = TsaStructureFixtures.insertExam(jdbc, "HSA", "SUBJECT", null, "TOAN", "PER_PART", null, null);
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId,
                        structureRevision(examId),
                        List.of(TsaStructureFixtures.partOf("p-hsa-toan", 1, "Toán HSA", null, section)))
                .andExpect(status().isOk());

        JsonNode scoring = mapper.readTree(mockMvc.perform(get("/api/v1/admin/exams/{id}/scoring", examId)
                        .with(asUser(Permissions.EXAM_VIEW))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
        ObjectNode request = mapper.createObjectNode().put("expectedRevision", scoring.path("revision").asLong());
        var overrides = request.putArray("overrides");
        overrides.addObject()
                .put("scope", "PART").put("partId", "p-hsa-toan").put("subjectCode", "TOAN")
                .put("questionType", "TRUE_FALSE").put("inputMode", "PER_QUESTION").put("status", "CONVENTION")
                .putObject("rule").put("mode", "ALL_OR_NOTHING").put("points", 10).put("wrongPoints", 0)
                .put("blankPoints", 0);
        overrides.addObject()
                .put("scope", "PART").put("partId", "p-hsa-toan").put("subjectCode", "TOAN")
                .put("questionType", "SINGLE_CHOICE").put("inputMode", "PER_QUESTION").put("status", "CONVENTION")
                .putObject("rule").put("mode", "FIXED_POINTS").put("points", 3).put("wrongPoints", 0)
                .put("blankPoints", 0);
        mockMvc.perform(put("/api/v1/admin/exams/{id}/scoring", examId).with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON).content(request.toString()))
                .andExpect(status().isOk());
        entityManager.clear();

        PreviewResult preview = previewService.generate(examId, new ExamPreviewService.Command(
                "default", 11L, null, null, new PreviewTarget("EXAM", null, null, null, null), null, null));
        assertThat(preview.status()).isEqualTo("GENERATED");
        Map<String, BigDecimal> points = new HashMap<>();
        preview.paper().parts().forEach(part -> part.blocks().forEach(block -> points.put(block.blockId(), block.pointsEach())));
        assertThat(points.get("hsa-tf")).isEqualByComparingTo("10");
        assertThat(points.get("hsa-set")).isEqualByComparingTo("3");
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

    private static QuestionBlock blockNoRequiredPoints(String id, String name, QuestionType type,
            int questionCount, Integer setCount, Integer setSize) {
        return new QuestionBlock(id, name, type, questionCount, setCount, setSize,
                null, null, null, null, null, null, null, null, null, null, null,
                null, null, null,null, null);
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
