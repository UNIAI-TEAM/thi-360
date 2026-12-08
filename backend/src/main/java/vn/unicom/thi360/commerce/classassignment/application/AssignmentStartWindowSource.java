package vn.unicom.thi360.commerce.classassignment.application;

import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Only the assignment owner can establish a start policy. An unresolved assignment grants nothing. */
@Component
public class AssignmentStartWindowSource {
    /** A limited policy may be extended only when its owner also identifies its scope and decision. */
    public record PolicyEvidence(UUID scope, long revision, UUID decisionId, Instant effectiveFrom) {
        public PolicyEvidence {
            java.util.Objects.requireNonNull(scope);
            java.util.Objects.requireNonNull(decisionId);
            java.util.Objects.requireNonNull(effectiveFrom);
            if (revision < 1) throw new IllegalArgumentException("Invalid assignment policy revision");
        }
    }
    public sealed interface Window {
        record Unbounded() implements Window {}
        record Until(Instant exclusive, PolicyEvidence evidence) implements Window {
            public Until { java.util.Objects.requireNonNull(exclusive); }
            public Until(Instant exclusive) { this(exclusive, null); }
        }
        record Unverified() implements Window {}

        default boolean permits(Instant now) {
            return switch (this) {
                case Unbounded ignored -> true;
                case Until deadline -> now.isBefore(deadline.exclusive());
                case Unverified ignored -> false;
            };
        }
    }

    private final JdbcTemplate jdbc;

    public AssignmentStartWindowSource(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Window resolve(UUID assignmentId, UUID classId, UUID examId) {
        boolean standardActive = Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT FROM commerce.class_exam_assignment
                               WHERE id = ? AND class_id = ? AND exam_id = ? AND status = 'ACTIVE')
                """, Boolean.class, assignmentId, classId, examId));
        return standardActive ? new Window.Unbounded() : new Window.Unverified();
    }
}
