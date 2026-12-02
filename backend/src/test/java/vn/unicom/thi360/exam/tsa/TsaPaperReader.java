package vn.unicom.thi360.exam.tsa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import vn.unicom.thi360.exam.spi.PaperSolverPort;
import vn.unicom.thi360.questionbank.spi.AnswerFormat;
import vn.unicom.thi360.questionbank.spi.QuestionType;

/**
 * Independent JDBC-based reader for generated TSA papers and check witnesses.
 * Deliberately bypasses solver and {@code SolverInputBuilder} code.
 */
final class TsaPaperReader {
    static final Set<String> NUMERIC_FORMAT_CODES = Set.of(
            AnswerFormat.INTEGER.name(),
            AnswerFormat.DECIMAL.name(),
            AnswerFormat.FRACTION.name());
    private static final Set<QuestionType> ALLOWED_TSA_UNIT_TYPES = Set.of(
            QuestionType.SINGLE_CHOICE,
            QuestionType.TRUE_FALSE,
            QuestionType.SHORT_ANSWER,
            QuestionType.MATCHING);

    private TsaPaperReader() {
    }

    record DevTsaContract(
            String fullExam,
            String readingExam,
            String hoaExam,
            String functionBranch,
            String questionPrefix) {
    }

    record MathPosition(
            int position,
            String topic,
            String gradeCode,
            QuestionType answerType,
            String difficultyCode,
            Set<String> mapidCodes) {
    }

    record ReadingPosition(
            int position,
            String skill,
            QuestionType answerType,
            String difficultyCode) {
    }

    record ScienceTopicRow(
            String subjectCode,
            String gradeCode,
            String topic,
            Map<String, Integer> cells,
            Set<String> mapidCodes) {
    }

    record Pick(UUID questionId, int versionNo) {
    }

    record NumberedQuestion(
            int number,
            String partCode,
            String sectionId,
            String subjectCode,
            String groupId,
            UUID rootQuestionId,
            QuestionType rootType,
            UUID questionId,
            int versionNo,
            Integer childPosition,
            QuestionType type,
            String ownGradeCode,
            String ownLevelCode,
            String effectiveGradeCode,
            String effectiveLevelCode,
            String answerFormat,
            int optionCount,
            int statementCount,
            BigDecimal points,
            Set<UUID> ancestorNodeIds,
            Set<String> ancestorNodeCodes) {

        boolean isNumericShortAnswer() {
            return type == QuestionType.SHORT_ANSWER
                    && answerFormat != null
                    && NUMERIC_FORMAT_CODES.contains(answerFormat);
        }

        boolean matchesAnyKnowledgeCode(Set<String> codes) {
            return ancestorNodeCodes.stream().anyMatch(codes::contains);
        }

        boolean isUnderKnowledge(UUID nodeId) {
            return ancestorNodeIds.contains(nodeId);
        }

        void assertValidTsaShape() {
            assertThat(type).as("question %s TSA allowed type", number).isIn(ALLOWED_TSA_UNIT_TYPES);
            assertThat(points).as("question %s points", number).isEqualByComparingTo(BigDecimal.ONE);
            if (type == QuestionType.SINGLE_CHOICE) {
                assertThat(optionCount).as("question %s option count", number).isEqualTo(4);
            } else if (type == QuestionType.TRUE_FALSE) {
                assertThat(statementCount).as("question %s statement count", number).isIn(3, 4);
            }
        }
    }

    static DevTsaContract loadDevTsaContract(ObjectMapper mapper) {
        JsonNode root = readJson(mapper, "devdata/published-exam-set.json");
        JsonNode tsa = root.path("tsa");
        assertThat(tsa.isObject())
                .as("devdata/published-exam-set.json must declare a tsa contract block")
                .isTrue();
        DevTsaContract contract = new DevTsaContract(
                requireNonBlankText(tsa, "fullExam"),
                requireNonBlankText(tsa, "readingExam"),
                requireNonBlankText(tsa, "hoaExam"),
                requireNonBlankText(tsa, "functionBranch"),
                requireNonBlankText(tsa, "questionPrefix"));
        return contract;
    }

