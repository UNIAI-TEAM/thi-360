package vn.unicom.thi360.commerce.classassignment.api;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.UUID;
import vn.unicom.thi360.commerce.storefront.api.ExamKindRef;

@Schema(description = "Bộ đề đang xuất bản có thể chọn giao cho lớp học (UNI-1785)")
public record AssignableBundleItem(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID bundleId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String code,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String name,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ExamKindRef examKind,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int versionNo,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int examCount,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<AssignableBundleExamRef> exams,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean activeInClass) {

    public AssignableBundleItem {
        exams = exams == null ? List.of() : List.copyOf(exams);
    }
}
