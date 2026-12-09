package vn.unicom.thi360.attempt.analysis.domain;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;

public record RequiredGroupDef(
        UUID examId,
        int versionNo,
        String subjectCode,
        String name,
        Set<UUID> nodeIds) {

    public record ExamVersionKey(UUID examId, int versionNo) implements Comparable<ExamVersionKey> {
        public ExamVersionKey {
            Objects.requireNonNull(examId, "examId must not be null");
        }

        @Override
        public int compareTo(ExamVersionKey other) {
            int cmp = this.examId.compareTo(other.examId);
            return cmp != 0 ? cmp : Integer.compare(this.versionNo, other.versionNo);
        }
    }

    public RequiredGroupDef {
        Objects.requireNonNull(examId, "examId must not be null");
        Objects.requireNonNull(subjectCode, "subjectCode must not be null");
        nodeIds = nodeIds == null ? Set.of() : Set.copyOf(nodeIds);
    }

    public ExamVersionKey examVersionKey() {
        return new ExamVersionKey(examId, versionNo);
    }
}