    static List<Long> loadSeeds() {
        try (InputStream in = new ClassPathResource("exam/tsa/generation-seeds.txt").getInputStream()) {
            String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            List<Long> seeds = text.lines()
                    .map(String::trim)
                    .filter(line -> !line.isEmpty() && !line.startsWith("#"))
                    .map(Long::parseLong)
                    .toList();
            assertThat(seeds).as("generation-seeds.txt count").hasSize(20);
            return seeds;
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot load exam/tsa/generation-seeds.txt", e);
        }
    }

    static JsonNode readJson(ObjectMapper mapper, String classpathLocation) {
        try (InputStream in = new ClassPathResource(classpathLocation).getInputStream()) {
            return mapper.readTree(in);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read " + classpathLocation, e);
        }
    }

    static List<MathPosition> loadAppendixA(ObjectMapper mapper) {
        JsonNode root = readJson(mapper, "tsa/appendix-a.json");
        List<MathPosition> result = new ArrayList<>();
        for (JsonNode pos : root.path("positions")) {
            Set<String> codes = new LinkedHashSet<>();
            pos.path("mapid").forEach(code -> codes.add(code.asText()));
            result.add(new MathPosition(
                    pos.path("position").asInt(),
                    pos.path("topic").asText(),
                    "G" + pos.path("grade").asInt(),
                    QuestionType.valueOf(pos.path("answerType").asText()),
                    pos.path("difficulty").asText(),
                    Set.copyOf(codes)));
        }
        assertThat(result).as("appendix-a.json positions").hasSize(40);
        return List.copyOf(result);
    }

    static List<ReadingPosition> loadReadingPositions(ObjectMapper mapper) {
        JsonNode root = readJson(mapper, "tsa/reading-positions.json");
        List<ReadingPosition> result = new ArrayList<>();
        for (JsonNode pos : root.path("positions")) {
            result.add(new ReadingPosition(
                    pos.path("position").asInt(),
                    pos.path("skill").asText(),
                    QuestionType.valueOf(pos.path("answerType").asText()),
                    pos.path("difficulty").asText()));
        }
        assertThat(result).as("reading-positions.json positions").hasSize(10);
        return List.copyOf(result);
    }

    static String readingSourceRootCode(ObjectMapper mapper) {
        String code = readJson(mapper, "tsa/appendix-b.json").path("readingSource").asText();
        assertThat(code).as("appendix-b.json readingSource").isNotBlank();
        return code;
    }

    static List<ScienceTopicRow> loadAppendixBForSubject(ObjectMapper mapper, String subjectCode) {
        JsonNode root = readJson(mapper, "tsa/appendix-b.json");
        List<ScienceTopicRow> rows = new ArrayList<>();
        for (JsonNode row : root.path("rows")) {
            if (!subjectCode.equals(row.path("subject").asText())) {
                continue;
            }
            Map<String, Integer> cells = new LinkedHashMap<>();
            for (String level : List.of("NB", "TH", "VD")) {
                int count = row.path(level).asInt(0);
                if (count > 0) {
                    cells.put(level, count);
                }
            }
            Set<String> codes = new LinkedHashSet<>();
            row.path("mapid").forEach(code -> codes.add(code.asText()));
            rows.add(new ScienceTopicRow(
                    subjectCode,
                    "G" + row.path("grade").asInt(),
                    row.path("topic").asText(),
                    Map.copyOf(cells),
                    Set.copyOf(codes)));
        }
        assertThat(rows).as("appendix-b.json rows for %s", subjectCode).isNotEmpty();
        return List.copyOf(rows);
    }

    static List<NumberedQuestion> readPaper(
            JdbcTemplate jdbc, ObjectMapper mapper, PaperSolverPort.GeneratedPaper paper) {
        List<UnitContext> units = new ArrayList<>();
        for (var part : paper.parts()) {
            for (var section : part.sections()) {
                for (var group : section.groups()) {
                    for (var question : group.questions()) {
                        units.add(new UnitContext(
                                part.partCode(),
                                section.sectionId(),
                                section.subjectCode(),
                                group.groupId(),
                                new Pick(question.questionId(), question.versionNo())));
                    }
                }
            }
        }
        return expandContexts(jdbc, mapper, units);
    }

