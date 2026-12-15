package vn.unicom.thi360.identity.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.UUID;
import vn.unicom.thi360.shared.storage.FocusPoint;

@Schema(description = "Hồ sơ của tài khoản đang đăng nhập (TM 5.5)")
public record ProfileResponse(
        @Schema(description = "Tên đăng nhập, chỉ đọc", requiredMode = Schema.RequiredMode.REQUIRED)
        String username,

        @Schema(description = "Họ và tên", requiredMode = Schema.RequiredMode.REQUIRED)
        String fullName,

        @Schema(types = {"string", "null"}, description = "Email của tài khoản; null khi tài khoản không có email")
        String email,

        @Schema(description = "Email đã xác minh hay chưa", requiredMode = Schema.RequiredMode.REQUIRED)
        boolean emailVerified,

        @Schema(types = {"string", "null"}, description = "Số điện thoại; null khi chưa nhập", example = "0912345678")
        String phone,

        @Schema(types = {"string", "null"}, format = "uuid", description = "Mã ảnh đại diện; null khi chưa có ảnh")
        UUID avatarAssetId,

        @Schema(types = {"string", "null"}, description = "Đường dẫn ảnh đại diện (cần đăng nhập); null khi chưa có ảnh",
                example = "/api/v1/avatars/0192f3a1-0000-7000-8000-000000000001")
        String avatarUrl,

        @Schema(types = {"string", "null"}, requiredMode = Schema.RequiredMode.NOT_REQUIRED,
                description = "Đường dẫn ảnh gốc ảnh đại diện của chính tài khoản để chỉnh vị trí; null khi chưa có ảnh hoặc chưa có ảnh gốc",
                example = "/api/v1/me/avatar/source/0192f3a1-0000-7000-8000-000000000002")
        String avatarSourceUrl,

        @Schema(nullable = true, requiredMode = Schema.RequiredMode.NOT_REQUIRED,
                description = "Vị trí hiển thị ảnh đại diện trong khung (0–1); null khi chưa có ảnh hoặc chưa đặt vị trí")
        FocusPoint avatarFocus,

        @Schema(types = {"string", "null"},
                description = "Email mới đang chờ xác nhận (đổi email, TM 5.3); null khi không có yêu cầu đổi email")
        String pendingEmail,

        @JsonInclude(JsonInclude.Include.NON_EMPTY)
        @Schema(description = "Tên các vai trò đang hoạt động của tài khoản; bỏ qua khi không có vai trò")
        List<String> roles
) {
}
