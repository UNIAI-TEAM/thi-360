package vn.unicom.thi360.audit.trace;

import io.swagger.v3.oas.annotations.media.Schema;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;
import java.time.Instant;
import java.util.UUID;

/** The unavailable shape intentionally has no target, evidence, count or continuation fields. */
public final class TraceChain {
    private TraceChain() {}

    public enum Direction {
        FORWARD,
        REVERSE
    }

    public enum Kind {
        PAYMENT,
        PAYMENT_ATTEMPT,
        AUDIT_EVENT,
        ORDER,
        REFUND,
        DECISION,
        LEDGER_ENTRY,
        GRANT,
        ATTEMPT,
        PRODUCT,
        EXAM_SNAPSHOT,
        PART,
        OPTIONAL_PART_SNAPSHOT,
        QUESTION,
        RESULT,
        MAPID,
        TICKET,
        INCIDENT,
        FILE,
        ASSIGNMENT,
        CLASS,
        COMPENSATION
    }

    public enum State {
        PRESENT,
        RESTRICTED,
        NOT_APPLICABLE,
        NOT_YET,
        MISSING_SOURCE
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Ref(Kind kind, UUID id, Long version) {}

    public record Edge(Ref from, String relation, Ref to, UUID evidenceId,
            @JsonInclude(JsonInclude.Include.NON_NULL) String destinationOrderCode,
            @Schema(description = "Thời điểm của chứng từ ghi nhận liên kết; bỏ trống nếu nguồn không lưu mốc.")
            @JsonInclude(JsonInclude.Include.NON_NULL) Instant evidenceOccurredAt,
            @Schema(description = "Nhãn nghiệp vụ dễ đọc của đối tượng đích khi phân giải được.")
            @JsonInclude(JsonInclude.Include.NON_NULL) String targetLabel) {
        public Edge(Ref from, String relation, Ref to, UUID evidenceId) {
            this(from, relation, to, evidenceId, null, null, null);
        }

        public Edge(Ref from, String relation, Ref to, UUID evidenceId, String destinationOrderCode, Instant evidenceOccurredAt) {
            this(from, relation, to, evidenceId, destinationOrderCode, evidenceOccurredAt, null);
        }
    }

    @Schema(name = "AuditTraceChainView")
    public sealed interface View permits Unavailable, Present, Branches {}

    public record Unavailable(State state) implements View {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Present(
            State state,
            List<Ref> targets,
            List<Edge> edges,
            UUID nextAfter,
            List<Unavailable> unavailable)
            implements View {}

    public record Branches(List<View> branches) implements View {}
}
