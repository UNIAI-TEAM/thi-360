package vn.unicom.thi360.exam.tsa;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import vn.unicom.thi360.questionbank.spi.AnswerFormat;
import vn.unicom.thi360.questionbank.spi.QuestionType;

public final class TsaSourceFixture {
    public static final UUID EXAM_GROUP = UUID.fromString("00000000-0000-7000-8100-000000000001");
    public static final UUID SUBJECT_GROUP = UUID.fromString("00000000-0000-7000-8100-000000000002");
    public static final UUID GRADE_GROUP = UUID.fromString("00000000-0000-7000-8100-000000000003");
    public static final UUID LEVEL_GROUP = UUID.fromString("00000000-0000-7000-8100-000000000004");
    public static final UUID KNOWLEDGE_GROUP = UUID.fromString("00000000-0000-7000-8100-000000000009");

    private static final BigDecimal DEFAULT_POINTS = BigDecimal.ONE;

    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate namedJdbc;
    private final ObjectMapper mapper;
    private final String suffix;
    private final AtomicInteger sequence = new AtomicInteger();
    private final Map<String, UUID> kindCache = new HashMap<>();
    private final Map<String, UUID> subjectCache = new HashMap<>();
    private final Map<String, UUID> gradeCache = new HashMap<>();
    private final Map<String, UUID> levelCache = new HashMap<>();

    public record InsertedQuestion(UUID id, String code) {}

    public record InsertedSet(UUID id, String code, List<UUID> childIds) {}

    public record FullTsaSource(
            Map<String, UUID> knowledgeByCode,
            List<UUID> mathRootIds,
            List<UUID> readingRootIds,
            Map<String, List<UUID>> scienceRootIds) {}

    public TsaSourceFixture(JdbcTemplate jdbc, ObjectMapper mapper, String suffix) {
        if (suffix == null || suffix.isBlank()) {
            throw new IllegalArgumentException("suffix must not be blank");
        }
        this.jdbc = jdbc;
        this.namedJdbc = new NamedParameterJdbcTemplate(jdbc);
        this.mapper = mapper;
        this.suffix = suffix.trim();
    }

    public UUID kindId(String code) {
        return lookupCached(kindCache, EXAM_GROUP, code);
    }

    public UUID subjectId(String code) {
        return lookupCached(subjectCache, SUBJECT_GROUP, code);
    }

    public UUID gradeId(String code) {
        return code == null ? null : lookupCached(gradeCache, GRADE_GROUP, code);
    }

    public UUID levelId(String code) {
        return code == null ? null : lookupCached(levelCache, LEVEL_GROUP, code);
    }

    public UUID knowledgeRoot(String baseCode, String nameVi) {
        UUID id = UUID.randomUUID();
        String code = suffixedCode(baseCode);
        jdbc.update("""
                INSERT INTO catalog.catalog_item (
                    id, group_id, code, code_normalized, value, name_vi, name_en,
                    display_order, status, is_system, parent_id, depth, path
                )
                VALUES (
                    ?, ?, ?, ?,
                    (SELECT COALESCE(MAX(value), 0) + 1 FROM catalog.catalog_item WHERE group_id = ?),
                    ?, ?, 0, 1, false, NULL, 1, ?
                )
                """,
                id, KNOWLEDGE_GROUP, code, code.toLowerCase(Locale.ROOT), KNOWLEDGE_GROUP,
                nameVi, nameVi, "/" + id + "/");
        return id;
    }

    public UUID knowledgeChild(UUID parentId, String baseCode, String nameVi) {
        var parent = jdbc.queryForMap(
                "SELECT depth, path FROM catalog.catalog_item WHERE id = ? AND group_id = ?",
                parentId, KNOWLEDGE_GROUP);
        int depth = ((Number) parent.get("depth")).intValue() + 1;
        String parentPath = (String) parent.get("path");
        UUID id = UUID.randomUUID();
        String code = suffixedCode(baseCode);
        jdbc.update("""
                INSERT INTO catalog.catalog_item (
                    id, group_id, code, code_normalized, value, name_vi, name_en,
                    display_order, status, is_system, parent_id, depth, path
                )
                VALUES (
                    ?, ?, ?, ?,
                    (SELECT COALESCE(MAX(value), 0) + 1 FROM catalog.catalog_item WHERE group_id = ?),
                    ?, ?, 0, 1, false, ?, ?, ?
                )
                """,
                id, KNOWLEDGE_GROUP, code, code.toLowerCase(Locale.ROOT), KNOWLEDGE_GROUP,
                nameVi, nameVi, parentId, depth, parentPath + id + "/");
        return id;
    }

    public SingleBuilder single(String subjectCode) {
        return new SingleBuilder(subjectCode);
    }

    public SetBuilder set(String subjectCode) {
        return new SetBuilder(subjectCode);
    }

    public InsertedQuestion insertTwoPointStandaloneTrueFalse(String subjectCode, List<UUID> knowledgeIds) {
        JsonNode template = readJson("attempt/tsa-grading/two-point-items.json").path("standaloneTrueFalse");
        return single(subjectCode)
                .type(QuestionType.TRUE_FALSE)
                .points(template.path("points").decimalValue())
                .knowledge(knowledgeIds)
                .customSnapshot(template.deepCopy())
                .insert();
    }