    static List<NumberedQuestion> readPicks(JdbcTemplate jdbc, ObjectMapper mapper, List<Pick> picks) {
        List<UnitContext> units = picks.stream()
                .map(pick -> new UnitContext(null, null, null, null, pick))
                .toList();
        return expandContexts(jdbc, mapper, units);
    }

    static List<Pick> extractWitnessPicksForSubject(JsonNode witnessArray, String pathId, String subjectCode) {
        assertThat(witnessArray.isArray()).as("witness array").isTrue();
        for (JsonNode pathNode : witnessArray) {
            List<String> chosenIds = new ArrayList<>();
            pathNode.path("path").path("chosen").forEach(c -> chosenIds.add(c.path("optionId").asText()));
            String actualPathId = chosenIds.isEmpty() ? "default" : String.join("+", chosenIds);
            if (!pathId.equals(actualPathId)) {
                continue;
            }
            for (JsonNode subjectWitness : pathNode.path("witness")) {
                if (!subjectCode.equals(subjectWitness.path("subjectCode").asText())) {
                    continue;
                }
                List<Pick> picks = new ArrayList<>();
                for (JsonNode group : subjectWitness.path("groups")) {
                    for (JsonNode pick : group.path("picks")) {
                        picks.add(new Pick(
                                UUID.fromString(pick.path("questionId").asText()),
                                pick.path("versionNo").asInt()));
                    }
                }
                return List.copyOf(picks);
            }
        }
        throw new AssertionError("No witness found for path=" + pathId + " subject=" + subjectCode);
    }

    static int countNumericShortAnswers(List<NumberedQuestion> questions) {
        return (int) questions.stream().filter(NumberedQuestion::isNumericShortAnswer).count();
    }

    /** Verifies D-16: there exists a 1-to-1 assignment of subject units to every non-zero cell in appendix B. */
    static void assertTopicMatrixSatisfied(
            String subjectCode, List<ScienceTopicRow> rows, List<NumberedQuestion> subjectUnits) {
        assertThat(rows).as("topic rows for %s", subjectCode).isNotEmpty();
        assertThat(subjectUnits).as("subject units for %s", subjectCode).isNotEmpty();

        record DemandSlot(String topic, String gradeCode, String difficultyCode, Set<String> mapidCodes) {
        }
        List<DemandSlot> slots = new ArrayList<>();
        for (ScienceTopicRow row : rows) {
            for (var entry : row.cells().entrySet()) {
                for (int i = 0; i < entry.getValue(); i++) {
                    slots.add(new DemandSlot(row.topic(), row.gradeCode(), entry.getKey(), row.mapidCodes()));
                }
            }
        }
        assertThat(slots).as("non-zero topic demand slots for %s", subjectCode).isNotEmpty();

        int slotCount = slots.size();
        int unitCount = subjectUnits.size();
        List<List<Integer>> adj = new ArrayList<>(slotCount);
        for (DemandSlot slot : slots) {
            List<Integer> edges = new ArrayList<>();
            for (int u = 0; u < unitCount; u++) {
                NumberedQuestion q = subjectUnits.get(u);
                if (Objects.equals(slot.gradeCode(), q.effectiveGradeCode())
                        && Objects.equals(slot.difficultyCode(), q.effectiveLevelCode())
                        && q.matchesAnyKnowledgeCode(slot.mapidCodes())) {
                    edges.add(u);
                }
            }
            adj.add(edges);
        }

        int[] matchUnitToSlot = new int[unitCount];
        Arrays.fill(matchUnitToSlot, -1);
        int matched = 0;
        for (int s = 0; s < slotCount; s++) {
            boolean[] visited = new boolean[unitCount];
            if (tryAugment(s, adj, visited, matchUnitToSlot)) {
                matched++;
            }
        }
        assertThat(matched)
                .as("bipartite topic matrix assignment count for %s (slots=%d)", subjectCode, slotCount)
                .isEqualTo(slotCount);
    }

    private static boolean tryAugment(int slot, List<List<Integer>> adj, boolean[] visited, int[] matchUnitToSlot) {
        for (int unit : adj.get(slot)) {
            if (visited[unit]) {
                continue;
            }
            visited[unit] = true;
            if (matchUnitToSlot[unit] == -1 || tryAugment(matchUnitToSlot[unit], adj, visited, matchUnitToSlot)) {
                matchUnitToSlot[unit] = slot;
                return true;
            }
        }
        return false;
    }

