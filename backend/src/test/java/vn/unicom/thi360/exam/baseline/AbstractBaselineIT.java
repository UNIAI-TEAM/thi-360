package vn.unicom.thi360.exam.baseline;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.provider.Arguments;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.exam.application.ExamScoringStore;
import vn.unicom.thi360.exam.domain.Exam;
import vn.unicom.thi360.exam.domain.ExamStructureCodec;
import vn.unicom.thi360.exam.domain.scoring.ScoringDefaults;
import vn.unicom.thi360.exam.infrastructure.ExamRepository;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.storage.ObjectStorage;
import vn.unicom.thi360.support.PublishedExamSetSupport;

/**
 * A database of its own with the migrations and the frozen source, without the dev data: the dev data changes for other
 * reasons and must not move a baseline. Nothing is rolled back, because the paper port reads outside a transaction.
 */
@TestPropertySource(properties = "spring.flyway.locations=classpath:db/migration")
abstract class AbstractBaselineIT extends AbstractIntegrationTest {
    private static final BaselineCorpus CORPUS = BaselineCorpus.get();
    private static final String DATABASE = "exam_baseline";
    private static String url;
    private static boolean sourceLoaded;
    private static final Set<String> saved = new HashSet<>();

    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;
    @Autowired ObjectStorage storage;
    @Autowired ExamScoringStore scoringStore;
    @Autowired ExamRepository examRepository;

    @DynamicPropertySource
    static void ownDatabase(DynamicPropertyRegistry registry) {
        if (url == null) {
            url = PublishedExamSetSupport.createDatabase(POSTGRES, DATABASE);
        }
        PublishedExamSetSupport.pointAt(registry, url);
    }

    @BeforeEach
    void loadSource() throws Exception {
        if (!sourceLoaded) {
            // The frozen corpus brings its own profiles of the nine kinds; they replace those of the migration (UNI-3371).
            int replaced = jdbc.update("DELETE FROM exam.exam_kind_profile p USING catalog.catalog_item i"
                    + " WHERE i.id = p.exam_item_id AND i.code <> 'TSA'");
            assertThat(replaced).as("the migrations alone hold the profiles of the nine kinds").isEqualTo(9);
            jdbc.execute(Files.readString(CORPUS.file("profiles.sql")));
            jdbc.execute(Files.readString(CORPUS.file("source.sql")));
            sourceLoaded = true;
        }
        for (var asset : jdbc.queryForList("SELECT object_key FROM questionbank.question_asset WHERE kind = 'ATTACHMENT'",
                String.class)) {
            storage.put(asset, "stub".getBytes(StandardCharsets.UTF_8), "audio/mpeg");
        }
    }

    static Stream<BaselineCorpus.Case> structures() {
        return CORPUS.structures().stream();
    }

    static Stream<BaselineCorpus.Case> templates() {
        return CORPUS.templates().stream();
    }

    static Stream<BaselineCorpus.Case> literature() {
        return CORPUS.templates().stream().filter(each -> each.source().path("literature").asBoolean());
    }

    static Stream<Arguments> chains() {
        return Stream.of("BCA", "THPTQG").flatMap(kind -> Stream.of(1, 2).map(number -> Arguments.of(kind, number)));
    }

    static void verify(BaselineGroup group, String caseId, JsonNode actual) {
        CORPUS.verify(group, caseId, actual);
    }

    static JsonNode corpus(String name) {
        return CORPUS.read(name);
    }

    /** The exam of a frozen structure, saved once through the product; returns its URL. */
    String saveStructure(BaselineCorpus.Case each) throws Exception {
        JsonNode file = corpus(each.structureFile());
        UUID id = UUID.fromString(file.path("examId").asText());
        String base = "/api/v1/admin/exams/" + id;
        if (!saved.add(each.id())) {
            return base;
        }
        UUID kind = jdbc.queryForObject("SELECT i.id FROM catalog.catalog_item i JOIN catalog.catalog_group g "
                + "ON g.id = i.group_id WHERE g.code = 'EXAM' AND i.code = ?", UUID.class, each.kind());
        jdbc.update("INSERT INTO exam.exam(id,code,code_normalized,name,kind_item_id,scope,timing,duration_minutes,"
                + "practice_scoring,max_score,reference_max) VALUES (?,?,?,?,?,?,?,?,?,?,?)", id, each.id(),
                each.id().toLowerCase(java.util.Locale.ROOT), each.id(), kind, file.path("scope").asText(),
                file.path("timing").asText(), file.path("durationMinutes").asInt(), file.path("practiceScoring").asText(),
                decimal(file, "maxScore"), decimal(file, "referenceMax"));
        jdbc.update("INSERT INTO exam.exam_structure(exam_id,parts,structure_hash) VALUES (?,?::jsonb,'unsaved')", id,
                "{\"parts\":[]}");
        migrateScoring(id, file);
        save(base, structure(base), file);
        return base;
    }

