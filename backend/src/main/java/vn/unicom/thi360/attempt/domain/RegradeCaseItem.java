package vn.unicom.thi360.attempt.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "regrade_case_item", schema = "attempt")
@IdClass(RegradeCaseItem.PK.class)
public class RegradeCaseItem {

    @Id
    @Column(name = "case_id", nullable = false, updatable = false)
    private UUID caseId;

    @Id
    @Column(name = "item_id", nullable = false, updatable = false)
    private UUID itemId;

    @Column(name = "base_final_id", nullable = false, updatable = false)
    private UUID baseFinalId;

    @Column(name = "new_draft_id")
    private UUID newDraftId;

    protected RegradeCaseItem() {}

    public RegradeCaseItem(UUID caseId, UUID itemId, UUID baseFinalId) {
        this.caseId = Objects.requireNonNull(caseId, "caseId must not be null");
        this.itemId = Objects.requireNonNull(itemId, "itemId must not be null");
        this.baseFinalId = Objects.requireNonNull(baseFinalId, "baseFinalId must not be null");
    }

    public void attachNewDraft(UUID newDraftId) {
        this.newDraftId = Objects.requireNonNull(newDraftId, "newDraftId must not be null");
    }

    public UUID getCaseId() {
        return caseId;
    }

    public UUID getItemId() {
        return itemId;
    }

    public UUID getBaseFinalId() {
        return baseFinalId;
    }

    public UUID getNewDraftId() {
        return newDraftId;
    }

    public static class PK implements Serializable {
        private UUID caseId;
        private UUID itemId;

        public PK() {}

        public PK(UUID caseId, UUID itemId) {
            this.caseId = caseId;
            this.itemId = itemId;
        }

        public UUID getCaseId() {
            return caseId;
        }

        public UUID getItemId() {
            return itemId;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) {
                return true;
            }
            if (!(o instanceof PK other)) {
                return false;
            }
            return Objects.equals(caseId, other.caseId) && Objects.equals(itemId, other.itemId);
        }

        @Override
        public int hashCode() {
            return Objects.hash(caseId, itemId);
        }
    }
}
