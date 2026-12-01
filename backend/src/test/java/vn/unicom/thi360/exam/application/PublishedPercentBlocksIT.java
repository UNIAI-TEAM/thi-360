package vn.unicom.thi360.exam.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.commerce.storefront.application.StorefrontProjectionService;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.QuestionBlock;
import vn.unicom.thi360.exam.domain.SectionLayout;
import vn.unicom.thi360.exam.spi.PublishedExamPort;
import vn.unicom.thi360.exam.spi.PublishedExamPort.BlockSummary;
import vn.unicom.thi360.exam.tsa.TsaStructureFixtures;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.questionbank.spi.QuestionType;

/**
 * T5 AC-8 (plan P-17): the block summaries of the publish SPI. (a) TSA percent rows carry the questions they take, in
 * row order, and follow a reorder; (b) a kind of today: an omitted ESSAY group keeps its configured count with
 * {@code omitted = true}, a group held directly by an option keeps its option and no section.
 */
class PublishedPercentBlocksIT extends AbstractIntegrationTest {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private PublishedExamPort port;
    @Autowired private StorefrontProjectionService projection;

    private final List<UUID> exams = new ArrayList<>();

    @AfterEach
    void removeRows() {
        for (UUID exam : exams) new TsaPublishedVersions(jdbc, mapper).delete(exam);
    }

    @Test
    void tsaPercentRowsCarryTheirResolvedCountsInRowOrder() throws Exception {
        UUID exam = track(TsaStructureFixtures.insertSubjectExam(jdbc, "TOAN", 20, null));
        QuestionBlock a = TsaStructureFixtures.percentBlock("row-a", "Một lựa chọn", QuestionType.SINGLE_CHOICE,
                new BigDecimal("50"), null, null);
        QuestionBlock b = TsaStructureFixtures.percentBlock("row-b", "Trả lời ngắn", QuestionType.SHORT_ANSWER,
                new BigDecimal("50"), null, null);
        TsaPublishedVersions versions = new TsaPublishedVersions(jdbc, mapper);

        put(exam, math(List.of(a, b)));
        versions.publish(exam, Map.of("row-a", 5, "row-b", 4));
        assertThat(port.loadVersion(exam, 1).orElseThrow().parts().getFirst().blocks())
                .extracting(BlockSummary::questionType, BlockSummary::questionCount, BlockSummary::omitted)
                .containsExactly(tuple("SINGLE_CHOICE", 5, false), tuple("SHORT_ANSWER", 4, false));
        projection.project(exam);
        assertThat(detailTypes(exam)).containsExactly(tuple("SINGLE_CHOICE", 5), tuple("SHORT_ANSWER", 4));

        put(exam, math(List.of(b, a)));
        versions.publish(exam, Map.of("row-b", 5, "row-a", 4));
        assertThat(port.findServing(exam).orElseThrow().version().parts().getFirst().blocks())
                .extracting(BlockSummary::questionType, BlockSummary::questionCount, BlockSummary::omitted)
                .containsExactly(tuple("SHORT_ANSWER", 5, false), tuple("SINGLE_CHOICE", 4, false));
        projection.project(exam);
        assertThat(detailTypes(exam)).containsExactly(tuple("SHORT_ANSWER", 5), tuple("SINGLE_CHOICE", 4));
    }

