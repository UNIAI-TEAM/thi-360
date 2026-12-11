package vn.unicom.thi360.exam.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.sql.Array;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.catalog.spi.CatalogItemView;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.exam.domain.BlockCounts;
import vn.unicom.thi360.exam.domain.ExamPart;
import vn.unicom.thi360.exam.domain.ExamPartOption;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.ExamStructureCodec;
import vn.unicom.thi360.exam.domain.ParticipationMode;
import vn.unicom.thi360.exam.domain.QuestionBlock;
import vn.unicom.thi360.exam.domain.QuotaEnforcement;
import vn.unicom.thi360.exam.domain.ResolvedCounts;
import vn.unicom.thi360.exam.domain.TopicMatrixRow;
import vn.unicom.thi360.exam.domain.TopicQuota;
import vn.unicom.thi360.exam.spi.PublishedExamPort;
import vn.unicom.thi360.questionbank.spi.QuestionType;

/**
 * {@link PublishedExamPort} over {@code exam.exam_version}. Everything comes from the frozen snapshot (config and
 * parts), including the kind code of versions published after EX-1; the only live reads are the exam status, read in
 * the same statement as the serving versions so one answer never mixes two moments, and the catalog code of the exam
 * kind for a version that predates {@code kindCode} in the snapshot. The parts are projected, not copied: blocks,
 * quotas, matrices, knowledge scopes and witnesses stay behind.
 */
@Service
public class PublishedExamReader implements PublishedExamPort {
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final CatalogLookup catalog;
    private final ExamCoverService covers;
    private final ExamStructureCodec codec;

