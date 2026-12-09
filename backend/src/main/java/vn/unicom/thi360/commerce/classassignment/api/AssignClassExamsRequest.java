package vn.unicom.thi360.commerce.classassignment.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

@Schema(description = "Yêu cầu giao một hoặc nhiều bài thi hoặc bộ đề cho lớp học (UNI-2774, UNI-1785)")
public record AssignClassExamsRequest(
        @Schema(description = "Danh sách mã bài thi lẻ cần giao (phải có ít nhất một bài thi hoặc một bộ đề)")
        List<@NotNull(message = "{validation.classExamAssignment.examIds.invalidItem}") UUID> examIds,

        @Schema(description = "Danh sách mã bộ đề đang xuất bản cần giao (mỗi bài trong bộ sẽ được cấp cho lớp)")
        List<@NotNull(message = "{validation.classExamAssignment.bundleIds.invalidItem}") UUID> bundleIds,

        @NotNull(message = "{validation.classExamAssignment.attemptsGranted.required}")
        @Min(value = 1, message = "{validation.classExamAssignment.attemptsGranted.range}")
        @Max(value = 100, message = "{validation.classExamAssignment.attemptsGranted.range}")
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "1", maximum = "100")
        Integer attemptsGranted,

        @Schema(description = "Tự động cấp cho học viên vào lớp sau; mặc định true")
        Boolean autoGrantNewMembers,

        @Size(max = 500, message = "{validation.classExamAssignment.note.size}")
        @Schema(maxLength = 500, types = {"string", "null"})
        String note) {}
