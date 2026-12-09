package vn.unicom.thi360.exam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.persistence.EntityManager;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DelegatingDataSource;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.exam.tsa.TsaStructureFixtures;
import vn.unicom.thi360.identity.spi.Permissions;

/** T8 AC-2, AC-3, AC-5, AC-7 và hai ca rủi ro: mã MAPID của mẫu thành nút của CSDL đang chạy. */
@Import(TsaTemplateMapidIT.Routing.class)
class TsaTemplateMapidIT extends AbstractIntegrationTest {
    private static final UUID KNOWLEDGE = UUID.fromString("00000000-0000-7000-8100-000000000009");
    private static final int INACTIVE = 2;

    /** Cho cùng mã sản phẩm chạy trên CSDL khác theo luồng: mỗi "môi trường" của TSA AC 86 là một CSDL thật. */
    @TestConfiguration
    static class Routing {
        static final ThreadLocal<DataSource> TARGET = new ThreadLocal<>();

        @Bean
        static BeanPostProcessor routedDataSource() {
            return new BeanPostProcessor() {
                @Override
                public Object postProcessAfterInitialization(Object bean, String name) {
                    if (!(bean instanceof DataSource main)) return bean;
                    return new DelegatingDataSource(main) {
                        @Override
                        public java.sql.Connection getConnection() throws java.sql.SQLException {
                            DataSource target = TARGET.get();
                            return target == null ? super.getConnection() : target.getConnection();
                        }
                    };
                }
            };
        }
    }

    @Autowired private ObjectMapper mapper;
    @MockitoSpyBean private CatalogLookup catalog;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private EntityManager entityManager;
    @Autowired private Flyway flyway;

    @Test
    @Transactional
    void defaultTsaTemplatesHaveNoMapidRulesAndReadCatalogZeroTimes() throws Exception {
        hideSeededNodes();
        loadTree();
        for (JsonNode template : templates()) {
            if (!"TSA".equals(template.path("kindCode").asText())) continue;
            assertThat(resolution(template.path("structure").path("parts")))
                    .as(template.path("code").asText()).isEmpty();
            for (JsonNode part : template.path("structure").path("parts")) {
                for (JsonNode section : part.path("sections")) {
                    assertThat(section.has("mapidMode")).isFalse();
                    assertThat(section.has("mapidRules")).isFalse();
                }
            }
        }
        for (String query : List.of("", "?kind=TSA", "?kind=tsa&subjectCode=ly", "?kind=HSA")) {
            clearInvocations(catalog);
            perform(get("/api/v1/admin/exam-templates" + query), null).andExpect(status().isOk());
            verify(catalog, times(0)).listActiveGroupItems("KNOWLEDGE");
            verify(catalog, times(0)).findEffectiveItemRefs(any());
        }
        String fullId = create("FULL", null, null);
        assertThat(resolution(structure(fullId).path("parts"))).isEmpty();
    }

    @Test
    void eachDatabaseStoresItsOwnNode() throws Exception {
        UUID inA = UUID.randomUUID();
        UUID inB = UUID.randomUUID();
        Map<String, List<String>> a = onDatabase(null, db -> {
            seedTemplateMapidRules(db);
            node(db, inA, "2D1", "TOAN", null);
            return resolution(stored(db, create("PART", "MATH", null)));
        });
        Map<String, List<String>> b = onDatabase(null, db -> {
            seedTemplateMapidRules(db);
            node(db, inB, "2D1", "TOAN", null);
            return resolution(stored(db, create("PART", "MATH", null)));
        });
        assertThat(a.get("TOAN/rule/0")).contains("node " + inA).doesNotContain("code 2D1");
        assertThat(b.get("TOAN/rule/0")).contains("node " + inB).doesNotContain("code 2D1");
        assertThat(a.toString()).contains(inA.toString()).doesNotContain(inB.toString());
        assertThat(b.toString()).contains(inB.toString()).doesNotContain(inA.toString());
        assertThat(a).isNotEqualTo(b);
    }

