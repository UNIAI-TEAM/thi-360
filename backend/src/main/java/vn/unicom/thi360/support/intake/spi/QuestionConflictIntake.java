package vn.unicom.thi360.support.intake.spi;

import java.util.Objects;
import java.util.UUID;

public interface QuestionConflictIntake {
    record QuestionConflict(UUID questionId, int versionNo, String description, UUID outputId) {
        public QuestionConflict {
            Objects.requireNonNull(questionId, "questionId");
            if (versionNo <= 0) {
                throw new IllegalArgumentException("versionNo must be positive");
            }
            Objects.requireNonNull(description, "description");
            if (description.isBlank()) {
                throw new IllegalArgumentException("description must not be blank");
            }
            Objects.requireNonNull(outputId, "outputId");
        }
    }

    UUID report(QuestionConflict conflict);
}
