package vn.unicom.thi360.identity.api;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.UUID;
import vn.unicom.thi360.shared.security.Access;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.shared.storage.FocusPoint;

@Schema(description = "Thông tin người dùng hiện tại")
public record MeResponse(
        @Schema(description = "ID người dùng (UUID)", requiredMode = Schema.RequiredMode.REQUIRED)
        UUID id,

        @Schema(description = "Tên đăng nhập", requiredMode = Schema.RequiredMode.REQUIRED)
        String username,

        @Schema(description = "Họ và tên hiển thị", requiredMode = Schema.RequiredMode.REQUIRED)
        String fullName,

        @Schema(description = "Realm xác thực", requiredMode = Schema.RequiredMode.REQUIRED)
        Realm realm,

        @Schema(description = "Phạm vi truy cập", requiredMode = Schema.RequiredMode.REQUIRED)
        Access access,

        @Schema(description = "Danh sách mã quyền hiệu lực", requiredMode = Schema.RequiredMode.REQUIRED)
        List<String> permissions,

        @Schema(description = "Trang chủ mặc định theo vai trò", example = "http://localhost:3000/home", requiredMode = Schema.RequiredMode.REQUIRED)
        String homeUrl,

        @Schema(types = {"string", "null"}, description = "Đường dẫn ảnh đại diện (cần đăng nhập); null khi chưa có ảnh",
                example = "/api/v1/avatars/0192f3a1-0000-7000-8000-000000000001")
        String avatarUrl,

        @Schema(types = {"string", "null"}, requiredMode = Schema.RequiredMode.NOT_REQUIRED,
                description = "Đường dẫn ảnh gốc ảnh đại diện của chính tài khoản để chỉnh vị trí; null khi chưa có ảnh hoặc chưa có ảnh gốc",
                example = "/api/v1/me/avatar/source/0192f3a1-0000-7000-8000-000000000002")
        String avatarSourceUrl,

        @Schema(nullable = true, requiredMode = Schema.RequiredMode.NOT_REQUIRED,
                description = "Vị trí hiển thị ảnh đại diện trong khung (0–1); null khi chưa có ảnh hoặc chưa đặt vị trí")
        FocusPoint avatarFocus
) {
}
