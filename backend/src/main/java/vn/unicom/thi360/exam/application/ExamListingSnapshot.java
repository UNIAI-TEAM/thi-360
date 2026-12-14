package vn.unicom.thi360.exam.application;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Set;
import java.util.UUID;
import vn.unicom.thi360.exam.api.ExamListingResponse;
import vn.unicom.thi360.shared.storage.FocusPoint;

/**
 * The listing frozen into {@code exam_version.config.listing} at publish and the equivalent SQL
 * representation of the working copy. Comparisons normalize both sides onto {@link #ACTIVE_FIELDS}
 * so historical snapshots with removed keys compare equal to unchanged working copies.
 */
final class ExamListingSnapshot {
    private ExamListingSnapshot() { }

    static final Set<String> ACTIVE_FIELDS = Set.of(
            "examId", "summary", "objectives", "audience", "listPriceVnd", "attemptsGranted",
            "benefitAiExplanation", "benefitStrengthWeakness", "benefitNote",
            "name", "description", "coverAssetId", "coverFocus");

    static final String WORKING_JSON_SQL = "(SELECT jsonb_build_object("
            + "'examId', l.exam_id, 'summary', l.summary, 'objectives', l.objectives, 'audience', l.audience, "
            + "'listPriceVnd', l.list_price_vnd, 'attemptsGranted', l.attempts_granted, "
            + "'benefitAiExplanation', l.benefit_ai_explanation, "
            + "'benefitStrengthWeakness', l.benefit_strength_weakness, "
            + "'benefitNote', l.benefit_note, "
            + "'updatedBy', l.updated_by, 'updatedAt', l.updated_at, "
            + "'name', e.name, 'description', e.description, 'coverAssetId', e.cover_asset_id, "
            + "'coverFocus', CASE WHEN e.cover_asset_id IS NOT NULL "
            + "AND l.cover_focus_x IS NOT NULL AND l.cover_focus_y IS NOT NULL "
            + "THEN jsonb_build_object('x', l.cover_focus_x, 'y', l.cover_focus_y) ELSE NULL END) "
            + "FROM exam.exam_listing l WHERE l.exam_id = e.id)";

    static String comparable(String jsonExpr) {
        return "(SELECT (CASE WHEN jsonb_typeof(t.x->'listing') = 'object' "
                + "THEN jsonb_set(t.x, '{listing}', jsonb_build_object("
                + "'examId', t.x->'listing'->'examId', "
                + "'summary', t.x->'listing'->'summary', "
                + "'objectives', t.x->'listing'->'objectives', "
                + "'audience', t.x->'listing'->'audience', "
                + "'listPriceVnd', t.x->'listing'->'listPriceVnd', "
                + "'attemptsGranted', t.x->'listing'->'attemptsGranted', "
                + "'benefitAiExplanation', t.x->'listing'->'benefitAiExplanation', "
                + "'benefitStrengthWeakness', t.x->'listing'->'benefitStrengthWeakness', "
                + "'benefitNote', t.x->'listing'->'benefitNote', "
                + "'name', t.x->'listing'->'name', "
                + "'description', t.x->'listing'->'description', "
                + "'coverAssetId', t.x->'listing'->'coverAssetId', "
                + "'coverFocus', t.x->'listing'->'coverFocus')) "
                + "ELSE t.x - 'listing' END) - 'kindCode' "
                + "FROM (SELECT " + jsonExpr + " AS x) t)";
    }

    static ExamListingResponse.Sale sale(UUID examId, JsonNode listing) {
        UUID cover = listing.hasNonNull("coverAssetId") ? UUID.fromString(listing.path("coverAssetId").asText()) : null;
        FocusPoint focus = cover == null ? null : readFocus(listing.path("coverFocus"));
        return new ExamListingResponse.Sale(text(listing, "name"), text(listing, "description"), cover,
                cover == null ? null : ExamCoverService.urlOf(examId, cover),
                focus,
                text(listing, "summary"), text(listing, "objectives"), text(listing, "audience"),
                listing.hasNonNull("listPriceVnd") ? listing.path("listPriceVnd").asLong() : null,
                listing.hasNonNull("attemptsGranted") ? listing.path("attemptsGranted").asInt() : null,
                listing.path("benefitAiExplanation").asBoolean(false),
                listing.path("benefitStrengthWeakness").asBoolean(false),
                text(listing, "benefitNote"));
    }

    static FocusPoint readFocus(JsonNode node) {
        if (node == null || !node.isObject()) {
            return null;
        }
        JsonNode x = node.path("x");
        JsonNode y = node.path("y");
        if (!x.isNumber() || !y.isNumber()) {
            return null;
        }
        FocusPoint candidate = new FocusPoint(x.decimalValue(), y.decimalValue());
        return candidate.isValid() ? candidate.normalized() : null;
    }

    private static String text(JsonNode node, String name) {
        return node.hasNonNull(name) ? node.path(name).asText() : null;
    }
}
