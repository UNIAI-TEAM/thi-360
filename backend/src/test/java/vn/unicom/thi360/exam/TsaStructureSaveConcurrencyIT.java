package vn.unicom.thi360.exam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.exam.domain.BlockMatrix;
import vn.unicom.thi360.exam.domain.ExamPart;
import vn.unicom.thi360.exam.domain.ExamStructureCodec;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;
import vn.unicom.thi360.exam.domain.MatrixDimensionValue;
import vn.unicom.thi360.exam.domain.MatrixMode;
import vn.unicom.thi360.exam.domain.MatrixUnit;
import vn.unicom.thi360.exam.domain.QuestionBlock;
import vn.unicom.thi360.exam.domain.QuotaBasis;
import vn.unicom.thi360.exam.domain.QuotaEnforcement;
import vn.unicom.thi360.exam.domain.SectionLayout;
import vn.unicom.thi360.exam.tsa.TsaStructureFixtures;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.questionbank.spi.QuestionType;

/** Verifies concurrent PUT serialization within the 4-connection test pool. */
class TsaStructureSaveConcurrencyIT extends AbstractIntegrationTest {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;

    private final List<UUID> createdExams = new ArrayList<>();

    @AfterEach
    void cleanUp() {
        for (UUID examId : createdExams) {
            for (String table : List.of(
                    "questionbank.question_usage_ledger",
                    "exam.exam_check_unit",
                    "exam.exam_check_job",
                    "exam.exam_block_ref",
                    "exam.exam_version",
                    "exam.exam_check_run",
                    "exam.exam_structure",
                    "exam.exam_listing")) {
                jdbc.update("DELETE FROM " + table + " WHERE exam_id = ?", examId);
            }
            jdbc.update("DELETE FROM shared.outbox_event WHERE payload->>'examId' = ? OR payload->>'targetId' = ?",
                    examId.toString(), examId.toString());
            jdbc.update("DELETE FROM exam.exam WHERE id = ?", examId);
        }
        createdExams.clear();
    }

