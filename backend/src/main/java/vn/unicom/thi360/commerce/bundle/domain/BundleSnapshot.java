package vn.unicom.thi360.commerce.bundle.domain;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.List;
import java.util.UUID;
import vn.unicom.thi360.commerce.storefront.api.DecimalRange;
import vn.unicom.thi360.commerce.storefront.api.IntRange;
import vn.unicom.thi360.commerce.storefront.api.LocalizedName;
import vn.unicom.thi360.shared.storage.FocusPoint;

/**
 * Immutable snapshot stored in {@code commerce.bundle_version.snapshot} at bundle publish time (TM 16.1).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record BundleSnapshot(
        String code,
        UUID examKindItemId,
        String name,
        String summary,
        String description,
        UUID coverAssetId,
        FocusPoint coverFocus,
        long listPriceVnd,
        int attemptsPerExam,
        BundleBenefits benefits,
        List<SnapshotItem> items) {

    public BundleSnapshot {
        items = items == null ? List.of() : List.copyOf(items);
    }

    public BundleSnapshot(
            String code,
            UUID examKindItemId,
            String name,
            String summary,
            String description,
            UUID coverAssetId,
            long listPriceVnd,
            int attemptsPerExam,
            BundleBenefits benefits,
            List<SnapshotItem> items) {
        this(code, examKindItemId, name, summary, description, coverAssetId, null, listPriceVnd, attemptsPerExam,
                benefits, items);
    }

    public BundleSnapshot(
            String name,
            String summary,
            String description,
            long listPriceVnd,
            int attemptsPerExam,
            BundleBenefits benefits,
            List<SnapshotItem> items) {
        this(null, null, name, summary, description, null, null, listPriceVnd, attemptsPerExam, benefits, items);
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record BundleBenefits(
            boolean aiExplanation,
            boolean strengthWeakness,
            String note) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record SnapshotItem(
            UUID examId,
            String code,
            String name,
            String scope,
            String partCode,
            String partName,
            UUID subjectItemId,
            String subjectCode,
            LocalizedName subjectName,
            String buildMode,
            int versionNo,
            IntRange questionCount,
            IntRange durationMinutes,
            DecimalRange maxPoints,
            int position) {
    }
}