    @ParameterizedTest
    @ValueSource(strings = {"missing", "inactive", "inactiveParent", "otherSubject"})
    @Transactional
    void aCodeWithoutAnActiveNodeOfTheSubjectStays(String state) throws Exception {
        seedTemplateMapidRules(jdbc);
        hideSeededNodes();
        UUID present = node(jdbc, UUID.randomUUID(), "2H2", "TOAN", null);
        switch (state) {
            case "inactive" -> setStatus(jdbc, node(jdbc, UUID.randomUUID(), "2D1", "TOAN", null), INACTIVE);
            case "inactiveParent" -> {
                UUID parent = node(jdbc, UUID.randomUUID(), "T8-PARENT", "TOAN", null);
                node(jdbc, UUID.randomUUID(), "2D1", "TOAN", parent);
                setStatus(jdbc, parent, INACTIVE);
            }
            case "otherSubject" -> node(jdbc, UUID.randomUUID(), "2D1", "LY", null);
            default -> { }
        }
        UUID heat = node(jdbc, UUID.randomUUID(), "LY12-834", "LY", null);
        switch (state) {
            case "inactive" -> setStatus(jdbc, node(jdbc, UUID.randomUUID(), "LY12-851", "LY", null), INACTIVE);
            case "inactiveParent" -> {
                UUID parent = node(jdbc, UUID.randomUUID(), "T8-LY-PARENT", "LY", null);
                node(jdbc, UUID.randomUUID(), "LY12-851", "LY", parent);
                setStatus(jdbc, parent, INACTIVE);
            }
            case "otherSubject" -> node(jdbc, UUID.randomUUID(), "LY12-851", "HOA", null);
            default -> { }
        }
        JsonNode science = structure(create("PART", "SCIENCE", null)).path("parts").get(0).path("sections").get(0);
        assertThat(science.path("mapidMode").asText()).isEqualTo("MATRIX");
        // Một quy tắc nguồn của môn; mã giải được thành nút, mã còn lại chờ, theo thứ tự lưu.
        List<String> physics = resolution(structure(create("PART", "SCIENCE", null)).path("parts")).get("LY/rule/0");
        assertThat(physics).contains("node " + heat).contains("code LY12-851").doesNotContain("code LY12-834")
                .hasSize(2);
        assertThat(science.path("mapidRules").get(0).path("unresolved"))
                .allSatisfy(code -> assertThat(code.path("name").asText()).isNotBlank());
        JsonNode parts = structure(create("PART", "MATH", null)).path("parts");
        Map<String, List<String>> rules = resolution(parts);
        assertThat(rules).hasSize(1);
        assertThat(rules.get("TOAN/rule/0")).contains("node " + present).contains("code 2D1", "code 2H5")
                .doesNotContain("code 2H2").hasSize(4);
        JsonNode waiting = parts.get(0).path("sections").get(0).path("mapidRules").get(0).path("unresolved").get(0);
        assertThat(waiting.path("name").asText()).isNotBlank();
    }

    @Test
    @Transactional
    void aRuleThatLostEveryNodeIsCreatedReadAndSaved() throws Exception {
        seedTemplateMapidRules(jdbc);
        hideSeededNodes();
        String id = create("PART", "MATH", null);
        JsonNode before = structure(id);
        assertThat(resolution(before.path("parts")).values())
                .allSatisfy(found -> assertThat(found).allMatch(text -> text.startsWith("code ")));
        put(id, before).andExpect(status().isOk());
        assertThat(resolution(structure(id).path("parts"))).isEqualTo(resolution(before.path("parts")));
    }

    @Test
    @Transactional
    void aCreatedExamIsNotChangedByLaterNodes() throws Exception {
        seedTemplateMapidRules(jdbc);
        hideSeededNodes();
        String id = create("PART", "MATH", null);
        String before = storedText(jdbc, id);
        node(jdbc, UUID.randomUUID(), "2D1", "TOAN", null);
        structure(id);
        assertThat(storedText(jdbc, id)).isEqualTo(before).contains("2D1");
        UUID now = jdbc.queryForObject("SELECT id FROM catalog.catalog_item WHERE group_id = ? AND code = '2D1'",
                UUID.class, KNOWLEDGE);
        assertThat(resolution(structure(create("PART", "MATH", null)).path("parts")).get("TOAN/rule/0"))
                .contains("node " + now);
        assertThat(storedText(jdbc, id)).isEqualTo(before);
    }

