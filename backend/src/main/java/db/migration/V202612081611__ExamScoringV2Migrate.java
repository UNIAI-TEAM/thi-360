package db.migration;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;
import vn.unicom.thi360.exam.domain.scoring.ExamScoringSheet;
import vn.unicom.thi360.exam.domain.scoring.ScoringCatalog;
import vn.unicom.thi360.exam.domain.scoring.ScoringDefaults;
import vn.unicom.thi360.exam.domain.scoring.ScoringPositions;
import vn.unicom.thi360.exam.domain.scoring.ScoringStatus;
import vn.unicom.thi360.exam.domain.scoring.ScoringSync;
import vn.unicom.thi360.exam.spi.ScoringRule;
import vn.unicom.thi360.exam.spi.ScoringSettings;

/**
 * UNI-1744 v2: chuyển biểu điểm bản nháp dạng dòng cũ (UNI-3061 {@code rows/scopeRules}) sang mô hình mặc định + ghi
 * đè cấp phần/môn theo dạng câu (quyết định Lead #1). Nếu trong một phần cùng dạng câu có các dòng khác điểm nhau thì
 * dùng cách nhập "Tổng điểm phần" khi giữ được đúng tổng; còn không thì giữ dòng đầu và đánh dấu "Cần kiểm tra lại".
 * Phiên bản đã công bố ({@code exam_version.config->'scoring'}) và lượt thi đã sinh giữ nguyên bản chụp cũ.
 */
public class V202612081611__ExamScoringV2Migrate extends BaseJavaMigration {

    private static final Logger log = LoggerFactory.getLogger(V202612081611__ExamScoringV2Migrate.class);
    private static final ObjectMapper JSON = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    @Override
    public void migrate(Context context) throws Exception {
        Connection connection = context.getConnection();
        ScoringCatalog catalog = ScoringCatalog.standard();
        int migratedExams = 0;
        int flaggedNeedsReviewExams = 0;
        try (PreparedStatement read = connection.prepareStatement(
                "SELECT x.exam_id, x.sheet::text, s.parts::text, k.code AS kind_code "
                        + "FROM exam.exam_scoring x "
                        + "JOIN exam.exam e ON e.id = x.exam_id "
                        + "JOIN exam.exam_structure s ON s.exam_id = x.exam_id "
                        + "LEFT JOIN catalog.catalog_item k ON k.id = e.kind_item_id");
                ResultSet rows = read.executeQuery();
                PreparedStatement update = connection.prepareStatement(
                        "UPDATE exam.exam_scoring SET sheet = CAST(? AS jsonb) WHERE exam_id = ?");
                PreparedStatement updateStructure = connection.prepareStatement(
                        "UPDATE exam.exam_structure SET parts = CAST(? AS jsonb) WHERE exam_id = ?")) {
            int updatedStructures = 0;
            while (rows.next()) {
                UUID examId = rows.getObject("exam_id", UUID.class);
                JsonNode rawSheet = JSON.readTree(rows.getString(2));
                // Bỏ qua nếu đã là biểu điểm v2 (có overrides và không còn rows/scopeRules).
                if (!rawSheet.has("rows") && !rawSheet.has("scopeRules")) continue;
                String rawParts = rows.getString(3);
                ExamStructureDocument doc = document(rawParts);
                String kindCode = rows.getString("kind_code");
                ConversionResult converted = convertLegacy(rawSheet, doc, kindCode, catalog);
                migratedExams++;
                if (converted.sheet().tracks().stream().anyMatch(ExamScoringSheet.ReviewTrack::isNeedsReview)) {
                    flaggedNeedsReviewExams++;
                }
                update.setString(1, JSON.writeValueAsString(converted.sheet()));
                update.setObject(2, examId);
                update.addBatch();
                if (!converted.preservedBlockPoints().isEmpty()) {
                    JsonNode updatedParts = applyBlockPointsToParts(JSON.readTree(rawParts),
                            converted.preservedBlockPoints());
                    if (updatedParts != null) {
                        updateStructure.setString(1, JSON.writeValueAsString(updatedParts));
                        updateStructure.setObject(2, examId);
                        updateStructure.addBatch();
                        updatedStructures++;
                    }
                }
            }
            update.executeBatch();
            if (updatedStructures > 0) updateStructure.executeBatch();
        }
        if (migratedExams > 0) {
            log.info("ExamScoringV2Migrate: migrated {} legacy exam scoring sheets ({} flagged needsReview)",
                    migratedExams, flaggedNeedsReviewExams);
        }
    }