    @Test
    void concurrentValidAndR16ViolationPutsWriteOnlyValidOutcomeAndNeverViolation() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < 5; round++) {
                UUID examId = trackExam(TsaStructureFixtures.insertSubjectExam(jdbc, "TOAN", 60, new BigDecimal("40")));
                TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId,
                        revisionOf(examId), List.of(partWithDifficulty(4, 17, 14, 5, 10)))
                        .andExpect(status().isOk());

                long revBefore = revisionOf(examId);
                String validBody = putBody(revBefore, partWithDifficulty(4, 17, 14, 5, 12));
                String violationBody = putBody(revBefore, partDroppingTh(10, 20, 10, 10));

                CyclicBarrier barrier = new CyclicBarrier(2);
                CompletableFuture<Integer> validFuture = CompletableFuture.supplyAsync(
                        () -> executePut(examId, validBody, barrier), pool);
                CompletableFuture<Integer> violationFuture = CompletableFuture.supplyAsync(
                        () -> executePut(examId, violationBody, barrier), pool);

                int validStatus = validFuture.get(30, TimeUnit.SECONDS);
                int violationStatus = violationFuture.get(30, TimeUnit.SECONDS);

                assertThat(validStatus).as("round %d valid PUT", round).isEqualTo(200);
                assertThat(violationStatus).as("round %d violation PUT", round).isIn(412, 422);
                assertThat(revisionOf(examId)).isEqualTo(revBefore + 1);

                JsonNode stored = storedSection(examId);
                assertThat(difficultyCount(stored.path("matrix"), "TH")).isEqualTo(17);
                assertThat(difficultyCount(stored.path("blocks").get(0).path("matrix"), "TH")).isEqualTo(12);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void concurrentConflictingValidPutsAtSameRevisionAcceptExactlyOneWithoutBreakingR16() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            UUID examId = trackExam(TsaStructureFixtures.insertSubjectExam(jdbc, "TOAN", 60, new BigDecimal("40")));
            TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId,
                    revisionOf(examId), List.of(partWithDifficulty(4, 17, 14, 5, 10)))
                    .andExpect(status().isOk());

            long revBefore = revisionOf(examId);
            String raiseRowBody = putBody(revBefore, partWithDifficulty(4, 17, 14, 5, 15));
            String lowerSubjectBody = putBody(revBefore, partWithDifficulty(4, 12, 19, 5, 10));

            CyclicBarrier barrier = new CyclicBarrier(2);
            CompletableFuture<Integer> first = CompletableFuture.supplyAsync(
                    () -> executePut(examId, raiseRowBody, barrier), pool);
            CompletableFuture<Integer> second = CompletableFuture.supplyAsync(
                    () -> executePut(examId, lowerSubjectBody, barrier), pool);

            int s1 = first.get(30, TimeUnit.SECONDS);
            int s2 = second.get(30, TimeUnit.SECONDS);
            assertThat(List.of(s1, s2)).containsExactlyInAnyOrder(200, 412);
            assertThat(revisionOf(examId)).isEqualTo(revBefore + 1);

            JsonNode stored = storedSection(examId);
            int subjectTh = difficultyCount(stored.path("matrix"), "TH");
            int blockTh = difficultyCount(stored.path("blocks").get(0).path("matrix"), "TH");
            assertThat(blockTh).isLessThanOrEqualTo(subjectTh);
            assertThat(List.of(subjectTh, blockTh)).isIn(List.of(17, 15), List.of(12, 10));
        } finally {
            pool.shutdownNow();
        }
    }

    private int executePut(UUID examId, String body, CyclicBarrier barrier) {
        try {
            barrier.await(15, TimeUnit.SECONDS);
            return mockMvc.perform(put("/api/v1/admin/exams/{id}/structure", examId)
                            .with(asUser(Permissions.EXAM_MODIFY))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andReturn().getResponse().getStatus();
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private String putBody(long expectedRevision, ExamPart part) {
        JsonNode parts = new ExamStructureCodec(mapper).writeParts(new ExamStructureDocument(List.of(part)))
                .path("parts");
        ObjectNode root = mapper.createObjectNode().put("expectedRevision", expectedRevision);
        root.set("parts", parts);
        return root.toString();
    }

    private static ExamPart partWithDifficulty(int nb, int th, int vd, int vdc, int rowTh) {
        BlockMatrix subjectMatrix = new BlockMatrix(MatrixMode.SEPARATE, MatrixUnit.COUNT, List.of(), List.of(),
                List.of(
                        new MatrixDimensionValue("NB", BigDecimal.valueOf(nb)),
                        new MatrixDimensionValue("TH", BigDecimal.valueOf(th)),
                        new MatrixDimensionValue("VD", BigDecimal.valueOf(vd)),
                        new MatrixDimensionValue("VDC", BigDecimal.valueOf(vdc))
                ),
                List.of(), QuotaEnforcement.REQUIRED, QuotaEnforcement.REQUIRED, QuotaBasis.QUESTION);
        return buildPart(subjectMatrix, rowTh);
    }

    private static ExamPart partDroppingTh(int nb, int vd, int vdc, int rowTh) {
        BlockMatrix subjectMatrix = new BlockMatrix(MatrixMode.SEPARATE, MatrixUnit.COUNT, List.of(), List.of(),
                List.of(
                        new MatrixDimensionValue("NB", BigDecimal.valueOf(nb)),
                        new MatrixDimensionValue("VD", BigDecimal.valueOf(vd)),
                        new MatrixDimensionValue("VDC", BigDecimal.valueOf(vdc))
                ),
                List.of(), QuotaEnforcement.REQUIRED, QuotaEnforcement.REQUIRED, QuotaBasis.QUESTION);
        return buildPart(subjectMatrix, rowTh);
    }

    private static ExamPart buildPart(BlockMatrix subjectMatrix, int rowTh) {
        BlockMatrix rowMatrix = new BlockMatrix(MatrixMode.SEPARATE, MatrixUnit.COUNT, List.of(), List.of(),
                List.of(new MatrixDimensionValue("TH", BigDecimal.valueOf(rowTh))), List.of(),
                QuotaEnforcement.REQUIRED, QuotaEnforcement.REQUIRED, QuotaBasis.QUESTION);
        QuestionBlock b1 = new QuestionBlock("b1", "Một lựa chọn", QuestionType.SINGLE_CHOICE, 20, null, null, null,
                rowMatrix, null, null, null, BigDecimal.ONE, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null);
        QuestionBlock b2 = TsaStructureFixtures.singleBlock("b2", "Trả lời ngắn", QuestionType.SHORT_ANSWER, 20);
        return TsaStructureFixtures.partOf("p-conc", 1, "Toán", 60,
                TsaStructureFixtures.mathSection("sec-conc", 40, subjectMatrix, null, null, List.of(),
                        SectionLayout.CUSTOM, List.of(b1, b2)));
    }

    private JsonNode storedSection(UUID examId) throws Exception {
        String raw = mockMvc.perform(get("/api/v1/admin/exams/{id}/structure", examId)
                        .with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return mapper.readTree(raw).path("parts").get(0).path("sections").get(0);
    }

    private static int difficultyCount(JsonNode matrix, String code) {
        for (JsonNode item : matrix.path("byDifficulty")) {
            if (code.equals(item.path("code").asText())) {
                return item.path("value").asInt();
            }
        }
        return -1;
    }

    private long revisionOf(UUID examId) {
        return jdbc.queryForObject("SELECT revision FROM exam.exam WHERE id = ?", Long.class, examId);
    }

    private UUID trackExam(UUID examId) {
        createdExams.add(examId);
        return examId;
    }
}
