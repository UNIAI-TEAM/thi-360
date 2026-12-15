package vn.unicom.thi360.shared.appversion;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(name = "AppVersionPolicy", description = "Chính sách phiên bản tối thiểu và khuyên dùng cho một nền tảng")
public record AppVersionPolicy(
        @Schema(
                types = {"integer", "null"},
                format = "int64",
                description = "Số build tối thiểu; null khi chưa cấu hình yêu cầu cập nhật")
        Long minimumBuild,
        @Schema(
                types = {"integer", "null"},
                format = "int64",
                description = "Số build khuyên dùng; null khi chưa cấu hình nhắc cập nhật")
        Long recommendedBuild) {

    public static AppVersionPolicy empty() {
        return new AppVersionPolicy(null, null);
    }
}
