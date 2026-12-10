package vn.unicom.thi360.exam.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Array;
import java.sql.PreparedStatement;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.audit.spi.AuditEvent;
import vn.unicom.thi360.audit.spi.AuditRecorder;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.exam.api.ExamErrorCodes;
import vn.unicom.thi360.exam.api.ExamPublishRequest;
import vn.unicom.thi360.exam.api.ExamPublishResponse;
import vn.unicom.thi360.exam.domain.ExamKindProfile;
import vn.unicom.thi360.exam.domain.ExamKindStructureRules;
import vn.unicom.thi360.exam.domain.ExamStructureCodec;
import vn.unicom.thi360.exam.infrastructure.ExamKindProfileRepository;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort;
import vn.unicom.thi360.questionbank.spi.QuestionUsageKind;
import vn.unicom.thi360.shared.api.BusinessRuleException;
import vn.unicom.thi360.shared.api.ConflictException;
import vn.unicom.thi360.shared.api.FieldError;
import vn.unicom.thi360.shared.api.NotFoundException;
import vn.unicom.thi360.shared.api.VersionConflictException;
import vn.unicom.thi360.shared.idempotency.IdempotentCommand;
import vn.unicom.thi360.shared.ids.Ids;
import vn.unicom.thi360.shared.security.CurrentUserProvider;
import vn.unicom.thi360.shared.web.AppMessages;
import vn.unicom.thi360.catalog.spi.CatalogItemView;

@Service
public class ExamPublishService {
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final ExamCheckValidity validity;
    private final QuestionSourcePort source;
    private final CatalogLookup catalog;
    private final IdempotentCommand idempotency;
    private final CurrentUserProvider currentUser;
    private final AuditRecorder audit;
    private final Clock clock;
    private final ExamListingChecks listingChecks;
    private final AppMessages messages;
    private final ExamEventOutbox events;
    private final ExamKindProfileRepository profiles;
    private final ExamScoringService scoring;