    @ParameterizedTest(name = "FULL -> {0} {1}{2}")
    @CsvSource({"PART,MATH,,TSA_PART_MATH", "SUBJECT,,LY,TSA_SUBJECT_LY", "SUBJECT,,VAN,TSA_SUBJECT_VAN",
            "SUBJECT,,TOAN,TSA_SUBJECT_TOAN"})
    @Transactional
    void confirmedScopeChangeReloadAndListResolveLikeACreation(String scope, String part, String subject,
            String templateCode) throws Exception {
        seedTemplateMapidRules(jdbc);
        hideSeededNodes();
        UUID math = node(jdbc, UUID.randomUUID(), "2D1", "TOAN", null);
        UUID physics = node(jdbc, UUID.randomUUID(), "LY12-834", "LY", null);
        UUID reading = node(jdbc, UUID.randomUUID(), "VAN12-13282", "VAN", null);
        Map<String, List<String>> expected =
                resolution(structure(create(scope, part, subject)).path("parts"));
        if ("LY".equals(subject)) {
            assertThat(expected.get("LY/rule/0")).contains("node " + physics).contains("code LY12-851");
        } else if ("VAN".equals(subject)) {
            assertThat(expected.get("VAN/rule/0")).containsExactly("node " + reading);
        } else {
            assertThat(expected).containsOnlyKeys("TOAN/rule/0");
            assertThat(expected.get("TOAN/rule/0")).contains("node " + math).contains("code 0D1");
        }

        assertThat(resolution(listed(templateCode))).isEqualTo(expected);

        String id = create("FULL", null, null);
        markEdited(id);
        String before = storedText(jdbc, id);
        long revision = structure(id).path("revision").asLong();
        rescope(id, scope, part, subject, false).andExpect(status().isConflict())
                .andExpect(r -> assertThat(mapper.readTree(r.getResponse().getContentAsString()).path("code").asText())
                        .isEqualTo("EXAM_STRUCTURE_REPLACE_CONFIRM"));
        assertThat(storedText(jdbc, id)).isEqualTo(before);
        assertThat(structure(id).path("revision").asLong()).isEqualTo(revision);

        rescope(id, scope, part, subject, true).andExpect(status().isOk());
        assertThat(resolution(structure(id).path("parts"))).isEqualTo(expected);

        // Nạp lại thay cấu trúc đã sửa và giải theo danh mục lúc nạp: thêm nút cho mã đang chờ ở mỗi mẫu.
        node(jdbc, UUID.randomUUID(), "0D1", "TOAN", null);
        node(jdbc, UUID.randomUUID(), "LY12-851", "LY", null);
        Map<String, List<String>> later = resolution(structure(create(scope, part, subject)).path("parts"));
        if (!"VAN".equals(subject)) assertThat(later).isNotEqualTo(expected);
        markEdited(id);
        ObjectNode reload = mapper.createObjectNode().put("templateCode", templateCode).put("confirmReplace", true)
                .put("overviewPolicy", "USE_TEMPLATE")
                .put("expectedRevision", structure(id).path("revision").asLong());
        perform(post("/api/v1/admin/exams/{id}/structure/template", id), reload).andExpect(status().isOk());
        assertThat(resolution(structure(id).path("parts"))).isEqualTo(later);
        assertThat(structure(id).path("parts").get(0).path("name").asText()).isNotEqualTo("Phần đã sửa");
    }

    /** AC-7: đủ 6.515 nút của bộ MAPID; môn suy từ tiền tố mã gốc, không từ phụ lục. */
    @Test
    @Transactional
    void everyTemplateCodeResolvesOnTheWholeTree() throws Exception {
        seedTemplateMapidRules(jdbc);
        hideSeededNodes();
        assertThat(loadTree()).isEqualTo(6515);
        int resolved = 0;
        for (JsonNode template : templates()) {
            if (!"TSA".equals(template.path("kindCode").asText())) continue;
            for (var rule : resolution(template.path("structure").path("parts")).entrySet()) {
                assertThat(rule.getValue()).as(template.path("code").asText() + " " + rule.getKey())
                        .isNotEmpty().allMatch(text -> text.startsWith("node "));
                resolved++;
            }
        }
        // Quy tắc nguồn gắn thử trên TOAN, VAN, LY: FULL 3; ba mẫu phần 1, 1, 1; ba mẫu môn 1 mỗi mẫu.
        assertThat(resolved).isEqualTo(9);
    }

    /** UNI-3009: a template list reads the MAPID tree once at most, and not at all when no listed template names a code. */
    @ParameterizedTest(name = "[{0}] -> {1}")
    @CsvSource({"'',1", "?kind=TSA,1", "?kind=tsa&subjectCode=ly,1", "?kind=HSA,0"})
    @Transactional
    void aTemplateListReadsTheTreeOnceAtMost(String query, int reads) throws Exception {
        seedTemplateMapidRules(jdbc);
        hideSeededNodes();
        loadTree();
        clearInvocations(catalog);
        perform(get("/api/v1/admin/exam-templates" + query), null).andExpect(status().isOk());
        verify(catalog, times(reads)).listActiveGroupItems("KNOWLEDGE");
        verify(catalog, times(reads)).findEffectiveItemRefs(any());
    }

