package vn.unicom.thi360.exam.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.commerce.storefront.api.ProductCard;
import vn.unicom.thi360.commerce.storefront.application.StorefrontProjectionService;
import vn.unicom.thi360.exam.domain.ExamPart;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.QuestionBlock;
import vn.unicom.thi360.exam.domain.SectionLayout;
import vn.unicom.thi360.exam.tsa.TsaStructureFixtures;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.questionbank.spi.QuestionType;

/**
 * T5 AC-6 (TSA AC 41, 89; plan P-15): the product card of a TSA exam carries its maximum points and parts, read from
 * the public list API after the real commerce projection of a published version row; a kind without structure rules
 * keeps the card it has today. The version rows are written as the publish writer writes them
 * ({@link TsaPublishedVersions}); the real publish of the same exams is T18 AC-4 and QA1 AC-2.
 */
class TsaProductCardIT extends AbstractIntegrationTest {
    private static final Set<String> CARD_KEYS_OF_TODAY = Set.of("code", "name", "summary", "coverUrl", "examKind",
            "format", "scopeLabel", "buildMode", "questionCount", "durationMinutes", "attemptsGranted", "listPrice",
            "price", "promotion", "versionNo", "productType");
    private static final Path HANDOFF = Path.of(System.getProperty("tsa.cardHandoffDir", "target/tsa-card-handoff"));

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private StorefrontProjectionService projection;

    private final List<UUID> exams = new ArrayList<>();
    private final List<UUID> bundles = new ArrayList<>();

    @AfterEach
    void removeRows() {
        for (UUID bundle : bundles) {
            jdbc.update("DELETE FROM commerce.storefront_product WHERE bundle_id = ?", bundle);
            jdbc.update("DELETE FROM commerce.bundle_version WHERE bundle_id = ?", bundle);
            jdbc.update("DELETE FROM commerce.bundle_item WHERE bundle_id = ?", bundle);
            jdbc.update("DELETE FROM commerce.bundle WHERE id = ?", bundle);
        }
        for (UUID exam : exams) versions().delete(exam);
    }

    @Test
    void subjectHoaCardCarriesMaxPointsAndItsPart() throws Exception {
        UUID exam = tsa(TsaStructureFixtures.insertSubjectExam(jdbc, "HOA", 20, null));
        put(exam, List.of(TsaStructureFixtures.partOf("tsa-hoa-p", 1, "Hóa học", 20,
                TsaStructureFixtures.sectionForSubject("HOA", null, List.of()))));
        versions().publish(exam, Map.of());
        projection.project(exam);

        JsonNode card = listed(exam);
        assertThat(card.path("questionCount").path("min").asInt()).isEqualTo(13);
        assertThat(card.path("maxPoints").decimalValue()).isEqualByComparingTo("13");
        assertThat(card.path("parts")).hasSize(1);
        assertPart(card.path("parts").get(0), "Hóa học", 13, 20);
        handoff("TSA_SUBJECT_HOA", card);
    }

    @Test
    void readingPartCardCarriesItsPart() throws Exception {
        UUID exam = tsa(TsaStructureFixtures.insertPartExam(jdbc, "DOC_HIEU", 30, null));
        put(exam, List.of(TsaStructureFixtures.partOf("tsa-p2", 1, "Tư duy Đọc hiểu", 30,
                TsaStructureFixtures.readingSection())));
        versions().publish(exam, Map.of());
        projection.project(exam);

        JsonNode card = listed(exam);
        assertThat(card.path("maxPoints").decimalValue()).isEqualByComparingTo("20");
        assertPart(card.path("parts").get(0), "Tư duy Đọc hiểu", 20, 30);
        handoff("TSA_PART_READING", card);
    }