    public InsertedQuestion insertTwoPointStandaloneMatching(String subjectCode, List<UUID> knowledgeIds) {
        JsonNode template = readJson("attempt/tsa-grading/two-point-items.json").path("standaloneMatching");
        return single(subjectCode)
                .type(QuestionType.MATCHING)
                .points(template.path("points").decimalValue())
                .knowledge(knowledgeIds)
                .customSnapshot(template.deepCopy())
                .insert();
    }

    public InsertedSet insertTwoPointQuestionSet(String subjectCode, List<UUID> knowledgeIds) {
        JsonNode rootTemplate = readJson("attempt/tsa-grading/two-point-items.json").path("questionSet");
        SetBuilder builder = set(subjectCode)
                .points(rootTemplate.path("points").decimalValue())
                .passage(rootTemplate.path("body").path("passage").asText())
                .knowledge(knowledgeIds);
        for (JsonNode child : rootTemplate.path("body").path("children")) {
            ObjectNode childSnapshot = mapper.createObjectNode();
            childSnapshot.put("content", child.path("content").asText("<p>Child</p>"));
            childSnapshot.set("points", child.path("points"));
            childSnapshot.set("body", child.path("body").deepCopy());
            builder.addChild(c -> c
                    .type(QuestionType.valueOf(child.path("type").asText()))
                    .points(child.path("points").decimalValue())
                    .knowledge(knowledgeIds)
                    .customSnapshot(childSnapshot));
        }
        return builder.insert();
    }

    public FullTsaSource seedFullTsaSource(int copies) {
        return seedFullTsaSource(Math.max(5, copies), Math.max(6, copies), Math.max(2, (copies + 2) / 3));
    }

    public FullTsaSource seedFullTsaSource(int mathCopiesPerPosition, int readingSets, int scienceBundleCopies) {
        Map<String, UUID> knowledgeByCode = new LinkedHashMap<>();
        List<UUID> mathRootIds = seedMathAppendixA(knowledgeByCode, mathCopiesPerPosition);
        List<UUID> readingRootIds = seedReadingPositions(knowledgeByCode, readingSets);
        Map<String, List<UUID>> scienceRootIds = seedScienceAppendixB(knowledgeByCode, scienceBundleCopies);
        return new FullTsaSource(Map.copyOf(knowledgeByCode), List.copyOf(mathRootIds),
                List.copyOf(readingRootIds), Map.copyOf(scienceRootIds));
    }

    public List<UUID> cloneQuestions(Collection<UUID> sourceRootIds, int copies) {
        if (sourceRootIds == null || sourceRootIds.isEmpty() || copies < 1) {
            return List.of();
        }
        List<UUID> sourceIds = List.copyOf(sourceRootIds);
        String tempTag = UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        String rootsTable = "tsa_clone_roots_" + tempTag;
        String kidsTable = "tsa_clone_kids_" + tempTag;
        var baseParams = new MapSqlParameterSource("ids", sourceIds)
                .addValue("copies", copies)
                .addValue("codePrefix", "TSA-" + suffix + "-C-");

        List<UUID> affectedSubjects = namedJdbc.queryForList(
                "SELECT DISTINCT subject_item_id FROM questionbank.question WHERE id IN (:ids) AND subject_item_id IS NOT NULL",
                baseParams, UUID.class);

        namedJdbc.update("CREATE TEMP TABLE " + rootsTable + " AS "
                + "SELECT q.id AS old_id, gen_random_uuid() AS new_id "
                + "FROM questionbank.question q CROSS JOIN generate_series(1, :copies) g "
                + "WHERE q.id IN (:ids)", baseParams);
        jdbc.execute("CREATE TEMP TABLE " + kidsTable + " AS "
                + "SELECT r.new_id AS root_new, c.id AS old_id, gen_random_uuid() AS new_id "
                + "FROM " + rootsTable + " r JOIN questionbank.question c ON c.parent_id = r.old_id");

        String copyRow = "INSERT INTO questionbank.question SELECT (jsonb_populate_record(NULL::questionbank.question, "
                + "to_jsonb(q) || jsonb_build_object('id', m.new_id, 'code', CAST(:codePrefix AS text) || CAST(m.new_id AS text), "
                + "'source_code', null::text, 'source_code_normalized', null::text%s))).* "
                + "FROM questionbank.question q JOIN %s m ON m.old_id = q.id";
        namedJdbc.update(String.format(copyRow, "", rootsTable), baseParams);
        namedJdbc.update(String.format(copyRow, ", 'parent_id', m.root_new", kidsTable), baseParams);

        String both = "(SELECT old_id, new_id FROM " + rootsTable + " UNION ALL SELECT old_id, new_id FROM " + kidsTable + ")";
        jdbc.execute("INSERT INTO questionbank.question_version(question_id, version_no, snapshot, saved_by, saved_at, ready_at) "
                + "SELECT m.new_id, v.version_no, v.snapshot, v.saved_by, v.saved_at, v.ready_at "
                + "FROM questionbank.question_version v JOIN " + both + " m ON m.old_id = v.question_id");

        Integer kidCount = jdbc.queryForObject("SELECT COUNT(*) FROM " + kidsTable, Integer.class);
        if (kidCount != null && kidCount > 0) {
            jdbc.execute("DO $$ DECLARE k record; BEGIN FOR k IN SELECT * FROM " + kidsTable + " LOOP "
                    + "UPDATE questionbank.question_version SET snapshot = replace(snapshot::text, k.old_id::text, k.new_id::text)::jsonb "
                    + "WHERE question_id = k.root_new; END LOOP; END $$");
        }

        jdbc.execute("INSERT INTO questionbank.question_knowledge(question_id, knowledge_item_id, is_primary) "
                + "SELECT m.new_id, k.knowledge_item_id, k.is_primary FROM questionbank.question_knowledge k "
                + "JOIN " + both + " m ON m.old_id = k.question_id");
        jdbc.execute("INSERT INTO questionbank.question_tag(question_id, tag_item_id) "
                + "SELECT m.new_id, t.tag_item_id FROM questionbank.question_tag t "
                + "JOIN " + both + " m ON m.old_id = t.question_id");

        List<UUID> cloned = jdbc.queryForList("SELECT new_id FROM " + rootsTable, UUID.class);
        jdbc.execute("DROP TABLE " + rootsTable);
        jdbc.execute("DROP TABLE " + kidsTable);

        for (UUID subjectId : affectedSubjects) {
            bumpSourceRevision(subjectId);
        }
        return cloned;
    }

