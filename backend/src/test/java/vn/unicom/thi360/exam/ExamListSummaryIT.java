package vn.unicom.thi360.exam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DelegatingDataSource;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.identity.spi.Permissions;

@Import(ExamListSummaryIT.SqlCounter.class)
@Transactional
class ExamListSummaryIT extends AbstractIntegrationTest {

    @Autowired private ObjectMapper mapper;
    @Autowired private JdbcTemplate jdbc;

    @TestConfiguration
    static class SqlCounter {
        static volatile boolean active;
        static final AtomicInteger COUNT = new AtomicInteger();

        @Bean
        static BeanPostProcessor sqlCounterDataSource() {
            return new BeanPostProcessor() {
                @Override
                public Object postProcessAfterInitialization(Object bean, String name) {
                    if (!(bean instanceof DataSource dataSource)) return bean;
                    return new DelegatingDataSource(dataSource) {
                        @Override
                        public Connection getConnection() throws SQLException {
                            Connection real = super.getConnection();
                            return proxy(Connection.class, (method, args) -> {
                                Object value = method.invoke(real, args);
                                if (method.getName().equals("prepareStatement")) {
                                    return counted(PreparedStatement.class, (PreparedStatement) value);
                                }
                                return method.getName().equals("createStatement")
                                        ? counted(Statement.class, (Statement) value) : value;
                            });
                        }
                    };
                }
            };
        }

        private static <T extends Statement> T counted(Class<T> type, T statement) {
            return proxy(type, (method, args) -> {
                if (active && method.getName().startsWith("execute")) {
                    COUNT.incrementAndGet();
                }
                return method.invoke(statement, args);
            });
        }

        private interface Call {
            Object invoke(Method method, Object[] args) throws Exception;
        }