    /**
     * The frozen structure is an exam made before UNI-3061: its scoring sheet is what the backfill
     * (V202612071001__ExamScoringBackfill) makes of the points of its rows.
     */
    private void migrateScoring(UUID id, JsonNode file) {
        Exam exam = examRepository.findById(id).orElseThrow();
        ObjectNode frozen = mapper.createObjectNode();
        frozen.set("parts", file.path("parts"));
        var doc = new ExamStructureCodec(mapper).read(frozen);
        scoringStore.save(id, ScoringDefaults.fromTemplate(scoringStore.source(exam, true), doc,
                scoringStore.scoringCatalog()), null, Instant.now());
    }

    /** A new exam of the template, by the choice that selects it as the default. */
    String createFromTemplate(BaselineCorpus.Case each) throws Exception {
        JsonNode source = each.source();
        ObjectNode body = mapper.createObjectNode().put("kind", each.kind()).put("scope", source.path("scope").asText())
                .put("name", each.id()).put("code", "B-" + UUID.randomUUID().toString().substring(0, 12));
        if (!"FULL".equals(source.path("scope").asText())) {
            body.put("durationMinutes", 60);
        }
        for (String field : List.of("partCode", "subjectCode")) {
            if (source.hasNonNull(field)) {
                body.put(field, source.path(field).asText());
            }
        }
        JsonNode created = json(post("/api/v1/admin/exams").with(asUser(Permissions.EXAM_MODIFY))
                .header("Idempotency-Key", UUID.randomUUID().toString()).contentType(MediaType.APPLICATION_JSON)
                .content(body.toString()), 201);
        assertThat(created.path("templateCode").asText()).isEqualTo(each.templateCode());
        return "/api/v1/admin/exams/" + created.path("id").asText();
    }

    JsonNode structure(String base) throws Exception {
        return json(get(base + "/structure").with(asUser(Permissions.EXAM_VIEW)), 200);
    }

    JsonNode exam(String base) throws Exception {
        return json(get(base).with(asUser(Permissions.EXAM_VIEW)), 200);
    }

    JsonNode check(String base) throws Exception {
        return json(post(base + "/check").with(asUser(Permissions.EXAM_MODIFY)), 200);
    }

    void save(String base, JsonNode before, JsonNode edited) throws Exception {
        assertThat(trySave(base, before, edited).path("status").asInt()).isEqualTo(200);
    }

    /** A save the product may refuse: the status and, when refused, the error are part of the answer. */
    ObjectNode trySave(String base, JsonNode before, JsonNode edited) throws Exception {
        ObjectNode body = mapper.createObjectNode().put("expectedRevision", before.path("revision").asLong());
        body.set("parts", edited.path("parts"));
        body.set("examQuotas", edited.path("examQuotas"));
        var response = mockMvc.perform(put(base + "/structure").with(asUser(Permissions.EXAM_MODIFY))
                .contentType(MediaType.APPLICATION_JSON).content(body.toString())).andReturn().getResponse();
        ObjectNode answer = mapper.createObjectNode().put("status", response.getStatus());
        JsonNode error = mapper.readTree(response.getContentAsString(StandardCharsets.UTF_8));
        if (response.getStatus() != 200) {
            answer.set("code", error.path("code"));
            answer.set("fieldErrors", error.path("fieldErrors"));
        }
        return answer;
    }

    JsonNode reload(String base) throws Exception {
        ObjectNode body = mapper.createObjectNode().put("templateCode", exam(base).path("templateCode").asText())
                .put("confirmReplace", true).put("overviewPolicy", "KEEP_EDITED")
                .put("expectedRevision", structure(base).path("revision").asLong());
        return json(post(base + "/structure/template").with(asUser(Permissions.EXAM_MODIFY))
                .contentType(MediaType.APPLICATION_JSON).content(body.toString()), 200);
    }

    JsonNode json(MockHttpServletRequestBuilder request, int expected) throws Exception {
        var response = mockMvc.perform(request).andReturn().getResponse();
        String body = response.getContentAsString(StandardCharsets.UTF_8);
        assertThat(response.getStatus()).as(body).isEqualTo(expected);
        return mapper.readTree(body);
    }

