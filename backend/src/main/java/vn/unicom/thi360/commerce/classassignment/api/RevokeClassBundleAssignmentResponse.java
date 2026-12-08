package vn.unicom.thi360.commerce.classassignment.api;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(description = "Kết quả thu hồi đợt giao bộ đề cho lớp (UNI-1785)")
public record RevokeClassBundleAssignmentResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<ClassExamAssignmentItem> assignments,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int attemptsRevoked) {

    public RevokeClassBundleAssignmentResponse {
        assignments = assignments == null ? List.of() : List.copyOf(assignments);
    }
}