    record ConversionResult(ExamScoringSheet sheet, Map<String, BigDecimal> preservedBlockPoints) {
        ExamStructureDocument applyTo(ExamStructureDocument doc) {
            if (preservedBlockPoints.isEmpty()) return doc;
            return ScoringSync.mapBlocks(doc, block -> {
                if (Boolean.TRUE.equals(block.omitted())) return block;
                BigDecimal pts = preservedBlockPoints.get(block.id());
                return pts == null ? block : ScoringSync.withPoints(block, pts);
            });
        }
    }

    static ExamScoringSheet convertLegacySheet(JsonNode raw, ExamStructureDocument doc, String kindCode,
            ScoringCatalog catalog) throws Exception {
        return convertLegacy(raw, doc, kindCode, catalog).sheet();
    }

    static ConversionResult convertLegacy(JsonNode raw, ExamStructureDocument doc, String kindCode,
            ScoringCatalog catalog) throws Exception {
        ExamScoringSheet.Source source = raw.hasNonNull("source")
                ? JSON.treeToValue(raw.get("source"), ExamScoringSheet.Source.class) : null;
        String effectiveKind = kindCode != null ? kindCode : (source == null ? null : source.kindCode());
        ScoringRule examRule = raw.hasNonNull("examRule")
                ? JSON.treeToValue(raw.get("examRule"), ScoringRule.class) : null;
        ScoringSettings settings = raw.hasNonNull("settings")
                ? JSON.treeToValue(raw.get("settings"), ScoringSettings.class) : ScoringSettings.defaults();

        Map<String, JsonNode> legacyRowByBlock = new LinkedHashMap<>();
        if (raw.path("rows").isArray()) {
            for (JsonNode r : raw.path("rows")) {
                if (r.hasNonNull("blockId")) legacyRowByBlock.put(r.get("blockId").asText(), r);
            }
        }
        // Tương thích bản UNI-3061 có scopeRules (cấp phần hoặc cấp section).
        Map<String, ScoringRule> scopeRuleBySection = new LinkedHashMap<>();
        Map<String, ScoringRule> scopeRuleByPart = new LinkedHashMap<>();
        if (raw.path("scopeRules").isArray()) {
            for (JsonNode sr : raw.path("scopeRules")) {
                if (!sr.hasNonNull("rule") || !sr.hasNonNull("partId")) continue;
                ScoringRule rule = JSON.treeToValue(sr.get("rule"), ScoringRule.class);
                if (rule == null) continue;
                String pId = sr.get("partId").asText();
                String sId = sr.hasNonNull("sectionId") ? sr.get("sectionId").asText() : null;
                if (sId != null && !sId.isBlank()) scopeRuleBySection.put(pId + "|" + sId, rule);
                else scopeRuleByPart.put(pId, rule);
            }
        }
        Map<String, ScoringPositions.Position> posByBlock = new LinkedHashMap<>();
        for (ScoringPositions.Position pos : ScoringPositions.of(doc)) {
            posByBlock.put(pos.blockId(), pos);
        }

        List<ExamScoringSheet.Override> overrides = new ArrayList<>();
        List<ExamScoringSheet.ReviewTrack> tracks = new ArrayList<>();
        Map<String, Boolean> seenKeys = new LinkedHashMap<>();
        Map<String, BigDecimal> preservedBlockPoints = new LinkedHashMap<>();

        for (ScoringPositions.Cell cell : ScoringPositions.cells(doc)) {
            boolean anyNeedsReview = false;
            boolean anyGroupTotal = false;
            List<ScoringRule> rules = new ArrayList<>();
            Map<String, BigDecimal> cellBlockPoints = new LinkedHashMap<>();
            ScoringStatus worstStatus = null;
            BigDecimal sumTotal = BigDecimal.ZERO;
            boolean allTotalsKnown = true;

            for (String blockId : cell.blockIds()) {
                JsonNode r = legacyRowByBlock.get(blockId);
                ScoringPositions.Position pos = posByBlock.get(blockId);
                if (r != null) {
                    if (r.path("needsReview").asBoolean(false)) anyNeedsReview = true;
                    ScoringStatus st = mapStatus(r.path("basis").asText(null));
                    worstStatus = ScoringStatus.worst(worstStatus, st);
                }
                ScoringRule rule = null;
                if (r != null && r.hasNonNull("rule")) {
                    rule = JSON.treeToValue(r.get("rule"), ScoringRule.class);
                } else if (pos != null) {
                    if (pos.sectionId() != null) {
                        rule = scopeRuleBySection.get(pos.partId() + "|" + pos.sectionId());
                    }
                    if (rule == null) rule = scopeRuleByPart.get(pos.partId());
                }
                if (rule != null) {
                    rule = rule.forChild(cell.questionType());
                    BigDecimal groupTotal = r != null && r.hasNonNull("groupTotal")
                            ? r.get("groupTotal").decimalValue() : null;
                    if (groupTotal != null) anyGroupTotal = true;
                    BigDecimal eachMax = groupTotal != null && pos != null && pos.scoredCount() != null
                            && pos.scoredCount() > 0
                            ? groupTotal.divide(BigDecimal.valueOf(pos.scoredCount()), 10,
                                    java.math.RoundingMode.HALF_UP).stripTrailingZeros()
                            : rule.maxPerQuestion(pos == null ? cell.unitsPerQuestion() : pos.unitsPerQuestion());
                    rules.add(rule);
                    if (pos != null && !pos.omitted() && eachMax != null && eachMax.signum() > 0) {
                        BigDecimal perStructure = pos.block().questionType() == vn.unicom.thi360.questionbank.spi.QuestionType.CLOZE
                                && pos.unitsPerQuestion() != null && pos.unitsPerQuestion() > 0
                                ? eachMax.divide(BigDecimal.valueOf(pos.unitsPerQuestion()), 10,
                                        java.math.RoundingMode.HALF_UP).stripTrailingZeros()
                                : eachMax.stripTrailingZeros();
                        cellBlockPoints.put(blockId, perStructure);
                    }
                    if (groupTotal != null) {
                        sumTotal = sumTotal.add(groupTotal);
                    } else if (eachMax != null && pos != null && pos.scoredCount() != null) {
                        sumTotal = sumTotal.add(eachMax.multiply(BigDecimal.valueOf(pos.scoredCount())));
                    } else {
                        allTotalsKnown = false;
                    }
                }
            }

            ScoringCatalog.ResolvedDefault kindDef = catalog.resolve(effectiveKind, cell.questionType());
            String ovKey = ExamScoringSheet.Override.keyOf(ExamScoringSheet.OverrideScope.PART,
                    cell.partId(), cell.subjectCode(), cell.questionType());

            if (!rules.isEmpty() && !seenKeys.containsKey(ovKey)) {
                ScoringRule first = rules.getFirst();
                boolean sameMode = rules.stream().allMatch(candidate -> candidate.mode() == first.mode());
                boolean uniform = !anyGroupTotal
                        && rules.stream().allMatch(candidate -> ScoringDefaults.rulesEquivalent(candidate, first));

                if (uniform) {
                    if (kindDef == null || !ScoringDefaults.rulesEquivalent(first, kindDef.rule())) {
                        String matchedTpl = matchTemplateCode(first, catalog);
                        seenKeys.put(ovKey, Boolean.TRUE);
                        overrides.add(new ExamScoringSheet.Override(
                                ExamScoringSheet.OverrideScope.PART, cell.partId(), cell.subjectCode(),
                                cell.questionType(), matchedTpl != null ? null : first, matchedTpl,
                                ExamScoringSheet.InputMode.PER_QUESTION, null,
                                worstStatus != null ? worstStatus : ScoringStatus.CONVENTION,
                                "Chuyển đổi từ biểu điểm cũ"));
                    }
                } else if (sameMode && allTotalsKnown && sumTotal.signum() > 0
                        && ScoringDefaults.supportsPartTotal(first.mode())) {
                    seenKeys.put(ovKey, Boolean.TRUE);
                    overrides.add(new ExamScoringSheet.Override(
                            ExamScoringSheet.OverrideScope.PART, cell.partId(), cell.subjectCode(),
                            cell.questionType(), ScoringDefaults.shellForPartTotal(first), null,
                            ExamScoringSheet.InputMode.PART_TOTAL, sumTotal.stripTrailingZeros(),
                            worstStatus != null ? worstStatus : ScoringStatus.CONVENTION,
                            "Chuyển đổi từ biểu điểm cũ (tổng phần)"));
                    if (!anyGroupTotal && cellBlockPoints.size() > 1) {
                        preservedBlockPoints.putAll(cellBlockPoints);
                    }
                } else {
                    seenKeys.put(ovKey, Boolean.TRUE);
                    overrides.add(new ExamScoringSheet.Override(
                            ExamScoringSheet.OverrideScope.PART, cell.partId(), cell.subjectCode(),
                            cell.questionType(), first, null, ExamScoringSheet.InputMode.PER_QUESTION, null,
                            worstStatus != null ? worstStatus : ScoringStatus.CONVENTION,
                            "Chuyển đổi từ biểu điểm cũ"));
                    anyNeedsReview = true;
                }
            }

            tracks.add(new ExamScoringSheet.ReviewTrack(cell.partId(), cell.subjectCode(), cell.questionType(),
                    anyNeedsReview ? Boolean.TRUE : null, cell.fingerprint(), null));
        }

        return new ConversionResult(new ExamScoringSheet(source, examRule, overrides, tracks, settings),
                preservedBlockPoints);
    }