    public ExamPublishService(JdbcTemplate jdbc, ObjectMapper mapper, ExamCheckValidity validity,
            QuestionSourcePort source, CatalogLookup catalog, IdempotentCommand idempotency, CurrentUserProvider currentUser,
            AuditRecorder audit, Clock clock, ExamListingChecks listingChecks, AppMessages messages,
            ExamEventOutbox events, ExamKindProfileRepository profiles, ExamScoringService scoring) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.validity = validity;
        this.source = source;
        this.catalog = catalog;
        this.idempotency = idempotency;
        this.currentUser = currentUser;
        this.audit = audit;
        this.clock = clock;
        this.listingChecks = listingChecks;
        this.messages = messages;
        this.events = events;
        this.profiles = profiles;
        this.scoring = scoring;
    }

    @Transactional
    public ExamPublishResponse publish(UUID examId, String key, ExamPublishRequest request) {
        return idempotency.execute(key, "exam.publish", examId, request, ExamPublishResponse.class,
                () -> publishOnce(examId, request));
    }

    private ExamPublishResponse publishOnce(UUID examId, ExamPublishRequest request) {
        var rows = jdbc.query("SELECT revision, name, kind_item_id, timing, duration_minutes, build_mode FROM exam.exam WHERE id = ? AND deleted_at IS NULL FOR UPDATE",
                (rs, n) -> new ExamRow(rs.getLong(1), rs.getString(2), rs.getObject(3, UUID.class),
                        rs.getString(4), rs.getObject(5, Integer.class), rs.getString(6)), examId);
        if (rows.isEmpty()) throw new NotFoundException("Exam not found");
        ExamRow exam = rows.getFirst();
        if (exam.revision() != request.expectedRevision()) throw new VersionConflictException(ExamErrorCodes.REVISION_CONFLICT, null);
        Set<String> selected = new LinkedHashSet<>(request.pathIds());
        if (selected.isEmpty()) throw new BusinessRuleException(ExamErrorCodes.NO_PATH_SELECTED, null);
        if (selected.contains(null) || selected.contains("")) throw new BusinessRuleException(ExamErrorCodes.PATH_NOT_VALID, null);
        var checks = jdbc.query("SELECT id, result::text, witness::text FROM exam.exam_check_run WHERE exam_id = ?",
                (rs, n) -> new CheckRow(rs.getObject(1, UUID.class), json(rs.getString(2)), json(rs.getString(3))), examId);
        if (checks.isEmpty()) throw checkRequired("NO_CHECK");
        CheckRow check = checks.getFirst();
        var initial = validity.assess(List.of(examId)).get(examId);
        if (initial == null || initial.invalidReason() != null) {
            throw checkRequired(initial == null ? "NO_CHECK" : initial.invalidReason());
        }
        Set<String> valid = new LinkedHashSet<>();
        Set<String> allPaths = new LinkedHashSet<>();
        List<JsonNode> selectedPaths = new ArrayList<>();
        for (JsonNode path : check.result().path("paths")) {
            String id = path.path("pathId").asText();
            allPaths.add(id);
            if ("VALID".equals(path.path("result").asText())) valid.add(id);
            if (selected.contains(id)) selectedPaths.add(path);
        }
        if (!valid.containsAll(selected)) throw new BusinessRuleException(ExamErrorCodes.PATH_NOT_VALID, null);
        // ADV:CR-4:21 / R6-1: evidence saved before the exam-level rule (or kept by a scoped check, which never replaces
        // the whole-exam result) must not authorize a draft that the rule now refuses. The locked live draft decides;
        // frozen versions are never read here.
        JsonNode document = json(jdbc.queryForObject("SELECT parts::text FROM exam.exam_structure WHERE exam_id = ?", String.class, examId));
        var structure = new ExamStructureCodec(mapper).read(document);
        if (ExamStoredIdCollision.find(structure).isPresent()) throw checkRequired("RULES_CHANGED");
        // FTM R-16: the same for a VALID result saved before the rule, at the subjects of the selected paths.
        if (!"REVIEW".equals(exam.buildMode()) && SectionRowDifficulty.find(structure).stream()
                .anyMatch(mismatch -> selectedPaths.stream().anyMatch(path -> !path.has("subjects")
                        || path.path("subjects").findValuesAsText("sectionId").contains(mismatch.sectionId())))) throw checkRequired("RULES_CHANGED");
        List<QuestionSourcePort.VersionKey> picks = new ArrayList<>();
        Set<String> witnessed = new LinkedHashSet<>();
        for (JsonNode path : check.witness()) {
            String id = witnessPathId(path.path("path"));
            if (!selected.contains(id)) continue;
            witnessed.add(id);
            collectPicks(path.path("witness"), picks);
            for (JsonNode selection : path.path("selections")) collectPicks(selection.path("witness"), picks);
        }
        if (!witnessed.containsAll(selected)) throw new IllegalStateException("Missing published path witness");
        try {
            source.recordUsage(examId, QuestionUsageKind.PUBLISH_WITNESS, picks);
        } catch (IllegalStateException e) {
            if (!"Question no longer exists".equals(e.getMessage())) throw e;
            var stale = validity.assess(List.of(examId)).get(examId);
            if (stale != null && "SOURCE_CHANGED".equals(stale.invalidReason())) throw checkRequired("SOURCE_CHANGED");
            throw e;
        }
        var snapshot = new ExamVersionSnapshot(mapper);
        long materializationRevision = catalog.revision();
        var allCombinations = snapshot.combinations(document, allPaths, exam.kindId(), catalog);
        if (catalog.revision() != materializationRevision) throw checkRequired("CONFIG_CHANGED");
        var assessment = validity.assess(List.of(examId)).get(examId);
        if (assessment == null || assessment.invalidReason() != null) {
            throw checkRequired(assessment == null ? "NO_CHECK" : assessment.invalidReason());
        }
        if (catalog.revision() != materializationRevision) throw checkRequired("CONFIG_CHANGED");
        UUID actor = currentUser.requireCurrentUser().id();
        int version = jdbc.queryForObject("SELECT COALESCE(MAX(version_no), 0) + 1 FROM exam.exam_version WHERE exam_id = ?", Integer.class, examId);
        List<ExamPublishResponse.KeptPath> kept = new ArrayList<>();
        var versions = jdbc.query("SELECT version_no, serving_path_ids FROM exam.exam_version WHERE exam_id = ? AND state = 'SERVING' ORDER BY version_no",
                (rs, n) -> new VersionPaths(rs.getInt(1), List.of((String[]) rs.getArray(2).getArray())), examId);
        ExamKindStructureRules rules = exam.kindId() == null ? null
                : profiles.findById(exam.kindId()).map(ExamKindProfile::getStructureRules).orElse(null);
        String quotas = snapshot.resolvedQuotas(document, selected, rules).toString();
        var extra = snapshot.selectedCombinations(allCombinations, selected);
        extra.set("omittedGroups", snapshot.omittedGroups(document));
        // The default mode is not stored, so a STANDARD exam's snapshot is unchanged and a snapshot without the key is STANDARD.
        if (!"STANDARD".equals(exam.buildMode())) extra.put("buildMode", exam.buildMode());
        // kindCode is the navigation discriminator of the port; frozen so it never depends on the catalog afterwards.
        String kindCode = catalog.findItem(exam.kindId()).map(CatalogItemView::code).orElse(null);
        if (kindCode != null) extra.put("kindCode", kindCode);
        extra.set("examQuotas", json(jdbc.queryForObject("SELECT exam_quotas::text FROM exam.exam_structure WHERE exam_id = ?", String.class, examId)));
        // UNI-3061: the scoring sheet is frozen with the version; a sheet with missing/unconfirmed rules blocks publishing.
        extra.set("scoring", scoring.publishSnapshot(examId));
        String extraConfig = extra.toString();
        String snapshotParts = snapshot.parts(document, check.result(), check.witness(), selected, exam.timing(), exam.durationMinutes()).toString();
        String configSql = "(jsonb_build_object('code', e.code, 'name', e.name, 'description', e.description, 'instructions', e.instructions, 'kindItemId', e.kind_item_id, 'scope', e.scope, 'partCode', e.part_code, 'subjectItemId', e.subject_item_id, 'templateCode', e.template_code, 'structureYear', e.structure_year, 'matrixYear', e.matrix_year, 'yearsConfirmed', e.years_confirmed, 'timing', e.timing, 'navigationMode', e.navigation_mode, 'durationMinutes', e.duration_minutes, 'maxScore', e.max_score, 'referenceMax', e.reference_max, 'practiceScoring', e.practice_scoring, 'coverAssetId', e.cover_asset_id, 'kindProfile', jsonb_build_object('scopes', p.scopes, 'templateBy', p.template_by, 'timing', p.timing, 'maxScore', p.max_score, 'referenceMax', p.reference_max, 'practiceScoring', p.practice_scoring, 'trueFalseScoring', p.tf_scoring, 'multipleChoiceRule', p.mc_rule), "
                + "'listing', " + ExamListingSnapshot.WORKING_JSON_SQL + ", 'resolvedQuotas', ?::jsonb) || "
                + ExamPartCodes.configSql("e") + ")";
        String effectiveKindCode = kindCode == null ? "" : kindCode;
        Set<Integer> matchingVersions = new LinkedHashSet<>(jdbc.queryForList(
                "SELECT v.version_no FROM exam.exam_version v JOIN exam.exam e ON e.id = v.exam_id "
                + "JOIN exam.exam_structure s ON s.exam_id = e.id LEFT JOIN exam.exam_kind_profile p ON p.exam_item_id = e.kind_item_id "
                + "WHERE (" + ExamListingSnapshot.comparable(ExamNavigationRules.withEffectiveNavigationModeSql("v.config", "v.parts"))
                + " - 'resolvedQuotas' - 'combinations') = "
                + "(" + ExamListingSnapshot.comparable("(" + configSql + " || ?::jsonb)") + " - 'resolvedQuotas' - 'combinations') "
                + "AND jsonb_set(v.parts, '{parts}', COALESCE((SELECT jsonb_agg(p.value - 'paths' ORDER BY p.ordinality) "
                + "FROM jsonb_array_elements(v.parts->'parts') WITH ORDINALITY p(value, ordinality)), '[]'::jsonb)) = s.parts "
                + "AND NOT EXISTS (SELECT 1 FROM jsonb_array_elements(?::jsonb->'combinations') c "
                + "WHERE EXISTS (SELECT 1 FROM unnest(v.serving_path_ids) path "
                + "WHERE ((c->>'partId') || ':' || (c->>'code')) = ANY(string_to_array(path, '+'))) "
                + "AND NOT (COALESCE(v.config->'combinations','[]'::jsonb) @> jsonb_build_array(c))) AND e.id = ?",
                Integer.class, effectiveKindCode, quotas, extraConfig, extraConfig, examId));
        Set<String> alreadyServing = new LinkedHashSet<>();
        for (VersionPaths old : versions) {
            if (matchingVersions.contains(old.version())) alreadyServing.addAll(old.paths());
        }
        // E24 first: a serving path that is missing or INVALID in the fresh check is named even when nothing changed (R2-3).
        List<FieldError> blocking = allPathsBlockers(document, selected, valid, allPaths, versions);
        if (blocksServing(blocking)) throw allPathsRequired(blocking);
        if (alreadyServing.containsAll(selected)) throw new ConflictException(ExamErrorCodes.NOTHING_TO_PUBLISH);
        if (!blocking.isEmpty()) throw allPathsRequired(blocking);
        requireSellableListing(examId);
        for (VersionPaths old : versions) {
            List<String> remaining = old.paths().stream().filter(path -> !selected.contains(path)).toList();
            for (String path : remaining) kept.add(new ExamPublishResponse.KeptPath(path, old.version()));
            jdbc.update(connection -> {
                PreparedStatement ps = connection.prepareStatement("UPDATE exam.exam_version SET serving_path_ids = ?, state = ? WHERE exam_id = ? AND version_no = ?");
                ps.setArray(1, connection.createArrayOf("text", remaining.toArray()));
                ps.setString(2, remaining.isEmpty() ? "RETIRED" : "SERVING");
                ps.setObject(3, examId);
                ps.setInt(4, old.version());
                return ps;
            });
        }
        String sql = "INSERT INTO exam.exam_version (id, exam_id, version_no, config, parts, published_path_ids, serving_path_ids, check_run_id, state, status, published_at, published_by, note) "
                + "SELECT ?, e.id, ?, " + configSql + " || ?::jsonb, ?::jsonb, ?, ?, ?, 'SERVING', 'PUBLISHED', ?, ?, ? FROM exam.exam e JOIN exam.exam_structure s ON s.exam_id = e.id LEFT JOIN exam.exam_kind_profile p ON p.exam_item_id = e.kind_item_id WHERE e.id = ?";
        Instant now = Instant.now(clock);
        int inserted = jdbc.update(connection -> {
            PreparedStatement ps = connection.prepareStatement(sql);
            Array paths = connection.createArrayOf("text", selected.toArray());
            ps.setObject(1, Ids.newId());
            ps.setInt(2, version);
            ps.setString(3, quotas);
            ps.setString(4, extraConfig);
            ps.setString(5, snapshotParts);
            ps.setArray(6, paths);
            ps.setArray(7, paths);
            ps.setObject(8, check.id());
            ps.setObject(9, java.sql.Timestamp.from(now));
            ps.setObject(10, actor);
            ps.setString(11, request.note());
            ps.setObject(12, examId);
            return ps;
        });
        if (inserted != 1) throw new IllegalStateException("Exam structure missing");
        jdbc.update("INSERT INTO exam.exam_block_ref (id, exam_id, version_no, block_id, part_id, option_code, section_id, subject_item_id, question_type, answer_types, knowledge_item_ids, knowledge_mode, knowledge_inherited, tag_item_ids, competency_item_ids, required_points, combination_item_id) "
                + "SELECT gen_random_uuid(), exam_id, ?, block_id, part_id, option_code, section_id, subject_item_id, question_type, answer_types, knowledge_item_ids, knowledge_mode, knowledge_inherited, tag_item_ids, competency_item_ids, required_points, combination_item_id FROM exam.exam_block_ref WHERE exam_id = ? AND version_no IS NULL", version, examId);
        String allCombinationsJson = allCombinations.toString();
        Set<String> published = new LinkedHashSet<>(jdbc.queryForList(
                "SELECT DISTINCT unnest(old.serving_path_ids) FROM exam.exam_version old "
                + "JOIN exam.exam_version current ON current.exam_id = old.exam_id AND current.version_no = ? "
                + "WHERE old.exam_id = ? AND ("
                + ExamListingSnapshot.comparable(ExamNavigationRules.withEffectiveNavigationModeSql("old.config", "old.parts"))
                + " - 'resolvedQuotas' - 'combinations') = "
                + "(" + ExamListingSnapshot.comparable("current.config") + " - 'resolvedQuotas' - 'combinations') "
                + "AND jsonb_set(old.parts, '{parts}', COALESCE((SELECT jsonb_agg(p.value - 'paths' ORDER BY p.ordinality) "
                + "FROM jsonb_array_elements(old.parts->'parts') WITH ORDINALITY p(value, ordinality)), '[]'::jsonb)) = "
                + "jsonb_set(current.parts, '{parts}', COALESCE((SELECT jsonb_agg(p.value - 'paths' ORDER BY p.ordinality) "
                + "FROM jsonb_array_elements(current.parts->'parts') WITH ORDINALITY p(value, ordinality)), '[]'::jsonb)) "
                + "AND NOT EXISTS (SELECT 1 FROM jsonb_array_elements(COALESCE(old.config->'combinations','[]'::jsonb)) c "
                + "WHERE EXISTS (SELECT 1 FROM unnest(old.serving_path_ids) path "
                + "WHERE ((c->>'partId') || ':' || (c->>'code')) = ANY(string_to_array(path, '+'))) "
                + "AND NOT (?::jsonb->'combinations' @> jsonb_build_array(c)))",
                String.class, version, examId, effectiveKindCode, allCombinationsJson));
        jdbc.update("UPDATE exam.exam SET status = 'PUBLISHED', serving_version = ?, has_unpublished_changes = ?, updated_at = ?, updated_by = ?, revision = revision + 1 WHERE id = ?",
                version, !published.containsAll(allPaths), java.sql.Timestamp.from(now), actor, examId);
        // In this transaction, so a rollback takes the event with it and a replayed key (stored response) writes none.
        events.published(examId, version);
        audit.record(AuditEvent.success("EXAM", "EXAM.PUBLISH", "exam", examId.toString(), exam.name(),
                java.util.Map.of("version", version, "pathIds", List.copyOf(selected))));
        return new ExamPublishResponse(examId, version, List.copyOf(selected), kept);
    }

    /**
     * E24, BS 8, AD-60, UNI-3180: every exam with a choice part resolves choices after the attempt starts, so it
     * publishes every valid path of the latest check and EVERY path still serving in one version, the first publish
     * included. A serving path is never dropped because the fresh check no longer lists it or no longer finds it VALID:
     * the refusal names it so the admin knows what to fix. A path that is neither valid nor serving may stay out.
     */
    private List<FieldError> allPathsBlockers(JsonNode structure, Set<String> selected, Set<String> valid,
            Set<String> allPaths, List<VersionPaths> serving) {
        if (!choiceAfterStart(structure)) return List.of();
        Set<String> servingPaths = new LinkedHashSet<>();
        for (VersionPaths version : serving) servingPaths.addAll(version.paths());
        List<FieldError> blocking = new ArrayList<>();
        for (String path : servingPaths) {
            if (selected.contains(path)) continue;
            String code = !allPaths.contains(path) ? "PATH_SERVING_MISSING_FROM_CHECK"
                    : valid.contains(path) ? "PATH_VALID_NOT_SELECTED" : "PATH_SERVING_INVALID";
            blocking.add(new FieldError("pathIds", code, path));
        }
        for (String path : valid) {
            if (!selected.contains(path) && !servingPaths.contains(path)) {
                blocking.add(new FieldError("pathIds", "PATH_VALID_NOT_SELECTED", path));
            }
        }
        return blocking;
    }

    private BusinessRuleException allPathsRequired(List<FieldError> blocking) {
        return new BusinessRuleException(ExamErrorCodes.PUBLISH_ALL_PATHS_REQUIRED,
                messages.get(ExamErrorCodes.PUBLISH_ALL_PATHS_REQUIRED), blocking);
    }

    /** A serving path that the fresh check lost or finds INVALID: reported even when the configuration is unchanged (R2-3). */
    private static boolean blocksServing(List<FieldError> blocking) {
        return blocking.stream().anyMatch(error -> !"PATH_VALID_NOT_SELECTED".equals(error.code()));
    }

    /** Every exam with a choice part (codeSource, CHOICE mode, or options) chooses after the attempt starts (UNI-3180). */
    static boolean choiceAfterStart(JsonNode structure) {
        for (JsonNode part : structure.path("parts")) {
            if (part.hasNonNull("codeSource")) return true;
            if ("CHOICE".equals(part.path("participation").path("mode").asText())) return true;
            if (part.path("options").isArray() && !part.path("options").isEmpty()) return true;
        }
        return false;
    }

    /** The listing rules run last, so every refusal that existed before keeps its code (EX-1, TM 6.2). */
    private void requireSellableListing(UUID examId) {
        var errors = listingChecks.issues(examId).stream().filter(ExamListingCheck::blocks).toList();
        if (errors.isEmpty()) return;
        var first = errors.getFirst();
        throw new BusinessRuleException(first.code(), messages.get(first.code(), first.minPriceVnd()),
                errors.stream().map(issue -> new FieldError(issue.field(), issue.code(),
                        messages.get(issue.code(), issue.minPriceVnd()))).toList());
    }

    private static ConflictException checkRequired(String reason) {
        return new ConflictException(ExamErrorCodes.CHECK_REQUIRED, null, List.of(new FieldError("reason", reason, reason)));
    }

    private JsonNode json(String value) {
        try { return mapper.readTree(value); }
        catch (JsonProcessingException e) { throw new IllegalStateException("Invalid check result", e); }
    }

    private static String witnessPathId(JsonNode path) {
        List<String> ids = new ArrayList<>();
        for (JsonNode choice : path.path("chosen")) ids.add(choice.path("optionId").asText());
        return ids.isEmpty() ? "default" : String.join("+", ids);
    }

    private static void collectPicks(JsonNode node, List<QuestionSourcePort.VersionKey> picks) {
        if (node.isArray()) {
            for (JsonNode child : node) collectPicks(child, picks);
        } else if (node.isObject()) {
            if (node.hasNonNull("questionId") && node.hasNonNull("versionNo")) {
                picks.add(new QuestionSourcePort.VersionKey(UUID.fromString(node.path("questionId").asText()), node.path("versionNo").asInt()));
            } else {
                node.elements().forEachRemaining(child -> collectPicks(child, picks));
            }
        }
    }

    private record ExamRow(long revision, String name, UUID kindId, String timing, Integer durationMinutes, String buildMode) { }
    private record CheckRow(UUID id, JsonNode result, JsonNode witness) { }
    private record VersionPaths(int version, List<String> paths) { }
}
