package vn.unicom.thi360.exam.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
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
import vn.unicom.thi360.attempt.AttemptTestFixtures;
import vn.unicom.thi360.commerce.entitlement.application.EntitlementGrantService;
import vn.unicom.thi360.commerce.storefront.application.StorefrontProjectionService;
import vn.unicom.thi360.exam.domain.ExamPart;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.QuestionBlock;
import vn.unicom.thi360.exam.domain.SectionLayout;
import vn.unicom.thi360.exam.tsa.TsaStructureFixtures;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.questionbank.spi.QuestionType;

/**
 * T16 AC-6 (TSA AC 40, 41, 89): records, for one exam per scope, the product card from the public list API and the
 * {@code AttemptPrepareResponse} from the prepare API, both read from the same published version row (written as in
 * {@link TsaProductCardIT}). The web-student fixtures {@code tsa-<scope>.card.json} and {@code tsa-<scope>.prepare.json}
 * are copies of these files; the two responses of a scope carry the same exam code and the same numbers.
 */
class TsaCardPrepareHandoffIT extends AbstractIntegrationTest {
    private static final Path HANDOFF = Path.of(System.getProperty("tsa.t16HandoffDir", "target/tsa-t16-handoff"));

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private StorefrontProjectionService projection;
    @Autowired private EntitlementGrantService grantService;

    private final List<UUID> exams = new ArrayList<>();
    private final List<UUID> students = new ArrayList<>();

    @AfterEach
    void removeRows() {
        for (UUID student : students) AttemptTestFixtures.cleanupUser(jdbc, student);
        TsaPublishedVersions versions = new TsaPublishedVersions(jdbc, mapper);
        for (UUID exam : exams) versions.delete(exam);
    }

    @Test
    void subjectHoa() throws Exception {
        UUID exam = track(TsaStructureFixtures.insertSubjectExam(jdbc, "HOA", 20, null));
        record("subject-hoa", exam, List.of(TsaStructureFixtures.partOf("tsa-hoa-p", 1, "Hóa học", 20,
                TsaStructureFixtures.sectionForSubject("HOA", null, List.of()))), 13, 20);
    }

    @Test
    void partReading() throws Exception {
        UUID exam = track(TsaStructureFixtures.insertPartExam(jdbc, "DOC_HIEU", 30, null));
        record("part-reading", exam, List.of(TsaStructureFixtures.partOf("tsa-p2", 1, "Tư duy Đọc hiểu", 30,
                TsaStructureFixtures.readingSection())), 20, 30);
    }

    @Test
    void editedFull() throws Exception {
        UUID exam = track(TsaStructureFixtures.insertFullExam(jdbc, null, null));
        ExamSection math = TsaStructureFixtures.mathSection();
        List<QuestionBlock> blocks = List.of(
                TsaStructureFixtures.singleBlock("tsa-toan-sc", "Một lựa chọn", QuestionType.SINGLE_CHOICE, 20),
                TsaStructureFixtures.singleBlock("tsa-toan-sa", "Trả lời ngắn", QuestionType.SHORT_ANSWER, 11),
                TsaStructureFixtures.singleBlock("tsa-toan-tf", "Đúng/Sai", QuestionType.TRUE_FALSE, 6),
                TsaStructureFixtures.singleBlock("tsa-toan-mc", "Kéo thả", QuestionType.MATCHING, 2));
        ExamSection edited = TsaStructureFixtures.mathSection(math.id(), 39, null, null, null, List.of(),
                SectionLayout.CUSTOM, blocks);
        List<ExamPart> parts = new ArrayList<>(TsaStructureFixtures.fullParts());
        parts.set(0, TsaStructureFixtures.partOf("tsa-p1", 1, "Tư duy Toán học", 55, edited));
        record("full-edited", exam, parts, 99, 145);
    }

    private void record(String scope, UUID exam, List<ExamPart> parts, int questions, int minutes) throws Exception {
        long revision = mapper.readTree(mockMvc.perform(get("/api/v1/admin/exams/{id}/structure", exam)
                        .with(asUser(Permissions.EXAM_VIEW))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).path("revision").asLong();
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), exam, revision, parts)
                .andExpect(status().isOk());
        int versionNo = new TsaPublishedVersions(jdbc, mapper).publish(exam, Map.of());
        projection.project(exam);

        String code = jdbc.queryForObject("SELECT code FROM exam.exam WHERE id = ?", String.class, exam);
        JsonNode card = listed(code);
        UUID student = AttemptTestFixtures.createStudentAccount(jdbc, "t16-" + scope + "-" + UUID.randomUUID().toString().substring(0, 6));
        students.add(student);
        UUID entitlement = AttemptTestFixtures.grantExam(grantService, student, exam, 2, List.of(), "SCORE_ONLY",
                versionNo).entitlementId();
        JsonNode prepare = mapper.readTree(mockMvc.perform(get("/api/v1/me/entitlements/{id}/prepare", entitlement)
                        .with(AttemptTestFixtures.asExamUser(student, "learner")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));

        assertThat(prepare.path("examCode").asText()).isEqualTo(card.path("code").asText());
        assertThat(card.path("questionCount").path("min").asInt()).isEqualTo(questions);
        assertThat(card.path("durationMinutes").path("min").asInt()).isEqualTo(minutes);
        int prepareQuestions = 0;
        for (JsonNode part : prepare.path("parts")) prepareQuestions += part.path("questionCount").asInt();
        assertThat(prepareQuestions).isEqualTo(questions);
        assertThat(prepare.path("parts")).hasSameSizeAs(card.path("parts"));

        Files.createDirectories(HANDOFF);
        Files.writeString(HANDOFF.resolve("tsa-" + scope + ".card.json"),
                mapper.writerWithDefaultPrettyPrinter().writeValueAsString(card));
        Files.writeString(HANDOFF.resolve("tsa-" + scope + ".prepare.json"),
                mapper.writerWithDefaultPrettyPrinter().writeValueAsString(prepare));
    }

    private UUID track(UUID exam) {
        exams.add(exam);
        return exam;
    }

    private JsonNode listed(String code) throws Exception {
        JsonNode page = mapper.readTree(mockMvc.perform(get("/api/v1/public/storefront/products").param("q", code)
                        .header("X-Forwarded-For", "10.78." + ThreadLocalRandom.current().nextInt(256) + "."
                                + ThreadLocalRandom.current().nextInt(256)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
        for (JsonNode item : page.path("items")) {
            if (code.equals(item.path("code").asText())) return item;
        }
        throw new AssertionError("no card " + code + " in " + page);
    }
}
