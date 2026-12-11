package vn.unicom.thi360.attempt.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import vn.unicom.thi360.attempt.domain.grading.GradingRound;

@Entity
@Table(name = "essay_assignment", schema = "attempt")
public class EssayAssignment {

    @Id
    @Column(name = "item_id", nullable = false, updatable = false)
    private UUID itemId;

    @Column(name = "assignee_id")
    private UUID assigneeId;

    @Column(name = "assigned_by")
    private UUID assignedBy;

    @Column(name = "assigned_at")
    private Instant assignedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "round", nullable = false)
    private GradingRound round;

    @Column(name = "regrade_case_id")
    private UUID regradeCaseId;

    @Column(name = "sla_start_at", nullable = false)
    private Instant slaStartAt;

    @Column(name = "due_at", nullable = false)
    private Instant dueAt;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected EssayAssignment() {}

    private EssayAssignment(
            UUID itemId,
            UUID assigneeId,
            UUID assignedBy,
            Instant assignedAt,
            GradingRound round,
            UUID regradeCaseId,
            Instant slaStartAt,
            Instant dueAt) {
        this.itemId = Objects.requireNonNull(itemId, "itemId must not be null");
        this.assigneeId = assigneeId;
        this.assignedBy = assignedBy;
        this.assignedAt = assignedAt;
        this.round = Objects.requireNonNull(round, "round must not be null");
        this.regradeCaseId = regradeCaseId;
        this.slaStartAt = Objects.requireNonNull(slaStartAt, "slaStartAt must not be null");
        this.dueAt = Objects.requireNonNull(dueAt, "dueAt must not be null");
    }

    public static EssayAssignment openFirstRound(UUID itemId, Instant slaStartAt, Instant dueAt) {
        return new EssayAssignment(itemId, null, null, null, GradingRound.FIRST, null, slaStartAt, dueAt);
    }

    public static EssayAssignment openRegradeRound(
            UUID itemId,
            GradingRound round,
            UUID regradeCaseId,
            UUID assigneeId,
            UUID assignedBy,
            Instant assignedAt,
            Instant slaStartAt,
            Instant dueAt) {
        return new EssayAssignment(itemId, assigneeId, assignedBy, assignedAt, round, regradeCaseId, slaStartAt, dueAt);
    }

    public void assign(UUID assigneeId, UUID assignedBy, Instant assignedAt, Instant dueAt) {
        this.assigneeId = Objects.requireNonNull(assigneeId, "assigneeId must not be null");
        this.assignedBy = Objects.requireNonNull(assignedBy, "assignedBy must not be null");
        this.assignedAt = Objects.requireNonNull(assignedAt, "assignedAt must not be null");
        if (dueAt != null) {
            this.dueAt = dueAt;
        }
    }

    public void unassign() {
        this.assigneeId = null;
        this.assignedBy = null;
        this.assignedAt = null;
    }

    public void changeDue(Instant dueAt) {
        this.dueAt = Objects.requireNonNull(dueAt, "dueAt must not be null");
    }

    public void replaceRound(
            GradingRound round,
            UUID regradeCaseId,
            UUID assigneeId,
            UUID assignedBy,
            Instant assignedAt,
            Instant slaStartAt,
            Instant dueAt) {
        this.round = Objects.requireNonNull(round, "round must not be null");
        this.regradeCaseId = regradeCaseId;
        this.assigneeId = assigneeId;
        this.assignedBy = assignedBy;
        this.assignedAt = assignedAt;
        this.slaStartAt = Objects.requireNonNull(slaStartAt, "slaStartAt must not be null");
        this.dueAt = Objects.requireNonNull(dueAt, "dueAt must not be null");
    }

    public UUID getItemId() {
        return itemId;
    }

    public UUID getAssigneeId() {
        return assigneeId;
    }

    public UUID getAssignedBy() {
        return assignedBy;
    }

    public Instant getAssignedAt() {
        return assignedAt;
    }

    public GradingRound getRound() {
        return round;
    }

    public UUID getRegradeCaseId() {
        return regradeCaseId;
    }

    public Instant getSlaStartAt() {
        return slaStartAt;
    }

    public Instant getDueAt() {
        return dueAt;
    }

    public Long getVersion() {
        return version;
    }
}
