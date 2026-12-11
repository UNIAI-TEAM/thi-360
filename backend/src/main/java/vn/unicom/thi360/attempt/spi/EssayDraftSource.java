package vn.unicom.thi360.attempt.spi;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

public record EssayDraftSource(
        UUID itemId,
        UUID examId,
        UUID ownerId,
        int questionVersionNo,
        String stemHtml,
        String sharedPassageHtml,
        String gradingGuide,
        List<SourceCriterion> criteria,
        BigDecimal unit,
        String sampleAnswer,
        Integer wordLimit,
        BigDecimal pointsMax,
        String answerText,
        int wordCount,
        List<SourceMedia> media) {

    public EssayDraftSource {
        Objects.requireNonNull(itemId, "itemId must not be null");
        Objects.requireNonNull(examId, "examId must not be null");
        Objects.requireNonNull(ownerId, "ownerId must not be null");
        Objects.requireNonNull(pointsMax, "pointsMax must not be null");
        criteria = criteria == null ? List.of() : List.copyOf(criteria);
        media = media == null ? List.of() : List.copyOf(media);
    }
}