    public int insertPublishedVersionFromWorkingCopy(UUID examId, int versionNo, String... pathIds) {
        var examRow = jdbc.queryForMap("""
                SELECT code, name, kind_item_id, scope, part_code, template_code,
                       structure_year, matrix_year, years_confirmed, timing,
                       duration_minutes, max_score, reference_max, practice_scoring, build_mode
                FROM exam.exam WHERE id = ?
                """, examId);
        var structureRow = jdbc.queryForMap(
                "SELECT parts::text AS parts, exam_quotas::text AS exam_quotas FROM exam.exam_structure WHERE exam_id = ?",
                examId);

        ObjectNode config = mapper.createObjectNode();
        config.put("code", (String) examRow.get("code"));
        config.put("name", (String) examRow.get("name"));
        config.put("scope", (String) examRow.get("scope"));
        config.put("timing", (String) examRow.get("timing"));
        config.put("practiceScoring", (String) examRow.get("practice_scoring"));
        config.put("yearsConfirmed", Boolean.TRUE.equals(examRow.get("years_confirmed")));
        // ExamPreviewStore đọc kindItemId từ config JSON để nạp structure_rules của kỳ thi cho phiên bản công bố.
        putUuid(config, "kindItemId", (UUID) examRow.get("kind_item_id"));
        putText(config, "partCode", (String) examRow.get("part_code"));
        putText(config, "templateCode", (String) examRow.get("template_code"));
        putText(config, "buildMode", (String) examRow.get("build_mode"));
        putInt(config, "structureYear", (Integer) examRow.get("structure_year"));
        putInt(config, "matrixYear", (Integer) examRow.get("matrix_year"));
        putInt(config, "durationMinutes", (Integer) examRow.get("duration_minutes"));
        putDecimal(config, "maxScore", (BigDecimal) examRow.get("max_score"));
        putDecimal(config, "referenceMax", (BigDecimal) examRow.get("reference_max"));

        String examQuotasRaw = (String) structureRow.get("exam_quotas");
        if (examQuotasRaw != null) {
            try {
                config.set("examQuotas", mapper.readTree(examQuotasRaw));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        String[] effectivePaths = pathIds == null || pathIds.length == 0 ? new String[] {"default"} : pathIds;
        String joinedPaths = String.join(",", effectivePaths);
        String partsJson = (String) structureRow.get("parts");
        jdbc.update("""
                INSERT INTO exam.exam_version (
                    id, exam_id, version_no, config, parts,
                    published_path_ids, serving_path_ids, check_run_id,
                    state, status, published_at, published_by
                )
                VALUES (
                    ?, ?, ?, ?::jsonb, ?::jsonb,
                    string_to_array(?, ','), string_to_array(?, ','), ?,
                    'SERVING', 'PUBLISHED', now(), ?
                )
                """,
                UUID.randomUUID(), examId, versionNo, config.toString(), partsJson,
                joinedPaths, joinedPaths, UUID.randomUUID(), UUID.randomUUID());
        return versionNo;
    }

    public void retireQuestions(Collection<UUID> rootIds) {
        if (rootIds == null || rootIds.isEmpty()) {
            return;
        }
        var params = new MapSqlParameterSource("ids", List.copyOf(rootIds));
        List<UUID> subjects = namedJdbc.queryForList(
                "SELECT DISTINCT subject_item_id FROM questionbank.question WHERE id IN (:ids) AND subject_item_id IS NOT NULL",
                params, UUID.class);
        namedJdbc.update("UPDATE questionbank.question SET status = 'RETIRED' WHERE id IN (:ids)", params);
        subjects.forEach(this::bumpSourceRevision);
    }

    public void updateQuestionLevelAndReady(UUID questionId, String levelCode) {
        jdbc.update("UPDATE questionbank.question SET level_item_id = ?, status = 'READY' WHERE id = ?",
                levelId(levelCode), questionId);
        List<UUID> subjects = jdbc.queryForList("""
                SELECT DISTINCT COALESCE(root.subject_item_id, q.subject_item_id)
                FROM questionbank.question q
                LEFT JOIN questionbank.question root ON root.id = q.parent_id
                WHERE q.id = ?
                """, UUID.class, questionId);
        subjects.stream().filter(java.util.Objects::nonNull).forEach(this::bumpSourceRevision);
    }

    public void addKnowledge(UUID questionId, UUID nodeId, boolean primary) {
        jdbc.update("""
                INSERT INTO questionbank.question_knowledge (question_id, knowledge_item_id, is_primary)
                VALUES (?, ?, ?) ON CONFLICT DO NOTHING
                """, questionId, nodeId, primary);
        List<UUID> subjects = jdbc.queryForList("""
                SELECT DISTINCT COALESCE(root.subject_item_id, q.subject_item_id)
                FROM questionbank.question q
                LEFT JOIN questionbank.question root ON root.id = q.parent_id
                WHERE q.id = ?
                """, UUID.class, questionId);
        subjects.stream().filter(java.util.Objects::nonNull).forEach(this::bumpSourceRevision);
    }

    private List<UUID> seedMathAppendixA(Map<String, UUID> knowledgeByCode, int copiesPerPosition) {
        JsonNode appendixA = readJson("tsa/appendix-a.json");
        List<UUID> inserted = new ArrayList<>();
        for (JsonNode pos : appendixA.path("positions")) {
            List<UUID> nodeIds = new ArrayList<>();
            for (JsonNode codeNode : pos.path("mapid")) {
                String code = codeNode.asText();
                nodeIds.add(knowledgeByCode.computeIfAbsent(code,
                        k -> knowledgeRoot(k, pos.path("topic").asText(k))));
            }
            QuestionType type = QuestionType.valueOf(pos.path("answerType").asText());
            String grade = "G" + pos.path("grade").asInt();
            String level = pos.path("difficulty").asText();
            for (int copy = 0; copy < copiesPerPosition; copy++) {
                SingleBuilder b = single("TOAN")
                        .type(type)
                        .grade(grade)
                        .level(level)
                        .knowledge(nodeIds.getFirst());
                configureValidTsaShape(b, type, copy);
                inserted.add(b.insert().id());
            }
        }
        return inserted;
    }

    private List<UUID> seedReadingPositions(Map<String, UUID> knowledgeByCode, int setCount) {
        JsonNode appendixB = readJson("tsa/appendix-b.json");
        JsonNode positions = readJson("tsa/reading-positions.json").path("positions");

        String rootCode = appendixB.path("readingSource").asText();
        UUID rootNode = knowledgeByCode.computeIfAbsent(rootCode, k -> knowledgeRoot(k, "ĐGTD Bách Khoa"));
        List<UUID> childNodes = new ArrayList<>();
        for (JsonNode childNode : appendixB.path("readingSourceChildren")) {
            String childCode = childNode.path("code").asText();
            String childName = childNode.path("name").asText(childCode);
            UUID id = knowledgeByCode.computeIfAbsent(childCode, k -> knowledgeChild(rootNode, k, childName));
            childNodes.add(id);
        }

        List<UUID> inserted = new ArrayList<>();
        for (int i = 0; i < setCount; i++) {
            UUID sourceNode = childNodes.get(i % childNodes.size());
            SetBuilder set = set("VAN").knowledge(sourceNode);
            for (JsonNode pos : positions) {
                QuestionType type = QuestionType.valueOf(pos.path("answerType").asText());
                String level = pos.path("difficulty").asText();
                int statementCount = (i % 2 == 0) ? 4 : 3;
                set.addChild(c -> {
                    c.type(type).level(level).knowledge(sourceNode);
                    if (type == QuestionType.SINGLE_CHOICE) {
                        c.options(4);
                    } else if (type == QuestionType.TRUE_FALSE) {
                        c.statements(statementCount);
                    } else if (type == QuestionType.MATCHING) {
                        c.matching(3, 3);
                    }
                });
            }
            inserted.add(set.insert().id());
        }
        return inserted;
    }

    private Map<String, List<UUID>> seedScienceAppendixB(Map<String, UUID> knowledgeByCode, int bundleCopies) {
        JsonNode rows = readJson("tsa/appendix-b.json").path("rows");
        Map<String, List<ScienceCellSpec>> cellsBySubject = new LinkedHashMap<>();
        for (String subject : List.of("LY", "HOA", "SINH")) {
            cellsBySubject.put(subject, new ArrayList<>());
        }

        for (JsonNode row : rows) {
            String subject = row.path("subject").asText();
            List<ScienceCellSpec> cells = cellsBySubject.get(subject);
            if (cells == null) {
                continue;
            }
            String grade = "G" + row.path("grade").asInt();
            String topic = row.path("topic").asText();
            List<UUID> mapids = new ArrayList<>();
            for (JsonNode codeNode : row.path("mapid")) {
                String code = codeNode.asText();
                mapids.add(knowledgeByCode.computeIfAbsent(code, k -> knowledgeRoot(k, topic)));
            }
            UUID primaryNode = mapids.getFirst();
            for (String level : List.of("NB", "TH", "VD")) {
                int count = row.path(level).asInt(0);
                for (int k = 0; k < count; k++) {
                    cells.add(new ScienceCellSpec(grade, level, primaryNode));
                }
            }
        }

        Map<String, List<UUID>> result = new LinkedHashMap<>();
        result.put("LY", seedScienceSubject("LY", cellsBySubject.get("LY"), new int[] {5, 5, 4}, bundleCopies));
        result.put("HOA", seedScienceSubject("HOA", cellsBySubject.get("HOA"), new int[] {4, 4, 5}, bundleCopies));
        result.put("SINH", seedScienceSubject("SINH", cellsBySubject.get("SINH"), new int[] {4, 4, 5}, bundleCopies));
        return result;
    }

    private List<UUID> seedScienceSubject(String subjectCode, List<ScienceCellSpec> cells, int[] setSizes,
            int bundleCopies) {
        List<UUID> ids = new ArrayList<>();
        AnswerFormat[] numericFormats = {AnswerFormat.DECIMAL, AnswerFormat.INTEGER, AnswerFormat.FRACTION};
        QuestionType[] nonShortTypes = {QuestionType.SINGLE_CHOICE, QuestionType.TRUE_FALSE, QuestionType.MATCHING};

        for (int copy = 0; copy < bundleCopies; copy++) {
            int offset = 0;
            for (int s = 0; s < setSizes.length; s++) {
                int size = setSizes[s];
                SetBuilder set = set(subjectCode);
                for (int pos = 0; pos < size; pos++) {
                    ScienceCellSpec cell = cells.get(offset + pos);
                    int idx = pos;
                    int bundleIdx = copy;
                    int setIdx = s;
                    set.addChild(c -> {
                        c.grade(cell.grade()).level(cell.level()).knowledge(cell.nodeId());
                        if (idx == 0) {
                            c.type(QuestionType.SHORT_ANSWER)
                                    .answerFormat(numericFormats[(setIdx + bundleIdx) % numericFormats.length]);
                        } else {
                            QuestionType type = nonShortTypes[(idx - 1 + setIdx) % nonShortTypes.length];
                            c.type(type);
                            if (type == QuestionType.SINGLE_CHOICE) {
                                c.options(4);
                            } else if (type == QuestionType.TRUE_FALSE) {
                                c.statements((idx + bundleIdx) % 2 == 0 ? 4 : 3);
                            } else {
                                c.matching(3, 3);
                            }
                        }
                    });
                }
                ids.add(set.insert().id());
                offset += size;
            }
        }
        return ids;
    }

    private record ScienceCellSpec(String grade, String level, UUID nodeId) {}

    private static void configureValidTsaShape(SingleBuilder builder, QuestionType type, int variant) {
        switch (type) {
            case SINGLE_CHOICE -> builder.options(4);
            case TRUE_FALSE -> builder.statements(variant % 2 == 0 ? 4 : 3);
            case SHORT_ANSWER -> builder.answerFormat(AnswerFormat.DECIMAL);
            case MATCHING -> builder.matching(3, 3);
            default -> { }
        }
    }

    private UUID lookupCached(Map<String, UUID> cache, UUID groupId, String code) {
        String key = code.toLowerCase(Locale.ROOT);
        UUID cached = cache.get(key);
        if (cached != null) {
            return cached;
        }
        UUID id = jdbc.queryForObject(
                "SELECT id FROM catalog.catalog_item WHERE group_id = ? AND code_normalized = ?",
                UUID.class, groupId, key);
        cache.put(key, id);
        return id;
    }

    private String suffixedCode(String baseCode) {
        return baseCode + "_" + suffix;
    }

    private String nextQuestionCode() {
        return "TSA-" + suffix + "-" + sequence.incrementAndGet();
    }

    private void bumpSourceRevision(UUID subjectItemId) {
        if (subjectItemId == null) {
            return;
        }
        jdbc.update("""
                INSERT INTO questionbank.question_source_revision (subject_item_id, revision)
                VALUES (?, 1)
                ON CONFLICT (subject_item_id)
                DO UPDATE SET revision = questionbank.question_source_revision.revision + 1
                """, subjectItemId);
    }

    private void insertKnowledgeLinks(UUID questionId, List<UUID> knowledgeIds) {
        if (knowledgeIds == null || knowledgeIds.isEmpty()) {
            return;
        }
        Set<UUID> unique = new LinkedHashSet<>(knowledgeIds);
        boolean primary = true;
        for (UUID nodeId : unique) {
            jdbc.update(
                    "INSERT INTO questionbank.question_knowledge (question_id, knowledge_item_id, is_primary) VALUES (?, ?, ?)",
                    questionId, nodeId, primary);
            primary = false;
        }
    }

    private ObjectNode buildSnapshot(QuestionType type, String content, BigDecimal points, int options, int statements,
            int leftCount, int rightCount, AnswerFormat answerFormat) {
        ObjectNode snapshot = mapper.createObjectNode();
        snapshot.put("content", content);
        snapshot.put("points", points);
        snapshot.set("body", buildBody(type, options, statements, leftCount, rightCount, answerFormat, points));
        return snapshot;
    }

    private ObjectNode buildBody(QuestionType type, int options, int statements, int leftCount, int rightCount,
            AnswerFormat answerFormat, BigDecimal points) {
        ObjectNode body = mapper.createObjectNode();
        body.put("type", type.name());
        switch (type) {
            case SINGLE_CHOICE -> {
                ArrayNode arr = body.putArray("options");
                for (int i = 0; i < options; i++) {
                    ObjectNode opt = arr.addObject();
                    opt.put("id", "o" + (i + 1));
                    opt.put("content", "<p>PA " + (i + 1) + "</p>");
                    opt.put("correct", i == 0);
                }
            }
            case MULTIPLE_CHOICE -> {
                body.put("scoringRule", "ALL_OR_NOTHING");
                ArrayNode arr = body.putArray("options");
                int count = Math.max(2, options);
                for (int i = 0; i < count; i++) {
                    ObjectNode opt = arr.addObject();
                    opt.put("id", "o" + (i + 1));
                    opt.put("content", "<p>PA " + (i + 1) + "</p>");
                    opt.put("correct", i < 2);
                }
            }
            case TRUE_FALSE -> {
                body.put("scoringMethod", "COUNT_TABLE");
                ArrayNode table = body.putArray("scoreTable");
                for (int i = 0; i < statements; i++) {
                    table.add(i + 1 == statements ? points : BigDecimal.ZERO);
                }
                ArrayNode arr = body.putArray("statements");
                for (int i = 0; i < statements; i++) {
                    ObjectNode st = arr.addObject();
                    st.put("id", "s" + (i + 1));
                    st.put("content", "<p>MĐ " + (i + 1) + "</p>");
                    st.put("answer", i % 2 == 0);
                }
            }
            case SHORT_ANSWER -> {
                ArrayNode answers = body.putArray("answers");
                answers.add(defaultShortAnswer(answerFormat));
                body.put("inputHint", "<p>Nhập đáp án</p>");
                if (answerFormat != null) {
                    body.put("answerFormat", answerFormat.name());
                }
            }
            case MATCHING -> {
                body.put("reuseRight", false);
                ArrayNode left = body.putArray("left");
                for (int i = 0; i < leftCount; i++) {
                    left.addObject().put("id", "l" + (i + 1)).put("content", "<p>L" + (i + 1) + "</p>");
                }
                ArrayNode right = body.putArray("right");
                for (int i = 0; i < rightCount; i++) {
                    right.addObject().put("id", "r" + (i + 1)).put("content", "<p>R" + (i + 1) + "</p>");
                }
                ArrayNode pairs = body.putArray("pairs");
                if (leftCount > 0 && rightCount > 0) {
                    BigDecimal each = points.divide(BigDecimal.valueOf(leftCount), 4, RoundingMode.DOWN);
                    BigDecimal assigned = BigDecimal.ZERO;
                    for (int i = 0; i < leftCount; i++) {
                        BigDecimal pairPoints = (i + 1 == leftCount) ? points.subtract(assigned) : each;
                        assigned = assigned.add(pairPoints);
                        pairs.addObject()
                                .put("leftId", "l" + (i + 1))
                                .put("rightId", "r" + ((i % rightCount) + 1))
                                .put("points", pairPoints);
                    }
                }
            }
            case ESSAY -> {
                body.put("gradingGuide", "<p>Hướng dẫn chấm</p>");
                ArrayNode rubric = body.putArray("rubric");
                rubric.addObject()
                        .put("id", "c1")
                        .put("description", "<p>Tiêu chí 1</p>")
                        .put("points", points);
            }
            default -> throw new IllegalArgumentException("Unsupported standalone/child type: " + type);
        }
        return body;
    }

    private static String defaultShortAnswer(AnswerFormat format) {
        if (format == AnswerFormat.FRACTION) {
            return "3/4";
        }
        if (format == AnswerFormat.DECIMAL) {
            return "1.5";
        }
        return "42";
    }

    private JsonNode readJson(String classpathLocation) {
        ClassPathResource resource = new ClassPathResource(classpathLocation);
        try (InputStream in = resource.getInputStream()) {
            return mapper.readTree(in);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read " + classpathLocation, e);
        }
    }

    private static void putUuid(ObjectNode node, String field, UUID value) {
        if (value != null) {
            node.put(field, value.toString());
        }
    }

    private static void putText(ObjectNode node, String field, String value) {
        if (value != null) {
            node.put(field, value);
        }
    }

    private static void putInt(ObjectNode node, String field, Integer value) {
        if (value != null) {
            node.put(field, value);
        }
    }

    private static void putDecimal(ObjectNode node, String field, BigDecimal value) {
        if (value != null) {
            node.put(field, value);
        }
    }

    public final class SingleBuilder {
        private final String subjectCode;
        private QuestionType type = QuestionType.SINGLE_CHOICE;
        private String gradeCode;
        private String levelCode;
        private BigDecimal points = DEFAULT_POINTS;
        private String status = "READY";
        private int options = 4;
        private int statements = 4;
        private int leftCount = 3;
        private int rightCount = 3;
        private AnswerFormat answerFormat;
        private final List<UUID> knowledgeIds = new ArrayList<>();
        private String content;
        private JsonNode customSnapshot;

        private SingleBuilder(String subjectCode) {
            this.subjectCode = subjectCode;
        }

        public SingleBuilder type(QuestionType type) {
            this.type = type;
            return this;
        }

        public SingleBuilder grade(String gradeCode) {
            this.gradeCode = gradeCode;
            return this;
        }

        public SingleBuilder level(String levelCode) {
            this.levelCode = levelCode;
            return this;
        }

        public SingleBuilder points(BigDecimal points) {
            this.points = points;
            return this;
        }

        public SingleBuilder status(String status) {
            this.status = status;
            return this;
        }

        public SingleBuilder options(int options) {
            this.options = options;
            return this;
        }

        public SingleBuilder statements(int statements) {
            this.statements = statements;
            return this;
        }

        public SingleBuilder matching(int leftCount, int rightCount) {
            this.leftCount = leftCount;
            this.rightCount = rightCount;
            return this;
        }

        public SingleBuilder answerFormat(AnswerFormat answerFormat) {
            this.answerFormat = answerFormat;
            return this;
        }

        public SingleBuilder knowledge(UUID... ids) {
            if (ids != null) {
                for (UUID id : ids) {
                    if (id != null) {
                        knowledgeIds.add(id);
                    }
                }
            }
            return this;
        }

        public SingleBuilder knowledge(Collection<UUID> ids) {
            if (ids != null) {
                ids.stream().filter(java.util.Objects::nonNull).forEach(knowledgeIds::add);
            }
            return this;
        }

        public SingleBuilder content(String content) {
            this.content = content;
            return this;
        }

        public SingleBuilder customSnapshot(JsonNode customSnapshot) {
            this.customSnapshot = customSnapshot;
            return this;
        }

        public InsertedQuestion insert() {
            UUID id = UUID.randomUUID();
            String code = nextQuestionCode();
            UUID subjectId = subjectId(subjectCode);
            String effectiveContent = content != null ? content : "<p>Câu " + code + "</p>";
            JsonNode snapshot = customSnapshot != null ? customSnapshot
                    : buildSnapshot(type, effectiveContent, points, options, statements, leftCount, rightCount, answerFormat);

            Integer currentVersion = "DRAFT".equals(status) ? null : 1;
            jdbc.update("""
                    INSERT INTO questionbank.question (
                        id, code, type, status, subject_item_id, grade_item_id, level_item_id,
                        points, current_version_no, working_version_no, content_text
                    )
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 1, ?)
                    """,
                    id, code, type.name(), status, subjectId, gradeId(gradeCode), levelId(levelCode),
                    points, currentVersion, effectiveContent);
            jdbc.update(
                    "INSERT INTO questionbank.question_version (question_id, version_no, snapshot) VALUES (?, 1, ?::jsonb)",
                    id, snapshot.toString());
            insertKnowledgeLinks(id, knowledgeIds);
            bumpSourceRevision(subjectId);
            return new InsertedQuestion(id, code);
        }
    }

    public final class SetBuilder {
        private final String subjectCode;
        private String gradeCode;
        private String levelCode;
        private BigDecimal points;
        private String status = "READY";
        private final List<UUID> knowledgeIds = new ArrayList<>();
        private String passage = "<p>Ngữ liệu chùm</p>";
        private final List<ChildBuilder> children = new ArrayList<>();

        private SetBuilder(String subjectCode) {
            this.subjectCode = subjectCode;
        }

        public SetBuilder grade(String gradeCode) {
            this.gradeCode = gradeCode;
            return this;
        }

        public SetBuilder level(String levelCode) {
            this.levelCode = levelCode;
            return this;
        }

        public SetBuilder points(BigDecimal points) {
            this.points = points;
            return this;
        }

        public SetBuilder status(String status) {
            this.status = status;
            return this;
        }

        public SetBuilder passage(String passage) {
            this.passage = passage;
            return this;
        }

        public SetBuilder knowledge(UUID... ids) {
            if (ids != null) {
                for (UUID id : ids) {
                    if (id != null) {
                        knowledgeIds.add(id);
                    }
                }
            }
            return this;
        }

        public SetBuilder knowledge(Collection<UUID> ids) {
            if (ids != null) {
                ids.stream().filter(java.util.Objects::nonNull).forEach(knowledgeIds::add);
            }
            return this;
        }

        public SetBuilder addChild(Consumer<ChildBuilder> spec) {
            ChildBuilder child = new ChildBuilder();
            spec.accept(child);
            children.add(child);
            return this;
        }

        public InsertedSet insert() {
            UUID rootId = UUID.randomUUID();
            String rootCode = nextQuestionCode();
            UUID subjectId = subjectId(subjectCode);
            BigDecimal rootPoints = points != null ? points
                    : children.stream().map(c -> c.points).reduce(BigDecimal.ZERO, BigDecimal::add);
            if (rootPoints.compareTo(BigDecimal.ZERO) <= 0) {
                rootPoints = DEFAULT_POINTS;
            }

            List<UUID> childIds = new ArrayList<>(children.size());
            ArrayNode bodyChildren = mapper.createArrayNode();
            List<JsonNode> childSnapshots = new ArrayList<>(children.size());
            List<String> childCodes = new ArrayList<>(children.size());
            List<String> childContents = new ArrayList<>(children.size());

            for (int i = 0; i < children.size(); i++) {
                ChildBuilder c = children.get(i);
                UUID childId = UUID.randomUUID();
                String childCode = rootCode + "-" + (i + 1);
                String childContent = c.content != null ? c.content : "<p>Câu con " + childCode + "</p>";
                JsonNode childSnap = c.customSnapshot != null ? c.customSnapshot
                        : buildSnapshot(c.type, childContent, c.points, c.options, c.statements,
                                c.leftCount, c.rightCount, c.answerFormat);

                childIds.add(childId);
                childCodes.add(childCode);
                childContents.add(childContent);
                childSnapshots.add(childSnap);

                ObjectNode embedded = bodyChildren.addObject();
                embedded.put("id", childId.toString());
                embedded.put("type", c.type.name());
                embedded.put("points", c.points);
                embedded.put("content", childContent);
                embedded.set("body", childSnap.path("body"));
            }

            ObjectNode rootBody = mapper.createObjectNode();
            rootBody.put("type", QuestionType.QUESTION_SET.name());
            rootBody.put("passage", passage);
            rootBody.put("blankNumberStart", 1);
            rootBody.set("children", bodyChildren);

            ObjectNode rootSnapshot = mapper.createObjectNode();
            rootSnapshot.put("content", passage);
            rootSnapshot.put("points", rootPoints);
            rootSnapshot.set("body", rootBody);

            Integer currentVersion = "DRAFT".equals(status) ? null : 1;
            jdbc.update("""
                    INSERT INTO questionbank.question (
                        id, code, type, status, subject_item_id, grade_item_id, level_item_id,
                        points, current_version_no, working_version_no, content_text
                    )
                    VALUES (?, ?, 'QUESTION_SET', ?, ?, ?, ?, ?, ?, 1, ?)
                    """,
                    rootId, rootCode, status, subjectId, gradeId(gradeCode), levelId(levelCode),
                    rootPoints, currentVersion, passage);
            jdbc.update(
                    "INSERT INTO questionbank.question_version (question_id, version_no, snapshot) VALUES (?, 1, ?::jsonb)",
                    rootId, rootSnapshot.toString());
            insertKnowledgeLinks(rootId, knowledgeIds);

            for (int i = 0; i < children.size(); i++) {
                ChildBuilder c = children.get(i);
                UUID childId = childIds.get(i);
                String childStatus = c.status != null ? c.status : status;
                Integer childVersion = "DRAFT".equals(childStatus) ? null : 1;
                jdbc.update("""
                        INSERT INTO questionbank.question (
                            id, code, type, status, parent_id, position, grade_item_id, level_item_id,
                            points, current_version_no, working_version_no, content_text
                        )
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 1, ?)
                        """,
                        childId, childCodes.get(i), c.type.name(), childStatus, rootId, i,
                        gradeId(c.gradeCode), levelId(c.levelCode), c.points, childVersion, childContents.get(i));
                // Câu con dùng chung version_no với gốc để phục vụ tra cứu serving snapshot (QuestionSourceAdapter).
                jdbc.update(
                        "INSERT INTO questionbank.question_version (question_id, version_no, snapshot) VALUES (?, 1, ?::jsonb)",
                        childId, childSnapshots.get(i).toString());
                insertKnowledgeLinks(childId, c.knowledgeIds);
            }
            bumpSourceRevision(subjectId);
            return new InsertedSet(rootId, rootCode, List.copyOf(childIds));
        }
    }

    public static final class ChildBuilder {
        private QuestionType type = QuestionType.SINGLE_CHOICE;
        private String gradeCode;
        private String levelCode;
        private BigDecimal points = DEFAULT_POINTS;
        private String status;
        private int options = 4;
        private int statements = 4;
        private int leftCount = 3;
        private int rightCount = 3;
        private AnswerFormat answerFormat;
        private final List<UUID> knowledgeIds = new ArrayList<>();
        private String content;
        private JsonNode customSnapshot;

        public ChildBuilder type(QuestionType type) {
            this.type = type;
            return this;
        }

        public ChildBuilder grade(String gradeCode) {
            this.gradeCode = gradeCode;
            return this;
        }

        public ChildBuilder level(String levelCode) {
            this.levelCode = levelCode;
            return this;
        }

        public ChildBuilder points(BigDecimal points) {
            this.points = points;
            return this;
        }

        public ChildBuilder status(String status) {
            this.status = status;
            return this;
        }

        public ChildBuilder options(int options) {
            this.options = options;
            return this;
        }

        public ChildBuilder statements(int statements) {
            this.statements = statements;
            return this;
        }

        public ChildBuilder matching(int leftCount, int rightCount) {
            this.leftCount = leftCount;
            this.rightCount = rightCount;
            return this;
        }

        public ChildBuilder answerFormat(AnswerFormat answerFormat) {
            this.answerFormat = answerFormat;
            return this;
        }

        public ChildBuilder knowledge(UUID... ids) {
            if (ids != null) {
                for (UUID id : ids) {
                    if (id != null) {
                        knowledgeIds.add(id);
                    }
                }
            }
            return this;
        }

        public ChildBuilder knowledge(Collection<UUID> ids) {
            if (ids != null) {
                ids.stream().filter(java.util.Objects::nonNull).forEach(knowledgeIds::add);
            }
            return this;
        }

        public ChildBuilder content(String content) {
            this.content = content;
            return this;
        }

        public ChildBuilder customSnapshot(JsonNode customSnapshot) {
            this.customSnapshot = customSnapshot;
            return this;
        }
    }
}
