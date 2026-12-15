package vn.unicom.thi360.exam.api;

import com.fasterxml.jackson.annotation.JsonIgnore;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;
import vn.unicom.thi360.shared.storage.FocusPoint;

/**
 * Replaces the working listing (TM 6.3). Saving a draft checks types and limits only; an incomplete listing is
 * accepted and blocked later, at publish.
 */
@Schema(name = "UpdateExamListingRequest")
public record UpdateExamListingRequest(
        @Schema(description = "At most 300 characters; blank clears") String summary,
        @Schema(description = "At most 2.000 characters; blank clears") String objectives,
        @Schema(description = "At most 2.000 characters; blank clears") String audience,
        @Schema(description = "VND, 0 or more; null clears") Long listPriceVnd,
        @Schema(description = "1 to 1000; null clears") Integer attemptsGranted,
        @Schema(description = "null counts as false") Boolean benefitAiExplanation,
        @Schema(description = "null counts as false") Boolean benefitStrengthWeakness,
        @Schema(description = "At most 1.000 characters; blank clears") String benefitNote,
        @Schema(description = "exam.description, at most 4.000 characters; blank clears") String description,
        @Schema(description = "A cover uploaded for this exam; null clears") UUID coverAssetId,
        @Schema(description = "Vị trí hiển thị ảnh bìa (0–1); null đặt về giữa", nullable = true,
                requiredMode = Schema.RequiredMode.NOT_REQUIRED)
        FocusPoint coverFocus,
        @Schema(description = "Revision being edited; a different one gives 412 EXAM_REVISION_CONFLICT",
                requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull Long expectedRevision,
        @JsonIgnore @Schema(hidden = true) boolean coverFocusPresent) {

    public UpdateExamListingRequest(
            String summary,
            String objectives,
            String audience,
            Long listPriceVnd,
            Integer attemptsGranted,
            Boolean benefitAiExplanation,
            Boolean benefitStrengthWeakness,
            String benefitNote,
            String description,
            UUID coverAssetId,
            Long expectedRevision) {
        this(summary, objectives, audience, listPriceVnd, attemptsGranted, benefitAiExplanation,
                benefitStrengthWeakness, benefitNote, description, coverAssetId, null, expectedRevision, false);
    }

    public UpdateExamListingRequest(
            String summary,
            String objectives,
            String audience,
            Long listPriceVnd,
            Integer attemptsGranted,
            Boolean benefitAiExplanation,
            Boolean benefitStrengthWeakness,
            String benefitNote,
            String description,
            UUID coverAssetId,
            FocusPoint coverFocus,
            Long expectedRevision) {
        this(summary, objectives, audience, listPriceVnd, attemptsGranted, benefitAiExplanation,
                benefitStrengthWeakness, benefitNote, description, coverAssetId, coverFocus, expectedRevision,
                coverFocus != null);
    }
}
