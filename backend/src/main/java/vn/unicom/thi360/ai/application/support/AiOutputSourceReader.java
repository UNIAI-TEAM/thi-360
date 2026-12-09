package vn.unicom.thi360.ai.application.support;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.ai.domain.StoredAiOutput;
import vn.unicom.thi360.ai.infrastructure.AiOutputRepository;
import vn.unicom.thi360.support.intake.spi.AiSourceReader;

public class AiOutputSourceReader implements AiSourceReader {

    private final AiOutputRepository outputRepository;

    public AiOutputSourceReader(AiOutputRepository outputRepository) {
        this.outputRepository = Objects.requireNonNull(outputRepository);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<AiSource> read(UUID outputId) {
        if (outputId == null) {
            return Optional.empty();
        }
        return outputRepository.findPublishedById(outputId).map(AiOutputSourceReader::toAiSource);
    }

    private static AiSource toAiSource(StoredAiOutput output) {
        String locale = output.locale() == null || output.locale().isBlank() ? "vi" : output.locale();
        return new AiSource(
                output.id(),
                output.feature().name(),
                locale,
                output.schemaVersion(),
                output.promptVersion(),
                output.createdAt(),
                output.publishedAt(),
                output.subject(),
                output.content(),
                extractQuestionContext(output.subject()));
    }

    @SuppressWarnings("unchecked")
    private static QuestionContext extractQuestionContext(Map<String, Object> subject) {
        if (subject == null || subject.isEmpty()) {
            return null;
        }
        Map<String, Object> source = subject.get("question") instanceof Map<?, ?> nested
                ? (Map<String, Object>) nested
                : subject;
        UUID questionId = parseUuid(source.get("questionId"));
        if (questionId == null) {
            return null;
        }
        int versionNo = parseInt(source.get("versionNo"), parseInt(source.get("questionVersionNo"), 0));
        String questionCode = asString(source.get("questionCode"));
        String stem = asString(source.get("stem"));
        List<Option> options = parseOptions(source.get("options"));
        String outcome = asString(source.get("outcome"));
        String learnerAnswer = asString(source.get("learnerAnswer"));
        String correctAnswer = asString(source.get("correctAnswer"));
        return new QuestionContext(
                questionId,
                versionNo,
                questionCode,
                stem,
                options,
                outcome,
                learnerAnswer,
                correctAnswer);
    }

    private static List<Option> parseOptions(Object raw) {
        if (!(raw instanceof List<?> list) || list.isEmpty()) {
            return List.of();
        }
        List<Option> options = new ArrayList<>(list.size());
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> map)) {
                continue;
            }
            String label = asString(map.get("label"));
            String text = asString(map.get("text"));
            if (label == null || text == null) {
                continue;
            }
            boolean correct = Boolean.TRUE.equals(map.get("correct"));
            boolean chosen = Boolean.TRUE.equals(map.get("chosen"));
            options.add(new Option(label, text, correct, chosen));
        }
        return List.copyOf(options);
    }

    private static UUID parseUuid(Object value) {
        if (value instanceof UUID id) {
            return id;
        }
        if (value instanceof String text && !text.isBlank()) {
            try {
                return UUID.fromString(text.trim());
            } catch (IllegalArgumentException ignored) {
                return null;
            }
        }
        return null;
    }

    private static int parseInt(Object value, int fallback) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value instanceof String text && !text.isBlank()) {
            try {
                return Integer.parseInt(text.trim());
            } catch (NumberFormatException ignored) {
                return fallback;
            }
        }
        return fallback;
    }

    private static String asString(Object value) {
        return value == null ? null : value.toString();
    }
}