    /** UNI-3009: the filters run before the MAPID step; a filtered list is still the matching part of the whole one. */
    @Test
    @Transactional
    void aFilteredTemplateListIsTheMatchingPartOfTheWholeList() throws Exception {
        hideSeededNodes();
        loadTree();
        JsonNode all = templates();
        for (String[] filter : new String[][] {{"HSA", null}, {"tsa", null}, {"Tsa", "ly"}, {null, "TOAN"}}) {
            var expected = mapper.createArrayNode();
            all.forEach(template -> {
                if (matches(template.path("kindCode"), filter[0]) && matches(template.path("subjectCode"), filter[1])) {
                    expected.add(template);
                }
            });
            var request = get("/api/v1/admin/exam-templates");
            if (filter[0] != null) request.param("kind", filter[0]);
            if (filter[1] != null) request.param("subjectCode", filter[1]);
            assertThat(expected).as(String.join(",", Arrays.asList(filter))).isNotEmpty();
            assertThat(json(perform(request, null).andExpect(status().isOk())))
                    .as(String.join(",", Arrays.asList(filter))).isEqualTo(expected);
        }
    }

    private static boolean matches(JsonNode value, String filter) {
        return filter == null || filter.equalsIgnoreCase(value.asText(null));
    }

    /**
     * UNI-3009: the kind filter now runs before the MAPID step. A template of another kind whose codes cannot resolve
     * (a code with no node, a deactivated node) did not change the kind=HSA list before and still does not.
     */
    @Test
    @Transactional
    void aTemplateOfAnotherKindWithBrokenCodesLeavesTheHsaListAsItWas() throws Exception {
        seedTemplateMapidRules(jdbc);
        hideSeededNodes();
        loadTree();
        String before = text(get("/api/v1/admin/exam-templates?kind=HSA"));
        copyTsaPartMath("UNI3009_BROKEN", "\"code\": \"0D1\"", "\"code\": \"UNI3009-NO-NODE\"");
        setStatus(jdbc, jdbc.queryForObject("SELECT id FROM catalog.catalog_item WHERE group_id = ? AND code = '2D1'",
                UUID.class, KNOWLEDGE), INACTIVE);
        Map<String, List<String>> broken = resolution(listed("UNI3009_BROKEN"));
        // Toán có quy tắc SOURCE; mã không giải được ở trạng thái chờ, mã còn lại thành nút.
        assertThat(broken.get("TOAN/rule/0")).filteredOn(entry -> entry.startsWith("code "))
                .containsExactly("code UNI3009-NO-NODE", "code 2D1");
        assertThat(broken.get("TOAN/rule/0")).filteredOn(entry -> entry.startsWith("node ")).hasSize(2);
        assertThat(text(get("/api/v1/admin/exam-templates?kind=HSA"))).isEqualTo(before);
    }

