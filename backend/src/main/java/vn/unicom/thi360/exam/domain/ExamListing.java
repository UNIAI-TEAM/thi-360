package vn.unicom.thi360.exam.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import vn.unicom.thi360.shared.storage.FocusPoint;

/** Working copy of the sale listing of an exam (TM 6.1); one row per exam, created by the first save. */
@Entity
@Table(name = "exam_listing", schema = "exam")
public class ExamListing {
    @Id
    @Column(name = "exam_id")
    private UUID examId;
    private String summary;
    private String objectives;
    private String audience;
    @Column(name = "list_price_vnd")
    private Long listPriceVnd;
    @Column(name = "attempts_granted")
    private Integer attemptsGranted;
    @Column(name = "benefit_ai_explanation", nullable = false)
    private boolean benefitAiExplanation;
    @Column(name = "benefit_strength_weakness", nullable = false)
    private boolean benefitStrengthWeakness;
    @Column(name = "benefit_note")
    private String benefitNote;
    @Column(name = "cover_focus_x", precision = 4, scale = 3)
    private BigDecimal coverFocusX;
    @Column(name = "cover_focus_y", precision = 4, scale = 3)
    private BigDecimal coverFocusY;
    @Column(name = "updated_by")
    private UUID updatedBy;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** The editable columns, as one value so a save replaces them together. */
    public record Fields(String summary, String objectives, String audience, Long listPriceVnd,
                         Integer attemptsGranted, boolean benefitAiExplanation, boolean benefitStrengthWeakness,
                         String benefitNote, FocusPoint coverFocus) {
        public Fields(String summary, String objectives, String audience, Long listPriceVnd,
                      Integer attemptsGranted, boolean benefitAiExplanation, boolean benefitStrengthWeakness,
                      String benefitNote) {
            this(summary, objectives, audience, listPriceVnd, attemptsGranted, benefitAiExplanation,
                    benefitStrengthWeakness, benefitNote, null);
        }
    }

    protected ExamListing() {
    }

    public ExamListing(UUID examId, Instant now) {
        this.examId = examId;
        this.updatedAt = now;
    }

    public void replace(Fields fields, UUID actorId, Instant now) {
        this.summary = fields.summary();
        this.objectives = fields.objectives();
        this.audience = fields.audience();
        this.listPriceVnd = fields.listPriceVnd();
        this.attemptsGranted = fields.attemptsGranted();
        this.benefitAiExplanation = fields.benefitAiExplanation();
        this.benefitStrengthWeakness = fields.benefitStrengthWeakness();
        this.benefitNote = fields.benefitNote();
        FocusPoint focus = fields.coverFocus();
        this.coverFocusX = focus == null ? null : focus.x();
        this.coverFocusY = focus == null ? null : focus.y();
        this.updatedBy = actorId;
        this.updatedAt = now;
    }

    /** A copy of another exam's listing (duplicate); the editable columns only. */
    public void copyFrom(ExamListing source, UUID actorId, Instant now) {
        replace(source.fields(), actorId, now);
    }

    public Fields fields() {
        return new Fields(summary, objectives, audience, listPriceVnd, attemptsGranted, benefitAiExplanation,
                benefitStrengthWeakness, benefitNote, FocusPoint.ofNullable(coverFocusX, coverFocusY));
    }

    public UUID getExamId() { return examId; }
    public UUID getUpdatedBy() { return updatedBy; }
    public Instant getUpdatedAt() { return updatedAt; }
}
