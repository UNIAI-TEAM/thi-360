package vn.unicom.thi360.exam.spi;

import java.util.Objects;
import java.util.Optional;

/**
 * Failure of {@link PaperSolverPort#generate}. The port never returns a partial paper: it either returns every
 * requested question or throws this exception. {@link #reason()} is the value the caller stores as the reason of
 * an aborted attempt.
 */
public final class PaperGenerationException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public enum Reason {
        /** The request is not valid for the version, the source cannot fill a quota, or generation broke. */
        GENERATION_FAILED,
        /** The generation deadline ({@code thi360.exam.solver.generate.deadline}) ran out. */
        GENERATION_TIMEOUT
    }

    /**
     * Where the source ran short, when the solver proved the paper impossible ({@code INVALID}) and the failure could
     * be pinned to the structure (spec R-11, D-17). The ids stay on the server; only {@link #label()} reaches a learner.
     *
     * @param partIndex index of the part among the requested parts, in structure order
     * @param sectionId section of the shortage, or {@code null} when only the part is known
     * @param blockId   row of the shortage, or {@code null} when only the part or the subject is known
     */
    public record Shortage(int partIndex, String sectionId, String blockId, Label label) {
        public Shortage {
            Objects.requireNonNull(label, "label");
        }
    }

    /**
     * What a learner reads: names and ordinals only, never a question, node, group or answer id.
     *
     * @param subjectName set when the part has more than one subject and the subject is known
     * @param rowNo       1-based row of the subject, set when the row is known
     * @param position    1-based question position in the part, set only for a position row
     */
    public record Label(String partName, String subjectName, Integer rowNo, Integer position) {
        public Label {
            if (partName == null || partName.isBlank()) throw new IllegalArgumentException("partName is blank");
        }
    }

    private final Reason reason;
    private final transient Shortage diagnosis;

    public PaperGenerationException(Reason reason, String message) {
        this(reason, message, null, null);
    }

    public PaperGenerationException(Reason reason, String message, Throwable cause) {
        this(reason, message, cause, null);
    }

    /** A proven source shortage; only {@link Reason#GENERATION_FAILED} carries one. */
    public PaperGenerationException(String message, Shortage diagnosis) {
        this(Reason.GENERATION_FAILED, message, null, Objects.requireNonNull(diagnosis, "diagnosis"));
    }

    private PaperGenerationException(Reason reason, String message, Throwable cause, Shortage diagnosis) {
        super(message, cause);
        this.reason = Objects.requireNonNull(reason, "reason");
        this.diagnosis = diagnosis;
    }

    public Reason reason() {
        return reason;
    }

    public Optional<Shortage> diagnosis() {
        return Optional.ofNullable(diagnosis);
    }
}
