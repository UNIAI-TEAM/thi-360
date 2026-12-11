package vn.unicom.thi360.exam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort;
import vn.unicom.thi360.questionbank.spi.QuestionType;

@Transactional
class ExamCreateIT extends AbstractIntegrationTest {
    @Autowired private ObjectMapper mapper;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private EntityManager entityManager;
    @Autowired private QuestionSourcePort questionSource;

    @Test
    void allKindsAllowedScopes() throws Exception {
        String[][] cases = {
                {"HSA", "FULL"}, {"HSA", "PART"}, {"QDA", "FULL"},
                {"BCA", "FULL"}, {"VACT", "FULL"}, {"SPT", "SUBJECT"},
                {"SP2E", "SUBJECT"}, {"THPTQG", "SUBJECT"}
        };
        for (String[] c : cases) {
            String code = c[0] + "-" + UUID.randomUUID().toString().substring(0, 8);
            String selection = switch (c[1]) {
                case "PART" -> ",\"partCode\":\"TOAN\"";
                case "SUBJECT" -> "SPT".equals(c[0])
                        ? ",\"subjectCode\":\"TOAN\",\"durationMinutes\":90"
                        : ",\"subjectCode\":\"TOAN\"";
                default -> "";
            };
            mockMvc.perform(post("/api/v1/admin/exams")
                            .with(asUser(Permissions.EXAM_MODIFY))
                            .header("Idempotency-Key", UUID.randomUUID().toString())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"kind\":\"" + c[0] + "\",\"scope\":\"" + c[1]
                                    + "\",\"name\":\"Draft\",\"code\":\"" + code + "\"" + selection + "}"))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.kind").value(c[0]))
                    .andExpect(jsonPath("$.scope").value(c[1]));
        }
    }

    /** TSA AC 8: không có mẫu ôn, máy chủ tạo cấu trúc trống như mọi kỳ. */
    @Test
    void createsATsaReviewWithoutATemplate() throws Exception {
        String body = "{\"kind\":\"TSA\",\"scope\":\"SUBJECT\",\"subjectCode\":\"LY\",\"buildMode\":\"REVIEW\","
                + "\"name\":\"Draft\",\"code\":\"T-" + UUID.randomUUID().toString().substring(0, 8) + "\"}";
        mockMvc.perform(post("/api/v1/admin/exams").with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.templateCode").doesNotExist())
                .andExpect(jsonPath("$.questionCount").value(0));
    }

    @Test
    void createsHsaDraftFromLatestTemplate() throws Exception {
        String code = "HSA-F-" + UUID.randomUUID().toString().substring(0, 8);
        mockMvc.perform(post("/api/v1/admin/exams")
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"HSA\",\"scope\":\"FULL\",\"name\":\"Draft\",\"code\":\"" + code + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.scope").value("FULL"))
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.templateCode").value("HSA_FULL"))
                .andExpect(jsonPath("$.parts[0].sections[0].subjectCode").value("TOAN"));
    }

    @Test
    void rejectsFullThptqgScope() throws Exception {
        String code = "THPT-F-" + UUID.randomUUID().toString().substring(0, 8);
        mockMvc.perform(post("/api/v1/admin/exams")
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"THPTQG\",\"scope\":\"FULL\",\"name\":\"Draft\",\"code\":\"" + code + "\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("EXAM_SCOPE_NOT_ALLOWED"));
    }

    @Test
    void createsThptqgPartAndScopedVactTemplates() throws Exception {
        String[][] cases = {
                {"THPTQG", "PART", "\"partCode\":\"P3\",\"subjectCode\":\"DIA\"", "THPTQG_GEOGRAPHY_2025", "6", "1.5"},
                {"VACT", "PART", "\"partCode\":\"LOGIC\"", "VACT_PART_LOGIC", "12", "120"},
                {"VACT", "SUBJECT", "\"subjectCode\":\"ANH\"", "VACT_SUBJECT_ANH", "30", "300"},
                {"VACT", "SUBJECT", "\"subjectCode\":\"TOAN\"", "VACT_SUBJECT_TOAN", "30", "300"}
        };
        for (String[] c : cases) {
            String body = "{\"kind\":\"" + c[0] + "\",\"scope\":\"" + c[1] + "\"," + c[2]
                    + ",\"durationMinutes\":30,\"name\":\"Draft\",\"code\":\"T-" + UUID.randomUUID().toString().substring(0, 8) + "\"}";
            var result = mockMvc.perform(post("/api/v1/admin/exams").with(asUser(Permissions.EXAM_MODIFY))
                            .header("Idempotency-Key", UUID.randomUUID().toString())
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isCreated()).andExpect(jsonPath("$.templateCode").value(c[3]))
                    .andExpect(jsonPath("$.questionCount").value(Integer.parseInt(c[4])))
                    .andExpect(jsonPath("$.maxScore").value(Double.parseDouble(c[5])))
                    .andReturn().getResponse().getContentAsString();
            if ("THPTQG".equals(c[0])) {
                org.assertj.core.api.Assertions.assertThat(mapper.readTree(result).path("practiceScoring").asText())
                        .isEqualTo("RAW");
            }
        }
    }

    @Test
    void scopedSharedTemplatesRequireDuration() throws Exception {
        for (String selection : new String[]{
                "\"kind\":\"THPTQG\",\"scope\":\"PART\",\"partCode\":\"P3\",\"subjectCode\":\"DIA\"",
                "\"kind\":\"VACT\",\"scope\":\"PART\",\"partCode\":\"LOGIC\"",
                "\"kind\":\"VACT\",\"scope\":\"SUBJECT\",\"subjectCode\":\"ANH\""}) {
            mockMvc.perform(post("/api/v1/admin/exams").with(asUser(Permissions.EXAM_MODIFY))
                            .header("Idempotency-Key", UUID.randomUUID().toString())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{" + selection + ",\"name\":\"Draft\",\"code\":\"T-" + UUID.randomUUID().toString().substring(0, 8) + "\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.fieldErrors[0].field").value("durationMinutes"))
                    .andExpect(jsonPath("$.fieldErrors[0].code").value("EXAM_DURATION_REQUIRED"));
        }
    }

    /** uniworkos 1771: a review sets its duration and scale on the structure screen, so step 1 sends neither. */
    @Test
    void sharedReviewIsCreatedWithoutDurationAndTakesThemLater() throws Exception {
        String created = mockMvc.perform(post("/api/v1/admin/exams").with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"VACT\",\"scope\":\"SUBJECT\",\"subjectCode\":\"ANH\","
                                + "\"buildMode\":\"REVIEW\",\"name\":\"Review\",\"code\":\"T-" + UUID.randomUUID().toString().substring(0, 8) + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.timing").value("SHARED"))
                .andExpect(jsonPath("$.durationMinutes").doesNotExist())
                .andExpect(jsonPath("$.maxScore").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        var exam = mapper.readTree(created);
        mockMvc.perform(patch("/api/v1/admin/exams/{id}", exam.path("id").asText()).with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"durationMinutes\":30,\"maxScore\":10,\"expectedRevision\":"
                                + exam.path("revision").asLong() + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.durationMinutes").value(30))
                .andExpect(jsonPath("$.maxScore").value(10));
    }

    @Test
    void createsThptqgReviewFromReviewTemplate() throws Exception {
        mockMvc.perform(post("/api/v1/admin/exams").with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"THPTQG\",\"scope\":\"SUBJECT\",\"subjectCode\":\"DIA\","
                                + "\"buildMode\":\"REVIEW\",\"name\":\"Review\",\"code\":\"T-" + UUID.randomUUID().toString().substring(0, 8) + "\"}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.templateCode").value("THPTQG_REVIEW"));
    }

    @Test
    void vactReviewEnablesAllChildrenInScope() throws Exception {
        mockMvc.perform(post("/api/v1/admin/exams").with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"VACT\",\"scope\":\"SUBJECT\",\"subjectCode\":\"ANH\","
                                + "\"buildMode\":\"REVIEW\",\"durationMinutes\":45,\"name\":\"Review\",\"code\":\"T-" + UUID.randomUUID().toString().substring(0, 8) + "\"}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.templateCode").value("VACT_REVIEW"))
                .andExpect(jsonPath("$.parts[0].sections[0].knowledgeScope.everyChildInScope").value(true));
    }

    @Test
    void thptqgEnglishStructurePresentsSequentialBlockRanges() throws Exception {
        String created = mockMvc.perform(post("/api/v1/admin/exams").with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"THPTQG\",\"scope\":\"SUBJECT\",\"subjectCode\":\"ANH\","
                                + "\"name\":\"English\",\"code\":\"T-" + UUID.randomUUID().toString().substring(0, 8) + "\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String id = mapper.readTree(created).path("id").asText();
        var structure = mapper.readTree(mockMvc.perform(get("/api/v1/admin/exams/{id}/structure", id)
                        .with(asUser(Permissions.EXAM_VIEW))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        var blocks = structure.path("parts").get(0).path("sections").get(0).path("blocks");
        org.assertj.core.api.Assertions.assertThat(blocks.size()).isEqualTo(6);
        int[] starts = {1, 7, 13, 18, 23, 31};
        int[] ends = {6, 12, 17, 22, 30, 40};
        for (int i = 0; i < starts.length; i++) {
            org.assertj.core.api.Assertions.assertThat(blocks.get(i).path("positionRange").path("from").asInt()).isEqualTo(starts[i]);
            org.assertj.core.api.Assertions.assertThat(blocks.get(i).path("positionRange").path("to").asInt()).isEqualTo(ends[i]);
            org.assertj.core.api.Assertions.assertThat(blocks.get(i).path("requiredPointsPerQuestion").decimalValue())
                    .isEqualByComparingTo("0.25");
        }
        // V202612071200 (uniworkos 1761): the THPTQG English rows carry no default labels any more.
        for (int i = 0; i < starts.length; i++) {
            org.assertj.core.api.Assertions.assertThat(blocks.get(i).path("tagCodes")).isEmpty();
            if (i != 2) {
                org.assertj.core.api.Assertions.assertThat(blocks.get(i).path("childAnswerType").asText())
                        .isEqualTo("SINGLE_CHOICE");
            }
        }
    }

    @Test
    void thptqgEnglishLastBlockRejectsManyShortReadingSets() throws Exception {
        UUID node = jdbc.queryForObject("SELECT id FROM catalog.catalog_item WHERE code='TEST-TOAN-HEP'", UUID.class);
        jdbc.update("""
                INSERT INTO catalog.catalog_item_ref (item_id, ref_item_id)
                SELECT ?, id FROM catalog.catalog_item WHERE code='ANH'
                  AND group_id='00000000-0000-7000-8100-000000000002'
                ON CONFLICT DO NOTHING
                """, node);
        jdbc.update("""
                INSERT INTO questionbank.question_knowledge (question_id, knowledge_item_id, is_primary)
                SELECT id, ?, false FROM questionbank.question
                WHERE code LIKE 'TESTQ-ANH-READ-S%' AND parent_id IS NULL AND status='READY'
                ON CONFLICT DO NOTHING
                """, node);
        jdbc.update("""
                INSERT INTO questionbank.question_tag (question_id, tag_item_id)
                SELECT q.id, tag.id FROM questionbank.question q
                JOIN catalog.catalog_item tag ON tag.code='ANH_DOC_HIEU'
                WHERE q.code LIKE 'TESTQ-ANH-READ-S%' AND q.parent_id IS NULL AND q.status='READY'
                ON CONFLICT DO NOTHING
                """);
        jdbc.update("""
                UPDATE questionbank.question SET points=0.25
                WHERE parent_id IN (SELECT id FROM questionbank.question
                    WHERE code LIKE 'TESTQ-ANH-READ-S%' AND parent_id IS NULL AND status='READY')
                """);
        assertThatShortReadingPool(node);
        String created = mockMvc.perform(post("/api/v1/admin/exams").with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"THPTQG\",\"scope\":\"SUBJECT\",\"subjectCode\":\"ANH\","
                                + "\"name\":\"English\",\"code\":\"T-" + UUID.randomUUID().toString().substring(0, 8) + "\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        UUID id = UUID.fromString(mapper.readTree(created).path("id").asText());
        var structure = mapper.readTree(mockMvc.perform(get("/api/v1/admin/exams/{id}/structure", id)
                        .with(asUser(Permissions.EXAM_VIEW))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        var parts = (com.fasterxml.jackson.databind.node.ArrayNode) structure.path("parts").deepCopy();
        var block = (com.fasterxml.jackson.databind.node.ObjectNode) parts.get(0).path("sections").get(0).path("blocks").get(5);
        String blockId = block.path("id").asText();
        var scope = block.putObject("knowledgeScope");
        scope.putArray("nodeIds").add(node.toString());
        scope.putArray("competencyCodes");
        var request = mapper.createObjectNode().put("expectedRevision", structure.path("revision").asLong());
        request.set("parts", parts);
        mockMvc.perform(put("/api/v1/admin/exams/{id}/structure", id).with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON).content(request.toString()))
                .andExpect(status().isOk());
        var result = mapper.readTree(mockMvc.perform(post("/api/v1/admin/exams/{id}/check", id)
                        .with(asUser(Permissions.EXAM_MODIFY))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        org.assertj.core.api.Assertions.assertThat(result.path("status").asText()).isEqualTo("INVALID");
        var issues = result.path("groups").findValues("issues").stream()
                .flatMap(array -> java.util.stream.StreamSupport.stream(array.spliterator(), false))
                .filter(issue -> "SET_SHORTAGE".equals(issue.path("code").asText())
                        && blockId.equals(issue.path("blockId").asText())).toList();
        org.assertj.core.api.Assertions.assertThat(issues).hasSize(1);
        org.assertj.core.api.Assertions.assertThat(issues.getFirst().path("required").asInt()).isEqualTo(1);
        org.assertj.core.api.Assertions.assertThat(issues.getFirst().path("available").asInt()).isZero();
    }

    /** The pool the solver filters for block 6: eligible units exist, but only in sets smaller than 10. */
    private void assertThatShortReadingPool(UUID node) {
        UUID english = jdbc.queryForObject("""
                SELECT id FROM catalog.catalog_item
                WHERE group_id = '00000000-0000-7000-8100-000000000002' AND code = 'ANH' AND status = 1
                """, UUID.class);
        var filter = new QuestionSourcePort.Filter(english, List.of(List.of(node)), List.of(),
                QuestionType.QUESTION_SET, QuestionType.SINGLE_CHOICE, List.of("ANH_DOC_HIEU"), List.of(),
                null, List.of(), List.of());
        var candidates = questionSource.findCandidates(filter, 100_000);
        org.assertj.core.api.Assertions.assertThat(candidates).isNotEmpty();
        org.assertj.core.api.Assertions.assertThat(candidates.stream().mapToInt(c -> c.units().size()).sum())
                .isGreaterThan(10);
        org.assertj.core.api.Assertions.assertThat(candidates).allMatch(c -> c.units().size() < 10);
    }

    @Test
    void reloadingAThptqgPartTemplateKeepsOnlyThatPartAndItsDuration() throws Exception {
        String created = mockMvc.perform(post("/api/v1/admin/exams").with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"THPTQG\",\"scope\":\"PART\",\"partCode\":\"P3\",\"subjectCode\":\"DIA\","
                                + "\"durationMinutes\":30,\"name\":\"Part\",\"code\":\"T-"
                                + UUID.randomUUID().toString().substring(0, 8) + "\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String id = mapper.readTree(created).path("id").asText();
        long revision = revisionOf(id);
        var reloaded = mapper.readTree(mockMvc.perform(post("/api/v1/admin/exams/{id}/structure/template", id)
                        .with(asUser(Permissions.EXAM_MODIFY)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"templateCode\":\"THPTQG_GEOGRAPHY_2025\",\"confirmReplace\":true,"
                                + "\"overviewPolicy\":\"USE_TEMPLATE\",\"expectedRevision\":" + revision + "}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        org.assertj.core.api.Assertions.assertThat(reloaded.path("parts").size()).isEqualTo(1);
        org.assertj.core.api.Assertions.assertThat(reloaded.path("parts").get(0).path("order").asInt()).isEqualTo(3);
        org.assertj.core.api.Assertions.assertThat(reloaded.path("parts").get(0).path("questionCount").asInt()).isEqualTo(6);
        mockMvc.perform(get("/api/v1/admin/exams/{id}", id).with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.durationMinutes").value(30))
                .andExpect(jsonPath("$.questionCount").value(6))
                .andExpect(jsonPath("$.maxScore").value(1.5));
        long next = revisionOf(id);
        for (String other : new String[]{"THPTQG_PHYSICS_2025", "VACT_FULL"}) {
            mockMvc.perform(post("/api/v1/admin/exams/{id}/structure/template", id)
                            .with(asUser(Permissions.EXAM_MODIFY)).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"templateCode\":\"" + other + "\",\"confirmReplace\":true,"
                                    + "\"overviewPolicy\":\"USE_TEMPLATE\",\"expectedRevision\":" + next + "}"))
                    .andExpect(status().isUnprocessableEntity())
                    .andExpect(jsonPath("$.code").value("EXAM_TEMPLATE_MISMATCH"));
        }
    }

    // ------------------------------------------------------------------ UNI-3060: một hoặc nhiều phần

    @Test
    void aPartExamOfSeveralKindPartsJoinsTheirTemplatesInTheChosenOrderAndAddsUpPoints() throws Exception {
        var math = createPart("HSA", "[\"TOAN\"]", null);
        var literature = createPart("HSA", "[\"VAN\"]", null);
        var both = createPart("HSA", "[\"TOAN\",\"VAN\"]", null);
        assertThat(both.path("scope").asText()).isEqualTo("PART");
        assertThat(both.path("partCode").asText()).isEqualTo("TOAN");
        assertThat(mapper.convertValue(both.path("partCodes"), List.class)).containsExactly("TOAN", "VAN");
        assertThat(both.path("templateCode").asText()).isEqualTo("HSA_PART_MATH");
        assertThat(both.path("parts")).hasSize(2);
        assertThat(both.path("parts").get(0).path("name").asText())
                .isEqualTo(math.path("parts").get(0).path("name").asText());
        assertThat(both.path("parts").get(1).path("name").asText())
                .isEqualTo(literature.path("parts").get(0).path("name").asText());
        assertThat(both.path("parts").get(0).path("order").asInt()).isEqualTo(1);
        assertThat(both.path("parts").get(1).path("order").asInt()).isEqualTo(2);
        assertThat(both.path("parts").get(0).path("id").asText())
                .isNotEqualTo(both.path("parts").get(1).path("id").asText());
        assertThat(both.path("questionCount").asInt())
                .isEqualTo(math.path("questionCount").asInt() + literature.path("questionCount").asInt());
        assertThat(both.path("maxScore").decimalValue())
                .isEqualByComparingTo(math.path("maxScore").decimalValue().add(literature.path("maxScore").decimalValue()));
        Integer stored = jdbc.queryForObject("SELECT duration_minutes FROM exam.exam WHERE id = ?::uuid", Integer.class,
                both.path("id").asText());
        Integer mathMinutes = jdbc.queryForObject("SELECT duration_minutes FROM exam.exam WHERE id = ?::uuid",
                Integer.class, math.path("id").asText());
        Integer literatureMinutes = jdbc.queryForObject("SELECT duration_minutes FROM exam.exam WHERE id = ?::uuid",
                Integer.class, literature.path("id").asText());
        assertThat(stored).isEqualTo(mathMinutes + literatureMinutes);
        assertThat(jdbc.queryForObject("SELECT array_to_string(part_codes, ',') FROM exam.exam WHERE id = ?::uuid",
                String.class, both.path("id").asText())).isEqualTo("TOAN,VAN");

        var reversed = createPart("HSA", "[\"VAN\",\"TOAN\"]", null);
        assertThat(mapper.convertValue(reversed.path("partCodes"), List.class)).containsExactly("VAN", "TOAN");
        assertThat(reversed.path("parts").get(0).path("name").asText())
                .isEqualTo(literature.path("parts").get(0).path("name").asText());
    }

    @Test
    void aSharedClockPartExamOfSeveralPartsAddsUpTheTemplateScales() throws Exception {
        var both = createPart("VACT", "[\"LANGUAGE\",\"LOGIC\"]", 60);
        assertThat(both.path("parts")).hasSize(2);
        assertThat(both.path("durationMinutes").asInt()).isEqualTo(60);
        assertThat(both.path("maxScore").decimalValue()).isEqualByComparingTo("720");
    }

    @Test
    void vactPartsAreLanguageMathLogicAndReasoningAndAllFourMakeTheWholeExam() throws Exception {
        // uniworkos 1768: Toán học has its own part template; Tư duy khoa học is Logic plus Suy luận.
        var math = createPart("VACT", "[\"TOAN\"]", 60);
        assertThat(math.path("templateCode").asText()).isEqualTo("VACT_PART_TOAN");
        assertThat(math.path("questionCount").asInt()).isEqualTo(30);
        assertThat(math.path("maxScore").decimalValue()).isEqualByComparingTo("300");
        var all = createPart("VACT", "[\"LANGUAGE\",\"TOAN\",\"LOGIC\",\"REASONING\"]", 150);
        assertThat(all.path("parts")).hasSize(4);
        assertThat(all.path("questionCount").asInt()).isEqualTo(120);
        assertThat(all.path("maxScore").decimalValue()).isEqualByComparingTo("1200");
        String code = "M-" + UUID.randomUUID().toString().substring(0, 8);
        mockMvc.perform(post("/api/v1/admin/exams").with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"VACT\",\"scope\":\"PART\",\"partCodes\":[\"THINKING\"],"
                                + "\"durationMinutes\":60,\"name\":\"Draft\",\"code\":\"" + code + "\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("EXAM_PART_OR_SUBJECT_REQUIRED"));
    }

    @Test
    void aPartExamWithAnUnknownPartAmongSeveralIsRejectedAndNoPartIsRequired() throws Exception {
        String code = "M-" + UUID.randomUUID().toString().substring(0, 8);
        mockMvc.perform(post("/api/v1/admin/exams").with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"HSA\",\"scope\":\"PART\",\"partCodes\":[\"TOAN\",\"UNKNOWN\"],"
                                + "\"name\":\"Draft\",\"code\":\"" + code + "\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("EXAM_PART_OR_SUBJECT_REQUIRED"));
        mockMvc.perform(post("/api/v1/admin/exams").with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"HSA\",\"scope\":\"PART\",\"partCodes\":[],"
                                + "\"name\":\"Draft\",\"code\":\"" + code + "\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("EXAM_PART_OR_SUBJECT_REQUIRED"));
    }

    @Test
    void changingThePartsOfADraftReloadsEveryChosenPartAndTheListShowsThem() throws Exception {
        var single = createPart("HSA", "[\"TOAN\"]", null);
        String id = single.path("id").asText();
        var patched = patchExam(id, "{\"partCodes\":[\"TOAN\",\"SCIENCE\"],\"confirmReplace\":true,"
                + "\"expectedRevision\":" + single.path("revision").asLong() + "}");
        assertThat(mapper.convertValue(patched.path("partCodes"), List.class)).containsExactly("TOAN", "SCIENCE");
        assertThat(patched.path("parts")).hasSize(2);
        assertThat(patched.path("maxScore").decimalValue()).isEqualByComparingTo("100");
        mockMvc.perform(get("/api/v1/admin/exams").with(asUser(Permissions.EXAM_VIEW))
                        .param("q", single.path("code").asText()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].partCode").value("TOAN"))
                .andExpect(jsonPath("$.items[0].partCodes[0]").value("TOAN"))
                .andExpect(jsonPath("$.items[0].partCodes[1]").value("SCIENCE"));

        // Reloading one of the part templates keeps both parts.
        loadTemplate(id, "HSA_PART_SCIENCE");
        var reloaded = mapper.readTree(mockMvc.perform(get("/api/v1/admin/exams/{id}/structure", id)
                        .with(asUser(Permissions.EXAM_VIEW))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(reloaded.path("parts")).hasSize(2);
        mockMvc.perform(get("/api/v1/admin/exams/{id}", id).with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(jsonPath("$.maxScore").value(100));
    }

    @Test
    void aNewStepOneSetupStartsANewCheckFlowWithoutTheOldResultOrRun() throws Exception {
        // uniworkos 1772: the check of the old setup is neither shown nor finished into the new flow.
        var single = createPart("HSA", "[\"TOAN\"]", null);
        String id = single.path("id").asText();
        String checkUrl = "/api/v1/admin/exams/" + id + "/check";
        mockMvc.perform(post(checkUrl).with(asUser(Permissions.EXAM_MODIFY))).andExpect(status().isOk());
        mockMvc.perform(get(checkUrl).with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").exists());
        UUID running = UUID.randomUUID();
        jdbc.update("INSERT INTO exam.exam_check_job (id,exam_id,state,started_by,started_at) "
                + "VALUES (?,?,'RUNNING',?,now())", running, UUID.fromString(id), UUID.randomUUID());
        long revision = mapper.readTree(mockMvc.perform(get("/api/v1/admin/exams/{id}", id)
                        .with(asUser(Permissions.EXAM_VIEW))).andReturn().getResponse().getContentAsString())
                .path("revision").asLong();

        patchExam(id, "{\"partCodes\":[\"TOAN\",\"SCIENCE\"],\"confirmReplace\":true,"
                + "\"expectedRevision\":" + revision + "}");

        assertThat(mockMvc.perform(get(checkUrl).with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).isEqualTo("null");
        mockMvc.perform(get("/api/v1/admin/exams/{id}", id).with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(jsonPath("$.check.status").value("UNCHECKED"));
        mockMvc.perform(get("/api/v1/admin/exams").with(asUser(Permissions.EXAM_VIEW))
                        .param("q", single.path("code").asText()).param("checkStatus", "UNCHECKED"))
                .andExpect(jsonPath("$.items[0].id").value(id));
        assertThat(jdbc.queryForMap("SELECT state, error_code FROM exam.exam_check_job WHERE id = ?", running))
                .containsEntry("state", "FAILED").containsEntry("error_code", "CHECK_RUN_ABANDONED");
        // A check of the new setup is shown again.
        mockMvc.perform(post(checkUrl).with(asUser(Permissions.EXAM_MODIFY))).andExpect(status().isOk());
        mockMvc.perform(get(checkUrl).with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.stale").value(false));
    }

    @Test
    void suggestsACodeNamingEveryChosenPart() throws Exception {
        mockMvc.perform(get("/api/v1/admin/exams/suggested-code")
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .param("kind", "HSA").param("scope", "PART").param("partCodes", "TOAN", "VAN"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(org.hamcrest.Matchers.matchesPattern("HSA-P-TOAN-VAN-[0-9]{3,}")));
    }

    private com.fasterxml.jackson.databind.JsonNode createPart(String kind, String partCodes, Integer minutes)
            throws Exception {
        return mapper.readTree(mockMvc.perform(post("/api/v1/admin/exams").with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"" + kind + "\",\"scope\":\"PART\",\"partCodes\":" + partCodes
                                + (minutes == null ? "" : ",\"durationMinutes\":" + minutes)
                                + ",\"name\":\"Multi\",\"code\":\"M-" + UUID.randomUUID().toString().substring(0, 8)
                                + "\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
    }

    @Test
    void suggestsUnusedCode() throws Exception {
        mockMvc.perform(get("/api/v1/admin/exams/suggested-code")
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .param("kind", "HSA").param("scope", "FULL"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(org.hamcrest.Matchers.matchesPattern("HSA-F-[0-9]{3,}")));
    }

    @Test
    void vactReferenceScaleIsRetainedByCreateAndDuplicate() throws Exception {
        String code = "VACT-F-" + UUID.randomUUID().toString().substring(0, 8);
        String created = mockMvc.perform(post("/api/v1/admin/exams")
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"VACT\",\"scope\":\"FULL\",\"name\":\"Draft\",\"code\":\"" + code + "\"}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.referenceMax").value(1200))
                .andReturn().getResponse().getContentAsString();
        String id = mapper.readTree(created).path("id").asText();
        mockMvc.perform(get("/api/v1/admin/exams/" + id).with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.referenceMax").value(1200));
        mockMvc.perform(post("/api/v1/admin/exams/" + id + "/duplicate")
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Copy\"}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.referenceMax").value(1200));
    }

    @Test
    void changingToKindWithoutTemplateAppliesProfileDefaults() throws Exception {
        jdbc.update("UPDATE exam.exam_template SET active=false WHERE code='VACT_FULL'");
        String url = "/api/v1/admin/exams/00000000-0000-7000-8700-000000000001";
        var before = mapper.readTree(mockMvc.perform(get(url).with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        String revision = before.path("revision").asText();
        mockMvc.perform(patch(url).with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"VACT\",\"expectedRevision\":" + revision + "}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(patch(url).with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"VACT\",\"durationMinutes\":150,\"expectedRevision\":" + revision + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.timing").value("SHARED"))
                .andExpect(jsonPath("$.durationMinutes").value(150))
                .andExpect(jsonPath("$.referenceMax").value(1200))
                .andExpect(jsonPath("$.practiceScoring").value("LINEAR"))
                .andExpect(jsonPath("$.maxScore").isEmpty())
                .andExpect(jsonPath("$.parts").isEmpty());
    }

    @Test
    void changingToKindWithActiveTemplateAppliesItsProfile() throws Exception {
        String url = "/api/v1/admin/exams/00000000-0000-7000-8700-000000000001";
        var before = mapper.readTree(mockMvc.perform(get(url).with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        String revision = before.path("revision").asText();
        mockMvc.perform(patch(url).with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"VACT\",\"expectedRevision\":" + revision + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.kind").value("VACT"))
                .andExpect(jsonPath("$.templateCode").value("VACT_FULL"))
                .andExpect(jsonPath("$.referenceMax").value(1200))
                .andExpect(jsonPath("$.practiceScoring").value("LINEAR"));
        mockMvc.perform(get(url).with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.templateCode").value("VACT_FULL"))
                .andExpect(jsonPath("$.referenceMax").value(1200))
                .andExpect(jsonPath("$.practiceScoring").value("LINEAR"));
    }

    @Test
    void partCodeFromTemplateCreates() throws Exception {
        String code = "HSA-P-" + UUID.randomUUID().toString().substring(0, 8);
        mockMvc.perform(post("/api/v1/admin/exams").with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"HSA\",\"scope\":\"PART\",\"partCode\":\"SCIENCE\","
                                + "\"name\":\"Draft\",\"code\":\"" + code + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.templateCode").value("HSA_PART_SCIENCE"));
    }

    @Test
    void partCodeNotInTemplates422() throws Exception {
        String code = "PART-" + UUID.randomUUID().toString().substring(0, 8);
        String request = "{\"kind\":\"HSA\",\"scope\":\"PART\",\"partCode\":\"UNKNOWN\","
                + "\"name\":\"Draft\",\"code\":\"" + code + "\"}";
        mockMvc.perform(post("/api/v1/admin/exams").with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content(request))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("EXAM_PART_OR_SUBJECT_REQUIRED"));
        // 2B §10 adds QDA's Toán part template, so keep the unknown part code.
        mockMvc.perform(post("/api/v1/admin/exams").with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(request.replace("\"HSA\"", "\"QDA\"")))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("EXAM_PART_OR_SUBJECT_REQUIRED"));
        jdbc.update("UPDATE exam.exam_template SET active=false WHERE code='HSA_PART_MATH'");
        mockMvc.perform(post("/api/v1/admin/exams").with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(request.replace("UNKNOWN", "TOAN")))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("EXAM_PART_OR_SUBJECT_REQUIRED"));
    }

    @Test
    void subjectActiveWithoutTemplateBlankStructure() throws Exception {
        jdbc.update("UPDATE exam.exam_template SET active=false WHERE kind_code='SPT' AND subject_code='TOAN'");
        String code = "SPT-S-" + UUID.randomUUID().toString().substring(0, 8);
        mockMvc.perform(post("/api/v1/admin/exams").with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"SPT\",\"scope\":\"SUBJECT\",\"subjectCode\":\"TOAN\","
                                + "\"name\":\"Draft\",\"code\":\"" + code + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.templateCode").isEmpty())
                .andExpect(jsonPath("$.parts").isEmpty());
    }

    @Test
    void subjectUnknown422() throws Exception {
        String code = "SPT-S-" + UUID.randomUUID().toString().substring(0, 8);
        String request = "{\"kind\":\"SPT\",\"scope\":\"SUBJECT\",\"subjectCode\":\"UNKNOWN\","
                + "\"name\":\"Draft\",\"code\":\"" + code + "\"}";
        mockMvc.perform(post("/api/v1/admin/exams").with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content(request))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("EXAM_PART_OR_SUBJECT_REQUIRED"));
        jdbc.update("UPDATE catalog.catalog_item SET status=2 WHERE code='TOAN' AND group_id="
                + "(SELECT id FROM catalog.catalog_group WHERE code='SUBJECT')");
        mockMvc.perform(post("/api/v1/admin/exams").with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content(request.replace("UNKNOWN", "TOAN")))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("EXAM_PART_OR_SUBJECT_REQUIRED"));
    }

    @Test
    void reloadingTheSplitMathTemplateReplacesAWholeSubjectDraft() throws Exception {
        String id = createMathDraft();
        // Put the draft back into its pre-split shape: one whole-subject part of 22 questions in 90 minutes.
        String legacy;
        try (var stream = getClass().getResourceAsStream("/db/migration/exam/V202611180652__exam_templates_ba_numbers.sql")) {
            String sql = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            String statement = sql.substring(0, sql.indexOf("WHERE code = 'THPTQG_MATH_2025'"));
            statement = statement.substring(statement.lastIndexOf("structure = '") + "structure = '".length());
            legacy = statement.substring(0, statement.lastIndexOf("'::jsonb")).replace("''", "'");
        }
        var legacyParts = mapper.readTree(legacy).path("parts");
        org.assertj.core.api.Assertions.assertThat(legacyParts.size()).isEqualTo(1);
        storeStructure(id, legacy);
        jdbc.update("UPDATE exam.exam SET timing = 'PER_PART', question_count = 22 WHERE id = CAST(? AS uuid)", id);
        var reloaded = reloadMath(id, "KEEP_EDITED");
        var parts = reloaded.path("parts");
        org.assertj.core.api.Assertions.assertThat(parts.size()).isEqualTo(3);
        int[] counts = {12, 4, 6};
        for (int i = 0; i < counts.length; i++) {
            org.assertj.core.api.Assertions.assertThat(parts.get(i).path("questionCount").asInt()).isEqualTo(counts[i]);
            org.assertj.core.api.Assertions.assertThat(parts.get(i).path("sections").get(0).path("questionCount").asInt())
                    .isEqualTo(counts[i]);
            org.assertj.core.api.Assertions.assertThat(parts.get(i).hasNonNull("durationMinutes")).isFalse();
            org.assertj.core.api.Assertions.assertThat(parts.get(i).path("id").asText())
                    .isNotEqualTo(legacyParts.get(0).path("id").asText());
        }
        mockMvc.perform(get("/api/v1/admin/exams/{id}", id).with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.timing").value("SHARED"))
                .andExpect(jsonPath("$.durationMinutes").value(90))
                .andExpect(jsonPath("$.questionCount").value(22));
        org.assertj.core.api.Assertions.assertThat(templateLoadFlag(id)).isEqualTo("true");
    }

    @Test
    void sameTopologyReloadKeepsGenuineEdits() throws Exception {
        String id = createMathDraft();
        editThirdPartCount(id, 5);
        long revision = revisionOf(id);
        mockMvc.perform(post("/api/v1/admin/exams/{id}/structure/template", id)
                        .with(asUser(Permissions.EXAM_MODIFY)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"templateCode\":\"THPTQG_MATH_2025\",\"confirmReplace\":true,"
                                + "\"expectedRevision\":" + revision + "}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("EXAM_OVERVIEW_CONFIRM"));
        var reloaded = reloadMath(id, "KEEP_EDITED");
        org.assertj.core.api.Assertions.assertThat(reloaded.path("parts").get(2).path("sections").get(0).path("questionCount").asInt()).isEqualTo(5);
        org.assertj.core.api.Assertions.assertThat(reloaded.path("parts").get(0).path("questionCount").asInt()).isEqualTo(12);
        org.assertj.core.api.Assertions.assertThat(templateLoadFlag(id)).isEqualTo("false");
    }

    @Test
    void oneSharedPartIdKeepsTheIdBasedReload() throws Exception {
        String id = createMathDraft();
        var document = mapper.readTree(jdbc.queryForObject(
                "SELECT parts::text FROM exam.exam_structure WHERE exam_id = CAST(? AS uuid)", String.class, id));
        var parts = (com.fasterxml.jackson.databind.node.ArrayNode) document.path("parts");
        // A different shape (one part instead of three) that still shares the first part id with the template.
        parts.remove(2);
        parts.remove(1);
        storeStructure(id, document.toString());
        reloadMath(id, "KEEP_EDITED");
        org.assertj.core.api.Assertions.assertThat(templateLoadFlag(id)).isEqualTo("false");
    }

    @Test
    void duplicatedDraftWithNewPartIdsAndSameShapeKeepsItsEdits() throws Exception {
        String id = createMathDraft();
        editThirdPartCount(id, 5);
        var original = mapper.readTree(mockMvc.perform(get("/api/v1/admin/exams/{id}/structure", id)
                .with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        String duplicateId = mapper.readTree(mockMvc.perform(post("/api/v1/admin/exams/{id}/duplicate", id)
                        .with(asUser(Permissions.EXAM_MODIFY)).header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Copy\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("id").asText();
        var copy = mapper.readTree(mockMvc.perform(get("/api/v1/admin/exams/{id}/structure", duplicateId)
                .with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        org.assertj.core.api.Assertions.assertThat(copy.path("parts").size()).isEqualTo(original.path("parts").size());
        for (int i = 0; i < copy.path("parts").size(); i++) {
            org.assertj.core.api.Assertions.assertThat(copy.path("parts").get(i).path("id").asText())
                    .isNotEqualTo(original.path("parts").get(i).path("id").asText());
        }
        var reloaded = reloadMath(duplicateId, "KEEP_EDITED");
        org.assertj.core.api.Assertions.assertThat(
                reloaded.path("parts").get(2).path("sections").get(0).path("questionCount").asInt()).isEqualTo(5);
        org.assertj.core.api.Assertions.assertThat(templateLoadFlag(duplicateId)).isEqualTo("false");
    }

    @Test
    void templateWithoutStoredIdsAndADifferentPartCountKeepsTheIdBasedReload() throws Exception {
        String id = createMathDraft();
        editPartCount(id, 0, 10);
        // The draft keeps two of the template's three parts: its stored ids overlap nothing, because the
        // template baseline below stores no ids at all, and its part count differs from the baseline's.
        var document = mapper.readTree(jdbc.queryForObject(
                "SELECT parts::text FROM exam.exam_structure WHERE exam_id = CAST(? AS uuid)", String.class, id));
        ((com.fasterxml.jackson.databind.node.ArrayNode) document.path("parts")).remove(2);
        storeStructure(id, document.toString());
        var template = mapper.readTree(jdbc.queryForObject(
                "SELECT structure::text FROM exam.exam_template WHERE code = 'THPTQG_MATH_2025'", String.class));
        removeIds(template);
        org.assertj.core.api.Assertions.assertThat(document.path("parts").size()).isEqualTo(2);
        org.assertj.core.api.Assertions.assertThat(template.path("parts").size()).isEqualTo(3);
        jdbc.update("UPDATE exam.exam_template SET structure = CAST(? AS jsonb) WHERE code = 'THPTQG_MATH_2025'",
                template.toString());
        entityManager.flush();
        entityManager.clear();
        // Reaching the missing-id guard keeps the id/order-based reload, so the edit survives; a wrongly
        // applied topology replacement would restore 12/4/6 and report true.
        var reloaded = reloadMath(id, "KEEP_EDITED");
        org.assertj.core.api.Assertions.assertThat(reloaded.path("parts").size()).isEqualTo(3);
        org.assertj.core.api.Assertions.assertThat(reloaded.path("parts").get(0).path("sections").get(0)
                .path("questionCount").asInt()).isEqualTo(10);
        org.assertj.core.api.Assertions.assertThat(templateLoadFlag(id)).isEqualTo("false");
    }

    @Test
    void scopedLinearExamsAreCheckedAgainstTheirOwnMaximum() throws Exception {
        String[][] cases = {
                {"\"scope\":\"PART\",\"partCode\":\"LOGIC\"", "120"},
                {"\"scope\":\"SUBJECT\",\"subjectCode\":\"TOAN\"", "300"},
                {"\"scope\":\"FULL\"", "1200"}};
        for (String[] c : cases) {
            var created = mapper.readTree(mockMvc.perform(post("/api/v1/admin/exams")
                            .with(asUser(Permissions.EXAM_MODIFY))
                            .header("Idempotency-Key", UUID.randomUUID().toString())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"kind\":\"VACT\"," + c[0] + ",\"durationMinutes\":60,\"name\":\"Draft\",\"code\":\"T-"
                                    + UUID.randomUUID().toString().substring(0, 8) + "\"}"))
                    .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
            org.assertj.core.api.Assertions.assertThat(created.path("maxScore").decimalValue()).as(c[0])
                    .isEqualByComparingTo(c[1]);
            org.assertj.core.api.Assertions.assertThat(created.path("referenceMax").decimalValue()).as(c[0])
                    .isEqualByComparingTo(c[1]);
            org.assertj.core.api.Assertions.assertThat(created.path("practiceScoring").asText()).as(c[0]).isEqualTo("LINEAR");
        }
        // A maximum entered by the administrator is the scoped reference as well.
        var entered = mapper.readTree(mockMvc.perform(post("/api/v1/admin/exams").with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"VACT\",\"scope\":\"PART\",\"partCode\":\"LOGIC\",\"maxScore\":150,"
                                + "\"durationMinutes\":60,\"name\":\"Draft\",\"code\":\"T-"
                                + UUID.randomUUID().toString().substring(0, 8) + "\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        org.assertj.core.api.Assertions.assertThat(entered.path("referenceMax").decimalValue()).isEqualByComparingTo("150");
    }

    @Test
    void changingScopeReloadsTheScopedReferenceMaximum() throws Exception {
        var exam = mapper.readTree(mockMvc.perform(post("/api/v1/admin/exams").with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"VACT\",\"scope\":\"FULL\",\"name\":\"Draft\",\"code\":\"T-"
                                + UUID.randomUUID().toString().substring(0, 8) + "\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        String url = "/api/v1/admin/exams/" + exam.path("id").asText();
        long revision = exam.path("revision").asLong();
        String[][] steps = {
                {"\"scope\":\"PART\",\"partCode\":\"LOGIC\"", "120"},
                {"\"scope\":\"SUBJECT\",\"subjectCode\":\"TOAN\"", "300"},
                {"\"scope\":\"FULL\"", "1200"}};
        for (String[] step : steps) {
            var changed = mapper.readTree(mockMvc.perform(patch(url).with(asUser(Permissions.EXAM_MODIFY))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{" + step[0] + ",\"partCode\":" + (step[0].contains("LOGIC") ? "\"LOGIC\"" : "null")
                                    + ",\"durationMinutes\":60,\"confirmReplace\":true,\"expectedRevision\":" + revision + "}"))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
            org.assertj.core.api.Assertions.assertThat(changed.path("referenceMax").decimalValue()).as(step[0])
                    .isEqualByComparingTo(step[1]);
            org.assertj.core.api.Assertions.assertThat(changed.path("practiceScoring").asText()).isEqualTo("LINEAR");
            revision = changed.path("revision").asLong();
        }
    }

    @Test
    void scopedVactChecksReportRealPointMismatchesOnly() throws Exception {
        var exam = mapper.readTree(mockMvc.perform(post("/api/v1/admin/exams").with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"VACT\",\"scope\":\"PART\",\"partCode\":\"LOGIC\",\"durationMinutes\":60,"
                                + "\"name\":\"Draft\",\"code\":\"T-" + UUID.randomUUID().toString().substring(0, 8) + "\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        String id = exam.path("id").asText();
        org.assertj.core.api.Assertions.assertThat(checkCodes(id)).doesNotContain("POINTS_TOTAL_MISMATCH");
        // UNI-3061: points per question come from the scoring sheet (the structure value is mirrored from it).
        setFirstBlockPoints(id, 11);
        org.assertj.core.api.Assertions.assertThat(checkCodes(id)).contains("POINTS_TOTAL_MISMATCH");
    }

    @Test
    void vactReviewHasNoReferenceMaximumBecauseItHasNoMaximum() throws Exception {
        var review = mapper.readTree(mockMvc.perform(post("/api/v1/admin/exams").with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"VACT\",\"scope\":\"SUBJECT\",\"subjectCode\":\"ANH\","
                                + "\"buildMode\":\"REVIEW\",\"durationMinutes\":45,\"name\":\"Review\",\"code\":\"T-"
                                + UUID.randomUUID().toString().substring(0, 8) + "\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        org.assertj.core.api.Assertions.assertThat(review.path("maxScore").isNull()).isTrue();
        org.assertj.core.api.Assertions.assertThat(review.path("referenceMax").isNull()).isTrue();
        org.assertj.core.api.Assertions.assertThat(review.path("practiceScoring").asText()).isEqualTo("LINEAR");
        org.assertj.core.api.Assertions.assertThat(checkCodes(review.path("id").asText()))
                .doesNotContain("POINTS_TOTAL_MISMATCH");
    }

    @Test
    void filledVactReviewWithTenPointQuestionsHasNoPointsTotalMismatch() throws Exception {
        var review = mapper.readTree(mockMvc.perform(post("/api/v1/admin/exams").with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"VACT\",\"scope\":\"SUBJECT\",\"subjectCode\":\"ANH\","
                                + "\"buildMode\":\"REVIEW\",\"durationMinutes\":45,\"name\":\"Review\",\"code\":\"T-"
                                + UUID.randomUUID().toString().substring(0, 8) + "\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        String id = review.path("id").asText();
        var structure = mapper.readTree(mockMvc.perform(get("/api/v1/admin/exams/{id}/structure", id)
                        .with(asUser(Permissions.EXAM_VIEW))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        var parts = (com.fasterxml.jackson.databind.node.ArrayNode) structure.path("parts").deepCopy();
        var section = (com.fasterxml.jackson.databind.node.ObjectNode) parts.get(0).path("sections").get(0);
        section.put("questionCount", 10);
        var block = (com.fasterxml.jackson.databind.node.ObjectNode) section.path("blocks").get(0);
        block.put("questionType", "SINGLE_CHOICE").put("questionCount", 10).put("requiredPointsPerQuestion", 10);
        var request = mapper.createObjectNode().put("expectedRevision", structure.path("revision").asLong());
        request.set("parts", parts);
        mockMvc.perform(put("/api/v1/admin/exams/{id}/structure", id).with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON).content(request.toString()))
                .andExpect(status().isOk());
        // 10 questions x 10 points = 100, which is not the 1,200 full scale.
        org.assertj.core.api.Assertions.assertThat(checkCodes(id)).doesNotContain("POINTS_TOTAL_MISMATCH");
    }

    @Test
    void loadingTheReviewTemplateDropsTheStandardScoringTarget() throws Exception {
        var exam = createVactSubject("ANH", null);
        String id = exam.path("id").asText();
        assertThat(exam.path("referenceMax").decimalValue()).isEqualByComparingTo("300");
        loadTemplate(id, "VACT_REVIEW");
        var loaded = examDetail(id);
        assertThat(loaded.path("practiceScoring").asText()).isEqualTo("LINEAR");
        assertThat(loaded.path("referenceMax").isNull()).isTrue();
        assertThat(loaded.path("maxScore").isNull()).isTrue();
        fillReview(id);
        var result = checkResult(id);
        assertThat(result.path("status").asText()).as("issues %s", checkCodes(id)).isEqualTo("VALID");
        assertThat(scoringResetFlags(id)).containsExactly("true");
    }

    @Test
    void loadingAStandardTemplateIntoAReviewGivesItsScopedTarget() throws Exception {
        var review = createVactSubject("ANH", "REVIEW");
        String id = review.path("id").asText();
        assertThat(review.path("referenceMax").isNull()).isTrue();
        loadTemplate(id, "VACT_SUBJECT_ANH");
        var loaded = examDetail(id);
        assertThat(loaded.path("practiceScoring").asText()).isEqualTo("LINEAR");
        assertThat(loaded.path("referenceMax").decimalValue()).isEqualByComparingTo("300");
        assertThat(loaded.path("maxScore").decimalValue()).isEqualByComparingTo("300");
        assertThat(checkCodes(id)).doesNotContain("POINTS_TOTAL_MISMATCH");
        // UNI-3061: points per question come from the scoring sheet (the structure value is mirrored from it).
        setFirstBlockPoints(id, 11);
        assertThat(checkCodes(id)).contains("POINTS_TOTAL_MISMATCH");
    }

    @Test
    void reloadingTheSameModeKeepsAReferenceOverride() throws Exception {
        var exam = createVactSubject("ANH", null);
        String id = exam.path("id").asText();
        patchExam(id, "{\"referenceMax\":250,\"expectedRevision\":" + exam.path("revision").asLong() + "}");
        assertThat(examDetail(id).path("referenceMax").decimalValue()).isEqualByComparingTo("250");
        loadTemplate(id, "VACT_SUBJECT_ANH");
        var reloaded = examDetail(id);
        assertThat(reloaded.path("referenceMax").decimalValue()).isEqualByComparingTo("250");
        assertThat(reloaded.path("maxScore").decimalValue()).isEqualByComparingTo("300");
        assertThat(scoringResetFlags(id)).containsExactly("false");
    }

    @Test
    void changingModeGivesAnyKindTheFreshCreateScoringOfTheNewMode() throws Exception {
        var exam = mapper.readTree(mockMvc.perform(post("/api/v1/admin/exams").with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"SPT\",\"scope\":\"SUBJECT\",\"subjectCode\":\"DIA\",\"name\":\"SPT\","
                                + "\"durationMinutes\":60,"
                                + "\"code\":\"SPT-L-" + UUID.randomUUID().toString().substring(0, 8) + "\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        String id = exam.path("id").asText();
        assertThat(exam.path("practiceScoring").asText()).isEqualTo("RAW");
        patchExam(id, "{\"practiceScoring\":\"LINEAR\",\"confirmScoring\":true,\"referenceMax\":10,"
                + "\"expectedRevision\":" + exam.path("revision").asLong() + "}");
        var before = examDetail(id);
        assertThat(before.path("practiceScoring").asText()).isEqualTo("LINEAR");
        assertThat(before.path("referenceMax").decimalValue()).isEqualByComparingTo("10");
        // ADV:FIX-QA:3: a review is LINEAR with no scale for every kind; a standard exam takes the profile scoring.
        loadTemplate(id, "SPT_REVIEW");
        var review = examDetail(id);
        assertThat(review.path("practiceScoring").asText()).isEqualTo("LINEAR");
        assertThat(review.path("referenceMax").isNull()).isTrue();
        assertThat(review.path("maxScore").isNull()).isTrue();
        loadTemplate(id, "SPT_DIA_2025");
        var standard = examDetail(id);
        assertThat(standard.path("practiceScoring").asText()).isEqualTo("RAW");
        assertThat(standard.path("referenceMax").isNull()).isTrue();
        assertThat(standard.path("maxScore").decimalValue()).isEqualByComparingTo(exam.path("maxScore").decimalValue());
        assertThat(scoringResetFlags(id)).containsOnly("true").hasSize(2);
    }

    @Test
    void patchingLinearScoringOnAFilledReviewKeepsItWithoutAReference() throws Exception {
        var review = createVactSubject("ANH", "REVIEW");
        String id = review.path("id").asText();
        fillReview(id);
        patchExam(id, "{\"practiceScoring\":\"LINEAR\",\"expectedRevision\":" + revisionOf(id) + "}");
        var patched = examDetail(id);
        assertThat(patched.path("practiceScoring").asText()).isEqualTo("LINEAR");
        assertThat(patched.path("referenceMax").isNull()).isTrue();
        assertThat(checkCodes(id)).doesNotContain("POINTS_TOTAL_MISMATCH");
    }

    @Test
    void changingScopeWithAMaximumUsesItAsTheReferenceUnlessOneIsSent() throws Exception {
        var exam = mapper.readTree(mockMvc.perform(post("/api/v1/admin/exams").with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"VACT\",\"scope\":\"FULL\",\"name\":\"Draft\",\"code\":\"T-"
                                + UUID.randomUUID().toString().substring(0, 8) + "\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        String id = exam.path("id").asText();
        var part = patchExam(id, "{\"scope\":\"PART\",\"partCode\":\"LOGIC\",\"maxScore\":150,"
                + "\"durationMinutes\":60,\"confirmReplace\":true,\"expectedRevision\":" + exam.path("revision").asLong() + "}");
        assertThat(part.path("maxScore").decimalValue()).isEqualByComparingTo("150");
        assertThat(part.path("referenceMax").decimalValue()).isEqualByComparingTo("150");
        var subject = patchExam(id, "{\"scope\":\"SUBJECT\",\"subjectCode\":\"TOAN\",\"partCode\":null,"
                + "\"maxScore\":150,\"referenceMax\":200,\"durationMinutes\":60,\"confirmReplace\":true,"
                + "\"expectedRevision\":" + part.path("revision").asLong() + "}");
        assertThat(subject.path("maxScore").decimalValue()).isEqualByComparingTo("150");
        assertThat(subject.path("referenceMax").decimalValue()).isEqualByComparingTo("200");
    }

    /** Gives the first cell of the structure its own FIXED_POINTS part override worth {@code points}. */
    private void setFirstBlockPoints(String id, int points) throws Exception {
        var scoring = mapper.readTree(mockMvc.perform(get("/api/v1/admin/exams/{id}/scoring", id)
                        .with(asUser(Permissions.EXAM_VIEW))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        var firstCell = scoring.path("cells").get(0);
        assertThat(firstCell).isNotNull();
        var request = mapper.createObjectNode().put("expectedRevision", scoring.path("revision").asLong());
        if (!scoring.path("examRule").isMissingNode() && !scoring.path("examRule").isNull()) {
            request.set("examRule", scoring.path("examRule"));
        }
        var overrides = request.putArray("overrides");
        String targetPartId = firstCell.path("partId").asText();
        String targetSubject = firstCell.hasNonNull("subjectCode") ? firstCell.path("subjectCode").asText() : null;
        String targetType = firstCell.path("questionType").asText();
        for (var ov : scoring.path("overrides")) {
            if ("PART".equals(ov.path("scope").asText())
                    && targetPartId.equals(ov.path("partId").asText())
                    && java.util.Objects.equals(targetSubject, ov.hasNonNull("subjectCode") ? ov.path("subjectCode").asText() : null)
                    && targetType.equals(ov.path("questionType").asText())) {
                continue;
            }
            overrides.add(ov);
        }
        var out = overrides.addObject()
                .put("scope", "PART")
                .put("partId", targetPartId)
                .put("questionType", targetType)
                .put("inputMode", "PER_QUESTION")
                .put("status", "CONVENTION");
        if (targetSubject != null) out.put("subjectCode", targetSubject);
        out.putObject("rule").put("mode", "FIXED_POINTS").put("points", points).put("wrongPoints", 0)
                .put("blankPoints", 0);
        mockMvc.perform(put("/api/v1/admin/exams/{id}/scoring", id).with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON).content(request.toString()))
                .andExpect(status().isOk());
    }

    private java.util.Set<String> checkCodes(String id) throws Exception {
        var result = mapper.readTree(mockMvc.perform(post("/api/v1/admin/exams/{id}/check", id)
                        .with(asUser(Permissions.EXAM_MODIFY))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        var codes = new java.util.TreeSet<String>();
        for (var group : result.path("groups")) {
            for (var issue : group.path("issues")) codes.add(issue.path("code").asText());
        }
        return codes;
    }

    private static void removeIds(com.fasterxml.jackson.databind.JsonNode node) {
        if (node.isObject()) {
            ((com.fasterxml.jackson.databind.node.ObjectNode) node).remove("id");
        }
        node.forEach(ExamCreateIT::removeIds);
    }

    private String createMathDraft() throws Exception {
        String created = mockMvc.perform(post("/api/v1/admin/exams").with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"THPTQG\",\"scope\":\"SUBJECT\",\"subjectCode\":\"TOAN\","
                                + "\"name\":\"Math\",\"code\":\"T-" + UUID.randomUUID().toString().substring(0, 8) + "\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return mapper.readTree(created).path("id").asText();
    }

    private void storeStructure(String id, String document) {
        jdbc.update("UPDATE exam.exam_structure SET parts = CAST(? AS jsonb) WHERE exam_id = CAST(? AS uuid)",
                document, id);
        entityManager.flush();
        entityManager.clear();
    }

    private long revisionOf(String id) throws Exception {
        return mapper.readTree(mockMvc.perform(get("/api/v1/admin/exams/{id}/structure", id)
                        .with(asUser(Permissions.EXAM_VIEW))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).path("revision").asLong();
    }

    private void editThirdPartCount(String id, int count) throws Exception {
        editPartCount(id, 2, count);
    }

    private void editPartCount(String id, int index, int count) throws Exception {
        var structure = mapper.readTree(mockMvc.perform(get("/api/v1/admin/exams/{id}/structure", id)
                        .with(asUser(Permissions.EXAM_VIEW))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        var third = structure.path("parts").get(index);
        mockMvc.perform(put("/api/v1/admin/exams/{id}/overview", id).with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(java.util.Map.of(
                                "expectedRevision", structure.path("revision").asLong(),
                                "overview", java.util.List.of(java.util.Map.of(
                                        "partId", third.path("id").asText(),
                                        "sectionId", third.path("sections").get(0).path("id").asText(),
                                        "questionCount", count))))))
                .andExpect(status().isOk());
    }

    // ------------------------------------------------------------------ UNI-3146: chia nhiều phần / gộp một bài

    @Test
    void navigationModeDefaultsTransitionsAndAfterStartMergeLock() throws Exception {
        // 1. TSA FULL mặc định: PER_PART + SEQUENTIAL
        String tsaDefaultCode = "TSA-DEF-" + UUID.randomUUID().toString().substring(0, 8);
        var tsaDefault = mapper.readTree(mockMvc.perform(post("/api/v1/admin/exams")
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"TSA\",\"scope\":\"FULL\",\"name\":\"TSA default\",\"code\":\""
                                + tsaDefaultCode + "\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        assertThat(tsaDefault.path("timing").asText()).isEqualTo("PER_PART");
        assertThat(tsaDefault.path("navigationMode").asText()).isEqualTo("SEQUENTIAL");

        // 2. PATCH TSA FULL sang gộp (FREE) → SHARED + tổng 150 phút + xóa duration từng phần
        var tsaMerged = patchExam(tsaDefault.path("id").asText(),
                "{\"navigationMode\":\"FREE\",\"expectedRevision\":" + tsaDefault.path("revision").asLong() + "}");
        assertThat(tsaMerged.path("timing").asText()).isEqualTo("SHARED");
        assertThat(tsaMerged.path("navigationMode").asText()).isEqualTo("FREE");
        assertThat(tsaMerged.path("durationMinutes").asInt()).isEqualTo(150);
        for (var part : tsaMerged.path("parts")) {
            assertThat(part.hasNonNull("durationMinutes")).isFalse();
        }

        // 3. Tạo THPTQG Toán mặc định → SHARED + FREE; PATCH sang SEQUENTIAL + PER_PART
        String thptCode = "THPT-NAV-" + UUID.randomUUID().toString().substring(0, 8);
        var thpt = mapper.readTree(mockMvc.perform(post("/api/v1/admin/exams")
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"THPTQG\",\"scope\":\"SUBJECT\",\"subjectCode\":\"TOAN\","
                                + "\"name\":\"THPTQG nav\",\"code\":\"" + thptCode + "\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        assertThat(thpt.path("timing").asText()).isEqualTo("SHARED");
        assertThat(thpt.path("navigationMode").asText()).isEqualTo("FREE");
        assertThat(thpt.path("durationMinutes").asInt()).isEqualTo(90);

        var thptSplit = patchExam(thpt.path("id").asText(),
                "{\"timing\":\"PER_PART\",\"navigationMode\":\"SEQUENTIAL\",\"expectedRevision\":"
                        + thpt.path("revision").asLong() + "}");
        assertThat(thptSplit.path("timing").asText()).isEqualTo("PER_PART");
        assertThat(thptSplit.path("navigationMode").asText()).isEqualTo("SEQUENTIAL");
        assertThat(thptSplit.hasNonNull("durationMinutes")).isFalse();

        // 4. HSA FULL, QDA FULL & BCA FULL (có phần tự chọn mở sau khi bắt đầu) bị chặn gộp (422 EXAM_MERGE_NOT_ALLOWED)
        String hsaCode = "HSA-MRG-" + UUID.randomUUID().toString().substring(0, 8);
        mockMvc.perform(post("/api/v1/admin/exams").with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"HSA\",\"scope\":\"FULL\",\"navigationMode\":\"FREE\","
                                + "\"name\":\"HSA merge blocked\",\"code\":\"" + hsaCode + "\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("EXAM_MERGE_NOT_ALLOWED"));

        String qdaCode = "QDA-MRG-" + UUID.randomUUID().toString().substring(0, 8);
        mockMvc.perform(post("/api/v1/admin/exams").with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"QDA\",\"scope\":\"FULL\",\"navigationMode\":\"FREE\","
                                + "\"name\":\"QDA merge blocked\",\"code\":\"" + qdaCode + "\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("EXAM_MERGE_NOT_ALLOWED"));

        String bcaCode = "BCA-MRG-" + UUID.randomUUID().toString().substring(0, 8);
        mockMvc.perform(post("/api/v1/admin/exams").with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"BCA\",\"scope\":\"FULL\",\"navigationMode\":\"FREE\","
                                + "\"name\":\"BCA merge blocked\",\"code\":\"" + bcaCode + "\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("EXAM_MERGE_NOT_ALLOWED"));

        // 5. HSA PART (2 phần Toán + Văn, không có after-start choice) gộp được
        String hsaPartCode = "HSAP-MRG-" + UUID.randomUUID().toString().substring(0, 8);
        var hsaPartMerged = mapper.readTree(mockMvc.perform(post("/api/v1/admin/exams")
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"HSA\",\"scope\":\"PART\",\"partCodes\":[\"TOAN\",\"VAN\"],"
                                + "\"navigationMode\":\"FREE\",\"name\":\"HSA part merged\",\"code\":\""
                                + hsaPartCode + "\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        assertThat(hsaPartMerged.path("timing").asText()).isEqualTo("SHARED");
        assertThat(hsaPartMerged.path("navigationMode").asText()).isEqualTo("FREE");
        assertThat(hsaPartMerged.path("durationMinutes").asInt()).isEqualTo(135);
    }

    // ------------------------------------------------------------------ UNI-3246: mặc định chia phần theo kỳ thi

    @Test
    void newExamNavigationModeDefaultsForSptSp2eHscaAndEnglish() throws Exception {
        // 1. SPT môn thường (Toán, nhiều phần) -> FREE + SHARED; Theo phần 2 phần -> FREE + SHARED
        var sptToan = postExam("{\"kind\":\"SPT\",\"scope\":\"SUBJECT\",\"subjectCode\":\"TOAN\","
                + "\"durationMinutes\":90,\"name\":\"SPT Toan default\",\"code\":\"SPT-T-" + shortId() + "\"}");
        assertThat(sptToan.path("navigationMode").asText()).isEqualTo("FREE");
        assertThat(sptToan.path("timing").asText()).isEqualTo("SHARED");
        assertThat(sptToan.path("durationMinutes").asInt()).isEqualTo(90);

        var sptToanPart = postExam("{\"kind\":\"SPT\",\"scope\":\"PART\",\"subjectCode\":\"TOAN\","
                + "\"partCodes\":[\"P1\",\"P2\"],\"durationMinutes\":60,\"name\":\"SPT Toan part\","
                + "\"code\":\"SPT-TP-" + shortId() + "\"}");
        assertThat(sptToanPart.path("navigationMode").asText()).isEqualTo("FREE");
        assertThat(sptToanPart.path("timing").asText()).isEqualTo("SHARED");

        // 2. SPT Tiếng Anh (Theo môn & Theo phần) -> SEQUENTIAL + PER_PART
        var sptAnh = postExam("{\"kind\":\"SPT\",\"scope\":\"SUBJECT\",\"subjectCode\":\"ANH\","
                + "\"name\":\"SPT Anh default\",\"code\":\"SPT-A-" + shortId() + "\"}");
        assertThat(sptAnh.path("navigationMode").asText()).isEqualTo("SEQUENTIAL");
        assertThat(sptAnh.path("timing").asText()).isEqualTo("PER_PART");

        var sptAnhPart = postExam("{\"kind\":\"SPT\",\"scope\":\"PART\",\"subjectCode\":\"ANH\","
                + "\"partCodes\":[\"P1\",\"P2\"],\"name\":\"SPT Anh part\",\"code\":\"SPT-AP-" + shortId() + "\"}");
        assertThat(sptAnhPart.path("navigationMode").asText()).isEqualTo("SEQUENTIAL");
        assertThat(sptAnhPart.path("timing").asText()).isEqualTo("PER_PART");

        // 3. SPT Tin học (2 phần, Phần II tự chọn nhánh CS/ICT) -> mặc định hợp lệ SEQUENTIAL, không bị 422;
        //    gửi rõ FREE vẫn bị chặn 422 EXAM_MERGE_NOT_ALLOWED.
        var sptInfo = postExam("{\"kind\":\"SPT\",\"scope\":\"SUBJECT\",\"subjectCode\":\"INFORMATICS\","
                + "\"name\":\"SPT Info default\",\"code\":\"SPT-I-" + shortId() + "\"}");
        assertThat(sptInfo.path("navigationMode").asText()).isEqualTo("SEQUENTIAL");
        assertThat(sptInfo.path("timing").asText()).isEqualTo("PER_PART");

        mockMvc.perform(post("/api/v1/admin/exams").with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"SPT\",\"scope\":\"SUBJECT\",\"subjectCode\":\"INFORMATICS\","
                                + "\"navigationMode\":\"FREE\",\"durationMinutes\":60,"
                                + "\"name\":\"SPT Info merge blocked\",\"code\":\"SPT-IB-" + shortId() + "\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("EXAM_MERGE_NOT_ALLOWED"));

        // 4. SP2E môn thường -> FREE + SHARED; SP2E Tiếng Anh -> SEQUENTIAL + SHARED
        var sp2eToan = postExam("{\"kind\":\"SP2E\",\"scope\":\"SUBJECT\",\"subjectCode\":\"TOAN\","
                + "\"name\":\"SP2E Toan default\",\"code\":\"SP2E-T-" + shortId() + "\"}");
        assertThat(sp2eToan.path("navigationMode").asText()).isEqualTo("FREE");
        assertThat(sp2eToan.path("timing").asText()).isEqualTo("SHARED");
        assertThat(sp2eToan.path("durationMinutes").asInt()).isEqualTo(90);

        var sp2eAnh = postExam("{\"kind\":\"SP2E\",\"scope\":\"SUBJECT\",\"subjectCode\":\"ANH\","
                + "\"name\":\"SP2E Anh default\",\"code\":\"SP2E-A-" + shortId() + "\"}");
        assertThat(sp2eAnh.path("navigationMode").asText()).isEqualTo("SEQUENTIAL");
        assertThat(sp2eAnh.path("timing").asText()).isEqualTo("SHARED");

        // 5. H-SCA môn thường -> FREE + SHARED; H-SCA Tiếng Anh (Theo môn & Theo phần) -> SEQUENTIAL + SHARED
        var hscaToan = postExam("{\"kind\":\"HSCA\",\"scope\":\"SUBJECT\",\"subjectCode\":\"TOAN\","
                + "\"name\":\"HSCA Toan default\",\"code\":\"HSCA-T-" + shortId() + "\"}");
        assertThat(hscaToan.path("navigationMode").asText()).isEqualTo("FREE");
        assertThat(hscaToan.path("timing").asText()).isEqualTo("SHARED");
        assertThat(hscaToan.path("durationMinutes").asInt()).isEqualTo(90);

        var hscaAnh = postExam("{\"kind\":\"HSCA\",\"scope\":\"SUBJECT\",\"subjectCode\":\"ANH\","
                + "\"durationMinutes\":60,\"name\":\"HSCA Anh default\",\"code\":\"HSCA-A-" + shortId() + "\"}");
        assertThat(hscaAnh.path("navigationMode").asText()).isEqualTo("SEQUENTIAL");
        assertThat(hscaAnh.path("timing").asText()).isEqualTo("SHARED");

        var hscaAnhPart = postExam("{\"kind\":\"HSCA\",\"scope\":\"PART\",\"subjectCode\":\"ANH\","
                + "\"partCodes\":[\"P1\",\"P2\"],\"durationMinutes\":60,\"name\":\"HSCA Anh part\","
                + "\"code\":\"HSCA-AP-" + shortId() + "\"}");
        assertThat(hscaAnhPart.path("navigationMode").asText()).isEqualTo("SEQUENTIAL");
        assertThat(hscaAnhPart.path("timing").asText()).isEqualTo("SHARED");

        // 6. Kỳ thi khác (V-SAT) vẫn mặc định SEQUENTIAL
        var vsatToan = postExam("{\"kind\":\"VSAT\",\"scope\":\"SUBJECT\",\"subjectCode\":\"TOAN\","
                + "\"name\":\"VSAT Toan default\",\"code\":\"VSAT-T-" + shortId() + "\"}");
        assertThat(vsatToan.path("navigationMode").asText()).isEqualTo("SEQUENTIAL");
        assertThat(vsatToan.path("timing").asText()).isEqualTo("SHARED");

        // 7. Bài đã tạo giữ nguyên công tắc hiện có khi sửa thông tin khác
        var existingSpt = postExam("{\"kind\":\"SPT\",\"scope\":\"SUBJECT\",\"subjectCode\":\"TOAN\","
                + "\"timing\":\"PER_PART\",\"navigationMode\":\"SEQUENTIAL\","
                + "\"name\":\"SPT existing sequential\",\"code\":\"SPT-EX-" + shortId() + "\"}");
        assertThat(existingSpt.path("navigationMode").asText()).isEqualTo("SEQUENTIAL");
        var renamedSpt = patchExam(existingSpt.path("id").asText(),
                "{\"name\":\"SPT existing renamed\",\"expectedRevision\":"
                        + existingSpt.path("revision").asLong() + "}");
        assertThat(renamedSpt.path("navigationMode").asText()).isEqualTo("SEQUENTIAL");
        assertThat(renamedSpt.path("timing").asText()).isEqualTo("PER_PART");
    }

    @Test
    void patchScopeChangePreservesSavedNavigationModeAndStillEnforcesMergeLock() throws Exception {
        // 1. Bài SP2E Toán lưu sẵn SEQUENTIAL + SHARED: PATCH đổi sang môn thường LY không áp mặc định mới (giữ SEQUENTIAL)
        var sp2eSeq = postExam("{\"kind\":\"SP2E\",\"scope\":\"SUBJECT\",\"subjectCode\":\"TOAN\","
                + "\"navigationMode\":\"SEQUENTIAL\",\"name\":\"SP2E seq\",\"code\":\"SP2E-SQ-" + shortId() + "\"}");
        assertThat(sp2eSeq.path("navigationMode").asText()).isEqualTo("SEQUENTIAL");
        assertThat(sp2eSeq.path("timing").asText()).isEqualTo("SHARED");

        var sp2eSeqToLy = patchExam(sp2eSeq.path("id").asText(),
                "{\"subjectCode\":\"LY\",\"expectedRevision\":" + sp2eSeq.path("revision").asLong() + "}");
        assertThat(sp2eSeqToLy.path("navigationMode").asText()).isEqualTo("SEQUENTIAL");
        assertThat(sp2eSeqToLy.path("timing").asText()).isEqualTo("SHARED");

        // 2. PATCH đổi năm cấu trúc/ma trận cũng giữ SEQUENTIAL
        var sp2eYearChanged = patchExam(sp2eSeq.path("id").asText(),
                "{\"structureYear\":2025,\"matrixYear\":2025,\"expectedRevision\":"
                        + sp2eSeqToLy.path("revision").asLong() + "}");
        assertThat(sp2eYearChanged.path("navigationMode").asText()).isEqualTo("SEQUENTIAL");

        // 3. PATCH đổi buildMode -> REVIEW giữ nguyên SEQUENTIAL
        var sp2eReview = patchExam(sp2eSeq.path("id").asText(),
                "{\"buildMode\":\"REVIEW\",\"expectedRevision\":"
                        + sp2eYearChanged.path("revision").asLong() + "}");
        assertThat(sp2eReview.path("navigationMode").asText()).isEqualTo("SEQUENTIAL");

        // 4. Bài SPT Toán lưu sẵn SEQUENTIAL + PER_PART: PATCH đổi sang LY không phát sinh yêu cầu durationMinutes
        var sptSeq = postExam("{\"kind\":\"SPT\",\"scope\":\"SUBJECT\",\"subjectCode\":\"TOAN\","
                + "\"timing\":\"PER_PART\",\"navigationMode\":\"SEQUENTIAL\","
                + "\"name\":\"SPT seq\",\"code\":\"SPT-SQ-" + shortId() + "\"}");
        var sptSeqToLy = patchExam(sptSeq.path("id").asText(),
                "{\"subjectCode\":\"LY\",\"expectedRevision\":" + sptSeq.path("revision").asLong() + "}");
        assertThat(sptSeqToLy.path("navigationMode").asText()).isEqualTo("SEQUENTIAL");
        assertThat(sptSeqToLy.path("timing").asText()).isEqualTo("PER_PART");

        // 5. PATCH đổi sang phạm vi Theo phần nhiều phần giữ SEQUENTIAL + PER_PART
        var sptSeqPart = patchExam(sptSeq.path("id").asText(),
                "{\"scope\":\"PART\",\"partCodes\":[\"P1\",\"P2\"],\"expectedRevision\":"
                        + sptSeqToLy.path("revision").asLong() + "}");
        assertThat(sptSeqPart.path("navigationMode").asText()).isEqualTo("SEQUENTIAL");
        assertThat(sptSeqPart.path("timing").asText()).isEqualTo("PER_PART");

        // 6. Bài SP2E Toán FREE: PATCH đổi sang ANH và đổi buildMode REVIEW vẫn giữ FREE (không tự bật SEQUENTIAL)
        var sp2eFree = postExam("{\"kind\":\"SP2E\",\"scope\":\"SUBJECT\",\"subjectCode\":\"TOAN\","
                + "\"name\":\"SP2E free\",\"code\":\"SP2E-FR-" + shortId() + "\"}");
        assertThat(sp2eFree.path("navigationMode").asText()).isEqualTo("FREE");
        var sp2eFreeToAnh = patchExam(sp2eFree.path("id").asText(),
                "{\"subjectCode\":\"ANH\",\"expectedRevision\":" + sp2eFree.path("revision").asLong() + "}");
        assertThat(sp2eFreeToAnh.path("navigationMode").asText()).isEqualTo("FREE");
        assertThat(sp2eFreeToAnh.path("timing").asText()).isEqualTo("SHARED");

        var sp2eFreeReview = patchExam(sp2eFree.path("id").asText(),
                "{\"buildMode\":\"REVIEW\",\"expectedRevision\":"
                        + sp2eFreeToAnh.path("revision").asLong() + "}");
        assertThat(sp2eFreeReview.path("navigationMode").asText()).isEqualTo("FREE");

        // 7. Bài SPT Toán FREE: PATCH sang SPT Tin học (có phần tự chọn sau khi bắt đầu) mà không gửi navigationMode
        //    phải bị chặn 422 EXAM_MERGE_NOT_ALLOWED; gửi kèm navigationMode=SEQUENTIAL thì thành công.
        var sptFree = postExam("{\"kind\":\"SPT\",\"scope\":\"SUBJECT\",\"subjectCode\":\"TOAN\","
                + "\"durationMinutes\":90,\"name\":\"SPT free\",\"code\":\"SPT-FR-" + shortId() + "\"}");
        assertThat(sptFree.path("navigationMode").asText()).isEqualTo("FREE");

        mockMvc.perform(patch("/api/v1/admin/exams/{id}", sptFree.path("id").asText())
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"subjectCode\":\"INFORMATICS\",\"expectedRevision\":"
                                + sptFree.path("revision").asLong() + "}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("EXAM_MERGE_NOT_ALLOWED"));

        // Gửi timing=PER_PART khi bài đang FREE nhiều phần (không đổi mode) -> 422 EXAM_NAVIGATION_INVALID
        mockMvc.perform(patch("/api/v1/admin/exams/{id}", sptFree.path("id").asText())
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"subjectCode\":\"LY\",\"timing\":\"PER_PART\",\"expectedRevision\":"
                                + sptFree.path("revision").asLong() + "}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("EXAM_NAVIGATION_INVALID"));

        var sptFreeToInfoExplicit = patchExam(sptFree.path("id").asText(),
                "{\"subjectCode\":\"INFORMATICS\",\"navigationMode\":\"SEQUENTIAL\",\"expectedRevision\":"
                        + sptFree.path("revision").asLong() + "}");
        assertThat(sptFreeToInfoExplicit.path("navigationMode").asText()).isEqualTo("SEQUENTIAL");
        assertThat(sptFreeToInfoExplicit.path("timing").asText()).isEqualTo("PER_PART");
    }

    private com.fasterxml.jackson.databind.JsonNode postExam(String jsonBody) throws Exception {
        return mapper.readTree(mockMvc.perform(post("/api/v1/admin/exams")
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(jsonBody))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
    }

    private static String shortId() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private com.fasterxml.jackson.databind.JsonNode reloadMath(String id, String policy) throws Exception {
        return mapper.readTree(mockMvc.perform(post("/api/v1/admin/exams/{id}/structure/template", id)
                        .with(asUser(Permissions.EXAM_MODIFY)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"templateCode\":\"THPTQG_MATH_2025\",\"confirmReplace\":true,"
                                + "\"overviewPolicy\":\"" + policy + "\",\"expectedRevision\":" + revisionOf(id) + "}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private String templateLoadFlag(String id) {
        entityManager.flush();
        return jdbc.queryForObject("SELECT payload->'after'->>'topologyReplaced' FROM shared.outbox_event "
                + "WHERE topic='audit' AND payload->>'action'='EXAM.TEMPLATE_LOAD' AND payload->>'targetId'=?",
                String.class, id);
    }

    private com.fasterxml.jackson.databind.JsonNode createVactSubject(String subject, String buildMode) throws Exception {
        return mapper.readTree(mockMvc.perform(post("/api/v1/admin/exams").with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"VACT\",\"scope\":\"SUBJECT\",\"subjectCode\":\"" + subject + "\","
                                + (buildMode == null ? "" : "\"buildMode\":\"" + buildMode + "\",")
                                + "\"durationMinutes\":45,\"name\":\"Draft\",\"code\":\"T-"
                                + UUID.randomUUID().toString().substring(0, 8) + "\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
    }

    private com.fasterxml.jackson.databind.JsonNode examDetail(String id) throws Exception {
        entityManager.flush();
        entityManager.clear();
        return mapper.readTree(mockMvc.perform(get("/api/v1/admin/exams/{id}", id)
                        .with(asUser(Permissions.EXAM_VIEW))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
    }

    private com.fasterxml.jackson.databind.JsonNode patchExam(String id, String body) throws Exception {
        return mapper.readTree(mockMvc.perform(patch("/api/v1/admin/exams/{id}", id)
                        .with(asUser(Permissions.EXAM_MODIFY)).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private void loadTemplate(String id, String templateCode) throws Exception {
        mockMvc.perform(post("/api/v1/admin/exams/{id}/structure/template", id)
                        .with(asUser(Permissions.EXAM_MODIFY)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"templateCode\":\"" + templateCode + "\",\"confirmReplace\":true,"
                                + "\"overviewPolicy\":\"USE_TEMPLATE\",\"expectedRevision\":" + revisionOf(id) + "}"))
                .andExpect(status().isOk());
    }

    /** Ten single-choice questions of ten points in the review frame, with every count filled in. */
    private void fillReview(String id) throws Exception {
        var structure = mapper.readTree(mockMvc.perform(get("/api/v1/admin/exams/{id}/structure", id)
                        .with(asUser(Permissions.EXAM_VIEW))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        var parts = (com.fasterxml.jackson.databind.node.ArrayNode) structure.path("parts").deepCopy();
        var part = (com.fasterxml.jackson.databind.node.ObjectNode) parts.get(0);
        part.put("questionCount", 10);
        var section = (com.fasterxml.jackson.databind.node.ObjectNode) part.path("sections").get(0);
        section.put("questionCount", 10);
        var block = (com.fasterxml.jackson.databind.node.ObjectNode) section.path("blocks").get(0);
        block.put("questionType", "SINGLE_CHOICE").put("questionCount", 10).put("requiredPointsPerQuestion", 10);
        var request = mapper.createObjectNode().put("expectedRevision", structure.path("revision").asLong());
        request.set("parts", parts);
        mockMvc.perform(put("/api/v1/admin/exams/{id}/structure", id).with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON).content(request.toString()))
                .andExpect(status().isOk());
    }

    private com.fasterxml.jackson.databind.JsonNode checkResult(String id) throws Exception {
        return mapper.readTree(mockMvc.perform(post("/api/v1/admin/exams/{id}/check", id)
                        .with(asUser(Permissions.EXAM_MODIFY))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
    }

    private List<String> scoringResetFlags(String id) {
        entityManager.flush();
        return jdbc.queryForList("SELECT payload->'after'->>'scoringReset' FROM shared.outbox_event "
                + "WHERE topic='audit' AND payload->>'action'='EXAM.TEMPLATE_LOAD' AND payload->>'targetId'=?",
                String.class, id);
    }
}