    /**
     * UNI-3009, agreed change on the error path: a template that cannot be read or resolved (a code without text, an
     * unknown mapidMode) fails only the lists that return it. Before, it failed the kind=HSA list as well.
     */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"\"code\": \"0D1\"|\"code\": null",
            "\"mapidMode\": \"[A-Z_]+\"|\"mapidMode\": \"NOPE\""})
    @Transactional
    void aTemplateThatCannotBeResolvedFailsOnlyTheListsThatReturnIt(String pattern, String replacement)
            throws Exception {
        seedTemplateMapidRules(jdbc);
        String before = text(get("/api/v1/admin/exam-templates?kind=HSA"));
        copyTsaPartMath("UNI3009_CORRUPT", pattern, replacement);
        perform(get("/api/v1/admin/exam-templates"), null).andExpect(status().isInternalServerError());
        perform(get("/api/v1/admin/exam-templates?kind=TSA"), null).andExpect(status().isInternalServerError());
        assertThat(text(get("/api/v1/admin/exam-templates?kind=HSA"))).isEqualTo(before);
    }

    private void copyTsaPartMath(String code, String pattern, String replacement) {
        assertThat(jdbc.update("""
                INSERT INTO exam.exam_template (code, kind_code, scope, part_code, subject_code, structure_year,
                    matrix_year, timing, duration_minutes, max_score, expert_note, label, summary, build_mode,
                    is_default, structure, active)
                SELECT ?, kind_code, scope, part_code, subject_code, structure_year, matrix_year, timing,
                    duration_minutes, max_score, expert_note, label, summary, build_mode, false,
                    regexp_replace(structure::text, ?, ?, 'g')::jsonb, active
                FROM exam.exam_template WHERE code = 'TSA_PART_MATH' AND structure::text ~ ?""",
                code, pattern, replacement, pattern)).isEqualTo(1);
    }

    private String text(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request)
            throws Exception {
        return perform(request, null).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
    }

    /** UNI-3009: p50 about 25 ms on cty in develop 6fded378, about 600 ms in 8c3a808e; the bound only catches that. */
    @Test
    @Tag("perf")
    @Transactional
    void aTemplateListStaysFastOnTheWholeTree() throws Exception {
        hideSeededNodes();
        loadTree();
        for (String query : List.of("", "?kind=HSA", "?kind=TSA")) {
            long[] millis = new long[25];
            for (int i = 0; i < millis.length; i++) {
                long start = System.nanoTime();
                perform(get("/api/v1/admin/exam-templates" + query), null).andExpect(status().isOk());
                millis[i] = (System.nanoTime() - start) / 1_000_000;
            }
            long[] measured = Arrays.copyOfRange(millis, 5, millis.length);
            Arrays.sort(measured);
            assertThat(measured[measured.length / 2]).as("p50 ms of [" + query + "]").isLessThan(250);
        }
    }

    @Test
    void concurrentCreationsAndOneDeactivationLoseNoCode() throws Exception {
        onDatabase(null, db -> {
            seedTemplateMapidRules(db);
            UUID node = node(db, UUID.randomUUID(), "2D1", "TOAN", null);
            DataSource target = Routing.TARGET.get();
            CyclicBarrier start = new CyclicBarrier(3);
            try (var pool = Executors.newFixedThreadPool(3)) {
                List<Future<String>> creations = new ArrayList<>();
                for (int i = 0; i < 2; i++) {
                    creations.add(pool.submit(() -> {
                        Routing.TARGET.set(target);
                        try {
                            start.await(30, TimeUnit.SECONDS);
                            return create("PART", "MATH", null);
                        } finally {
                            Routing.TARGET.remove();
                        }
                    }));
                }
                Future<?> deactivation = pool.submit(() -> {
                    start.await(30, TimeUnit.SECONDS);
                    setStatus(db, node, INACTIVE);
                    return null;
                });
                deactivation.get(60, TimeUnit.SECONDS);
                for (Future<String> creation : creations) {
                    Map<String, List<String>> rules = resolution(stored(db, creation.get(60, TimeUnit.SECONDS)));
                    assertThat(rules).hasSize(1);
                    List<String> rule = rules.get("TOAN/rule/0");
                    // Mã 2D1 ở đúng một dạng: nút còn hoạt động, hoặc mã chờ khi nút đã tắt.
                    assertThat(rule.contains("node " + node)).isNotEqualTo(rule.contains("code 2D1"));
                }
            }
            return null;
        });
    }

    @Test
    void theMigrationLeavesExamsAndTemplatesOfTheOtherKindsAlone() throws Exception {
        onDatabase("tsa templates", db -> {
            List<String> kinds = List.of("hsa", "qda", "bca", "vact", "spt", "sp2e", "thptqg", "hsca", "vsat");
            for (String kind : kinds) {
                TsaStructureFixtures.insertExamRow(db, kind, "SUBJECT", null, "TOAN", "PER_PART", 60,
                        java.math.BigDecimal.TEN);
            }
            String rows = """
                    SELECT 'e' || to_jsonb(e)::text FROM exam.exam e
                    UNION ALL SELECT 's' || to_jsonb(s)::text FROM exam.exam_structure s
                    UNION ALL SELECT 't' || to_jsonb(t)::text FROM exam.exam_template t WHERE kind_code <> 'TSA'
                    ORDER BY 1""";
            List<String> before = db.queryForList(rows, String.class);
            assertThat(before).hasSizeGreaterThan(18);
            assertThat(tsaTemplates(db)).isZero();
            // Only the TSA migration itself: later migrations may change other kinds' templates on purpose
            // (V202612071200 strips the default row labels of SP2E, SPT, THPTQG, H-SCA).
            migrateThrough(Routing.TARGET.get(), "tsa templates");
            assertThat(tsaTemplates(db)).isEqualTo(9);
            assertThat(db.queryForList(rows, String.class)).isEqualTo(before);
            return null;
        });
    }

    @Test
    void theNoDefaultMapidMigrationLeavesExamsAndTemplatesOfOtherKindsAlone() throws Exception {
        onDatabase("tsa templates no default mapid van matrix", db -> {
            TsaStructureFixtures.insertExamRow(db, "hsa", "SUBJECT", null, "TOAN", "PER_PART", 60,
                    java.math.BigDecimal.TEN);
            String rows = """
                    SELECT 'e' || to_jsonb(e)::text FROM exam.exam e
                    UNION ALL SELECT 's' || to_jsonb(s)::text FROM exam.exam_structure s
                    UNION ALL SELECT 't' || to_jsonb(t)::text FROM exam.exam_template t WHERE kind_code <> 'TSA'
                    ORDER BY 1""";
            List<String> before = db.queryForList(rows, String.class);
            migrateThrough(Routing.TARGET.get(), "tsa templates no default mapid van matrix");
            assertThat(tsaTemplates(db)).isEqualTo(9);
            assertThat(db.queryForList(rows, String.class)).isEqualTo(before);
            return null;
        });
    }

    /**
     * UNI-1764: mẫu chuẩn TSA không gắn MAPID mặc định. Các ca kiểm thử bộ giải {@code TemplateMapidResolver}
     * gắn mã thử trong giao dịch / CSDL tạm của riêng ca đó để vẫn phủ đủ hành vi giải mã.
     */
    private void seedTemplateMapidRules(JdbcTemplate db) throws Exception {
        Map<String, List<String[]>> codesBySubject = Map.of(
                "TOAN", List.of(
                        new String[] {"0D1", "Mệnh đề – Tập hợp"},
                        new String[] {"2D1", "Hàm số"},
                        new String[] {"2H2", "Vectơ và hệ tọa độ trong không gian"},
                        new String[] {"2H5", "Phương pháp tọa độ trong không gian"}),
                "LY", List.of(
                        new String[] {"LY12-834", "Vật lí nhiệt"},
                        new String[] {"LY12-851", "Khí lí tưởng"}),
                "VAN", List.<String[]>of(
                        new String[] {"VAN12-13282", "Đọc hiểu"}));
        List<Map<String, Object>> rows = db.queryForList(
                "SELECT code, structure::text AS structure FROM exam.exam_template WHERE kind_code = 'TSA'");
        for (Map<String, Object> row : rows) {
            ObjectNode structure = (ObjectNode) mapper.readTree((String) row.get("structure"));
            for (JsonNode part : structure.path("parts")) {
                for (JsonNode sectionNode : part.path("sections")) {
                    ObjectNode section = (ObjectNode) sectionNode;
                    String subject = section.path("subjectCode").asText();
                    List<String[]> codes = codesBySubject.get(subject);
                    if (codes == null) continue;
                    section.put("mapidMode", "MATRIX");
                    var rules = mapper.createArrayNode();
                    var rule = mapper.createObjectNode()
                            .put("id", "tsa-src-" + subject.toLowerCase())
                            .put("type", "SOURCE");
                    rule.set("nodeIds", mapper.createArrayNode());
                    var unresolved = mapper.createArrayNode();
                    for (String[] pair : codes) {
                        unresolved.add(mapper.createObjectNode().put("code", pair[0]).put("name", pair[1]));
                    }
                    rule.set("unresolved", unresolved);
                    rules.add(rule);
                    section.set("mapidRules", rules);
                }
            }
            db.update("UPDATE exam.exam_template SET structure = ?::jsonb WHERE code = ?",
                    mapper.writeValueAsString(structure), row.get("code"));
        }
    }

    private interface OnDatabase<T> {
        T run(JdbcTemplate db) throws Exception;
    }

    /** CSDL mới, đã migrate (dừng ngay trước bản mang mô tả {@code stopBefore} nếu có), xóa khi xong. */
    private <T> T onDatabase(String stopBefore, OnDatabase<T> work) throws Exception {
        String name = "tsa_t8_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        JdbcTemplate admin = new JdbcTemplate(new DriverManagerDataSource(POSTGRES.getJdbcUrl(),
                POSTGRES.getUsername(), POSTGRES.getPassword()));
        admin.execute("CREATE DATABASE " + name);
        try {
            DataSource target = new DriverManagerDataSource(
                    POSTGRES.getJdbcUrl().replace("/" + POSTGRES.getDatabaseName(), "/" + name),
                    POSTGRES.getUsername(), POSTGRES.getPassword());
            migrate(target, stopBefore);
            Routing.TARGET.set(target);
            return work.run(new JdbcTemplate(target));
        } finally {
            Routing.TARGET.remove();
            admin.execute("DROP DATABASE IF EXISTS " + name + " WITH (FORCE)");
        }
    }

    private void migrate(DataSource target, String stopBefore) {
        var config = Flyway.configure().configuration(flyway.getConfiguration()).dataSource(target);
        if (stopBefore != null) {
            MigrationInfo[] all = config.load().info().all();
            int stop = -1;
            for (int i = 0; i < all.length; i++) {
                if (stopBefore.equals(all[i].getDescription())) stop = i;
            }
            assertThat(stop).as("migration " + stopBefore).isPositive();
            config.target(all[stop - 1].getVersion());
        }
        config.load().migrate();
    }

    /** Migrates up to and including the migration whose description is {@code description}. */
    private void migrateThrough(DataSource target, String description) {
        var config = Flyway.configure().configuration(flyway.getConfiguration()).dataSource(target);
        MigrationInfo found = java.util.Arrays.stream(config.load().info().all())
                .filter(info -> description.equals(info.getDescription())).findFirst().orElseThrow();
        config.target(found.getVersion()).load().migrate();
    }

    private static int tsaTemplates(JdbcTemplate db) {
        return db.queryForObject("SELECT count(*) FROM exam.exam_template WHERE kind_code = 'TSA'", Integer.class);
    }

    private static UUID node(JdbcTemplate db, UUID id, String code, String subject, UUID parent) {
        String path = parent == null ? "/" + id + "/" : "/" + parent + "/" + id + "/";
        db.update("""
                INSERT INTO catalog.catalog_item (id, group_id, code, code_normalized, value, name_vi, display_order,
                    status, is_system, parent_id, depth, path)
                SELECT ?, ?, ?, lower(?), coalesce(max(value), 0) + 1, ?, 0, 1, false, ?, ?, ?
                FROM catalog.catalog_item WHERE group_id = ?
                """, id, KNOWLEDGE, code, code, "Nút " + code, parent, parent == null ? 1 : 2, path, KNOWLEDGE);
        db.update("INSERT INTO catalog.catalog_item_ref (item_id, ref_item_id) SELECT ?, id FROM catalog.catalog_item"
                + " WHERE group_id = ? AND code = ?", id, TsaStructureFixtures.SUBJECT_GROUP, subject);
        return id;
    }

    /** CSDL dev có sẵn vài nút trùng mã phụ lục (0D1…); đổi mã chúng trong giao dịch để ca tự khai nút nào có. */
    private void hideSeededNodes() {
        jdbc.update("UPDATE catalog.catalog_item SET code = 'OLD-' || value, code_normalized = 'old-' || value"
                + " WHERE group_id = ?", KNOWLEDGE);
    }

    private static void setStatus(JdbcTemplate db, UUID id, int status) {
        assertThat(db.update("UPDATE catalog.catalog_item SET status = ? WHERE id = ?", status, id)).isEqualTo(1);
    }

    private int loadTree() throws Exception {
        Map<String, String[]> rows = new LinkedHashMap<>();
        try (var reader = new BufferedReader(new InputStreamReader(
                getClass().getResourceAsStream("/templates/tsa-mapid-nodes.csv"), StandardCharsets.UTF_8))) {
            assertThat(reader.readLine()).isEqualTo("code,name,parent_code");
            for (String line; (line = reader.readLine()) != null;) {
                // Mã nút không có dấu phẩy; tên có thể nằm trong ngoặc kép.
                int first = line.indexOf(',');
                int last = line.lastIndexOf(',');
                rows.put(line.substring(0, first),
                        new String[] {line.substring(first + 1, last), line.substring(last + 1)});
            }
        }
        Map<String, UUID> ids = new HashMap<>();
        rows.keySet().forEach(code -> ids.put(code, UUID.randomUUID()));
        Map<String, UUID> subjects = new HashMap<>();
        jdbc.query("SELECT code, id FROM catalog.catalog_item WHERE group_id = ?",
                rs -> { subjects.put(rs.getString(1), rs.getObject(2, UUID.class)); },
                TsaStructureFixtures.SUBJECT_GROUP);
        int value = jdbc.queryForObject("SELECT coalesce(max(value), 0) FROM catalog.catalog_item WHERE group_id = ?",
                Integer.class, KNOWLEDGE);
        List<Object[]> items = new ArrayList<>();
        List<Object[]> refs = new ArrayList<>();
        for (String code : rows.keySet()) {
            List<String> chain = new ArrayList<>();
            for (String at = code; !at.isEmpty(); at = rows.get(at)[1]) chain.addFirst(at);
            StringBuilder path = new StringBuilder("/");
            chain.forEach(step -> path.append(ids.get(step)).append('/'));
            String parent = rows.get(code)[1];
            items.add(new Object[] {ids.get(code), KNOWLEDGE, code, code.toLowerCase(), ++value, rows.get(code)[0],
                    parent.isEmpty() ? null : ids.get(parent), chain.size(), path.toString()});
            if (parent.isEmpty()) {
                UUID subject = subjects.get(subjectOf(code));
                if (subject != null) refs.add(new Object[] {ids.get(code), subject});
            }
        }
        items.sort(java.util.Comparator.comparingInt(row -> (int) row[7]));
        jdbc.batchUpdate("""
                INSERT INTO catalog.catalog_item (id, group_id, code, code_normalized, value, name_vi, display_order,
                    status, is_system, parent_id, depth, path) VALUES (?, ?, ?, ?, ?, ?, 0, 1, false, ?, ?, ?)
                """, items);
        jdbc.batchUpdate("INSERT INTO catalog.catalog_item_ref (item_id, ref_item_id) VALUES (?, ?)", refs);
        return items.size();
    }

    /** Mã gốc của bộ MAPID: "LY10-3994" thuộc LY; Toán còn dạng "2D1", "1H8". */
    private static String subjectOf(String root) {
        var prefixed = Pattern.compile("^([A-Z]+)1[0-2]-\\d+$").matcher(root);
        return prefixed.matches() ? prefixed.group(1) : root.matches("[012][DH]\\d+") ? "TOAN" : null;
    }

    /** "MÔN/rule/i" hoặc "MÔN/topic/i" → các nút rồi các mã còn chờ, theo thứ tự lưu. */
    private static Map<String, List<String>> resolution(JsonNode parts) {
        Map<String, List<String>> result = new LinkedHashMap<>();
        for (JsonNode part : parts) {
            for (JsonNode section : part.path("sections")) {
                for (String[] kind : new String[][] {{"mapidRules", "rule"}, {"topicMatrix", "topic"}}) {
                    for (int i = 0; i < section.path(kind[0]).size(); i++) {
                        JsonNode holder = section.path(kind[0]).get(i);
                        List<String> found = new ArrayList<>();
                        holder.path("nodeIds").forEach(id -> found.add("node " + id.asText()));
                        holder.path("unresolved").forEach(code -> found.add("code " + code.path("code").asText()));
                        result.put(section.path("subjectCode").asText() + "/" + kind[1] + "/" + i, found);
                    }
                }
            }
        }
        return result;
    }

    /** JPA giữ thực thể danh mục của giao dịch kiểm thử; xóa để mỗi lời gọi đọc lại CSDL như một yêu cầu thật. */
    private ResultActions perform(
            org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request, JsonNode body)
            throws Exception {
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()) {
            entityManager.flush();
            entityManager.clear();
        }
        request.with(asUser(Permissions.EXAM_MODIFY, Permissions.EXAM_VIEW));
        if (body != null) request.contentType(MediaType.APPLICATION_JSON).content(body.toString());
        return mockMvc.perform(request);
    }

    private String create(String scope, String part, String subject) throws Exception {
        ObjectNode body = mapper.createObjectNode().put("kind", "TSA").put("scope", scope).put("name", "TSA T8")
                .put("code", "T8-" + UUID.randomUUID().toString().substring(0, 8));
        if (part != null) body.put("partCode", part);
        if (subject != null) body.put("subjectCode", subject);
        return json(perform(post("/api/v1/admin/exams").header("Idempotency-Key", UUID.randomUUID().toString()), body)
                .andExpect(status().isCreated())).path("id").asText();
    }

    private ResultActions rescope(String id, String scope, String part, String subject, boolean confirm)
            throws Exception {
        ObjectNode body = mapper.createObjectNode().put("scope", scope).put("confirmReplace", confirm)
                .put("expectedRevision", structure(id).path("revision").asLong());
        if (part != null) body.put("partCode", part);
        if (subject != null) body.put("subjectCode", subject);
        return perform(patch("/api/v1/admin/exams/{id}", id), body);
    }

    private void markEdited(String id) throws Exception {
        JsonNode current = structure(id).deepCopy();
        ((ObjectNode) current.path("parts").get(0)).put("name", "Phần đã sửa");
        put(id, current).andExpect(status().isOk());
        entityManager.flush();
        assertThat(jdbc.queryForObject("SELECT edited FROM exam.exam_structure WHERE exam_id = ?", Boolean.class,
                UUID.fromString(id))).isTrue();
    }

    private ResultActions put(String id, JsonNode structure) throws Exception {
        entityManager.flush();
        entityManager.clear();
        return TsaStructureFixtures.putStructureJson(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY),
                UUID.fromString(id), structure.path("revision").asLong(), structure.path("parts"));
    }

    private JsonNode structure(String id) throws Exception {
        return json(perform(get("/api/v1/admin/exams/{id}/structure", id), null).andExpect(status().isOk()));
    }

    private JsonNode templates() throws Exception {
        return json(perform(get("/api/v1/admin/exam-templates"), null).andExpect(status().isOk()));
    }

    private JsonNode listed(String code) throws Exception {
        for (JsonNode template : templates()) {
            if (code.equals(template.path("code").asText())) return template.path("structure").path("parts");
        }
        throw new AssertionError("no template " + code);
    }

    private JsonNode json(ResultActions result) throws Exception {
        return mapper.readTree(result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private JsonNode stored(JdbcTemplate db, String id) throws Exception {
        return mapper.readTree(db.queryForObject("SELECT parts::text FROM exam.exam_structure WHERE exam_id = ?",
                String.class, UUID.fromString(id))).path("parts");
    }

    private String storedText(JdbcTemplate db, String id) {
        entityManager.flush();
        return db.queryForObject("SELECT to_jsonb(s)::text FROM exam.exam_structure s WHERE exam_id = ?",
                String.class, UUID.fromString(id));
    }
}
