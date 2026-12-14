package vn.unicom.thi360.commerce.bundle.api;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import vn.unicom.thi360.commerce.bundle.domain.BundleStatus;
import vn.unicom.thi360.commerce.storefront.domain.SaleState;
import vn.unicom.thi360.shared.storage.FocusPoint;

@Schema(description = "Chi tiết bộ đề quản trị (TM 16.4)")
public record BundleDetailResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String code,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String name,
        @Schema(types = {"string", "null"}) String summary,
        @Schema(types = {"string", "null"}) String description,
        @Schema(types = {"string", "null"}) UUID coverAssetId,
        @Schema(types = {"string", "null"}) String coverUrl,
        @Schema(description = "Vị trí hiển thị ảnh bìa (0–1); null khi chưa đặt hoặc căn giữa", nullable = true,
                requiredMode = Schema.RequiredMode.NOT_REQUIRED)
        FocusPoint coverFocus,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID examKindItemId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String examKindCode,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String examKindNameVi,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String examKindNameEn,
        @Schema(types = {"integer", "null"}) Long listPriceVnd,
        @Schema(types = {"integer", "null"}) Integer attemptsPerExam,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) BundleBenefitsView benefits,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) BundleStatus status,
        @Schema(types = {"string", "null"}) SaleState saleState,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean hasUnpublishedChanges,
        @Schema(types = {"integer", "null"}) Integer servingVersion,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long revision,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<BundleItemView> items,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant createdAt,
        @Schema(types = {"string", "null"}) UUID createdBy,
        @Schema(types = {"string", "null"}) String createdByUsername,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant updatedAt,
        @Schema(types = {"string", "null"}) UUID updatedBy,
        @Schema(types = {"string", "null"}) String updatedByUsername,
        @Schema(types = {"string", "null"}) Instant discontinuedAt,
        @Schema(types = {"string", "null"}) UUID discontinuedBy) {

    public BundleDetailResponse {
        items = items == null ? List.of() : List.copyOf(items);
    }

    public BundleDetailResponse(
            UUID id,
            String code,
            String name,
            String summary,
            String description,
            UUID coverAssetId,
            String coverUrl,
            UUID examKindItemId,
            String examKindCode,
            String examKindNameVi,
            String examKindNameEn,
            Long listPriceVnd,
            Integer attemptsPerExam,
            BundleBenefitsView benefits,
            BundleStatus status,
            SaleState saleState,
            boolean hasUnpublishedChanges,
            Integer servingVersion,
            long revision,
            List<BundleItemView> items,
            Instant createdAt,
            UUID createdBy,
            String createdByUsername,
            Instant updatedAt,
            UUID updatedBy,
            String updatedByUsername,
            Instant discontinuedAt,
            UUID discontinuedBy) {
        this(id, code, name, summary, description, coverAssetId, coverUrl, null, examKindItemId, examKindCode,
                examKindNameVi, examKindNameEn, listPriceVnd, attemptsPerExam, benefits, status, saleState,
                hasUnpublishedChanges, servingVersion, revision, items, createdAt, createdBy, createdByUsername,
                updatedAt, updatedBy, updatedByUsername, discontinuedAt, discontinuedBy);
    }
}