    /** What the product stored: the bytes are compared after the ids it generated are replaced. */
    ObjectNode stored(String base, boolean ownIds) throws Exception {
        UUID id = id(base);
        JsonNode parts = mapper.readTree(jdbc.queryForObject("SELECT parts::text FROM exam.exam_structure WHERE exam_id = ?",
                String.class, id));
        JsonNode quotas = mapper.readTree(jdbc.queryForObject(
                "SELECT coalesce(exam_quotas, '[]'::jsonb)::text FROM exam.exam_structure WHERE exam_id = ?", String.class, id));
        ObjectNode out = mapper.createObjectNode();
        ObjectNode both = mapper.createObjectNode();
        both.set("parts", parts);
        both.set("quotas", quotas);
        JsonNode named = ownIds ? both : BaselineJson.nameRuntimeIds(both);
        out.put("structureHash", ownIds
                ? jdbc.queryForObject("SELECT structure_hash FROM exam.exam_structure WHERE exam_id = ?", String.class, id)
                : BaselineAdapter.structureHash(mapper, named.path("parts"), named.path("quotas")));
        JsonNode row = mapper.readTree(jdbc.queryForObject("SELECT to_jsonb(e)::text FROM exam.exam e WHERE id = ?",
                String.class, id));
        out.put("checkFingerprint", BaselineAdapter.fingerprint(mapper, named.path("parts"), named.path("quotas"), row));
        out.set("parts", named.path("parts"));
        out.set("examQuotas", named.path("quotas"));
        return out;
    }

    /** Counts and points of the overview as the product answers them. */
    ObjectNode overview(String base) throws Exception {
        JsonNode exam = exam(base);
        ObjectNode out = mapper.createObjectNode();
        out.set("maxScore", exam.path("maxScore"));
        out.set("referenceMax", exam.path("referenceMax"));
        out.set("questionCount", exam.path("questionCount"));
        ArrayNode parts = out.putArray("parts");
        for (JsonNode part : structure(base).path("parts")) {
            ObjectNode row = parts.addObject();
            for (String field : List.of("name", "questionCount", "questionCountOnPaper", "questionCountRequired", "maxPoints")) {
                row.set(field, part.path(field));
            }
            ArrayNode sections = row.putArray("sections");
            part.path("sections").forEach(section -> sections.addObject()
                    .put("subjectCode", section.path("subjectCode").asText())
                    .set("questionCount", section.path("questionCount")));
        }
        return out;
    }

    /** The fingerprint the product stored for each unit of the last check. */
    ArrayNode unitFingerprints(String base) {
        ArrayNode units = mapper.createArrayNode();
        jdbc.query("SELECT unit_key, input_fingerprint FROM exam.exam_check_unit WHERE exam_id = ? ORDER BY unit_key COLLATE \"C\"",
                row -> {
                    units.addObject().put("unit", row.getString(1)).put("fingerprint", row.getString(2));
                }, id(base));
        assertThat(units).isNotEmpty();
        return units;
    }

    ObjectNode verdict(JsonNode result) {
        ObjectNode out = mapper.createObjectNode().put("status", result.path("status").asText());
        ArrayNode codes = out.putArray("codes");
        for (JsonNode group : result.path("groups")) {
            group.path("issues").forEach(issue -> codes.add(issue.path("severity").asText() + " " + issue.path("code").asText()));
        }
        return out;
    }

    /** The whole exam, or the first published path and the subjects the frozen selection chooses in it. */
    static String previewBody(ObjectMapper mapper, JsonNode file, long seed) {
        ObjectNode body = mapper.createObjectNode().put("seed", seed);
        String path = file.path("publishedPathIds").path(0).asText();
        ObjectNode target = body.putObject("target");
        if ("default".equals(path)) {
            target.put("kind", "EXAM");
            return body.toString();
        }
        target.put("kind", "PATH").put("pathId", path);
        ArrayNode subjects = target.putArray("subjectCodes");
        file.path("selections").forEach(each -> each.path("subjectCodes").forEach(code -> subjects.add(code.asText())));
        return body.toString();
    }

    static java.math.BigDecimal decimal(JsonNode file, String field) {
        return file.hasNonNull(field) ? file.path(field).decimalValue() : null;
    }

    static UUID id(String base) {
        return UUID.fromString(base.substring(base.lastIndexOf('/') + 1));
    }

    static ObjectNode literatureSection(JsonNode structure) {
        for (JsonNode holder : structure.findParents("subjectCode")) {
            if ("VAN".equals(holder.path("subjectCode").asText()) && holder.has("blocks")) {
                return (ObjectNode) holder;
            }
        }
        throw new AssertionError("no Literature section");
    }

    /** As the web does: the section, its part and the points of the part follow the rows. */
    static void grow(JsonNode structure, ObjectNode section, int questions, java.math.BigDecimal points) {
        add(section, "questionCount", questions);
        for (JsonNode part : structure.path("parts")) {
            boolean owner = false;
            for (JsonNode each : part.path("sections")) {
                owner |= each == section;
            }
            if (owner) {
                for (String field : List.of("questionCount", "questionCountOnPaper", "questionCountRequired")) {
                    add((ObjectNode) part, field, questions);
                }
                if (part.hasNonNull("maxPoints")) {
                    ((ObjectNode) part).put("maxPoints", part.path("maxPoints").decimalValue().add(points));
                }
            }
        }
    }

    private static void add(ObjectNode node, String field, int delta) {
        if (node.hasNonNull(field)) {
            node.put(field, node.path(field).asInt() + delta);
        }
    }

    static int questions(JsonNode row) {
        return row.path("questionCount").asInt();
    }
}
