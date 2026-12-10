package vn.unicom.thi360.exam.domain.scoring;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import vn.unicom.thi360.exam.spi.ScoringRule;
import vn.unicom.thi360.questionbank.spi.QuestionType;

/**
 * Quy tắc mặc định của một cặp (loại đề × dạng câu hỏi) theo UNI-1744 v2 mục 4 &amp; 8. Có thể gắn trực tiếp
 * {@code rule} hoặc tham chiếu tới mẫu dùng chung {@code ruleTemplateCode} (ví dụ {@code TF_STAIRCASE_BGD_2025}).
 */
@Entity
@Table(name = "exam_kind_scoring_default", schema = "exam")
public class ExamKindScoringDefault {

    @EmbeddedId
    private ExamKindScoringDefaultId id;

    @Column(name = "rule_template_code")
    private String ruleTemplateCode;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "rule", columnDefinition = "jsonb")
    private ScoringRule rule;

    @Column(name = "updated_by")
    private UUID updatedBy;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(name = "revision", nullable = false)
    private long revision;

    protected ExamKindScoringDefault() {
    }

    public ExamKindScoringDefault(String kindCode, QuestionType questionType, String ruleTemplateCode, ScoringRule rule,
            UUID updatedBy, Instant updatedAt) {
        this.id = new ExamKindScoringDefaultId(kindCode, questionType);
        this.ruleTemplateCode = ruleTemplateCode;
        this.rule = rule;
        this.updatedBy = updatedBy;
        this.updatedAt = updatedAt;
    }

    public ExamKindScoringDefaultId getId() { return id; }
    public String getKindCode() { return id.getKindCode(); }
    public QuestionType getQuestionType() { return id.getQuestionType(); }
    public String getRuleTemplateCode() { return ruleTemplateCode; }
    public ScoringRule getRule() { return rule; }
    public UUID getUpdatedBy() { return updatedBy; }
    public Instant getUpdatedAt() { return updatedAt; }
    public long getRevision() { return revision; }

    public void replace(String ruleTemplateCode, ScoringRule rule, UUID actorId, Instant now) {
        this.ruleTemplateCode = ruleTemplateCode;
        this.rule = rule;
        this.updatedBy = actorId;
        this.updatedAt = now;
    }
}