    private static List<NumberedQuestion> expandContexts(
            JdbcTemplate jdbc, ObjectMapper mapper, List<UnitContext> contexts) {
        if (contexts.isEmpty()) {
            return List.of();
        }
        NamedParameterJdbcTemplate named = new NamedParameterJdbcTemplate(jdbc);
        Set<UUID> rootIds = new LinkedHashSet<>();
        for (UnitContext ctx : contexts) {
            rootIds.add(ctx.pick().questionId());
        }

        Map<UUID, RootMeta> rootsById = new HashMap<>();
        named.query("""
                SELECT q.id, q.type, g.code AS grade_code, l.code AS level_code, q.points
                FROM questionbank.question q
                LEFT JOIN catalog.catalog_item g ON g.id = q.grade_item_id
                LEFT JOIN catalog.catalog_item l ON l.id = q.level_item_id
                WHERE q.id IN (:ids) AND q.deleted_at IS NULL
                """, new MapSqlParameterSource("ids", List.copyOf(rootIds)), rs -> {
            UUID id = rs.getObject("id", UUID.class);
            rootsById.put(id, new RootMeta(
                    id,
                    QuestionType.valueOf(rs.getString("type")),
                    rs.getString("grade_code"),
                    rs.getString("level_code"),
                    rs.getBigDecimal("points")));
        });

        Map<UUID, List<ChildMeta>> childrenByRoot = new HashMap<>();
        named.query("""
                SELECT c.id, c.parent_id, c.position, c.type, g.code AS grade_code, l.code AS level_code, c.points
                FROM questionbank.question c
                LEFT JOIN catalog.catalog_item g ON g.id = c.grade_item_id
                LEFT JOIN catalog.catalog_item l ON l.id = c.level_item_id
                WHERE c.parent_id IN (:ids) AND c.deleted_at IS NULL
                ORDER BY c.parent_id, c.position ASC NULLS LAST, c.id ASC
                """, new MapSqlParameterSource("ids", List.copyOf(rootIds)), rs -> {
            UUID parentId = rs.getObject("parent_id", UUID.class);
            childrenByRoot.computeIfAbsent(parentId, ignored -> new ArrayList<>()).add(new ChildMeta(
                    rs.getObject("id", UUID.class),
                    rs.getObject("position", Integer.class),
                    QuestionType.valueOf(rs.getString("type")),
                    rs.getString("grade_code"),
                    rs.getString("level_code"),
                    rs.getBigDecimal("points")));
        });

        record UnitToLoad(UnitContext ctx, RootMeta root, ChildMeta child) {
            UUID unitId() {
                return child != null ? child.id() : root.id();
            }
        }

        List<UnitToLoad> expanded = new ArrayList<>();
        Set<UUID> unitIds = new LinkedHashSet<>();
        for (UnitContext ctx : contexts) {
            RootMeta root = rootsById.get(ctx.pick().questionId());
            assertThat(root).as("root question %s in DB", ctx.pick().questionId()).isNotNull();
            if (root.type() == QuestionType.QUESTION_SET) {
                List<ChildMeta> children = childrenByRoot.getOrDefault(root.id(), List.of());
                assertThat(children).as("children of QUESTION_SET %s", root.id()).isNotEmpty();
                for (ChildMeta child : children) {
                    expanded.add(new UnitToLoad(ctx, root, child));
                    unitIds.add(child.id());
                }
            } else {
                expanded.add(new UnitToLoad(ctx, root, null));
                unitIds.add(root.id());
            }
        }

        Map<Pick, JsonNode> snapshots = loadSnapshots(named, mapper, expanded.stream()
                .map(u -> new Pick(u.unitId(), u.ctx().pick().versionNo()))
                .distinct()
                .toList());
        Map<UUID, Set<UUID>> ancestorIdsByQuestion = loadAncestorIds(named, unitIds);
        Set<UUID> allAncestorIds = new LinkedHashSet<>();
        ancestorIdsByQuestion.values().forEach(allAncestorIds::addAll);
        Map<UUID, String> codeByNodeId = loadNodeCodes(named, allAncestorIds);

        List<NumberedQuestion> result = new ArrayList<>(expanded.size());
        for (int i = 0; i < expanded.size(); i++) {
            UnitToLoad entry = expanded.get(i);
            UUID unitId = entry.unitId();
            int versionNo = entry.ctx().pick().versionNo();
            JsonNode snapshot = snapshots.get(new Pick(unitId, versionNo));
            assertThat(snapshot)
                    .as("question_version snapshot for question %s v%d", unitId, versionNo)
                    .isNotNull();
            JsonNode body = snapshot.path("body");
            String rawFormat = body.path("answerFormat").asText(null);
            String answerFormat = (rawFormat == null || rawFormat.isBlank()) ? null : rawFormat;
            int optionCount = body.path("options").isArray() ? body.path("options").size() : 0;
            int statementCount = body.path("statements").isArray() ? body.path("statements").size() : 0;

            String ownGrade = entry.child() != null ? entry.child().gradeCode() : entry.root().gradeCode();
            String ownLevel = entry.child() != null ? entry.child().levelCode() : entry.root().levelCode();
            String effectiveGrade = ownGrade != null ? ownGrade : entry.root().gradeCode();
            String effectiveLevel = ownLevel != null ? ownLevel : entry.root().levelCode();
            QuestionType type = entry.child() != null ? entry.child().type() : entry.root().type();
            BigDecimal points = entry.child() != null ? entry.child().points() : entry.root().points();

            Set<UUID> ancIds = ancestorIdsByQuestion.getOrDefault(unitId, Set.of());
            Set<String> ancCodes = new LinkedHashSet<>();
            for (UUID nodeId : ancIds) {
                String code = codeByNodeId.get(nodeId);
                if (code != null) {
                    ancCodes.add(code);
                }
            }

            result.add(new NumberedQuestion(
                    i + 1,
                    entry.ctx().partCode(),
                    entry.ctx().sectionId(),
                    entry.ctx().subjectCode(),
                    entry.ctx().groupId(),
                    entry.root().id(),
                    entry.root().type(),
                    unitId,
                    versionNo,
                    entry.child() != null ? entry.child().position() : null,
                    type,
                    ownGrade,
                    ownLevel,
                    effectiveGrade,
                    effectiveLevel,
                    answerFormat,
                    optionCount,
                    statementCount,
                    points,
                    Set.copyOf(ancIds),
                    Set.copyOf(ancCodes)));
        }
        return List.copyOf(result);
    }