    /** Ghi điểm từng khối của dữ liệu cũ vào JSON cấu trúc (chỉ khi khác hoặc đang thiếu) để PART_TOTAL giữ đúng trọng số từng khối. */
    private static JsonNode applyBlockPointsToParts(JsonNode root, Map<String, BigDecimal> pointsByBlock) {
        JsonNode parts = root.isArray() ? root : root.path("parts");
        if (!parts.isArray()) return null;
        boolean changed = false;
        for (JsonNode part : parts) {
            changed |= patchSections(part.path("sections"), pointsByBlock);
            changed |= patchSections(part.path("subjectPool"), pointsByBlock);
            if (part.path("options").isArray()) {
                for (JsonNode opt : part.path("options")) {
                    changed |= patchSections(opt.path("sections"), pointsByBlock);
                    changed |= patchBlocks(opt.path("blocks"), pointsByBlock);
                }
            }
        }
        return changed ? root : null;
    }

    private static boolean patchSections(JsonNode sections, Map<String, BigDecimal> pointsByBlock) {
        if (!sections.isArray()) return false;
        boolean changed = false;
        for (JsonNode sec : sections) {
            changed |= patchBlocks(sec.path("blocks"), pointsByBlock);
        }
        return changed;
    }

    private static boolean patchBlocks(JsonNode blocks, Map<String, BigDecimal> pointsByBlock) {
        if (!blocks.isArray()) return false;
        boolean changed = false;
        for (JsonNode block : blocks) {
            if (!block.isObject() || block.path("omitted").asBoolean(false)) continue;
            String id = block.path("id").asText(null);
            BigDecimal pts = id == null ? null : pointsByBlock.get(id);
            if (pts == null) continue;
            JsonNode cur = block.get("requiredPointsPerQuestion");
            if (cur == null || cur.isNull() || cur.decimalValue().compareTo(pts) != 0) {
                BigDecimal plain = pts.scale() < 0 ? pts.setScale(0) : pts;
                ((com.fasterxml.jackson.databind.node.ObjectNode) block).put("requiredPointsPerQuestion", plain);
                changed = true;
            }
        }
        return changed;
    }

    private static String matchTemplateCode(ScoringRule rule, ScoringCatalog catalog) {
        if (rule == null || catalog == null) return null;
        for (ScoringCatalog.TemplateEntry tpl : catalog.allTemplates()) {
            if (ScoringDefaults.rulesEquivalent(rule, tpl.rule())) return tpl.code();
        }
        return null;
    }

    private static ScoringStatus mapStatus(String legacyBasis) {
        if (legacyBasis == null) return null;
        return switch (legacyBasis) {
            case "DOCUMENTED", "OFFICIAL" -> ScoringStatus.OFFICIAL;
            case "INCOMPLETE", "UNDEFINED" -> ScoringStatus.UNDEFINED;
            default -> ScoringStatus.CONVENTION;
        };
    }

    private static ExamStructureDocument document(String raw) throws Exception {
        JsonNode node = JSON.readTree(raw);
        if (node.isArray()) node = JSON.createObjectNode().set("parts", node);
        return JSON.treeToValue(node, ExamStructureDocument.class);
    }
}
