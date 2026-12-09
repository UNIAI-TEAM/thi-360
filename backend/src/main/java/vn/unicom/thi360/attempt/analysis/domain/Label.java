package vn.unicom.thi360.attempt.analysis.domain;

import java.util.List;
import java.util.Objects;

public sealed interface Label
        permits Label.NoData, Label.NotEnough, Label.Strength, Label.NeedsWork, Label.Neutral {

    enum Code {
        NO_DATA,
        NOT_ENOUGH,
        STRENGTH,
        NEEDS_WORK,
        NEUTRAL
    }

    Code code();

    default boolean isEligible() {
        return this instanceof Strength || this instanceof NeedsWork || this instanceof Neutral;
    }

    record NoData() implements Label {
        @Override
        public Code code() {
            return Code.NO_DATA;
        }
    }

    record NotEnough(MissingReason missing) implements Label {
        public NotEnough {
            Objects.requireNonNull(missing, "missing must not be null");
        }

        @Override
        public Code code() {
            return Code.NOT_ENOUGH;
        }
    }

    record Strength(double wilsonLower, double wilsonUpper) implements Label {
        @Override
        public Code code() {
            return Code.STRENGTH;
        }
    }

    record NeedsWork(double wilsonLower, double wilsonUpper) implements Label {
        @Override
        public Code code() {
            return Code.NEEDS_WORK;
        }
    }

    record Neutral(double wilsonLower, double wilsonUpper) implements Label {
        @Override
        public Code code() {
            return Code.NEUTRAL;
        }
    }

    record MissingStrand(String strandKey, String name, int actualCount, int requiredCount) {
        public int missingCount() {
            return Math.max(0, requiredCount - actualCount);
        }
    }

    record MissingReason(
            int sampleQuestions,
            int requiredQuestions,
            int sampleAttempts,
            int requiredAttempts,
            List<MissingStrand> missingStrands,
            boolean coverageUnknown) {

        public MissingReason {
            missingStrands = missingStrands == null ? List.of() : List.copyOf(missingStrands);
        }

        public int missingQuestions() {
            return Math.max(0, requiredQuestions - sampleQuestions);
        }

        public int missingAttempts() {
            return Math.max(0, requiredAttempts - sampleAttempts);
        }
    }
}
