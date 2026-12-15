package vn.unicom.thi360.exam.api;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Schema(description = "Bài thi trong danh sách (spec 9.2 listExam)")
public record ExamSummaryResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        UUID id,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        String code,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        String name,
        @Schema(description = "Mã kỳ thi (EXAM item code)", requiredMode = Schema.RequiredMode.REQUIRED)
        String kind,
        @Schema(description = "Tên kỳ thi")
        String kindName,
        @Schema(description = "FULL | PART | SUBJECT", requiredMode = Schema.RequiredMode.REQUIRED)
        String scope,
        @Schema(description = "Phần đầu tiên khi scope = PART (giữ cho nơi đọc một mã); dùng partCodes")
        String partCode,
        @Schema(description = "Các phần khi scope = PART theo thứ tự cấu trúc (UNI-3060); rỗng với phạm vi khác",
                requiredMode = Schema.RequiredMode.REQUIRED)
        List<String> partCodes,
        @Schema(description = "Mã môn khi bài theo môn")
        String subjectCode,
        @Schema(description = "DRAFT | PUBLISHED | DISCONTINUED",
                requiredMode = Schema.RequiredMode.REQUIRED)
        String status,
        @Schema(description = "Phiên bản đang phục vụ; null khi chưa phát hành")
        Integer servingVersion,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        boolean hasUnpublishedChanges,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        int questionCount,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        boolean hasEssay,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        boolean hasEnglishOption,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        int combinationCount,
        @Schema(description = "PER_PART | SHARED", requiredMode = Schema.RequiredMode.REQUIRED)
        String timing,
        @Schema(description = "Thời lượng chung (SHARED); PER_PART thì tính từ các phần ở client")
        Integer durationMinutes,
        @Schema(description = "Thang điểm")
        BigDecimal maxScore,
        @Schema(description = "Thang điểm quy chiếu (V-ACT)")
        BigDecimal referenceMax,
        @Schema(description = "Mặc định chấm luyện tập", requiredMode = Schema.RequiredMode.REQUIRED)
        String practiceScoring,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        ExamCheckSummary check,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        int attemptCount,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        Instant updatedAt,
        @Schema(description = "Người cập nhật gần nhất")
        PersonRef updatedBy,
        @Schema(description = "Revision hiện tại của bài thi — gửi lại trong expectedRevision",
                requiredMode = Schema.RequiredMode.REQUIRED)
        long revision,
        @Schema(description = "Bài thi đủ điều kiện xóa mềm hay không (UNI-3122)",
                requiredMode = Schema.RequiredMode.REQUIRED)
        boolean deletable,
        @Schema(description = "Lý do chặn xóa khi deletable = false (UNI-3122)",
                allowableValues = {
                    "EXAM_DELETE_PUBLISHED",
                    "EXAM_DELETE_HAS_ATTEMPTS",
                    "EXAM_DELETE_HAS_ORDERS",
                    "EXAM_DELETE_ASSIGNED_TO_CLASS",
                    "EXAM_DELETE_IN_BUNDLE"
                })
        String deleteBlockReason,
        @Schema(description = "Tổng thời lượng (phút) của bài; với PER_PART bằng tổng các phần (null nếu có phần chưa đặt thời lượng), với SHARED bằng durationMinutes")
        Integer totalDurationMinutes,
        @Schema(description = "Các phần tự chọn và phương án lựa chọn theo cấu trúc hiện tại")
        List<ChoicePart> choiceParts
) {
    public ExamSummaryResponse {
        choiceParts = choiceParts == null ? List.of() : List.copyOf(choiceParts);
    }

    @Schema(name = "ExamChoicePart", description = "Một phần có lựa chọn trong bài thi")
    public record ChoicePart(
            @Schema(description = "Mã phần trong cấu trúc")
            String partId,
            @Schema(description = "Thứ tự phần trong bài thi (bắt đầu từ 1)",
                    requiredMode = Schema.RequiredMode.REQUIRED)
            int partOrder,
            @Schema(description = "Các phương án lựa chọn của phần",
                    requiredMode = Schema.RequiredMode.REQUIRED)
            List<ChoiceOption> options
    ) {
        public ChoicePart {
            options = options == null ? List.of() : List.copyOf(options);
        }
    }

    @Schema(name = "ExamChoiceOption", description = "Một phương án lựa chọn trong phần tự chọn")
    public record ChoiceOption(
            @Schema(description = "SUBJECT | SUBJECT_CHOICE | BRANCH | COMBINATION",
                    allowableValues = {"SUBJECT", "SUBJECT_CHOICE", "BRANCH", "COMBINATION"},
                    requiredMode = Schema.RequiredMode.REQUIRED)
            String kind,
            @Schema(description = "Mã phương án hoặc nhánh tổ hợp")
            String code,
            @Schema(description = "Tên hiển thị tiếng Việt")
            String nameVi,
            @Schema(description = "Tên hiển thị tiếng Anh")
            String nameEn,
            @Schema(description = "Số môn phải chọn khi kind = SUBJECT_CHOICE")
            Integer chooseSubjects,
            @Schema(description = "Số tổ hợp hiệu lực khi kind = COMBINATION")
            Integer combinationCount
    ) {
    }
}