        @SuppressWarnings("unchecked")
        private static <T> T proxy(Class<T> type, Call call) {
            return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                    (proxy, method, args) -> {
                        try {
                            return call.invoke(method, args);
                        } catch (InvocationTargetException ex) {
                            throw ex.getTargetException();
                        }
                    });
        }
    }

    @Test
    void red_hsaFullReturnsAllChoicesAndPerPartTotalDuration() throws Exception {
        String code = "X5-HSA-" + shortId();
        createExam("{\"kind\":\"HSA\",\"scope\":\"FULL\",\"name\":\"HSA X5\",\"code\":\"" + code + "\"}");

        JsonNode item = singleListedExam(code);
        assertThat(item.path("timing").asText()).isEqualTo("PER_PART");
        assertThat(item.path("durationMinutes").isNull()).isTrue();
        assertThat(item.path("totalDurationMinutes").asInt()).isEqualTo(195);

        JsonNode choiceParts = item.path("choiceParts");
        assertThat(choiceParts).hasSize(1);
        JsonNode options = choiceParts.get(0).path("options");
        assertThat(options).hasSize(2);
        assertThat(options.get(0).path("kind").asText()).isEqualTo("SUBJECT_CHOICE");
        assertThat(options.get(0).path("code").asText()).isEqualTo("SCIENCE");
        assertThat(options.get(0).path("nameVi").asText()).isEqualTo("Khoa học");
        assertThat(options.get(0).path("nameEn").asText()).isEqualTo("Science");
        assertThat(options.get(0).path("chooseSubjects").asInt()).isEqualTo(3);

        assertThat(options.get(1).path("kind").asText()).isEqualTo("SUBJECT");
        assertThat(options.get(1).path("code").asText()).isEqualTo("ANH");
        assertThat(options.get(1).path("nameVi").asText()).isEqualTo("Tiếng Anh");
        assertThat(options.get(1).path("nameEn").asText()).isEqualTo("English");
    }

    @Test
    void red_mandatoryEnglishNotListedAsChoiceWhileCombinationAndBranchAre() throws Exception {
        String bcaCode = "X5-BCA-" + shortId();
        createExam("{\"kind\":\"BCA\",\"scope\":\"FULL\",\"name\":\"BCA X5\",\"code\":\"" + bcaCode + "\"}");
        JsonNode bca = singleListedExam(bcaCode);
        assertThat(bca.path("hasEnglishOption").asBoolean()).isTrue();
        assertThat(bca.path("durationMinutes").asInt()).isEqualTo(180);
        assertThat(bca.path("totalDurationMinutes").asInt()).isEqualTo(180);
        assertThat(bca.path("choiceParts")).hasSize(1);
        JsonNode bcaOptions = bca.path("choiceParts").get(0).path("options");
        assertThat(bcaOptions).hasSize(1);
        assertThat(bcaOptions.get(0).path("kind").asText()).isEqualTo("COMBINATION");
        assertThat(bcaOptions.get(0).path("combinationCount").asInt()).isGreaterThanOrEqualTo(4);

        String vactCode = "X5-VACT-" + shortId();
        createExam("{\"kind\":\"VACT\",\"scope\":\"FULL\",\"name\":\"VACT X5\",\"code\":\"" + vactCode + "\"}");
        JsonNode vact = singleListedExam(vactCode);
        assertThat(vact.path("hasEnglishOption").asBoolean()).isTrue();
        assertThat(vact.path("choiceParts")).isEmpty();

        String infoCode = "X5-TIN-" + shortId();
        createExam("{\"kind\":\"THPTQG\",\"scope\":\"SUBJECT\",\"subjectCode\":\"INFORMATICS\","
                + "\"name\":\"Tin hoc X5\",\"code\":\"" + infoCode + "\"}");
        JsonNode info = singleListedExam(infoCode);
        assertThat(info.path("choiceParts")).hasSize(1);
        JsonNode branches = info.path("choiceParts").get(0).path("options");
        assertThat(branches).hasSize(2);
        assertThat(branches.get(0).path("kind").asText()).isEqualTo("BRANCH");
        assertThat(branches.get(0).path("code").asText()).isEqualTo("CS");
        assertThat(branches.get(0).path("nameVi").asText()).isEqualTo("Khoa học máy tính");
        assertThat(branches.get(0).path("nameEn").asText()).isEqualTo("Computer science");
        assertThat(branches.get(1).path("kind").asText()).isEqualTo("BRANCH");
        assertThat(branches.get(1).path("code").asText()).isEqualTo("ICT");
        assertThat(branches.get(1).path("nameVi").asText()).isEqualTo("Tin học ứng dụng");
        assertThat(branches.get(1).path("nameEn").asText()).isEqualTo("Applied informatics");
    }

    @Test
    void red_missingPartDurationMultipleChoicePartsAndUnpublishedDraftUseWorkingStructure() throws Exception {
        String code = "X5-DRAFT-" + shortId();
        JsonNode created = createExam("{\"kind\":\"HSA\",\"scope\":\"FULL\",\"name\":\"HSA Draft X5\",\"code\":\""
                + code + "\"}");
        String examId = created.path("id").asText();

        // Simulate a published exam that later received unpublished working structure edits.
        jdbc.update("UPDATE exam.exam SET status = 'PUBLISHED', serving_version = 1, has_unpublished_changes = false "
                + "WHERE id = CAST(? AS uuid)", examId);

        JsonNode structure = mapper.readTree(mockMvc.perform(get("/api/v1/admin/exams/" + examId + "/structure")
                        .with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());

        // 1) Edit working structure: unset duration on part 2 and add a second choice part (branches on part 2).
        ArrayNode parts = (ArrayNode) structure.path("parts").deepCopy();
        ObjectNode part2 = (ObjectNode) parts.get(1);
        part2.putNull("durationMinutes");
        ObjectNode part2Participation = mapper.createObjectNode();
        part2Participation.put("mode", "CHOICE");
        part2Participation.put("choose", 1);
        part2.set("participation", part2Participation);
        ArrayNode part2Options = mapper.createArrayNode();
        ObjectNode optA = mapper.createObjectNode();
        optA.put("id", UUID.randomUUID().toString());
        optA.put("kind", "BRANCH");
        optA.put("code", "CS");
        optA.put("name", "Khoa học máy tính");
        optA.putArray("sections");
        optA.putArray("blocks");
        ObjectNode optB = mapper.createObjectNode();
        optB.put("id", UUID.randomUUID().toString());
        optB.put("kind", "BRANCH");
        optB.put("code", "ICT");
        optB.put("name", "Tin học ứng dụng");
        optB.putArray("sections");
        optB.putArray("blocks");
        part2Options.add(optA).add(optB);
        part2.set("options", part2Options);

        ObjectNode saveMissing = mapper.createObjectNode();
        saveMissing.set("parts", parts);
        saveMissing.put("expectedRevision", structure.path("revision").asLong());
        JsonNode saved1 = mapper.readTree(mockMvc.perform(put("/api/v1/admin/exams/" + examId + "/structure")
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(saveMissing.toString()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());

        JsonNode itemWithMissingDuration = singleListedExam(code);
        assertThat(itemWithMissingDuration.path("hasUnpublishedChanges").asBoolean()).isTrue();
        assertThat(itemWithMissingDuration.path("totalDurationMinutes").isNull()).isTrue();
        assertThat(itemWithMissingDuration.path("choiceParts")).hasSize(2);
        assertThat(itemWithMissingDuration.path("choiceParts").get(0).path("partOrder").asInt()).isEqualTo(2);
        assertThat(itemWithMissingDuration.path("choiceParts").get(1).path("partOrder").asInt()).isEqualTo(3);

        // 2) Set part 2 duration to 45 -> total becomes 75 + 45 + 60 = 180 on the unpublished working copy.
        ArrayNode partsWithDur = (ArrayNode) saved1.path("parts").deepCopy();
        ((ObjectNode) partsWithDur.get(1)).put("durationMinutes", 45);
        ObjectNode saveComplete = mapper.createObjectNode();
        saveComplete.set("parts", partsWithDur);
        saveComplete.put("expectedRevision", saved1.path("revision").asLong());
        mockMvc.perform(put("/api/v1/admin/exams/" + examId + "/structure")
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(saveComplete.toString()))
                .andExpect(status().isOk());

        JsonNode itemUpdated = singleListedExam(code);
        assertThat(itemUpdated.path("hasUnpublishedChanges").asBoolean()).isTrue();
        assertThat(itemUpdated.path("totalDurationMinutes").asInt()).isEqualTo(180);
    }

    @Test
    void listExamsDoesNotCauseNPlusOneQueries() throws Exception {
        String prefix = "X5N1-" + shortId();
        createExam("{\"kind\":\"HSA\",\"scope\":\"FULL\",\"name\":\"HSA 1\",\"code\":\"" + prefix + "-01\"}");
        createExam("{\"kind\":\"QDA\",\"scope\":\"FULL\",\"name\":\"QDA 1\",\"code\":\"" + prefix + "-02\"}");

        // Warm up once, then measure for 2 rows.
        listByPrefix(prefix);
        int queriesFor2 = measureListQueries(prefix, 2);

        List<String> extraBodies = List.of(
                "{\"kind\":\"HSA\",\"scope\":\"FULL\",\"name\":\"HSA 2\",\"code\":\"" + prefix + "-03\"}",
                "{\"kind\":\"QDA\",\"scope\":\"FULL\",\"name\":\"QDA 2\",\"code\":\"" + prefix + "-04\"}",
                "{\"kind\":\"BCA\",\"scope\":\"FULL\",\"name\":\"BCA 1\",\"code\":\"" + prefix + "-05\"}",
                "{\"kind\":\"VACT\",\"scope\":\"FULL\",\"name\":\"VACT 1\",\"code\":\"" + prefix + "-06\"}",
                "{\"kind\":\"THPTQG\",\"scope\":\"SUBJECT\",\"subjectCode\":\"INFORMATICS\",\"name\":\"TIN 1\",\"code\":\"" + prefix + "-07\"}",
                "{\"kind\":\"HSA\",\"scope\":\"FULL\",\"name\":\"HSA 3\",\"code\":\"" + prefix + "-08\"}",
                "{\"kind\":\"QDA\",\"scope\":\"FULL\",\"name\":\"QDA 3\",\"code\":\"" + prefix + "-09\"}",
                "{\"kind\":\"BCA\",\"scope\":\"FULL\",\"name\":\"BCA 2\",\"code\":\"" + prefix + "-10\"}");
        for (String body : extraBodies) {
            createExam(body);
        }

        int queriesFor10 = measureListQueries(prefix, 10);
        assertThat(queriesFor10)
                .as("SQL query count must stay constant when row count grows from 2 to 10 (no N+1)")
                .isEqualTo(queriesFor2);
    }

    private int measureListQueries(String prefix, int expectedCount) throws Exception {
        SqlCounter.COUNT.set(0);
        SqlCounter.active = true;
        JsonNode page;
        try {
            page = listByPrefix(prefix);
        } finally {
            SqlCounter.active = false;
        }
        assertThat(page.path("items")).hasSize(expectedCount);
        List<JsonNode> withChoices = new ArrayList<>();
        page.path("items").forEach(item -> {
            if (item.path("choiceParts").size() > 0) withChoices.add(item);
        });
        assertThat(withChoices).isNotEmpty();
        return SqlCounter.COUNT.get();
    }

    private JsonNode createExam(String body) throws Exception {
        String response = mockMvc.perform(post("/api/v1/admin/exams")
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return mapper.readTree(response);
    }

    private JsonNode listByPrefix(String q) throws Exception {
        String response = mockMvc.perform(get("/api/v1/admin/exams")
                        .param("q", q)
                        .param("size", "20")
                        .with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return mapper.readTree(response);
    }

    private JsonNode singleListedExam(String code) throws Exception {
        JsonNode page = listByPrefix(code);
        assertThat(page.path("items")).hasSize(1);
        return page.path("items").get(0);
    }

    private static String shortId() {
        return UUID.randomUUID().toString().substring(0, 8).toUpperCase();
    }
}