    @Test
    void anOmittedEssayKeepsItsConfiguredCountAndOptionBlocksKeepTheirOption() throws Exception {
        UUID exam = track(TsaStructureFixtures.insertExam(jdbc, "hsa", "FULL", null, null, "PER_PART", null, null));
        String parts = """
                {"parts":[{"id":"p1","order":1,"name":"Phan 1","durationMinutes":60,"questionCount":9,
                  "questionCountOnPaper":9,"questionCountRequired":9,"participation":{"mode":"ALL"},"maxPoints":7,
                  "sections":[{"id":"s1","subjectCode":"TOAN","questionCount":9,
                    "blocks":[{"id":"b1","questionType":"SINGLE_CHOICE","questionCount":7},
                              {"id":"e1","questionType":"ESSAY","questionCount":2,"omitted":true}]}],
                  "paths":[{"pathId":"o1","questionCount":7,"maxPoints":7,"durationMinutes":60}]},
                 {"id":"p2","order":2,"name":"Phan 2","durationMinutes":30,"questionCount":5,
                  "questionCountOnPaper":5,"questionCountRequired":5,"participation":{"mode":"CHOICE","choose":1},
                  "maxPoints":5,
                  "options":[{"id":"o1","kind":"BRANCH","code":"B1","name":"Nhanh 1",
                    "blocks":[{"id":"ob1","questionType":"SHORT_ANSWER","questionCount":5}]}],
                  "paths":[{"pathId":"o1","questionCount":5,"maxPoints":5,"durationMinutes":30}]}]}
                """;
        new TsaPublishedVersions(jdbc, mapper).insert(exam, parts, "o1");

        var version = port.loadVersion(exam, 1).orElseThrow();
        assertThat(version.parts().get(0).blocks())
                .extracting(BlockSummary::questionType, BlockSummary::questionCount, BlockSummary::optionId,
                        BlockSummary::sectionId, BlockSummary::omitted)
                .containsExactly(tuple("SINGLE_CHOICE", 7, null, "s1", false), tuple("ESSAY", 2, null, "s1", true));
        assertThat(version.parts().get(1).blocks())
                .extracting(BlockSummary::questionType, BlockSummary::questionCount, BlockSummary::optionId,
                        BlockSummary::sectionId, BlockSummary::omitted)
                .containsExactly(tuple("SHORT_ANSWER", 5, "o1", null, false));

        projection.project(exam);
        JsonNode detail = detail(exam);
        assertThat(types(detail.path("parts").get(0).path("answerTypes"))).containsExactly(tuple("SINGLE_CHOICE", 7));
        JsonNode option = detail.path("choices").get(0).path("options").get(0);
        assertThat(types(option.path("answerTypes"))).containsExactly(tuple("SHORT_ANSWER", 5));
    }

    private UUID track(UUID exam) {
        exams.add(exam);
        return exam;
    }

    private static List<vn.unicom.thi360.exam.domain.ExamPart> math(List<QuestionBlock> rows) {
        ExamSection section = TsaStructureFixtures.mathSection("sec-toan", 9, null, null, null, List.of(),
                SectionLayout.CUSTOM, rows);
        return List.of(TsaStructureFixtures.partOf("p-toan", 1, "Toán", 20, section));
    }

    private void put(UUID exam, List<vn.unicom.thi360.exam.domain.ExamPart> parts) throws Exception {
        long revision = mapper.readTree(mockMvc.perform(get("/api/v1/admin/exams/{id}/structure", exam)
                        .with(asUser(Permissions.EXAM_VIEW))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).path("revision").asLong();
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), exam, revision, parts)
                .andExpect(status().isOk());
    }

    private List<org.assertj.core.groups.Tuple> detailTypes(UUID exam) throws Exception {
        return types(detail(exam).path("parts").get(0).path("answerTypes"));
    }

    private JsonNode detail(UUID exam) throws Exception {
        String code = jdbc.queryForObject("SELECT code FROM exam.exam WHERE id = ?", String.class, exam);
        return mapper.readTree(mockMvc.perform(get("/api/v1/public/storefront/products/{code}", code)
                        .header("X-Forwarded-For", "10.78." + ThreadLocalRandom.current().nextInt(256) + "."
                                + ThreadLocalRandom.current().nextInt(256)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private static List<org.assertj.core.groups.Tuple> types(JsonNode answerTypes) {
        List<org.assertj.core.groups.Tuple> result = new ArrayList<>();
        for (JsonNode type : answerTypes) {
            result.add(tuple(type.path("questionType").asText(), type.path("questionCount").asInt()));
        }
        return result;
    }
}