    @Test
    void editedFullCardFollowsTheStructureAndTheNextVersion() throws Exception {
        UUID exam = tsa(TsaStructureFixtures.insertFullExam(jdbc, null, null));
        put(exam, editedFull(55, 6));
        versions().publish(exam, Map.of());
        projection.project(exam);

        JsonNode card = listed(exam);
        assertThat(card.path("questionCount").path("min").asInt()).isEqualTo(99);
        assertThat(card.path("durationMinutes").path("min").asInt()).isEqualTo(145);
        assertThat(card.path("maxPoints").decimalValue()).isEqualByComparingTo("99");
        assertThat(card.path("parts")).hasSize(3);
        assertPart(card.path("parts").get(0), "Tư duy Toán học", 39, 55);
        assertPart(card.path("parts").get(1), "Tư duy Đọc hiểu", 20, 30);
        assertPart(card.path("parts").get(2), "Tư duy Khoa học", 40, 60);
        handoff("TSA_FULL_EDITED", card);

        put(exam, editedFull(50, 5));
        versions().publish(exam, Map.of());
        projection.project(exam);
        JsonNode second = listed(exam);
        assertThat(second.path("versionNo").asInt()).isEqualTo(2);
        assertThat(second.path("maxPoints").decimalValue()).isEqualByComparingTo("98");
        assertPart(second.path("parts").get(0), "Tư duy Toán học", 38, 50);
    }

    @Test
    void onlyTheKindWithStructureRulesGetsTheNewKeys() throws Exception {
        UUID tsa = tsa(TsaStructureFixtures.insertSubjectExam(jdbc, "HOA", 20, null));
        put(tsa, List.of(TsaStructureFixtures.partOf("tsa-hoa-p", 1, "Hóa học", 20,
                TsaStructureFixtures.sectionForSubject("HOA", null, List.of()))));
        versions().publish(tsa, Map.of());
        UUID other = tsa(TsaStructureFixtures.insertExam(jdbc, "hsa", "SUBJECT", null, "HOA", "PER_PART", 20, null));
        jdbc.update("UPDATE exam.exam_structure SET parts = (SELECT parts FROM exam.exam_structure WHERE exam_id = ?) "
                + "WHERE exam_id = ?", tsa, other);
        versions().publish(other, Map.of());
        projection.project(tsa);
        projection.project(other);

        JsonNode tsaCard = listed(tsa);
        JsonNode otherCard = listed(other);
        assertThat(otherCard.path("questionCount")).isEqualTo(tsaCard.path("questionCount"));
        assertThat(tsaCard.has("maxPoints")).isTrue();
        assertThat(tsaCard.has("parts")).isTrue();
        assertThat(fields(otherCard)).isEqualTo(CARD_KEYS_OF_TODAY);
        assertThat(fields(storedCard(other))).isEqualTo(CARD_KEYS_OF_TODAY);

        versions().publish(other, Map.of());
        versions().publish(tsa, Map.of());
        projection.project(tsa);
        projection.project(other);
        assertThat(fields(listed(other))).isEqualTo(CARD_KEYS_OF_TODAY);
        assertThat(listed(tsa).path("maxPoints").decimalValue()).isEqualByComparingTo("13");
    }

    @Test
    void theCardKeepsItsShapeUntilTheNextProjectionWhenTheKindRulesChange() throws Exception {
        UUID exam = tsa(TsaStructureFixtures.insertSubjectExam(jdbc, "HOA", 20, null));
        put(exam, List.of(TsaStructureFixtures.partOf("tsa-hoa-p", 1, "Hóa học", 20,
                TsaStructureFixtures.sectionForSubject("HOA", null, List.of()))));
        versions().publish(exam, Map.of());
        projection.project(exam);
        String rules = jdbc.queryForObject("SELECT p.structure_rules::text FROM exam.exam_kind_profile p "
                + "JOIN exam.exam e ON e.kind_item_id = p.exam_item_id WHERE e.id = ?", String.class, exam);
        try {
            setKindRules(exam, null);
            assertThat(listed(exam).has("maxPoints")).isTrue();
            projection.project(exam);
            assertThat(fields(listed(exam))).isEqualTo(CARD_KEYS_OF_TODAY);
        } finally {
            setKindRules(exam, rules);
        }
        projection.project(exam);
        assertThat(listed(exam).has("parts")).isTrue();
    }

