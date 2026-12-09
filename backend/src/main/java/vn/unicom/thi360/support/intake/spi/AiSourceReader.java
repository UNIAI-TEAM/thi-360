package vn.unicom.thi360.support.intake.spi;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public interface AiSourceReader {
    Optional<AiSource> read(UUID outputId);

    record AiSource(
            UUID outputId,
            String feature,
            String locale,
            int schemaVersion,
            int promptVersion,
            Instant createdAt,
            Instant publishedAt,
            Map<String, Object> subject,
            Map<String, Object> content,
            QuestionContext question) {
        public AiSource {
            Objects.requireNonNull(outputId, "outputId");
            Objects.requireNonNull(feature, "feature");
            Objects.requireNonNull(locale, "locale");
            Objects.requireNonNull(createdAt, "createdAt");
            Objects.requireNonNull(publishedAt, "publishedAt");
            subject = subject == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(subject));
            content = content == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(content));
        }
    }

    record QuestionContext(
            UUID questionId,
            int versionNo,
            String questionCode,
            String stem,
            List<Option> options,
            String outcome,
            String learnerAnswer,
            String correctAnswer) {
        public QuestionContext {
            Objects.requireNonNull(questionId, "questionId");
            options = options == null ? List.of() : List.copyOf(options);
        }
    }

    @Schema(name = "AiSourceOption")
    record Option(String label, String text, boolean correct, boolean chosen) {
        public Option {
            Objects.requireNonNull(label, "label");
            Objects.requireNonNull(text, "text");
        }
    }
}
