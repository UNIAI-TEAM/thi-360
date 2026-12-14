package vn.unicom.thi360.commerce.entitlement.access.api;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;
import vn.unicom.thi360.shared.storage.FocusPoint;

@Schema(description = "Bộ đề đã mua chứa bài thi này (TM 16.4)")
public record MyExamBundleRef(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID bundleId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String code,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String name,
        @Schema(types = {"string", "null"}, description = "Đường dẫn ảnh bìa bộ đề; trống thì dùng biểu tượng mặc định")
        String coverUrl,
        @Schema(description = "Vị trí hiển thị ảnh bìa bộ đề trong khung (0–1); null khi không có ảnh hoặc ảnh căn giữa",
                nullable = true, requiredMode = Schema.RequiredMode.NOT_REQUIRED)
        FocusPoint coverFocus) {

    public MyExamBundleRef(UUID bundleId, String code, String name) {
        this(bundleId, code, name, null, null);
    }

    public MyExamBundleRef(UUID bundleId, String code, String name, String coverUrl) {
        this(bundleId, code, name, coverUrl, null);
    }
}