    @Test
    void theOpenApiCardHasTheTwoOptionalKeys() throws Exception {
        JsonNode schemas = mapper.readTree(mockMvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8)).path("components").path("schemas");
        JsonNode card = schemas.path("ProductCard");
        assertThat(card.path("properties").has("maxPoints")).isTrue();
        assertThat(card.path("properties").path("parts").path("items").path("$ref").asText())
                .isEqualTo("#/components/schemas/ProductCardPart");
        List<String> required = new ArrayList<>();
        card.path("required").forEach(name -> required.add(name.asText()));
        assertThat(required).doesNotContain("maxPoints", "parts").contains("code", "versionNo");
        assertThat(schemas.path("ProductCardPart").path("properties").has("questionCount")).isTrue();
    }

    @Test
    void storedCardsOfTodayReadBackUnchanged() throws Exception {
        String exam = """
                {"code":"HSA-01","name":"Đề HSA","summary":null,"coverUrl":null,\
                "examKind":{"code":"HSA","nameVi":"Kỳ thi HSA","nameEn":"HSA exam"},"format":"FULL","scopeLabel":null,\
                "buildMode":"STANDARD","questionCount":{"min":150,"max":150},"durationMinutes":{"min":195,"max":195},\
                "attemptsGranted":3,"listPrice":299000,"price":299000,"promotion":null,"versionNo":2,"productType":"EXAM"}""";
        String bundle = """
                {"code":"BD-01","name":"Bộ đề","summary":"Tóm tắt","coverUrl":null,\
                "examKind":{"code":"HSA","nameVi":"Kỳ thi HSA","nameEn":"HSA exam"},"format":"BUNDLE","scopeLabel":null,\
                "buildMode":"STANDARD","questionCount":null,"durationMinutes":null,"attemptsGranted":3,\
                "listPrice":160000,"price":160000,"promotion":null,"versionNo":1,"productType":"BUNDLE"}""";
        for (String stored : List.of(exam, bundle)) {
            ProductCard card = mapper.readValue(stored, ProductCard.class);
            assertThat(card.maxPoints()).isNull();
            assertThat(card.parts()).isNull();
            assertThat(mapper.readTree(mapper.writeValueAsString(card))).isEqualTo(mapper.readTree(stored));
        }
    }

    @Test
    void aBundleOfTsaExamsKeepsTheBundleCardOfToday() throws Exception {
        UUID hoa = tsa(TsaStructureFixtures.insertSubjectExam(jdbc, "HOA", 20, null));
        put(hoa, List.of(TsaStructureFixtures.partOf("tsa-hoa-p", 1, "Hóa học", 20,
                TsaStructureFixtures.sectionForSubject("HOA", null, List.of()))));
        versions().publish(hoa, Map.of());
        UUID ly = tsa(TsaStructureFixtures.insertSubjectExam(jdbc, "LY", 20, null));
        put(ly, List.of(TsaStructureFixtures.partOf("tsa-ly-p", 1, "Vật lí", 20,
                TsaStructureFixtures.sectionForSubject("LY", null, List.of()))));
        versions().publish(ly, Map.of());
        projection.project(hoa);
        projection.project(ly);

        String code = "TSA-BD-" + UUID.randomUUID().toString().substring(0, 8);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", code);
        body.put("name", "Bộ đề TSA");
        body.put("summary", "Tóm tắt");
        body.put("description", "Mô tả");
        body.put("examKindItemId", jdbc.queryForObject("SELECT kind_item_id FROM exam.exam WHERE id = ?", UUID.class, hoa));
        body.put("listPriceVnd", 150_000L);
        body.put("attemptsPerExam", 2);
        body.put("benefitAiExplanation", false);
        body.put("benefitStrengthWeakness", false);
        body.put("benefitPractice", false);
        body.put("resultView", "FULL_SOLUTION");
        body.put("examIds", List.of(hoa, ly));
        var admin = asUser(UUID.randomUUID(), "bundle.admin", Permissions.EXAM_VIEW, Permissions.EXAM_MODIFY,
                Permissions.EXAM_PUBLISH);
        JsonNode created = mapper.readTree(mockMvc.perform(post("/api/v1/admin/bundles").with(admin)
                        .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        bundles.add(UUID.fromString(created.path("id").asText()));
        mockMvc.perform(post("/api/v1/admin/bundles/" + created.path("id").asText() + "/publish").with(admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("expectedRevision", created.path("revision").asLong()))))
                .andExpect(status().isOk());

        JsonNode bundleCard = listedByCode(code);
        assertThat(bundleCard.path("productType").asText()).isEqualTo("BUNDLE");
        assertThat(fields(bundleCard)).isEqualTo(CARD_KEYS_OF_TODAY);
        assertThat(listed(hoa).has("maxPoints")).isTrue();
    }

    private List<ExamPart> editedFull(int mathMinutes, int trueFalse) {
        ExamSection math = TsaStructureFixtures.mathSection();
        List<QuestionBlock> blocks = List.of(
                TsaStructureFixtures.singleBlock("tsa-toan-sc", "Một lựa chọn", QuestionType.SINGLE_CHOICE, 20),
                TsaStructureFixtures.singleBlock("tsa-toan-sa", "Trả lời ngắn", QuestionType.SHORT_ANSWER, 11),
                TsaStructureFixtures.singleBlock("tsa-toan-tf", "Đúng/Sai", QuestionType.TRUE_FALSE, trueFalse),
                TsaStructureFixtures.singleBlock("tsa-toan-mc", "Kéo thả", QuestionType.MATCHING, 2));
        int count = blocks.stream().mapToInt(QuestionBlock::questionCount).sum();
        ExamSection edited = TsaStructureFixtures.mathSection(math.id(), count, null, null, null, List.of(),
                SectionLayout.CUSTOM, blocks);
        List<ExamPart> parts = new ArrayList<>(TsaStructureFixtures.fullParts());
        parts.set(0, TsaStructureFixtures.partOf("tsa-p1", 1, "Tư duy Toán học", mathMinutes, edited));
        return parts;
    }

    private UUID tsa(UUID exam) {
        exams.add(exam);
        return exam;
    }

    private TsaPublishedVersions versions() {
        return new TsaPublishedVersions(jdbc, mapper);
    }

    private void put(UUID exam, List<ExamPart> parts) throws Exception {
        long revision = mapper.readTree(mockMvc.perform(get("/api/v1/admin/exams/{id}/structure", exam)
                        .with(asUser(Permissions.EXAM_VIEW))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).path("revision").asLong();
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), exam, revision, parts)
                .andExpect(status().isOk());
    }

    private void setKindRules(UUID exam, String rules) {
        jdbc.update("UPDATE exam.exam_kind_profile p SET structure_rules = ?::jsonb FROM exam.exam e "
                + "WHERE e.id = ? AND p.exam_item_id = e.kind_item_id", rules, exam);
    }

    private JsonNode listed(UUID exam) throws Exception {
        return listedByCode(jdbc.queryForObject("SELECT code FROM exam.exam WHERE id = ?", String.class, exam));
    }

    private JsonNode listedByCode(String code) throws Exception {
        JsonNode page = mapper.readTree(mockMvc.perform(get("/api/v1/public/storefront/products").param("q", code)
                        .header("X-Forwarded-For", "10.77." + ThreadLocalRandom.current().nextInt(256) + "."
                                + ThreadLocalRandom.current().nextInt(256)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
        for (JsonNode item : page.path("items")) {
            if (code.equals(item.path("code").asText())) return item;
        }
        throw new AssertionError("no card " + code + " in " + page);
    }

    private JsonNode storedCard(UUID exam) throws Exception {
        return mapper.readTree(jdbc.queryForObject(
                "SELECT card::text FROM commerce.storefront_product WHERE exam_id = ?", String.class, exam));
    }

    private void handoff(String scope, JsonNode card) throws Exception {
        Files.createDirectories(HANDOFF);
        Files.writeString(HANDOFF.resolve(scope + ".json"), mapper.writerWithDefaultPrettyPrinter().writeValueAsString(card));
    }

    private static Set<String> fields(JsonNode node) {
        Set<String> names = new TreeSet<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }

    private static void assertPart(JsonNode part, String name, int questions, int minutes) {
        assertThat(part.path("name").asText()).isEqualTo(name);
        assertThat(part.path("questionCount").asInt()).isEqualTo(questions);
        assertThat(part.path("durationMinutes").asInt()).isEqualTo(minutes);
    }
}
