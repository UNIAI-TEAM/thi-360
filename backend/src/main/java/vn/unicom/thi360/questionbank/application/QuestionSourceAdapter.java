package vn.unicom.thi360.questionbank.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.sql.Array;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.catalog.spi.CatalogItemView;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.questionbank.spi.AnswerFormat;
import vn.unicom.thi360.questionbank.spi.QuestionUsageKind;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort;
import vn.unicom.thi360.questionbank.spi.QuestionType;

/** Reads only the serving projection of READY root questions. */
@Service
public class QuestionSourceAdapter implements QuestionSourcePort {
    private final NamedParameterJdbcTemplate jdbc;
    private final CatalogLookup catalog;
    private final QuestionSupportDao support;
    private final ObjectMapper mapper;

    public QuestionSourceAdapter(NamedParameterJdbcTemplate jdbc, CatalogLookup catalog,
            QuestionSupportDao support, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.catalog = catalog;
        this.support = support;
        this.mapper = mapper;
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, Description> describe(Collection<UUID> questionIds) {
        if (questionIds.isEmpty()) return Map.of();
        String sql = """
                select q.id, q.parent_id, root.subject_item_id, root.type,
                       array(select distinct x.type from questionbank.question x
                             where ((root.type <> 'QUESTION_SET' and x.id = root.id)
                                 or (root.type = 'QUESTION_SET' and x.parent_id = root.id))
                                 and x.deleted_at is null) answer_types,
                       array(select distinct k.knowledge_item_id from questionbank.question_knowledge k
                             join questionbank.question x on x.id = k.question_id
                             where (x.id = root.id or x.parent_id = root.id) and x.deleted_at is null) knowledge_ids
                from questionbank.question q
                join questionbank.question root on root.id = coalesce(q.parent_id, q.id)
                join questionbank.question_version v on v.question_id = root.id
                    and v.version_no = root.current_version_no
                where q.id in (:ids) and q.deleted_at is null and root.deleted_at is null
                    and root.parent_id is null and root.status = 'READY'
                """;
        Map<UUID, Description> result = new HashMap<>();
        jdbc.query(sql, new MapSqlParameterSource("ids", questionIds), rs -> {
            UUID id = rs.getObject("id", UUID.class);
            String[] answerTypes = (String[]) rs.getArray("answer_types").getArray();
            UUID[] knowledgeIds = (UUID[]) rs.getArray("knowledge_ids").getArray();
            result.put(id, new Description(id, rs.getObject("parent_id", UUID.class),
                    rs.getObject("subject_item_id", UUID.class), QuestionType.valueOf(rs.getString("type")),
                    java.util.Arrays.stream(answerTypes).map(QuestionType::valueOf).toList(),
                    List.of(knowledgeIds)));
        });
        return Map.copyOf(result);
    }

    @Override
    @Transactional(readOnly = true)
    public Counts count(Filter filter) {
        return countUnion(List.of(filter));
    }

    @Override
    @Transactional(readOnly = true)
    public Counts countUnion(List<Filter> filters) {
        if (filters.isEmpty()) return new Counts(0, 0, List.of(), List.of(), List.of());
        var params = new MapSqlParameterSource();
        String sql = roots(filters, params, null) + units() + """
                select answer_type, grade_id, level_id, competency_id,
                       count(*) as n, coalesce(sum(command_count), 0) as command_count
                from units group by answer_type, grade_id, level_id, competency_id
                """;
        var cells = new LinkedHashMap<List<String>, Long>();
        var answers = new LinkedHashMap<QuestionType, Long>();
        var competencies = new LinkedHashMap<String, Long>();
        Map<UUID, String> codes = catalogCodes();
        long[] total = {0};
        long[] commandTotal = {0};
        jdbc.query(sql, params, rs -> {
            long n = rs.getLong("n");
            total[0] += n;
            commandTotal[0] += rs.getLong("command_count");
            String grade = codes.get(rs.getObject("grade_id", UUID.class));
            String level = codes.get(rs.getObject("level_id", UUID.class));
            var key = java.util.Arrays.asList(grade, level);
            cells.merge(key, n, Long::sum);
            answers.merge(QuestionType.valueOf(rs.getString("answer_type")), n, Long::sum);
            String competency = codes.get(rs.getObject("competency_id", UUID.class));
            if (competency != null) competencies.merge(competency, n, Long::sum);
        });
        return new Counts(total[0], commandTotal[0], cells.entrySet().stream()
                .map(e -> new CellCount(e.getKey().get(0), e.getKey().get(1), e.getValue())).toList(),
                answers.entrySet().stream().map(e -> new AnswerTypeCount(e.getKey(), e.getValue())).toList(),
                competencies.entrySet().stream().map(e -> new CompetencyCount(e.getKey(), e.getValue())).toList());
    }

    @Override
    @Transactional(readOnly = true)
    public List<Candidate> findCandidates(Filter filter, int limit) {
        if (limit <= 0) return List.of();
        var params = new MapSqlParameterSource();
        String sql = candidateRoots(filter, params, limit) + candidateUnits() + """
                select u.*, um.mapids
                from units u
                left join unit_mapids um on um.question_id = u.unit_id
                order by u.root_id, u.unit_order
                """;
        Map<UUID, String> codes = catalogCodes();
        Map<UUID, List<Unit>> grouped = new LinkedHashMap<>();
        Map<UUID, Candidate> candidates = new LinkedHashMap<>();
        Map<UUID, ScoringDetails> scoringByUnit = new HashMap<>();
        jdbc.query(sql, params, rs -> {
            UUID root = rs.getObject("root_id", UUID.class);
            UUID unitId = rs.getObject("unit_id", UUID.class);
            Array mapids = rs.getArray("mapids");
            List<UUID> ids = mapids == null ? List.of() : List.of((UUID[]) mapids.getArray());
            UUID competencyId = rs.getObject("competency_id", UUID.class);
            String competency = codes.get(competencyId);
            if (!scoringByUnit.containsKey(unitId)) {
                scoringByUnit.put(unitId, scoring(rs.getString("unit_tf_method"), rs.getString("unit_tf_table"),
                        rs.getString("unit_mc_rule")));
            }
            String answerFormat = rs.getString("answer_format");
            Unit unit = new Unit(unitId, rs.getString("reference"),
                    QuestionType.valueOf(rs.getString("answer_type")),
                    codes.get(rs.getObject("grade_id", UUID.class)),
                    codes.get(rs.getObject("level_id", UUID.class)), ids,
                    competency == null ? List.of() : List.of(competency), rs.getBigDecimal("points"),
                    scoringByUnit.get(unitId), rs.getString("unit_code"), rs.getInt("command_count"),
                    (Integer) rs.getObject("statement_count"), (Integer) rs.getObject("left_count"),
                    (Integer) rs.getObject("right_count"),
                    answerFormat == null ? null : AnswerFormat.valueOf(answerFormat),
                    rs.getBoolean("has_attachment"),
                    codes.get(rs.getObject("own_grade_id", UUID.class)),
                    codes.get(rs.getObject("own_level_id", UUID.class)));
            grouped.computeIfAbsent(root, ignored -> new ArrayList<>()).add(unit);
            if (!candidates.containsKey(root)) {
                String type = rs.getString("root_type");
                ScoringDetails rootScoring = root.equals(unitId) ? scoringByUnit.get(unitId)
                        : scoring(rs.getString("root_tf_method"), rs.getString("root_tf_table"), rs.getString("root_mc_rule"));
                candidates.put(root, new Candidate(root, rs.getInt("version_no"),
                        type.equals("QUESTION_SET") || type.equals("CLOZE") ? root : null,
                        grouped.get(root), codes.get(rs.getObject("task_type_item_id", UUID.class)),
                        rs.getString("scoring_rule"), rootScoring == null ? null : rootScoring.trueFalseMethod(),
                        rootScoring == null ? null : rootScoring.trueFalseTable(),
                        rootScoring == null ? null : rootScoring.multipleChoiceRule(), rs.getString("root_code")));
            }
        });
        return candidates.values().stream().map(c -> new Candidate(c.questionId(), c.versionNo(), c.setId(),
                List.copyOf(c.units()), c.taskTypeCode(), c.scoringRule(), c.trueFalseMethod(),
                c.trueFalseTable(), c.multipleChoiceRule(), c.code())).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public Set<UUID> matching(Filter filter, Collection<UUID> questionIds) {
        if (questionIds.isEmpty()) return Set.of();
        var params = new MapSqlParameterSource("questionIds", questionIds);
        String sql = roots(List.of(filter), params, null,
                " and q.id in (select coalesce(parent_id, id) from questionbank.question where id in (:questionIds))")
                + units()
                + """
                select distinct requested.id
                from questionbank.question requested
                join roots r on r.id = coalesce(requested.parent_id, requested.id)
                where requested.id in (:questionIds) and requested.deleted_at is null
                  and exists (select 1 from units u where u.root_id = r.id)
                  and (requested.id = r.id or
                       (r.type = 'QUESTION_SET' and exists
                           (select 1 from units u where u.root_id = r.id and u.unit_id = requested.id)))
                """;
        return Set.copyOf(jdbc.queryForList(sql, params, UUID.class));
    }

    @Override
    @Transactional(readOnly = true)
    public List<SetRejection> explainSets(Filter filter, int limit) {
        if (filter == null || limit <= 0 || filter.questionType() != QuestionType.QUESTION_SET) return List.of();
        List<ChildCondition> conditions = filter.childConditions() == null ? List.of() : filter.childConditions();
        UnitRules unitRules = filter.unitRules();
        BigDecimal requiredPoints = filter.requiredPointsPerQuestion();
        if (conditions.isEmpty() && !hasUnitRules(unitRules) && requiredPoints == null) return List.of();

        Filter relaxed = new Filter(filter.subjectId(), filter.knowledgeGroups(), filter.answerTypes(),
                filter.questionType(), filter.taskTypeCode(), filter.childAnswerType(), filter.tagCodes(),
                filter.competencyCodes(), null, filter.itemShape(), filter.answerFormats(), List.of(),
                filter.additionalTagGroups(), filter.additionalKnowledgeGroups(), filter.additionalCompetencyGroups(),
                filter.everyChildInScope(), filter.additionalEveryChildInScope(), filter.audioRequirement(),
                filter.excludedKnowledge(), filter.everyChildSameNode(), filter.additionalEveryChildSameNode(),
                filter.statementPoints(), null);
        var params = new MapSqlParameterSource();
        String sql = roots(List.of(relaxed), params, limit, " and q.type = 'QUESTION_SET'") + """
                children as (
                  select r.id root_id, r.code root_code, c.id child_id, c.position, c.type child_type,
                         c.level_item_id own_level_id, c.points,
                         """ + jsonArrayLength("cv.snapshot", "{body,statements}") + " as statement_count,\n"
                         + "         " + jsonArrayLength("cv.snapshot", "{body,options}") + " as option_count,\n"
                         + "         " + jsonArrayLength("cv.snapshot", "{body,left}") + " as left_count,\n"
                         + "         " + jsonArrayLength("cv.snapshot", "{body,right}") + " as right_count\n"
                + """
                  from roots r
                  left join questionbank.question c on c.parent_id = r.id and c.deleted_at is null
                  left join questionbank.question_version cv
                    on cv.question_id = c.id and cv.version_no = r.current_version_no
                ),
                child_knowledge as (
                  select k.question_id, array_agg(k.knowledge_item_id order by k.knowledge_item_id) knowledge_ids
                  from questionbank.question_knowledge k
                  join (select distinct child_id from children where child_id is not null) dc
                    on dc.child_id = k.question_id
                  group by k.question_id
                )
                select ch.*, ck.knowledge_ids
                from children ch
                left join child_knowledge ck on ck.question_id = ch.child_id
                order by ch.root_id, ch.position nulls last
                """;
        Map<UUID, SetData> sets = new LinkedHashMap<>();
        jdbc.query(sql, params, rs -> {
            UUID rootId = rs.getObject("root_id", UUID.class);
            String rootCode = rs.getString("root_code");
            SetData set = sets.computeIfAbsent(rootId, ignored -> new SetData(rootCode, new TreeMap<>()));
            UUID childId = rs.getObject("child_id", UUID.class);
            if (childId != null) {
                Array knowledgeArray = rs.getArray("knowledge_ids");
                List<UUID> knowledgeIds = knowledgeArray == null
                        ? List.of() : List.of((UUID[]) knowledgeArray.getArray());
                set.children().put(rs.getInt("position") + 1, new ChildRow(
                        QuestionType.valueOf(rs.getString("child_type")),
                        rs.getObject("own_level_id", UUID.class),
                        rs.getBigDecimal("points"),
                        rs.getInt("statement_count"),
                        rs.getInt("option_count"),
                        rs.getInt("left_count"),
                        rs.getInt("right_count"),
                        knowledgeIds));
            }
        });
        if (sets.isEmpty()) return List.of();

        Map<UUID, String> levelCodes = new HashMap<>();
        for (CatalogItemView item : catalog.listGroupItems("QUESTION_LEVEL")) {
            levelCodes.put(item.id(), item.code());
        }
        Map<UUID, String> knowledgeCodes = new HashMap<>();
        if (conditions.stream().anyMatch(c -> !c.nodeIds().isEmpty())) {
            for (CatalogItemView item : catalog.listGroupItems("KNOWLEDGE")) knowledgeCodes.put(item.id(), item.code());
        }
        List<Optional<UUID>> expectedLevels = conditions.stream()
                .map(c -> c.difficultyCode() == null || c.difficultyCode().isBlank()
                        ? Optional.<UUID>empty()
                        : catalog.findActiveItem("QUESTION_LEVEL", c.difficultyCode()).map(CatalogItemView::id))
                .toList();

        List<SetRejection> rejections = new ArrayList<>();
        for (SetData set : sets.values()) {
            Map<Integer, Map<RejectionDimension, SetRejection>> byPos = new TreeMap<>();
            for (int i = 0; i < conditions.size(); i++) {
                ChildCondition condition = conditions.get(i);
                recordChildConditionRejections(set, condition, expectedLevels.get(i), levelCodes, knowledgeCodes,
                        byPos);
            }
            if (hasUnitRules(unitRules)) {
                for (var entry : set.children().entrySet()) {
                    recordUnitRuleRejections(set.code(), entry.getKey(), entry.getValue(), unitRules,
                            byPos.computeIfAbsent(entry.getKey(), ignored -> new LinkedHashMap<>()));
                }
            }
            if (requiredPoints != null) {
                for (var entry : set.children().entrySet()) {
                    ChildRow child = entry.getValue();
                    if (child.points() != null && child.points().compareTo(requiredPoints) != 0) {
                        int pos = entry.getKey();
                        byPos.computeIfAbsent(pos, ignored -> new LinkedHashMap<>())
                                .putIfAbsent(RejectionDimension.POINTS, new SetRejection(
                                        set.code(), pos, RejectionDimension.POINTS,
                                        formatDecimal(requiredPoints), formatDecimal(child.points())));
                    }
                }
            }
            for (Map<RejectionDimension, SetRejection> byDim : byPos.values()) {
                rejections.addAll(byDim.values());
            }
        }
        return List.copyOf(rejections);
    }

    private record ChildRow(QuestionType type, UUID ownLevelId, BigDecimal points, int statementCount,
            int optionCount, int leftCount, int rightCount, List<UUID> knowledgeIds) {}

    private record SetData(String code, Map<Integer, ChildRow> children) {}

    private static void recordChildConditionRejections(SetData set, ChildCondition cond,
            Optional<UUID> expectedLevelId, Map<UUID, String> levelCodes, Map<UUID, String> knowledgeCodes,
            Map<Integer, Map<RejectionDimension, SetRejection>> byPos) {
        boolean nodes = !cond.nodeIds().isEmpty();
        boolean shape = hasShape(cond.itemShape());
        boolean difficulty = cond.difficultyCode() != null && !cond.difficultyCode().isBlank();
        if (!nodes && cond.answerType() == null && !shape && !difficulty) return;
        for (int pos = cond.from(); pos <= cond.to(); pos++) {
            ChildRow child = set.children().get(pos);
            Map<RejectionDimension, SetRejection> byDim = byPos.computeIfAbsent(pos, ignored -> new LinkedHashMap<>());
            if (cond.answerType() != null && (child == null || child.type() != cond.answerType())) {
                byDim.putIfAbsent(RejectionDimension.ANSWER_TYPE, new SetRejection(
                        set.code(), pos, RejectionDimension.ANSWER_TYPE, cond.answerType().name(),
                        child == null ? null : child.type().name()));
            }
            if (difficulty && (child == null || expectedLevelId.isEmpty()
                    || !expectedLevelId.get().equals(child.ownLevelId()))) {
                String actual = child == null || child.ownLevelId() == null ? null : levelCodes.get(child.ownLevelId());
                byDim.putIfAbsent(RejectionDimension.DIFFICULTY, new SetRejection(
                        set.code(), pos, RejectionDimension.DIFFICULTY, cond.difficultyCode(), actual));
            }
            if (nodes && (child == null || Collections.disjoint(child.knowledgeIds(), cond.nodeIds()))) {
                String actual = child == null ? null : catalogCodes(child.knowledgeIds(), knowledgeCodes);
                byDim.putIfAbsent(RejectionDimension.KNOWLEDGE, new SetRejection(set.code(), pos,
                        RejectionDimension.KNOWLEDGE, catalogCodes(cond.nodeIds(), knowledgeCodes), actual));
            }
            if (shape) {
                recordShapeRejections(set.code(), pos, child, cond.answerType(), cond.itemShape(), byDim);
            }
        }
    }

    /** Catalog codes of the nodes, sorted and joined with {@code ,}; null when none resolves (no internal id leaks). */
    private static String catalogCodes(List<UUID> nodes, Map<UUID, String> codes) {
        List<String> resolved = nodes.stream().map(codes::get).filter(java.util.Objects::nonNull).sorted().toList();
        return resolved.isEmpty() ? null : String.join(",", resolved);
    }

    private static void recordShapeRejections(String code, int pos, ChildRow child, QuestionType requiredType,
            ItemShape shape, Map<RejectionDimension, SetRejection> byDim) {
        // Khi câu con đã sai (hoặc thiếu) dạng trả lời của điều kiện vị trí thì bỏ qua kiểm hình dạng để tránh báo nhiễu.
        if (requiredType != null && (child == null || child.type() != requiredType)) return;
        boolean tf = child != null && child.type() == QuestionType.TRUE_FALSE;
        if (shape.statements() != null) {
            rejectIfNotMatchingCount(code, pos, tf, tf && child.statementCount() == shape.statements(),
                    child == null ? 0 : child.statementCount(), String.valueOf(shape.statements()),
                    RejectionDimension.STATEMENTS, byDim);
        }
        if (!shape.statementsIn().isEmpty()) {
            rejectIfNotMatchingCount(code, pos, tf, tf && shape.statementsIn().contains(child.statementCount()),
                    child == null ? 0 : child.statementCount(), joinCsv(shape.statementsIn()),
                    RejectionDimension.STATEMENTS, byDim);
        }
        boolean choice = child != null && isChoice(child.type());
        if (shape.options() != null) {
            rejectIfNotMatchingCount(code, pos, choice, choice && child.optionCount() == shape.options(),
                    child == null ? 0 : child.optionCount(), String.valueOf(shape.options()),
                    RejectionDimension.OPTIONS, byDim);
        }
        if (!shape.optionsIn().isEmpty()) {
            rejectIfNotMatchingCount(code, pos, choice, choice && shape.optionsIn().contains(child.optionCount()),
                    child == null ? 0 : child.optionCount(), joinCsv(shape.optionsIn()),
                    RejectionDimension.OPTIONS, byDim);
        }
        boolean matching = child != null && child.type() == QuestionType.MATCHING;
        if (shape.leftItems() != null) {
            rejectIfNotMatchingCount(code, pos, matching, matching && child.leftCount() == shape.leftItems(),
                    child == null ? 0 : child.leftCount(), String.valueOf(shape.leftItems()),
                    RejectionDimension.LEFT_ITEMS, byDim);
        }
        if (shape.rightItems() != null) {
            rejectIfNotMatchingCount(code, pos, matching, matching && child.rightCount() == shape.rightItems(),
                    child == null ? 0 : child.rightCount(), String.valueOf(shape.rightItems()),
                    RejectionDimension.RIGHT_ITEMS, byDim);
        }
    }

    private static void rejectIfNotMatchingCount(String code, int pos, boolean typeMatches, boolean countMatches,
            int actualCount, String expected, RejectionDimension dim, Map<RejectionDimension, SetRejection> byDim) {
        if (typeMatches && countMatches) return;
        byDim.putIfAbsent(dim, new SetRejection(
                code, pos, dim, expected, typeMatches ? String.valueOf(actualCount) : null));
    }

    private static void recordUnitRuleRejections(String code, int pos, ChildRow child, UnitRules rules,
            Map<RejectionDimension, SetRejection> byDim) {
        if (!rules.answerTypes().isEmpty() && !rules.answerTypes().contains(child.type())) {
            byDim.putIfAbsent(RejectionDimension.UNIT_TYPE, new SetRejection(
                    code, pos, RejectionDimension.UNIT_TYPE, joinEnums(rules.answerTypes()), child.type().name()));
        }
        if (!rules.optionsIn().isEmpty() && child.type() == QuestionType.SINGLE_CHOICE
                && !rules.optionsIn().contains(child.optionCount())) {
            byDim.putIfAbsent(RejectionDimension.OPTIONS, new SetRejection(
                    code, pos, RejectionDimension.OPTIONS, joinCsv(rules.optionsIn()),
                    String.valueOf(child.optionCount())));
        }
        if (!rules.statementsIn().isEmpty() && child.type() == QuestionType.TRUE_FALSE
                && !rules.statementsIn().contains(child.statementCount())) {
            byDim.putIfAbsent(RejectionDimension.STATEMENTS, new SetRejection(
                    code, pos, RejectionDimension.STATEMENTS, joinCsv(rules.statementsIn()),
                    String.valueOf(child.statementCount())));
        }
    }

    private static boolean isChoice(QuestionType type) {
        return type == QuestionType.SINGLE_CHOICE || type == QuestionType.MULTIPLE_CHOICE;
    }

    private static String joinCsv(List<?> values) {
        return values.stream().map(String::valueOf).collect(Collectors.joining(","));
    }

    private static String joinEnums(List<QuestionType> values) {
        return values.stream().map(Enum::name).collect(Collectors.joining(","));
    }

    private static String formatDecimal(BigDecimal value) {
        return value.compareTo(BigDecimal.ZERO) == 0 ? "0" : value.stripTrailingZeros().toPlainString();
    }

    private ScoringDetails scoring(String method, String tableJson, String multipleChoiceRule) throws SQLException {
        List<BigDecimal> table = null;
        if (tableJson != null) {
            try {
                JsonNode node = mapper.readTree(tableJson);
                if (!node.isNull()) {
                    if (!node.isArray()) throw new SQLException("Invalid serving scoring table");
                    table = new ArrayList<>(node.size());
                    for (JsonNode value : node) {
                        if (!value.isNumber()) throw new SQLException("Invalid serving scoring table value");
                        table.add(value.decimalValue());
                    }
                }
            } catch (JsonProcessingException e) {
                throw new SQLException("Invalid serving scoring table", e);
            }
        }
        return method == null && table == null && multipleChoiceRule == null
                ? null : new ScoringDetails(method, table, multipleChoiceRule);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Version> loadVersions(List<VersionKey> versions) {
        if (versions.isEmpty()) return List.of();
        var params = new MapSqlParameterSource();
        List<String> clauses = new ArrayList<>();
        for (int i = 0; i < versions.size(); i++) {
            VersionKey key = versions.get(i);
            clauses.add("(v.question_id = :id" + i + " and v.version_no = :v" + i + ")");
            params.addValue("id" + i, key.questionId()).addValue("v" + i, key.versionNo());
        }
        return jdbc.query("""
                select v.question_id, v.version_no, v.snapshot::text snapshot, q.code,
                       coalesce((select jsonb_object_agg(c.id::text, c.code)
                                 from questionbank.question c where c.parent_id = q.id),
                                '{}'::jsonb)::text child_codes
                from questionbank.question_version v
                join questionbank.question q on q.id = v.question_id
                where
                """ + String.join(" or ", clauses), params, (rs, n) -> {
                    try {
                        Map<UUID, String> children = new HashMap<>();
                        mapper.readTree(rs.getString("child_codes")).fields().forEachRemaining(entry ->
                                children.put(UUID.fromString(entry.getKey()), entry.getValue().asText()));
                        return new Version(new VersionKey(rs.getObject("question_id", UUID.class),
                                rs.getInt("version_no")), mapper.readTree(rs.getString("snapshot")),
                                rs.getString("code"), children);
                    } catch (JsonProcessingException e) {
                        throw new SQLException("Invalid question snapshot", e);
                    }
                });
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, Long> sourceRevisions(Collection<UUID> subjectIds) {
        return support.sourceRevisions(subjectIds);
    }

    @Override
    @Transactional
    public void recordUsage(UUID examId, QuestionUsageKind kind, List<VersionKey> versions) {
        if (versions.isEmpty()) return;
        List<UUID> ids = versions.stream().map(VersionKey::questionId).distinct().sorted().toList();
        var params = new MapSqlParameterSource("ids", ids);
        List<UUID> locked = jdbc.queryForList("select id from questionbank.question where id in (:ids) and deleted_at is null order by id for update", params, UUID.class);
        if (locked.size() != ids.size()) throw new IllegalStateException("Question no longer exists");
        for (VersionKey version : versions.stream().distinct().toList()) {
            Integer exists = jdbc.queryForObject(
                    "select count(*) from questionbank.question_version where question_id=:id and version_no=:version",
                    new MapSqlParameterSource("id", version.questionId()).addValue("version", version.versionNo()),
                    Integer.class);
            if (exists == null || exists == 0) throw new IllegalStateException("Question version no longer exists");
            jdbc.update("""
                    insert into questionbank.question_usage_ledger(question_id, version_no, kind, exam_id)
                    values (:id, :version, :kind, :exam)
                    on conflict do nothing
                    """, new MapSqlParameterSource("id", version.questionId()).addValue("version", version.versionNo())
                    .addValue("kind", kind.name()).addValue("exam", examId));
        }
    }

    private Map<UUID, String> catalogCodes() {
        Map<UUID, String> result = new HashMap<>();
        for (String group : List.of("GRADE", "QUESTION_LEVEL", "COMPETENCY", "TASK_TYPE")) {
            for (CatalogItemView item : catalog.listGroupItems(group)) result.put(item.id(), item.code());
        }
        return result;
    }

    private String roots(List<Filter> filters, MapSqlParameterSource params, Integer limit) {
        return roots(filters, params, limit, "");
    }

    private String roots(List<Filter> filters, MapSqlParameterSource params, Integer limit, String restriction) {
        List<String> alternatives = new ArrayList<>();
        for (int i = 0; i < filters.size(); i++) alternatives.add(predicate(filters.get(i), i, params));
        String tail = "";
        if (limit != null) { params.addValue("limit", limit); tail = " limit :limit"; }
        return "with roots as (select q.*, v.snapshot from questionbank.question q "
                + "join questionbank.question_version v on v.question_id=q.id and v.version_no=q.current_version_no "
                + "where q.parent_id is null and q.deleted_at is null and q.status='READY' and ("
                + String.join(" or ", alternatives) + ")" + restriction + " order by q.id" + tail + "), ";
    }

    private void addCompetencyGroup(List<String> parts, MapSqlParameterSource params,
            String parameter, List<String> codes) {
        if (codes == null || codes.isEmpty()) return;
        List<UUID> ids = codes.stream().map(c -> catalog.findActiveItem("COMPETENCY", c))
                .flatMap(java.util.Optional::stream).map(CatalogItemView::id).toList();
        if (ids.isEmpty()) parts.add("false");
        else {
            params.addValue(parameter, ids);
            parts.add("q.competency_item_id in (:" + parameter + ")");
        }
    }

    private String predicate(Filter f, int index, MapSqlParameterSource params) {
        String p = "f" + index + "_";
        List<String> parts = new ArrayList<>();
        params.addValue(p + "subject", f.subjectId());
        parts.add("q.subject_item_id = :" + p + "subject");
        if (f.questionType() != null) {
            params.addValue(p + "type", f.questionType().name());
            parts.add("q.type = :" + p + "type");
        } else {
            parts.add("q.type not in ('QUESTION_SET','CLOZE')");
            if (f.answerTypes() != null && !f.answerTypes().isEmpty()) {
                params.addValue(p + "answers", f.answerTypes().stream().map(Enum::name).toList());
                parts.add("q.type in (:" + p + "answers)");
            }
        }
        if (f.childAnswerType() != null) {
            params.addValue(p + "child", f.childAnswerType().name());
            parts.add("(q.type <> 'QUESTION_SET' or not exists (select 1 from questionbank.question c "
                    + "where c.parent_id=q.id and c.deleted_at is null and c.type <> :" + p + "child))");
        }
        if (f.taskTypeCode() != null) {
            var item = catalog.findActiveItem("TASK_TYPE", f.taskTypeCode());
            if (item.isEmpty()) parts.add("false");
            else {
                params.addValue(p + "task", item.get().id());
                parts.add("q.task_type_item_id = :" + p + "task");
            }
        }
        addCompetencyGroup(parts, params, p + "competencies", f.competencyCodes());
        if (f.additionalCompetencyGroups() != null) {
            for (int j = 0; j < f.additionalCompetencyGroups().size(); j++) {
                addCompetencyGroup(parts, params, p + "extraCompetencies" + j,
                        f.additionalCompetencyGroups().get(j));
            }
        }
        addTagGroup(parts, params, p + "tags", f.tagCodes());
        if (f.additionalTagGroups() != null) {
            for (int j = 0; j < f.additionalTagGroups().size(); j++) {
                addTagGroup(parts, params, p + "extraTags" + j, f.additionalTagGroups().get(j));
            }
        }
        addKnowledgeGroup(parts, params, p + "knowledge", f.knowledgeGroups());
        addEveryChildKnowledge(parts, params, p + "everyChildKnowledge", f.knowledgeGroups(),
                Boolean.TRUE.equals(f.everyChildInScope()));
        addEveryChildSameNode(parts, params, p + "sameNodeKnowledge", f.knowledgeGroups(),
                Boolean.TRUE.equals(f.everyChildSameNode()));
        if (f.additionalKnowledgeGroups() != null) {
            for (int j = 0; j < f.additionalKnowledgeGroups().size(); j++) {
                addKnowledgeGroup(parts, params, p + "extraKnowledge" + j + "_",
                        f.additionalKnowledgeGroups().get(j));
                boolean everyChild = f.additionalEveryChildInScope() != null
                        && j < f.additionalEveryChildInScope().size()
                        && Boolean.TRUE.equals(f.additionalEveryChildInScope().get(j));
                addEveryChildKnowledge(parts, params, p + "extraEveryChildKnowledge" + j,
                        f.additionalKnowledgeGroups().get(j), everyChild);
                boolean sameNode = f.additionalEveryChildSameNode() != null
                        && j < f.additionalEveryChildSameNode().size()
                        && Boolean.TRUE.equals(f.additionalEveryChildSameNode().get(j));
                addEveryChildSameNode(parts, params, p + "extraSameNode" + j + "_",
                        f.additionalKnowledgeGroups().get(j), sameNode);
            }
        }
        addExcludedKnowledge(parts, params, p + "excludedKnowledge", f.excludedKnowledge());
        if (hasShape(f.itemShape())) {
            String rootShape = shapePredicate("q.type", "v.snapshot", p + "shape", f.itemShape(), params);
            String childShape = shapePredicate("c.type", "cv.snapshot", p + "childShape", f.itemShape(), params);
            parts.add("((q.type <> 'QUESTION_SET' and " + rootShape + ") or "
                    + "(q.type = 'QUESTION_SET' and not exists (select 1 "
                    + "from questionbank.question c "
                    + "join questionbank.question_version cv on cv.question_id=c.id "
                    + "and cv.version_no=q.current_version_no "
                    + "where c.parent_id=q.id and c.deleted_at is null and not (" + childShape + "))))");
        }
        if (hasUnitRules(f.unitRules())) {
            addUnitRules(parts, params, p + "unit", f.unitRules());
        }
        if (f.answerFormats() != null && !f.answerFormats().isEmpty()) {
            params.addValue(p + "formats", f.answerFormats().stream().map(Enum::name).toList());
            parts.add("((q.type = 'SHORT_ANSWER' and v.snapshot #>> '{body,answerFormat}' in (:"
                    + p + "formats)) or (q.type = 'QUESTION_SET' and exists (select 1 "
                    + "from questionbank.question c join questionbank.question_version cv "
                    + "on cv.question_id=c.id and cv.version_no=q.current_version_no "
                    + "where c.parent_id=q.id and c.deleted_at is null and c.type='SHORT_ANSWER') "
                    + "and not exists (select 1 from questionbank.question c "
                    + "join questionbank.question_version cv on cv.question_id=c.id "
                    + "and cv.version_no=q.current_version_no where c.parent_id=q.id "
                    + "and c.deleted_at is null and c.type='SHORT_ANSWER' "
                    + "and coalesce(cv.snapshot #>> '{body,answerFormat}', '') not in (:"
                    + p + "formats))))");
        }
        if (f.childConditions() != null && !f.childConditions().isEmpty()) {
            for (int j = 0; j < f.childConditions().size(); j++) {
                parts.add(childConditionPredicate(f.childConditions().get(j), p, j, params));
            }
        }
        if (f.requiredPointsPerQuestion() != null) {
            params.addValue(p + "points", f.requiredPointsPerQuestion());
            parts.add("(case when q.type='QUESTION_SET' then not exists (select 1 "
                    + "from questionbank.question c where c.parent_id=q.id and c.deleted_at is null "
                    + "and c.points <> :" + p + "points) when q.type='CLOZE' then not exists "
                    + "(select 1 from jsonb_array_elements(v.snapshot #> '{body,blanks}') b "
                    + "where (b->>'points')::numeric <> :" + p + "points) else q.points = :" + p + "points end)");
        }
        if (f.statementPoints() != null) {
            // FU-BE9-2: every statement of a TRUE_FALSE question carries exactly this many points (SP2E, 0.2 each).
            params.addValue(p + "statementPoints", f.statementPoints());
            parts.add("(q.type <> 'TRUE_FALSE' or (jsonb_typeof(v.snapshot #> '{body,statements}') = 'array' "
                    + "and jsonb_array_length(case when jsonb_typeof(v.snapshot #> '{body,statements}') = 'array' "
                    + "then v.snapshot #> '{body,statements}' else '[]'::jsonb end) > 0 "
                    + "and not exists (select 1 from jsonb_array_elements(case "
                    + "when jsonb_typeof(v.snapshot #> '{body,statements}') = 'array' "
                    + "then v.snapshot #> '{body,statements}' else '[]'::jsonb end) st "
                    + "where case when jsonb_typeof(st->'points') = 'number' "
                    + "then (st->>'points')::numeric <> :" + p + "statementPoints else true end)))");
        }
        if (f.audioRequirement() == AudioRequirement.REQUIRED) {
            parts.add(rootHasAudio());
        } else if (f.audioRequirement() == AudioRequirement.FORBIDDEN) {
            parts.add("not " + rootHasAudio());
        }
        return "(" + String.join(" and ", parts) + ")";
    }

    /**
     * Audio lives on the ROOT question only (children carry no files): one of the serving root's
     * attachments has MIME audio/*. {@code Unit.hasAttachment} is true for every file type and is not used.
     */
    private static String rootHasAudio() {
        return "exists (select 1 from jsonb_array_elements_text(case when jsonb_typeof(v.snapshot #> '{attachmentIds}') = 'array' "
                + "then v.snapshot #> '{attachmentIds}' else '[]'::jsonb end) att(id) "
                + "join questionbank.question_asset audio_asset on audio_asset.id = att.id::uuid "
                + "where lower(audio_asset.mime) like 'audio/%')";
    }

    /**
     * Per-position child condition. Knowledge nodes, answer type, item shape and own difficulty are ANDed on the
     * child at each position; a condition that states none of them matches nothing, as before.
     */
    private String childConditionPredicate(ChildCondition condition, String p, int j, MapSqlParameterSource params) {
        boolean nodes = !condition.nodeIds().isEmpty();
        boolean shape = hasShape(condition.itemShape());
        boolean difficulty = condition.difficultyCode() != null && !condition.difficultyCode().isBlank();
        if (!nodes && condition.answerType() == null && !shape && !difficulty) return "false";
        Optional<UUID> levelId = difficulty
                ? catalog.findActiveItem("QUESTION_LEVEL", condition.difficultyCode()).map(CatalogItemView::id)
                : Optional.empty();
        if (difficulty && levelId.isEmpty()) return "false";
        String from = p + "childFrom" + j;
        String to = p + "childTo" + j;
        params.addValue(from, condition.from());
        params.addValue(to, condition.to());
        StringBuilder source = new StringBuilder("questionbank.question c");
        List<String> where = new ArrayList<>(List.of("c.parent_id=q.id", "c.deleted_at is null", "c.position=pos - 1"));
        if (nodes) {
            String key = p + "childNodes" + j;
            params.addValue(key, condition.nodeIds());
            source.append(" join questionbank.question_knowledge ck on ck.question_id=c.id");
            where.add("ck.knowledge_item_id in (:" + key + ")");
        }
        if (condition.answerType() != null) {
            String key = p + "childType" + j;
            params.addValue(key, condition.answerType().name());
            where.add("c.type = :" + key);
        }
        if (difficulty) {
            String key = p + "childLevel" + j;
            params.addValue(key, levelId.get());
            where.add("c.level_item_id = :" + key);
        }
        if (shape) {
            source.append(" join questionbank.question_version cv on cv.question_id=c.id "
                    + "and cv.version_no=q.current_version_no");
            where.add(shapePredicate("c.type", "cv.snapshot", p + "childCondShape" + j, condition.itemShape(), params));
        }
        return "(q.type = 'QUESTION_SET' and not exists (select 1 from generate_series(:" + from + ", :" + to
                + ") pos where not exists (select 1 from " + source + " where " + String.join(" and ", where) + ")))";
    }

    /**
     * A set stays only when one knowledge subtree holds a node of EVERY live child (a MAPID SOURCE rule: the
     * children carry the same code, a descendant of it counts). Standalone questions are not affected.
     */
    private static void addEveryChildSameNode(List<String> parts, MapSqlParameterSource params,
            String prefix, List<List<UUID>> groups, boolean enabled) {
        if (!enabled || groups == null || groups.isEmpty()) return;
        List<String> alternatives = new ArrayList<>();
        for (int j = 0; j < groups.size(); j++) {
            if (groups.get(j).isEmpty()) continue;
            String key = prefix + j;
            params.addValue(key, groups.get(j));
            alternatives.add("not exists (select 1 from questionbank.question c "
                    + "where c.parent_id=q.id and c.deleted_at is null and not exists "
                    + "(select 1 from questionbank.question_knowledge ck where ck.question_id=c.id "
                    + "and ck.knowledge_item_id in (:" + key + ")))");
        }
        parts.add(alternatives.isEmpty() ? "false"
                : "(q.type <> 'QUESTION_SET' or (" + String.join(" or ", alternatives) + "))");
    }

    private static void addEveryChildKnowledge(List<String> parts, MapSqlParameterSource params,
            String key, List<List<UUID>> groups, boolean enabled) {
        if (!enabled || groups == null || groups.isEmpty()) return;
        List<UUID> nodes = groups.stream().flatMap(List::stream).distinct().toList();
        if (nodes.isEmpty()) {
            parts.add("false");
        } else {
            params.addValue(key, nodes);
            parts.add("(q.type <> 'QUESTION_SET' or not exists (select 1 from questionbank.question c "
                    + "where c.parent_id=q.id and c.deleted_at is null and not exists "
                    + "(select 1 from questionbank.question_knowledge ck where ck.question_id=c.id "
                    + "and ck.knowledge_item_id in (:" + key + "))))");
        }
    }

    private void addTagGroup(List<String> parts, MapSqlParameterSource params, String key, List<String> codes) {
        if (codes == null || codes.isEmpty()) return;
        List<UUID> ids = codes.stream().map(c -> catalog.findActiveItem("QUESTION_TAG", c))
                .flatMap(java.util.Optional::stream).map(CatalogItemView::id).toList();
        if (ids.isEmpty()) {
            parts.add("false");
        } else {
            params.addValue(key, ids);
            parts.add("exists (select 1 from questionbank.question_tag t "
                    + "where t.question_id=q.id and t.tag_item_id in (:" + key + "))");
        }
    }

    private static void addKnowledgeGroup(List<String> parts, MapSqlParameterSource params, String prefix,
            List<List<UUID>> groups) {
        if (groups == null || groups.isEmpty()) return;
        List<String> alternatives = new ArrayList<>();
        for (int j = 0; j < groups.size(); j++) {
            List<UUID> group = groups.get(j);
            if (group.isEmpty()) {
                alternatives.add("false");
                continue;
            }
            String key = prefix + j;
            params.addValue(key, group);
            alternatives.add("exists (select 1 from questionbank.question_knowledge k "
                    + "join questionbank.question x on x.id=k.question_id "
                    + "where (x.id=q.id or (x.parent_id=q.id and x.deleted_at is null)) "
                    + "and k.knowledge_item_id in (:" + key + "))");
        }
        parts.add("(" + String.join(" or ", alternatives) + ")");
    }

    /**
     * A candidate carrying an excluded node is dropped: the question itself, or for a set any live child (or the
     * set root), exactly the rows the scope filter reads, so a set with one excluded child goes as a whole.
     */
    private static void addExcludedKnowledge(List<String> parts, MapSqlParameterSource params, String key,
            List<UUID> excluded) {
        if (excluded == null || excluded.isEmpty()) return;
        params.addValue(key, excluded);
        parts.add("not exists (select 1 from questionbank.question_knowledge k "
                + "join questionbank.question x on x.id=k.question_id "
                + "where (x.id=q.id or (x.parent_id=q.id and x.deleted_at is null)) "
                + "and k.knowledge_item_id in (:" + key + "))");
    }

    private static boolean hasUnitRules(UnitRules rules) {
        return rules != null && (!rules.answerTypes().isEmpty()
                || !rules.optionsIn().isEmpty() || !rules.statementsIn().isEmpty());
    }

    private void addUnitRules(List<String> parts, MapSqlParameterSource params, String prefix, UnitRules rules) {
        if (!rules.answerTypes().isEmpty()) {
            params.addValue(prefix + "Types", rules.answerTypes().stream().map(Enum::name).toList());
        }
        if (!rules.optionsIn().isEmpty()) {
            params.addValue(prefix + "Options", rules.optionsIn());
        }
        if (!rules.statementsIn().isEmpty()) {
            params.addValue(prefix + "Statements", rules.statementsIn());
        }
        String rootExpr = unitRulesExpression("q.type", "v.snapshot", prefix, rules);
        String childExpr = unitRulesExpression("c.type", "cv.snapshot", prefix, rules);
        boolean needsChildSnapshot = !rules.optionsIn().isEmpty() || !rules.statementsIn().isEmpty();
        String childJoin = needsChildSnapshot
                ? " left join questionbank.question_version cv on cv.question_id=c.id and cv.version_no=q.current_version_no"
                : "";
        parts.add("((q.type <> 'QUESTION_SET' and " + rootExpr + ") or "
                + "(q.type = 'QUESTION_SET' and not exists (select 1 from questionbank.question c" + childJoin
                + " where c.parent_id=q.id and c.deleted_at is null and not (" + childExpr + "))))");
    }

    private static String unitRulesExpression(String typeCol, String snapshotCol, String prefix, UnitRules rules) {
        List<String> checks = new ArrayList<>();
        if (!rules.answerTypes().isEmpty()) {
            checks.add(typeCol + " in (:" + prefix + "Types)");
        }
        if (!rules.optionsIn().isEmpty()) {
            checks.add("(" + typeCol + " <> 'SINGLE_CHOICE' or "
                    + jsonArrayLength(snapshotCol, "{body,options}") + " in (:" + prefix + "Options))");
        }
        if (!rules.statementsIn().isEmpty()) {
            checks.add("(" + typeCol + " <> 'TRUE_FALSE' or "
                    + jsonArrayLength(snapshotCol, "{body,statements}") + " in (:" + prefix + "Statements))");
        }
        return "(" + String.join(" and ", checks) + ")";
    }

    private static boolean hasShape(QuestionSourcePort.ItemShape shape) {
        return shape != null && (shape.statements() != null || shape.leftItems() != null
                || shape.rightItems() != null || shape.options() != null
                || !shape.statementsIn().isEmpty() || !shape.optionsIn().isEmpty());
    }

    private static String jsonArrayLength(String snapshot, String path) {
        return "case when jsonb_typeof(" + snapshot + " #> '" + path
                + "') = 'array' then jsonb_array_length(" + snapshot + " #> '" + path + "') else 0 end";
    }

    private String shapePredicate(String type, String snapshot, String prefix,
                                  QuestionSourcePort.ItemShape shape, MapSqlParameterSource params) {
        List<String> parts = new ArrayList<>();
        if (shape.statements() != null) {
            params.addValue(prefix + "statements", shape.statements());
            parts.add(type + " = 'TRUE_FALSE' and " + jsonArrayLength(snapshot, "{body,statements}")
                    + " = :" + prefix + "statements");
        }
        if (!shape.statementsIn().isEmpty()) {
            params.addValue(prefix + "statementsIn", shape.statementsIn());
            parts.add(type + " = 'TRUE_FALSE' and " + jsonArrayLength(snapshot, "{body,statements}")
                    + " in (:" + prefix + "statementsIn)");
        }
        if (shape.leftItems() != null) {
            params.addValue(prefix + "left", shape.leftItems());
            parts.add(type + " = 'MATCHING' and " + jsonArrayLength(snapshot, "{body,left}")
                    + " = :" + prefix + "left");
        }
        if (shape.rightItems() != null) {
            params.addValue(prefix + "right", shape.rightItems());
            parts.add(type + " = 'MATCHING' and " + jsonArrayLength(snapshot, "{body,right}")
                    + " = :" + prefix + "right");
        }
        if (shape.options() != null) {
            params.addValue(prefix + "options", shape.options());
            parts.add(type + " in ('SINGLE_CHOICE','MULTIPLE_CHOICE') and "
                    + jsonArrayLength(snapshot, "{body,options}") + " = :" + prefix + "options");
        }
        if (!shape.optionsIn().isEmpty()) {
            params.addValue(prefix + "optionsIn", shape.optionsIn());
            parts.add(type + " in ('SINGLE_CHOICE','MULTIPLE_CHOICE') and "
                    + jsonArrayLength(snapshot, "{body,options}") + " in (:" + prefix + "optionsIn)");
        }
        return parts.isEmpty() ? "true" : String.join(" and ", parts);
    }

    private String units() {
        return """
                raw_units as (
                  select r.id root_id, r.current_version_no version_no, r.type root_type,
                         r.id unit_id, null::text reference, r.type answer_type,
                         r.grade_item_id grade_id, r.level_item_id level_id,
                         r.grade_item_id own_grade_id, r.level_item_id own_level_id,
                         r.competency_item_id competency_id, r.points, 0::bigint unit_order,
                         r.snapshot unit_snapshot
                  from roots r where r.type not in ('QUESTION_SET','CLOZE')
                  union all
                  select r.id, r.current_version_no, r.type, c.id, null::text, c.type,
                         coalesce(c.grade_item_id,r.grade_item_id), coalesce(c.level_item_id,r.level_item_id),
                         c.grade_item_id, c.level_item_id,
                         coalesce(c.competency_item_id,r.competency_item_id), c.points, c.position::bigint,
                         coalesce(cv.snapshot, '{}'::jsonb)
                  from roots r join questionbank.question c on c.parent_id=r.id and c.deleted_at is null
                  left join questionbank.question_version cv
                    on cv.question_id=c.id and cv.version_no=r.current_version_no
                  where r.type='QUESTION_SET'
                  union all
                  select r.id, r.current_version_no, r.type, r.id, b.value->>'id', 'CLOZE',
                         r.grade_item_id, r.level_item_id,
                         r.grade_item_id, r.level_item_id,
                         r.competency_item_id,
                         (b.value->>'points')::numeric, b.ordinality, r.snapshot
                  from roots r cross join lateral jsonb_array_elements(r.snapshot #> '{body,blanks}') with ordinality b(value, ordinality)
                  where r.type='CLOZE'
                ),
                units as (
                  select raw_units.*,
                         case when answer_type = 'TRUE_FALSE' then case when jsonb_typeof(unit_snapshot #> '{body,statements}') = 'array'
                                   then jsonb_array_length(unit_snapshot #> '{body,statements}') else 0 end
                              when answer_type = 'MATCHING' then coalesce(jsonb_array_length(unit_snapshot #> '{body,left}'), 0)
                              else 1 end command_count,
                         case when answer_type = 'TRUE_FALSE' and jsonb_typeof(unit_snapshot #> '{body,statements}') = 'array'
                              then jsonb_array_length(unit_snapshot #> '{body,statements}') end statement_count,
                         case when answer_type = 'MATCHING' then jsonb_array_length(unit_snapshot #> '{body,left}') end left_count,
                         case when answer_type = 'MATCHING' then jsonb_array_length(unit_snapshot #> '{body,right}') end right_count,
                         case when answer_type = 'SHORT_ANSWER' then unit_snapshot #>> '{body,answerFormat}' end answer_format,
                         coalesce(jsonb_array_length(unit_snapshot #> '{attachmentIds}'), 0) > 0 has_attachment
                  from raw_units
                )
                """;
    }

    private String candidateRoots(Filter filter, MapSqlParameterSource params, int limit) {
        String pred = predicate(filter, 0, params);
        params.addValue("limit", limit);
        return """
                with roots as (
                  select q.id, q.current_version_no, q.type, q.code, q.grade_item_id, q.level_item_id,
                         q.competency_item_id, q.points, q.task_type_item_id,
                         coalesce(v.snapshot #>> '{body,scoringRule}', v.snapshot #>> '{body,scoringMethod}') scoring_rule,
                         v.snapshot #>> '{body,scoringMethod}' root_tf_method,
                         (v.snapshot #> '{body,scoreTable}')::text root_tf_table,
                         v.snapshot #>> '{body,scoringRule}' root_mc_rule,
                         case when q.type = 'TRUE_FALSE' then case when jsonb_typeof(v.snapshot #> '{body,statements}') = 'array'
                                   then jsonb_array_length(v.snapshot #> '{body,statements}') else 0 end
                              when q.type = 'MATCHING' then coalesce(jsonb_array_length(v.snapshot #> '{body,left}'), 0)
                              else 1 end root_command_count,
                         case when q.type = 'TRUE_FALSE' and jsonb_typeof(v.snapshot #> '{body,statements}') = 'array'
                              then jsonb_array_length(v.snapshot #> '{body,statements}') end root_statement_count,
                         case when q.type = 'MATCHING' then jsonb_array_length(v.snapshot #> '{body,left}') end root_left_count,
                         case when q.type = 'MATCHING' then jsonb_array_length(v.snapshot #> '{body,right}') end root_right_count,
                         case when q.type = 'SHORT_ANSWER' then v.snapshot #>> '{body,answerFormat}' end root_answer_format,
                         coalesce(jsonb_array_length(v.snapshot #> '{attachmentIds}'), 0) > 0 root_has_attachment,
                         case when q.type = 'CLOZE' then v.snapshot #> '{body,blanks}' end cloze_blanks
                  from questionbank.question q
                  join questionbank.question_version v on v.question_id = q.id and v.version_no = q.current_version_no
                  where q.parent_id is null and q.deleted_at is null and q.status = 'READY' and ("""
                + pred + ") order by q.id limit :limit), ";
    }

    private String candidateUnits() {
        return """
                units as (
                  select r.id root_id, r.current_version_no version_no, r.type root_type,
                         r.id unit_id, null::text reference, r.type answer_type,
                         r.grade_item_id grade_id, r.level_item_id level_id,
                         r.grade_item_id own_grade_id, r.level_item_id own_level_id,
                         r.competency_item_id competency_id, r.points, 0::bigint unit_order,
                         r.task_type_item_id, r.code root_code, r.code unit_code,
                         r.scoring_rule, r.root_tf_method, r.root_tf_table, r.root_mc_rule,
                         r.root_tf_method unit_tf_method, r.root_tf_table unit_tf_table, r.root_mc_rule unit_mc_rule,
                         r.root_command_count command_count, r.root_statement_count statement_count,
                         r.root_left_count left_count, r.root_right_count right_count,
                         r.root_answer_format answer_format, r.root_has_attachment has_attachment
                  from roots r where r.type not in ('QUESTION_SET','CLOZE')
                  union all
                  select r.id, r.current_version_no, r.type, c.id, null::text, c.type,
                         coalesce(c.grade_item_id, r.grade_item_id), coalesce(c.level_item_id, r.level_item_id),
                         c.grade_item_id, c.level_item_id,
                         coalesce(c.competency_item_id, r.competency_item_id), c.points, c.position::bigint,
                         r.task_type_item_id, r.code, c.code,
                         r.scoring_rule, r.root_tf_method, r.root_tf_table, r.root_mc_rule,
                         cv.snapshot #>> '{body,scoringMethod}',
                         (cv.snapshot #> '{body,scoreTable}')::text,
                         cv.snapshot #>> '{body,scoringRule}',
                         case when c.type = 'TRUE_FALSE' then case when jsonb_typeof(cv.snapshot #> '{body,statements}') = 'array'
                                   then jsonb_array_length(cv.snapshot #> '{body,statements}') else 0 end
                              when c.type = 'MATCHING' then coalesce(jsonb_array_length(cv.snapshot #> '{body,left}'), 0)
                              else 1 end,
                         case when c.type = 'TRUE_FALSE' and jsonb_typeof(cv.snapshot #> '{body,statements}') = 'array'
                              then jsonb_array_length(cv.snapshot #> '{body,statements}') end,
                         case when c.type = 'MATCHING' then jsonb_array_length(cv.snapshot #> '{body,left}') end,
                         case when c.type = 'MATCHING' then jsonb_array_length(cv.snapshot #> '{body,right}') end,
                         case when c.type = 'SHORT_ANSWER' then cv.snapshot #>> '{body,answerFormat}' end,
                         coalesce(jsonb_array_length(cv.snapshot #> '{attachmentIds}'), 0) > 0
                  from roots r
                  join questionbank.question c on c.parent_id = r.id and c.deleted_at is null
                  left join questionbank.question_version cv
                    on cv.question_id = c.id and cv.version_no = r.current_version_no
                  where r.type = 'QUESTION_SET'
                  union all
                  select r.id, r.current_version_no, r.type, r.id, b.value->>'id', 'CLOZE',
                         r.grade_item_id, r.level_item_id,
                         r.grade_item_id, r.level_item_id,
                         r.competency_item_id,
                         (b.value->>'points')::numeric, b.ordinality,
                         r.task_type_item_id, r.code, r.code,
                         r.scoring_rule, r.root_tf_method, r.root_tf_table, r.root_mc_rule,
                         r.root_tf_method, r.root_tf_table, r.root_mc_rule,
                         1, null::integer, null::integer, null::integer, null::text, r.root_has_attachment
                  from roots r
                  cross join lateral jsonb_array_elements(r.cloze_blanks) with ordinality b(value, ordinality)
                  where r.type = 'CLOZE'
                ),
                unit_mapids as (
                  select k.question_id, array_agg(k.knowledge_item_id order by k.knowledge_item_id) mapids
                  from questionbank.question_knowledge k
                  join (select distinct unit_id from units) du on du.unit_id = k.question_id
                  group by k.question_id
                )
                """;
    }
}
