package vn.unicom.thi360.commerce.entitlement.access.api;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

@Schema(description = "Lớp học đã giao bài thi này cho học viên (UNI-1791)")
public record MyExamClassRef(
        @Schema(description = "ID lớp học", requiredMode = Schema.RequiredMode.REQUIRED)
        UUID classId,
        @Schema(description = "Tên lớp học", types = {"string", "null"})
        String className) {
}