    public PublishedExamReader(JdbcTemplate jdbc, ObjectMapper mapper, CatalogLookup catalog, ExamCoverService covers) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.catalog = catalog;
        this.covers = covers;
        this.codec = new ExamStructureCodec(mapper);
    }

    private record Row(int version, String state, String status, Instant publishedAt, String config, String parts,
                       List<String> publishedPaths, List<String> servingPaths, String examStatus) { }

    @Override
    @Transactional(readOnly = true)
    public Optional<VersionKey> findVersionKeyById(UUID versionId) {
        if (versionId == null) {
            return Optional.empty();
        }
        return jdbc.query(
                "SELECT exam_id, version_no FROM exam.exam_version WHERE id = ?",
                (rs, n) -> new VersionKey(rs.getObject("exam_id", UUID.class), rs.getInt("version_no")),
                versionId).stream().findFirst();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<ServingExam> findServing(UUID examId) {
        // One statement, one snapshot: the exam status and the serving versions cannot come from different moments.
        List<Row> serving = rows("WHERE v.exam_id = ? AND v.state = 'SERVING' AND e.deleted_at IS NULL AND e.status <> 'DRAFT' ORDER BY v.version_no DESC", examId);
        if (serving.isEmpty()) return Optional.empty();
        PublishedVersion latest = version(examId, serving.getFirst());
        Map<String, ServingPath> paths = new LinkedHashMap<>();
        for (Row row : serving) {
            JsonNode parts = json(row.parts()).path("parts");
            JsonNode config = json(row.config());
            for (String pathId : row.servingPaths()) {
                paths.putIfAbsent(pathId, servingPath(row, parts, config, pathId));
            }
        }
        return Optional.of(new ServingExam(examId, serving.getFirst().examStatus(), latest, List.copyOf(paths.values())));
    }

    /** A serving path from the version that serves it: choices, totals, per-part totals and its combinations (R2-4). */
    private ServingPath servingPath(Row row, JsonNode parts, JsonNode config, String pathId) {
        List<ServingPathPart> pathParts = new ArrayList<>();
        boolean complete = true;
        Integer questions = 0;
        BigDecimal points = BigDecimal.ZERO;
        Integer minutes = 0;
        for (JsonNode part : parts) {
            JsonNode entry = null;
            for (JsonNode candidate : part.path("paths")) {
                if (pathId.equals(candidate.path("pathId").asText())) entry = candidate;
            }
            if (entry == null) {
                complete = false;
                continue;
            }
            Integer partQuestions = integer(entry, "questionCount");
            BigDecimal partPoints = decimal(entry, "maxPoints");
            Integer partMinutes = integer(entry, "durationMinutes");
            pathParts.add(new ServingPathPart(text(part, "id"), text(part, "name"), partQuestions, partPoints, partMinutes));
            questions = questions == null || partQuestions == null ? null : questions + partQuestions;
            points = points == null || partPoints == null ? null : points.add(partPoints);
            minutes = minutes == null || partMinutes == null ? null : minutes + partMinutes;
        }
        if (!complete || pathParts.isEmpty()) {
            questions = null;
            points = null;
            minutes = null;
        }
        // A SHARED clock is the exam's; the snapshot only repeats it on a single-part exam.
        if ("SHARED".equals(text(config, "timing")) && minutes == null && complete) minutes = integer(config, "durationMinutes");
        List<String> selected = Arrays.asList(pathId.split("\\+", -1));
        List<Combination> combinations = new ArrayList<>();
        for (JsonNode combination : config.path("combinations")) {
            if (selected.contains(combination.path("partId").asText() + ":" + combination.path("code").asText())) {
                combinations.add(combination(combination));
            }
        }
        return new ServingPath(pathId, row.version(), choices(parts, config, pathId), questions, points, minutes,
                List.copyOf(pathParts), List.copyOf(combinations));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<PublishedVersion> loadVersion(UUID examId, int versionNo) {
        return rows("WHERE v.exam_id = ? AND v.version_no = " + versionNo, examId).stream().findFirst()
                .map(row -> version(examId, row));
    }

    @Override
    @Transactional(readOnly = true)
    public Map<VersionKey, String> loadPartNames(Collection<VersionKey> keys) {
        if (keys == null || keys.isEmpty()) {
            return Map.of();
        }
        Set<UUID> examIds = new LinkedHashSet<>();
        for (VersionKey key : keys) {
            if (key != null && key.examId() != null) {
                examIds.add(key.examId());
            }
        }
        if (examIds.isEmpty()) {
            return Map.of();
        }

        Map<UUID, Map<Integer, String>> partsByExamAndVersion = new HashMap<>(examIds.size() * 2);
        Map<UUID, String> latestServingPartsByExam = new HashMap<>(examIds.size() * 2);
        UUID[] idArray = examIds.toArray(UUID[]::new);

        jdbc.query(
                "SELECT v.exam_id, v.version_no, v.state, e.status, v.parts::text "
                        + "FROM exam.exam_version v "
                        + "JOIN exam.exam e ON e.id = v.exam_id "
                        + "WHERE v.exam_id = ANY(?) AND v.config->>'scope' = 'PART' "
                        + "ORDER BY v.exam_id, v.version_no DESC",
                ps -> {
                    Array sqlArray = ps.getConnection().createArrayOf("uuid", idArray);
                    ps.setArray(1, sqlArray);
                },
                rs -> {
                    UUID examId = rs.getObject(1, UUID.class);
                    int versionNo = rs.getInt(2);
                    String state = rs.getString(3);
                    String examStatus = rs.getString(4);
                    String partsJson = rs.getString(5);
                    if (examId == null || partsJson == null) {
                        return;
                    }
                    partsByExamAndVersion
                            .computeIfAbsent(examId, ignored -> new HashMap<>())
                            .put(versionNo, partsJson);
                    if ("SERVING".equals(state) && !"DRAFT".equals(examStatus)) {
                        latestServingPartsByExam.putIfAbsent(examId, partsJson);
                    }
                });

        Map<VersionKey, String> resolved = new LinkedHashMap<>();
        Map<String, String> parsedCache = new HashMap<>();
        for (VersionKey key : keys) {
            if (key == null || key.examId() == null || resolved.containsKey(key)) {
                continue;
            }
            Map<Integer, String> byVersion = partsByExamAndVersion.get(key.examId());
            String partsJson = key.versionNo() > 0 && byVersion != null ? byVersion.get(key.versionNo()) : null;
            if (partsJson == null) {
                partsJson = latestServingPartsByExam.get(key.examId());
            }
            if (partsJson == null) {
                continue;
            }
            String partName = parsedCache.computeIfAbsent(partsJson, this::extractPartNamesFromSnapshot);
            if (!partName.isEmpty()) {
                resolved.put(key, partName);
            }
        }
        return resolved;
    }

    @Override
    @Transactional(readOnly = true)
    public Map<VersionKey, String> loadBuildModes(Collection<VersionKey> keys) {
        if (keys == null || keys.isEmpty()) {
            return Map.of();
        }
        Set<UUID> examIds = new LinkedHashSet<>();
        for (VersionKey key : keys) {
            if (key != null && key.examId() != null) {
                examIds.add(key.examId());
            }
        }
        if (examIds.isEmpty()) {
            return Map.of();
        }

        Map<UUID, Map<Integer, String>> byExamAndVersion = new HashMap<>(examIds.size() * 2);
        Map<UUID, String> fallbackByExam = new HashMap<>(examIds.size() * 2);
        UUID[] idArray = examIds.toArray(UUID[]::new);

        jdbc.query(
                "SELECT e.id, v.version_no, COALESCE(NULLIF(v.config->>'buildMode', ''), e.build_mode, 'STANDARD'), "
                        + "COALESCE(e.build_mode, 'STANDARD') "
                        + "FROM exam.exam e "
                        + "LEFT JOIN exam.exam_version v ON v.exam_id = e.id "
                        + "WHERE e.id = ANY(?) "
                        + "ORDER BY e.id, v.version_no DESC NULLS LAST",
                ps -> ps.setArray(1, ps.getConnection().createArrayOf("uuid", idArray)),
                rs -> {
                    UUID examId = rs.getObject(1, UUID.class);
                    Integer versionNo = rs.getObject(2, Integer.class);
                    String versionBuildMode = rs.getString(3);
                    String examBuildMode = rs.getString(4);
                    if (examId == null) {
                        return;
                    }
                    if (examBuildMode != null && !examBuildMode.isBlank()) {
                        fallbackByExam.putIfAbsent(examId, examBuildMode);
                    }
                    if (versionNo != null && versionBuildMode != null && !versionBuildMode.isBlank()) {
                        byExamAndVersion
                                .computeIfAbsent(examId, ignored -> new HashMap<>())
                                .put(versionNo, versionBuildMode);
                    }
                });

        Map<VersionKey, String> resolved = new LinkedHashMap<>();
        for (VersionKey key : keys) {
            if (key == null || key.examId() == null || resolved.containsKey(key)) {
                continue;
            }
            Map<Integer, String> byVersion = byExamAndVersion.get(key.examId());
            String buildMode = key.versionNo() > 0 && byVersion != null ? byVersion.get(key.versionNo()) : null;
            if (buildMode == null) {
                buildMode = fallbackByExam.get(key.examId());
            }
            if (buildMode != null && !buildMode.isBlank()) {
                resolved.put(key, buildMode);
            }
        }
        return resolved;
    }

    private String extractPartNamesFromSnapshot(String partsJson) {
        JsonNode parts = json(partsJson).path("parts");
        if (!parts.isArray() || parts.isEmpty()) {
            return "";
        }
        record OrderedPartName(Integer order, String name) { }
        List<OrderedPartName> ordered = new ArrayList<>(parts.size());
        for (JsonNode part : parts) {
            String name = text(part, "name");
            if (name != null && !name.isBlank()) {
                ordered.add(new OrderedPartName(integer(part, "order"), name.trim()));
            }
        }
        ordered.sort(Comparator.comparing(OrderedPartName::order, Comparator.nullsLast(Comparator.naturalOrder())));
        return ordered.stream().map(OrderedPartName::name).collect(Collectors.joining(", "));
    }

    /**
     * UNI-3061: the scoring frozen with the version. A version published before scoring existed (and not backfilled)
     * has none: its attempts keep the old grading by question points.
     */
    @Override
    @Transactional(readOnly = true)
    public Optional<PublishedScoring> loadScoring(UUID examId, int versionNo) {
        List<String> found = jdbc.queryForList("SELECT (v.config->'scoring')::text FROM exam.exam_version v "
                + "WHERE v.exam_id = ? AND v.version_no = ? AND v.config->'scoring' IS NOT NULL", String.class, examId, versionNo);
        if (found.isEmpty() || found.getFirst() == null) return Optional.empty();
        return Optional.of(vn.unicom.thi360.exam.domain.scoring.ScoringSnapshot.read(mapper, json(found.getFirst())));
    }

    @Override
    @Transactional(readOnly = true)
    public boolean cardDetails(UUID examId) {
        return Boolean.TRUE.equals(jdbc.query("SELECT p.structure_rules IS NOT NULL FROM exam.exam e "
                + "JOIN exam.exam_kind_profile p ON p.exam_item_id = e.kind_item_id WHERE e.id = ?",
                rs -> rs.next() ? rs.getBoolean(1) : Boolean.FALSE, examId));
    }

    @Override
    @Transactional(readOnly = true)
    public List<UUID> listPublishedExamIds() {
        return jdbc.queryForList("SELECT e.id FROM exam.exam e WHERE e.deleted_at IS NULL AND e.status IN ('PUBLISHED', 'DISCONTINUED') "
                + "AND EXISTS (SELECT 1 FROM exam.exam_version v WHERE v.exam_id = e.id) ORDER BY e.code", UUID.class);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<CoverImage> openCover(UUID assetId) {
        return covers.open(assetId).map(cover -> new CoverImage(cover.contentType(), cover.content()));
    }

    @Override
    @Transactional(readOnly = true)
    public Map<VersionKey, List<RequiredGroup>> requiredGroups(Collection<VersionKey> keys) {
        if (keys == null || keys.isEmpty()) {
            return Map.of();
        }
        Set<VersionKey> uniqueKeys = new LinkedHashSet<>();
        Set<UUID> examIds = new LinkedHashSet<>();
        for (VersionKey key : keys) {
            if (key != null && key.examId() != null && key.versionNo() > 0) {
                uniqueKeys.add(key);
                examIds.add(key.examId());
            }
        }
        if (uniqueKeys.isEmpty()) {
            return Map.of();
        }

        UUID[] idArray = examIds.toArray(UUID[]::new);
        Map<VersionKey, String> partsByKey = new HashMap<>(uniqueKeys.size() * 2);
        jdbc.query(
                "SELECT v.exam_id, v.version_no, v.parts::text FROM exam.exam_version v WHERE v.exam_id = ANY(?)",
                ps -> ps.setArray(1, ps.getConnection().createArrayOf("uuid", idArray)),
                rs -> {
                    VersionKey key = new VersionKey(rs.getObject(1, UUID.class), rs.getInt(2));
                    if (uniqueKeys.contains(key)) {
                        String partsJson = rs.getString(3);
                        if (partsJson != null) {
                            partsByKey.put(key, partsJson);
                        }
                    }
                });

        Map<VersionKey, List<RequiredGroup>> result = new LinkedHashMap<>();
        for (VersionKey key : uniqueKeys) {
            String partsJson = partsByKey.get(key);
            if (partsJson == null) {
                continue;
            }
            List<RequiredGroup> groups = extractRequiredGroups(key.examId(), key.versionNo(), partsJson);
            if (!groups.isEmpty()) {
                result.put(key, List.copyOf(groups));
            }
        }
        return result;
    }

    @Override
    @Transactional(readOnly = true)
    public List<String> mandatorySubjectCodes(String kindCode) {
        if (kindCode == null || kindCode.isBlank()) {
            return List.of();
        }
        List<String> structures = jdbc.queryForList(
                "SELECT structure::text FROM exam.exam_template "
                        + "WHERE UPPER(kind_code) = UPPER(?) AND scope = 'FULL' AND build_mode = 'STANDARD' AND active = true "
                        + "ORDER BY is_default DESC, structure_year DESC NULLS LAST, code ASC LIMIT 1",
                String.class,
                kindCode.trim());
        if (structures.isEmpty() || structures.getFirst() == null) {
            return List.of();
        }
        List<ExamPart> parts = codec.read(json(structures.getFirst())).parts();
        Set<String> codes = new LinkedHashSet<>();
        for (ExamPart part : parts) {
            if (part.participation() != null && part.participation().mode() == ParticipationMode.CHOICE) {
                continue;
            }
            for (ExamSection section : part.sections()) {
                if (section.subjectCode() != null && !section.subjectCode().isBlank()) {
                    codes.add(section.subjectCode().trim());
                }
            }
        }
        return List.copyOf(codes);
    }

    private List<RequiredGroup> extractRequiredGroups(UUID examId, int versionNo, String partsJson) {
        List<ExamPart> parts = codec.read(json(partsJson)).parts();
        List<RequiredGroup> groups = new ArrayList<>();
        for (ExamPart part : parts) {
            for (ExamSection section : part.sections()) {
                collectRequiredGroups(examId, versionNo, section, groups);
            }
            for (ExamSection section : part.subjectPool()) {
                collectRequiredGroups(examId, versionNo, section, groups);
            }
            for (ExamPartOption option : part.options()) {
                for (ExamSection section : option.sections()) {
                    collectRequiredGroups(examId, versionNo, section, groups);
                }
            }
        }
        return groups;
    }

    private static void collectRequiredGroups(
            UUID examId, int versionNo, ExamSection rawSection, List<RequiredGroup> sink) {
        if (rawSection == null || rawSection.subjectCode() == null || rawSection.subjectCode().isBlank()) {
            return;
        }
        String subjectCode = rawSection.subjectCode().trim();
        ExamSection effective = MapidRuleCompiler.compile(rawSection).effectiveSection();
        for (TopicQuota quota : effective.topicQuotas()) {
            addRequiredQuota(examId, versionNo, subjectCode, quota, sink);
        }
        for (QuestionBlock block : effective.blocks()) {
            if (Boolean.TRUE.equals(block.omitted())) {
                continue;
            }
            for (TopicQuota quota : block.topicQuotas()) {
                addRequiredQuota(examId, versionNo, subjectCode, quota, sink);
            }
        }
        for (TopicMatrixRow row : rawSection.topicMatrix()) {
            if (row.enforcement() != QuotaEnforcement.REFERENCE && !row.nodeIds().isEmpty()) {
                sink.add(new RequiredGroup(
                        examId, versionNo, subjectCode, row.name(), new LinkedHashSet<>(row.nodeIds())));
            }
        }
    }

    private static void addRequiredQuota(
            UUID examId, int versionNo, String subjectCode, TopicQuota quota, List<RequiredGroup> sink) {
        if (quota != null && quota.enforcement() != QuotaEnforcement.REFERENCE && !quota.nodeIds().isEmpty()) {
            sink.add(new RequiredGroup(
                    examId, versionNo, subjectCode, quota.name(), new LinkedHashSet<>(quota.nodeIds())));
        }
    }

    private List<Row> rows(String where, UUID examId) {
        return jdbc.query("SELECT v.version_no, v.state, v.status, v.published_at, v.config::text, v.parts::text, "
                        + "v.published_path_ids, v.serving_path_ids, e.status FROM exam.exam_version v "
                        + "JOIN exam.exam e ON e.id = v.exam_id " + where,
                (rs, n) -> new Row(rs.getInt(1), rs.getString(2), rs.getString(3), rs.getTimestamp(4).toInstant(),
                        rs.getString(5), rs.getString(6), Arrays.asList((String[]) rs.getArray(7).getArray()),
                        Arrays.asList((String[]) rs.getArray(8).getArray()), rs.getString(9)), examId);
    }

    private PublishedVersion version(UUID examId, Row row) {
        JsonNode config = json(row.config());
        JsonNode snapshot = json(row.parts());
        JsonNode parts = snapshot.path("parts");
        List<ExamPart> structure = codec.read(snapshot).parts();
        UUID kind = uuid(config, "kindItemId");
        // Frozen at publish; only a version published before that falls back to the catalog.
        String kindCode = config.hasNonNull("kindCode") ? config.path("kindCode").asText()
                : kind == null ? null : catalog.findItem(kind).map(CatalogItemView::code).orElse(null);
        List<Part> mappedParts = new ArrayList<>();
        for (int i = 0; i < parts.size(); i++) mappedParts.add(part(parts.get(i), structure.get(i)));
        List<Combination> combinations = new ArrayList<>();
        for (JsonNode combination : config.path("combinations")) combinations.add(combination(combination));
        List<OmittedGroup> omitted = new ArrayList<>();
        for (JsonNode group : config.path("omittedGroups")) omitted.add(new OmittedGroup(text(group, "name"), decimal(group, "points")));
        return new PublishedVersion(examId, row.version(), row.state(), row.status(), row.publishedAt(),
                text(config, "code"), text(config, "name"), kind, kindCode, text(config, "scope"), text(config, "partCode"),
                uuid(config, "subjectItemId"), config.hasNonNull("buildMode") ? config.path("buildMode").asText() : "STANDARD",
                text(config, "timing"), integer(config, "durationMinutes"), decimal(config, "maxScore"),
                decimal(config, "referenceMax"), text(config, "practiceScoring"), listing(config),
                List.copyOf(mappedParts), List.copyOf(combinations), List.copyOf(omitted),
                List.copyOf(row.publishedPaths()), List.copyOf(row.servingPaths()), text(config, "instructions"),
                ExamPartCodes.fromConfig(config), text(config, "navigationMode"));
    }

    private Listing listing(JsonNode config) {
        JsonNode listing = config.path("listing");
        if (!listing.isObject()) return null;
        return new Listing(text(listing, "summary"), text(listing, "objectives"), text(listing, "audience"),
                listing.hasNonNull("listPriceVnd") ? listing.path("listPriceVnd").asLong() : null,
                integer(listing, "attemptsGranted"), listing.path("benefitAiExplanation").asBoolean(false),
                listing.path("benefitStrengthWeakness").asBoolean(false),
                text(listing, "benefitNote"), text(listing, "description"),
                uuid(listing, "coverAssetId"));
    }

    private Part part(JsonNode part, ExamPart structure) {
        List<Segment> segments = new ArrayList<>();
        for (JsonNode segment : part.path("displaySegments")) {
            segments.add(new Segment(text(segment, "code"), text(segment, "name"), integer(segment, "fromPosition"),
                    integer(segment, "toPosition"), integer(segment, "commandCount"), decimal(segment, "maxPoints")));
        }
        List<Option> options = new ArrayList<>();
        for (JsonNode option : part.path("options")) {
            List<Integer> counts = null;
            if (option.path("countsByPick").isArray()) {
                counts = new ArrayList<>();
                for (JsonNode count : option.path("countsByPick")) counts.add(count.asInt());
            }
            options.add(new Option(text(option, "id"), text(option, "kind"), text(option, "code"), text(option, "name"),
                    integer(option, "chooseSubjects"), counts == null ? null : List.copyOf(counts), sections(option.path("sections"))));
        }
        List<BlockSummary> blocks = new ArrayList<>();
        for (ExamSection section : structure.sections()) addBlocks(blocks, section, null, section.id());
        for (ExamSection section : structure.subjectPool()) addBlocks(blocks, section, null, section.id());
        for (ExamPartOption option : structure.options()) {
            addBlocks(blocks, optionBlocks(option), option.id(), null);
            for (ExamSection section : option.sections()) addBlocks(blocks, section, option.id(), section.id());
        }
        List<PartPath> paths = new ArrayList<>();
        for (JsonNode path : part.path("paths")) {
            paths.add(new PartPath(text(path, "pathId"), integer(path, "questionCount"), decimal(path, "maxPoints"),
                    integer(path, "durationMinutes")));
        }
        JsonNode participation = part.path("participation");
        return new Part(text(part, "id"), integer(part, "order"), text(part, "name"), integer(part, "durationMinutes"),
                integer(part, "questionCount"), integer(part, "questionCountOnPaper"), integer(part, "questionCountRequired"),
                text(participation, "mode"), integer(participation, "choose"), decimal(part, "maxPoints"),
                List.copyOf(segments), sections(part.path("sections")), sections(part.path("subjectPool")),
                List.copyOf(options), List.copyOf(paths), List.copyOf(blocks));
    }

    /**
     * The blocks of one section (or of one option, with no section) as answer-type rows (AD-77, AD-78, plan P-17): a
     * block carries the questions it takes ({@link BlockCounts#resolve}); an omitted block is carried with
     * {@code omitted = true} and its configured count, so the reader of the port can leave it out of what the learner
     * answers. A block whose count the structure leaves undetermined is left out, never guessed.
     */
    private static void addBlocks(List<BlockSummary> target, ExamSection section, String optionId, String sectionId) {
        ResolvedCounts counts = BlockCounts.resolve(section, null);
        for (QuestionBlock block : section.blocks()) {
            boolean omitted = Boolean.TRUE.equals(block.omitted());
            Integer count = omitted ? BlockCounts.configured(block) : counts.of(block.id());
            if (count == null || count <= 0) continue;
            target.add(new BlockSummary(name(block.questionType()), count, name(block.childAnswerType()), optionId,
                    sectionId, omitted));
        }
    }

    /** The blocks an option holds directly, in a section built only to count them: no target, no remainder guessed. */
    private static ExamSection optionBlocks(ExamPartOption option) {
        return new ExamSection(null, null, null, null, null, null, null, option.blocks());
    }

    private static String name(QuestionType type) {
        return type == null ? null : type.name();
    }

    private static List<Section> sections(JsonNode sections) {
        List<Section> result = new ArrayList<>();
        for (JsonNode section : sections) {
            result.add(new Section(text(section, "id"), text(section, "subjectCode"), integer(section, "questionCount"),
                    section.hasNonNull("audioRequirement") ? section.path("audioRequirement").asText() : "ANY"));
        }
        return List.copyOf(result);
    }

    private static Combination combination(JsonNode combination) {
        List<CombinationSubject> subjects = new ArrayList<>();
        for (JsonNode subject : combination.path("subjects")) {
            subjects.add(new CombinationSubject(text(subject, "code"), text(subject, "name"), subject.path("position").asInt()));
        }
        return new Combination(text(combination, "partId"), text(combination, "code"), text(combination, "name"),
                text(combination, "branch"), integer(combination, "versionNo"), List.copyOf(subjects));
    }

    /** The choices a path stands for: its options by id, and its catalog codes as {@code partId:code}. */
    private static List<PathChoice> choices(JsonNode parts, JsonNode config, String pathId) {
        List<String> selected = Arrays.asList(pathId.split("\\+", -1));
        List<PathChoice> choices = new ArrayList<>();
        for (JsonNode part : parts) {
            String partId = part.path("id").asText();
            for (JsonNode option : part.path("options")) {
                if (selected.contains(option.path("id").asText())) {
                    choices.add(new PathChoice(partId, text(option, "id"), text(option, "kind"), text(option, "code"), text(option, "name")));
                }
            }
            for (JsonNode combination : config.path("combinations")) {
                String code = combination.path("code").asText();
                if (partId.equals(combination.path("partId").asText()) && selected.contains(partId + ":" + code)) {
                    choices.add(new PathChoice(partId, partId + ":" + code, "COMBINATION", code,
                            combination.hasNonNull("name") ? combination.path("name").asText() : code));
                }
            }
        }
        return List.copyOf(choices);
    }

    private JsonNode json(String value) {
        try {
            return mapper.readTree(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Invalid exam version snapshot", e);
        }
    }

    private static String text(JsonNode node, String name) {
        return node.hasNonNull(name) ? node.path(name).asText() : null;
    }

    private static Integer integer(JsonNode node, String name) {
        return node.path(name).isIntegralNumber() ? node.path(name).intValue() : null;
    }

    private static BigDecimal decimal(JsonNode node, String name) {
        return node.path(name).isNumber() ? node.path(name).decimalValue() : null;
    }

    private static UUID uuid(JsonNode node, String name) {
        return node.hasNonNull(name) ? UUID.fromString(node.path(name).asText()) : null;
    }
}
