package vn.unicom.thi360.ai.domain;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

public sealed interface AiBlockState
        permits AiBlockState.Hidden,
                AiBlockState.Creatable,
                AiBlockState.Generating,
                AiBlockState.Failed,
                AiBlockState.Ready,
                AiBlockState.Outdated,
                AiBlockState.Paused,
                AiBlockState.NoBenefit,
                AiBlockState.MediaUnsupported,
                AiBlockState.NotEnoughData {

    enum RefreshMode {
        CREATE,
        NONE
    }

    record Output(UUID id, Instant createdAt, Map<String, Object> content, boolean underReview) {
        public Output {
            Objects.requireNonNull(id, "id must not be null");
            Objects.requireNonNull(createdAt, "createdAt must not be null");
            content = content == null
                    ? Map.of()
                    : Collections.unmodifiableMap(new LinkedHashMap<>(content));
        }
    }

    record Hidden() implements AiBlockState {}

    record Creatable() implements AiBlockState {}

    record Generating(Output previous) implements AiBlockState {}

    record Failed(Failure failure, Output previous) implements AiBlockState {
        public Failed {
            Objects.requireNonNull(failure, "failure must not be null");
        }
    }

    record Ready(Output output) implements AiBlockState {
        public Ready {
            Objects.requireNonNull(output, "output must not be null");
        }
    }

    record Outdated(Output previous, RefreshMode refresh) implements AiBlockState {
        public Outdated {
            Objects.requireNonNull(previous, "previous must not be null");
            Objects.requireNonNull(refresh, "refresh must not be null");
        }
    }

    record Paused() implements AiBlockState {}

    record NoBenefit() implements AiBlockState {}

    record MediaUnsupported() implements AiBlockState {}

    record NotEnoughData(List<String> reasons) implements AiBlockState {
        public NotEnoughData {
            reasons = reasons == null ? List.of() : List.copyOf(reasons);
        }
    }
}
