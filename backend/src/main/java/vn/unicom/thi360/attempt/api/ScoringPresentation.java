package vn.unicom.thi360.attempt.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import vn.unicom.thi360.attempt.domain.grading.GradingPolicies;
import vn.unicom.thi360.questionbank.spi.QuestionType;

@Schema(
        name = "ScoringPresentation",
        description = "Thông tin hiển thị quy tắc chấm trọn câu và nhãn kéo thả theo chính sách kỳ thi")
public record ScoringPresentation(
        @Schema(
                description = "Các dạng câu áp dụng chấm trọn câu theo chính sách kỳ thi",
                requiredMode = Schema.RequiredMode.REQUIRED)
        List<QuestionType> wholeItem,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        @Schema(
                description = "Nhãn hiển thị cho câu Ghép đôi khi áp dụng kéo thả",
                nullable = true)
        MatchingLabel matchingLabel) {

    public enum MatchingLabel {
        DRAG_DROP
    }

    public ScoringPresentation {
        wholeItem = wholeItem == null ? List.of() : List.copyOf(wholeItem);
    }

    public static ScoringPresentation forKind(String examKindCode) {
        Set<QuestionType> wholeItemTypes = GradingPolicies.forKind(examKindCode).wholeItemTypes();
        if (wholeItemTypes == null || wholeItemTypes.isEmpty()) {
            return null;
        }
        List<QuestionType> ordered = wholeItemTypes.stream()
                .sorted(Comparator.naturalOrder())
                .toList();
        MatchingLabel label = wholeItemTypes.contains(QuestionType.MATCHING)
                ? MatchingLabel.DRAG_DROP
                : null;
        return new ScoringPresentation(ordered, label);
    }
}
