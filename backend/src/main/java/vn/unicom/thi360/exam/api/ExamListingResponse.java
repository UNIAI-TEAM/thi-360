package vn.unicom.thi360.exam.api;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import vn.unicom.thi360.shared.storage.FocusPoint;

/** The sale listing of an exam: the working copy, the published copy and its check (TM 6.3). */
@Schema(name = "ExamListing")
public record ExamListingResponse(
        UUID examId,
        @Schema(description = "Exam revision; send it back as expectedRevision") long revision,
        boolean hasUnpublishedChanges,
        String summary,
        String objectives,
        String audience,
        @Schema(description = "List price in VND, tax and fees included", nullable = true) Long listPriceVnd,
        @Schema(description = "Attempts granted by one purchase, 1 to 1000", nullable = true) Integer attemptsGranted,
        boolean benefitAiExplanation,
        boolean benefitStrengthWeakness,
        String benefitNote,
        @Schema(description = "exam.description; lives on the exam row") String description,
        UUID coverAssetId,
        @Schema(description = "Where the admin web reads the draft cover") String coverUrl,
        @Schema(description = "Vị trí hiển thị ảnh bìa (0–1); null khi chưa đặt hoặc căn giữa", nullable = true,
                requiredMode = Schema.RequiredMode.NOT_REQUIRED)
        FocusPoint coverFocus,
        Instant updatedAt,
        @Schema(description = "Listing of the latest version that still serves a path (E24); null when there is none "
                + "or that version predates the listing", nullable = true) Published published,
        @Schema(description = "Listing issues of the working copy, computed now") List<ExamListingCheckResult.Issue> checkIssues,
        @Schema(description = "Smallest price accepted at publish (THI360_VNPAY_MIN_AMOUNT)") long minPriceVnd) {

    public ExamListingResponse(
            UUID examId,
            long revision,
            boolean hasUnpublishedChanges,
            String summary,
            String objectives,
            String audience,
            Long listPriceVnd,
            Integer attemptsGranted,
            boolean benefitAiExplanation,
            boolean benefitStrengthWeakness,
            String benefitNote,
            String description,
            UUID coverAssetId,
            String coverUrl,
            Instant updatedAt,
            Published published,
            List<ExamListingCheckResult.Issue> checkIssues,
            long minPriceVnd) {
        this(examId, revision, hasUnpublishedChanges, summary, objectives, audience, listPriceVnd, attemptsGranted,
                benefitAiExplanation, benefitStrengthWeakness, benefitNote, description, coverAssetId, coverUrl, null,
                updatedAt, published, checkIssues, minPriceVnd);
    }

    @Schema(name = "ExamListingPublished")
    public record Published(int versionNo, Instant publishedAt, Sale listing) { }

    /** The listing as frozen in {@code exam_version.config.listing}. */
    @Schema(name = "ExamListingSale")
    public record Sale(
            String name,
            String description,
            UUID coverAssetId,
            String coverUrl,
            @Schema(description = "Vị trí hiển thị ảnh bìa đã công bố (0–1); null khi căn giữa", nullable = true,
                    requiredMode = Schema.RequiredMode.NOT_REQUIRED)
            FocusPoint coverFocus,
            String summary,
            String objectives,
            String audience,
            Long listPriceVnd,
            Integer attemptsGranted,
            boolean benefitAiExplanation,
            boolean benefitStrengthWeakness,
            String benefitNote) {

        public Sale(
                String name,
                String description,
                UUID coverAssetId,
                String coverUrl,
                String summary,
                String objectives,
                String audience,
                Long listPriceVnd,
                Integer attemptsGranted,
                boolean benefitAiExplanation,
                boolean benefitStrengthWeakness,
                String benefitNote) {
            this(name, description, coverAssetId, coverUrl, null, summary, objectives, audience, listPriceVnd,
                    attemptsGranted, benefitAiExplanation, benefitStrengthWeakness, benefitNote);
        }
    }
}
