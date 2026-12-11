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
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import vn.unicom.thi360.attempt.domain.grading.EssayAiAutoDecision;
import vn.unicom.thi360.attempt.domain.grading.EssayAiDraft;
import vn.unicom.thi360.attempt.domain.grading.EssayAiState;

@Entity
@Table(name = "essay_ai_draft", schema = "attempt")
public class EssayAiDraftRecord {

    @Id
    @Column(name = "item_id", nullable = false, updatable = false)
    private UUID itemId;

    @Enumerated(EnumType.STRING)
    @Column(name = "auto_decision")
    private EssayAiAutoDecision autoDecision;

    @Column(name = "auto_decided_at")
    private Instant autoDecidedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "state", nullable = false)
    private EssayAiState state;

    @Column(name = "failure")
    private String failure;

    @Column(name = "result_key")
    private String resultKey;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "draft", columnDefinition = "jsonb")
    private EssayAiDraft draft;

    @Column(name = "output_id")
    private UUID outputId;

    @Column(name = "published_at")
    private Instant publishedAt;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected EssayAiDraftRecord() {}

    private EssayAiDraftRecord(UUID itemId, EssayAiAutoDecision autoDecision, Instant now) {
        this.itemId = Objects.requireNonNull(itemId, "itemId must not be null");
        this.autoDecision = autoDecision;
        this.autoDecidedAt = autoDecision == null ? null : Objects.requireNonNull(now, "now must not be null");
        this.state = EssayAiState.NONE;
        this.updatedAt = Objects.requireNonNull(now, "now must not be null");
    }

    public static EssayAiDraftRecord forAutoDecision(UUID itemId, EssayAiAutoDecision decision, Instant now) {
        Objects.requireNonNull(decision, "decision must not be null");
        return new EssayAiDraftRecord(itemId, decision, now);
    }

    public static EssayAiDraftRecord empty(UUID itemId, Instant now) {
        return new EssayAiDraftRecord(itemId, null, now);
    }

    public void markGenerating(String resultKey, Instant now) {
        this.resultKey = Objects.requireNonNull(resultKey, "resultKey must not be null");
        this.state = EssayAiState.GENERATING;
        this.failure = null;
        this.updatedAt = Objects.requireNonNull(now, "now must not be null");
    }

    public void markFailed(String failure, Instant now) {
        this.state = EssayAiState.FAILED;
        this.failure = Objects.requireNonNull(failure, "failure must not be null");
        this.updatedAt = Objects.requireNonNull(now, "now must not be null");
    }

    public void publish(EssayAiDraft draft, UUID outputId, Instant now) {
        this.draft = Objects.requireNonNull(draft, "draft must not be null");
        this.outputId = Objects.requireNonNull(outputId, "outputId must not be null");
        this.state = EssayAiState.READY;
        this.failure = null;
        this.publishedAt = Objects.requireNonNull(now, "now must not be null");
        this.updatedAt = now;
    }

    public UUID getItemId() {
        return itemId;
    }

    public EssayAiAutoDecision getAutoDecision() {
        return autoDecision;
    }

    public Instant getAutoDecidedAt() {
        return autoDecidedAt;
    }

    public EssayAiState getState() {
        return state;
    }

    public String getFailure() {
        return failure;
    }

    public String getResultKey() {
        return resultKey;
    }

    public EssayAiDraft getDraft() {
        return draft;
    }

    public UUID getOutputId() {
        return outputId;
    }

    public Instant getPublishedAt() {
        return publishedAt;
    }

    public Long getVersion() {
        return version;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