    private static Map<Pick, JsonNode> loadSnapshots(
            NamedParameterJdbcTemplate named, ObjectMapper mapper, List<Pick> picks) {
        if (picks.isEmpty()) {
            return Map.of();
        }
        Set<UUID> ids = new LinkedHashSet<>();
        for (Pick pick : picks) {
            ids.add(pick.questionId());
        }
        Map<Pick, JsonNode> map = new HashMap<>();
        named.query("""
                SELECT question_id, version_no, snapshot::text AS snapshot
                FROM questionbank.question_version
                WHERE question_id IN (:ids)
                """, new MapSqlParameterSource("ids", List.copyOf(ids)), rs -> {
            UUID qid = rs.getObject("question_id", UUID.class);
            int ver = rs.getInt("version_no");
            try {
                map.put(new Pick(qid, ver), mapper.readTree(rs.getString("snapshot")));
            } catch (IOException e) {
                throw new UncheckedIOException("Invalid snapshot JSON for " + qid + " v" + ver, e);
            }
        });
        return map;
    }

    private static Map<UUID, Set<UUID>> loadAncestorIds(NamedParameterJdbcTemplate named, Set<UUID> questionIds) {
        if (questionIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, Set<UUID>> map = new HashMap<>();
        named.query("""
                SELECT qk.question_id, ci.id AS node_id, ci.path
                FROM questionbank.question_knowledge qk
                JOIN catalog.catalog_item ci ON ci.id = qk.knowledge_item_id
                WHERE qk.question_id IN (:ids)
                """, new MapSqlParameterSource("ids", List.copyOf(questionIds)), rs -> {
            UUID qid = rs.getObject("question_id", UUID.class);
            Set<UUID> set = map.computeIfAbsent(qid, ignored -> new LinkedHashSet<>());
            set.add(rs.getObject("node_id", UUID.class));
            String path = rs.getString("path");
            if (path != null) {
                for (String segment : path.split("/")) {
                    if (!segment.isBlank()) {
                        set.add(UUID.fromString(segment));
                    }
                }
            }
        });
        return map;
    }

    private static Map<UUID, String> loadNodeCodes(NamedParameterJdbcTemplate named, Set<UUID> nodeIds) {
        if (nodeIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, String> codes = new HashMap<>();
        named.query("""
                SELECT id, code
                FROM catalog.catalog_item
                WHERE id IN (:ids)
                """, new MapSqlParameterSource("ids", List.copyOf(nodeIds)), rs -> {
            codes.put(rs.getObject("id", UUID.class), rs.getString("code"));
        });
        return codes;
    }

    static UUID lookupKnowledgeId(JdbcTemplate jdbc, String code) {
        List<UUID> ids = jdbc.queryForList(
                "SELECT id FROM catalog.catalog_item WHERE group_id = ? AND code = ?",
                UUID.class, TsaSourceFixture.KNOWLEDGE_GROUP, code);
        assertThat(ids).as("KNOWLEDGE node %s must exist", code).hasSize(1);
        return ids.getFirst();
    }

    static UUID lookupExamId(JdbcTemplate jdbc, String code) {
        List<UUID> ids = jdbc.queryForList(
                "SELECT id FROM exam.exam WHERE code = ?",
                UUID.class, code);
        assertThat(ids).as("exam %s must exist", code).hasSize(1);
        return ids.getFirst();
    }

    static String lookupKnowledgePath(JdbcTemplate jdbc, UUID id) {
        return jdbc.queryForObject(
                "SELECT path FROM catalog.catalog_item WHERE id = ?",
                String.class, id);
    }

    static JsonNode readVersionConfig(JdbcTemplate jdbc, ObjectMapper mapper, UUID examId, int versionNo) {
        String raw = jdbc.queryForObject(
                "SELECT config::text FROM exam.exam_version WHERE exam_id = ? AND version_no = ?",
                String.class, examId, versionNo);
        try {
            return mapper.readTree(raw);
        } catch (IOException e) {
            throw new UncheckedIOException("Invalid exam_version.config JSON", e);
        }
    }

    static UUID createExamViaApi(
            MockMvc mockMvc,
            ObjectMapper mapper,
            RequestPostProcessor auth,
            String scope,
            String partCode,
            String subjectCode,
            String codePrefix,
            Integer durationMinutes,
            BigDecimal maxScore,
            Collection<String> idempotencyKeys) throws Exception {
        String key = UUID.randomUUID().toString();
        if (idempotencyKeys != null) {
            idempotencyKeys.add(key);
        }
        String code = codePrefix + "-" + UUID.randomUUID().toString().substring(0, 8);
        ObjectNode body = mapper.createObjectNode()
                .put("kind", "TSA")
                .put("scope", scope)
                .put("code", code)
                .put("name", "IT " + code);
        if (partCode != null) {
            body.put("partCode", partCode);
        }
        if (subjectCode != null) {
            body.put("subjectCode", subjectCode);
        }
        if (durationMinutes != null) {
            body.put("durationMinutes", durationMinutes);
        }
        if (maxScore != null) {
            body.put("maxScore", maxScore);
        }
        String raw = mockMvc.perform(post("/api/v1/admin/exams")
                        .with(auth)
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body.toString()))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return UUID.fromString(mapper.readTree(raw).path("id").asText());
    }

    static JsonNode getStructure(
            MockMvc mockMvc, ObjectMapper mapper, RequestPostProcessor auth, UUID examId) throws Exception {
        String raw = mockMvc.perform(get("/api/v1/admin/exams/{id}/structure", examId).with(auth))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return mapper.readTree(raw);
    }

    static ResultActions publish(
            MockMvc mockMvc,
            ObjectMapper mapper,
            RequestPostProcessor auth,
            JdbcTemplate jdbc,
            UUID examId,
            Collection<String> idempotencyKeys,
            String... pathIds) throws Exception {
        String key = UUID.randomUUID().toString();
        if (idempotencyKeys != null) {
            idempotencyKeys.add(key);
        }
        long revision = jdbc.queryForObject("SELECT revision FROM exam.exam WHERE id = ?", Long.class, examId);
        ObjectNode body = mapper.createObjectNode().put("expectedRevision", revision);
        ArrayNode paths = body.putArray("pathIds");
        if (pathIds == null || pathIds.length == 0) {
            paths.add("default");
        } else {
            for (String pathId : pathIds) {
                paths.add(pathId);
            }
        }
        return mockMvc.perform(post("/api/v1/admin/exams/{id}/publish", examId)
                .with(auth)
                .header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body.toString()));
    }

