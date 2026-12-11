package vn.unicom.thi360.ai.application.task;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import vn.unicom.thi360.ai.domain.AiBlockState;
import vn.unicom.thi360.ai.domain.Failure;
import vn.unicom.thi360.ai.domain.MediaAssetRef;
import vn.unicom.thi360.ai.domain.MediaTexts;
import vn.unicom.thi360.ai.domain.ModelRequest;
import vn.unicom.thi360.ai.domain.TaskFeature;
import vn.unicom.thi360.ai.domain.TaskRow;
import vn.unicom.thi360.ai.domain.UsageFeature;
import vn.unicom.thi360.ai.infrastructure.AiOutputRepository;
import vn.unicom.thi360.audit.spi.AiTask;

public interface TaskSpec<C, O> {

    sealed interface ParseResult<O> permits ParseResult.Valid, ParseResult.Invalid {
        record Valid<O>(O output) implements ParseResult<O> {
            public Valid {
                Objects.requireNonNull(output, "output must not be null");
            }
        }

        record Invalid<O>(String reason) implements ParseResult<O> {
            public Invalid {
                reason = reason == null ? "invalid" : reason;
            }
        }
    }

    TaskFeature feature();

    AiTask.Feature aiTaskFeature();

    UsageFeature usageFeature();

    String resultKey(C context);

    String fingerprint(C context);

    UUID ownerId(C context);

    String locale(C context);

    Map<String, Object> subject(C context);

    default String scopeKey(C context) {
        return null;
    }

    int schemaVersion();

    int promptVersion();

    default List<MediaAssetRef> requiredMedia(C context) {
        return List.of();
    }

    Optional<C> loadContext(TaskRow row);

    ModelRequest buildRequest(C context, MediaTexts mediaTexts);

    ParseResult<O> parse(C context, String rawText);

    Map<String, Object> toContentMap(O output);

    default List<UUID> citedItems(C context, O output) {
        return List.of();
    }

    boolean stillCurrent(TaskRow row);

    default void onPublished(TaskRow row, UUID outputId, O output) {}

    default void onFailed(String resultKey, Map<String, Object> subject, Failure failure) {}

    default Optional<AiBlockState.Output> findShowablePrevious(C context, AiOutputRepository outputs) {
        return Optional.empty();
    }

    default boolean isUnderReview(Map<String, Object> content) {
        if (content == null) {
            return false;
        }
        Object conflict = content.get("contentConflict");
        if (conflict instanceof Map<?, ?> map) {
            return Boolean.TRUE.equals(map.get("present"));
        }
        return false;
    }
}
