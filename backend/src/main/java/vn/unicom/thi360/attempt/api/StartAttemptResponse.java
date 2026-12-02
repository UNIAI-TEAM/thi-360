package vn.unicom.thi360.attempt.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;
import vn.unicom.thi360.attempt.domain.AbortReason;
import vn.unicom.thi360.attempt.domain.AttemptState;

@Schema(description = "Kết quả khởi tạo hoặc nối lại lượt thi (LT §5.2)")
public record StartAttemptResponse(
        @Schema(description = "Id lượt thi", requiredMode = Schema.RequiredMode.REQUIRED)
        UUID attemptId,
        @Schema(description = "Trạng thái hiện tại của lượt thi", requiredMode = Schema.RequiredMode.REQUIRED)
        AttemptState state,
        @Schema(description = "True nếu nối lại lượt đang mở có sẵn; false nếu mới khởi tạo",
                requiredMode = Schema.RequiredMode.REQUIRED)
        boolean resumed,
        @Schema(description = "Lý do hủy khi state là ABORTED", nullable = true)
        AbortReason abortReason,
        @Schema(description = "Có thể thử bắt đầu lại ngay (true khi ABORTED)", requiredMode = Schema.RequiredMode.REQUIRED)
        boolean retryable,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        @Schema(description = "Chỗ thiếu nguồn khi abortReason là GENERATION_FAILED và bộ sinh khoanh được (R-11); "
                + "không có trong mọi trường hợp khác", nullable = true)
        Shortage shortage) {

    public StartAttemptResponse(
            UUID attemptId, AttemptState state, boolean resumed, AbortReason abortReason, boolean retryable) {
        this(attemptId, state, resumed, abortReason, retryable, null);
    }

    /** Names and ordinals of where the source ran short; never a question, node, group or answer id. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(name = "AttemptShortage", description = "Nhãn chỗ thiếu nguồn câu khi sinh đề (R-11, D-17)")
    public record Shortage(
            @Schema(description = "Tên phần", requiredMode = Schema.RequiredMode.REQUIRED) String partName,
            @Schema(description = "Tên môn, khi phần có nhiều môn", nullable = true) String subjectName,
            @Schema(description = "Số thứ tự dòng trong môn, từ 1", nullable = true) Integer rowNo,
            @Schema(description = "Vị trí câu trong phần, từ 1; chỉ có ở dòng theo vị trí", nullable = true)
                    Integer position) {}
}