    static void deleteExam(JdbcTemplate jdbc, UUID examId) {
        if (examId == null) {
            return;
        }
        jdbc.update("DELETE FROM commerce.storefront_product WHERE exam_id = ?", examId);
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

    static void deleteQuestions(JdbcTemplate jdbc, Collection<UUID> rootIds) {
        if (rootIds == null || rootIds.isEmpty()) {
            return;
        }
        var named = new NamedParameterJdbcTemplate(jdbc);
        List<UUID> roots = List.copyOf(rootIds);
        List<UUID> childIds = named.queryForList(
                "SELECT id FROM questionbank.question WHERE parent_id IN (:ids)",
                new MapSqlParameterSource("ids", roots), UUID.class);
        Set<UUID> allIds = new LinkedHashSet<>(childIds);
        allIds.addAll(roots);
        var allParams = new MapSqlParameterSource("ids", List.copyOf(allIds));
        named.update("DELETE FROM questionbank.question_usage_ledger WHERE question_id IN (:ids)", allParams);
        named.update("DELETE FROM questionbank.question_knowledge WHERE question_id IN (:ids)", allParams);
        named.update("DELETE FROM questionbank.question_version WHERE question_id IN (:ids)", allParams);
        if (!childIds.isEmpty()) {
            named.update("DELETE FROM questionbank.question WHERE id IN (:ids)",
                    new MapSqlParameterSource("ids", childIds));
        }
        named.update("DELETE FROM questionbank.question WHERE id IN (:ids)",
                new MapSqlParameterSource("ids", roots));
    }

    static void deleteKnowledgeNodes(JdbcTemplate jdbc, Collection<UUID> nodeIds) {
        if (nodeIds == null || nodeIds.isEmpty()) {
            return;
        }
        var named = new NamedParameterJdbcTemplate(jdbc);
        List<UUID> ordered = named.queryForList(
                "SELECT id FROM catalog.catalog_item WHERE id IN (:ids) ORDER BY depth DESC",
                new MapSqlParameterSource("ids", List.copyOf(nodeIds)), UUID.class);
        for (UUID id : ordered) {
            jdbc.update("DELETE FROM catalog.catalog_item WHERE id = ?", id);
        }
    }

    static void deleteIdempotencyKeys(JdbcTemplate jdbc, Collection<String> keys) {
        if (keys == null || keys.isEmpty()) {
            return;
        }
        var named = new NamedParameterJdbcTemplate(jdbc);
        named.update("DELETE FROM shared.idempotency_key WHERE key IN (:keys)",
                new MapSqlParameterSource("keys", List.copyOf(keys)));
    }

    static void bumpSourceRevision(JdbcTemplate jdbc, String subjectCode) {
        UUID subjectId = jdbc.queryForObject(
                "SELECT id FROM catalog.catalog_item WHERE group_id = ? AND code = ?",
                UUID.class, TsaSourceFixture.SUBJECT_GROUP, subjectCode);
        jdbc.update("""
                INSERT INTO questionbank.question_source_revision (subject_item_id, revision)
                VALUES (?, 1)
                ON CONFLICT (subject_item_id)
                DO UPDATE SET revision = questionbank.question_source_revision.revision + 1
                """, subjectId);
    }

    private static String requireNonBlankText(JsonNode node, String field) {
        String value = node.path(field).asText("");
        assertThat(value).as("tsa.%s in published-exam-set.json", field).isNotBlank();
        return value;
    }

    private record UnitContext(String partCode, String sectionId, String subjectCode, String groupId, Pick pick) {
    }

    private record RootMeta(UUID id, QuestionType type, String gradeCode, String levelCode, BigDecimal points) {
    }

    private record ChildMeta(
            UUID id, Integer position, QuestionType type, String gradeCode, String levelCode, BigDecimal points) {
    }
}
