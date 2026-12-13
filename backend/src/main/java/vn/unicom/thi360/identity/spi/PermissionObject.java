package vn.unicom.thi360.identity.spi;

public enum PermissionObject {
    USER("USER", "Tài khoản"),
    CLASS("CLASS", "Lớp học"),
    ROLE("ROLE", "Vai trò"),
    PERMISSION("PERMISSION", "Quyền"),
    CATALOG("CATALOG", "Danh mục"),
    AUDIT("AUDIT", "Nhật ký"),
    APPEARANCE("APPEARANCE", "Giao diện"),
    QUESTION("QUESTION", "Ngân hàng câu hỏi"),
    EXAM("EXAM", "Bài thi"),
    PROMOTION("PROMOTION", "Khuyến mãi"),
    ORDER("ORDER", "Đơn hàng"),
    GRADING("GRADING", "Chấm bài"),
    ATTEMPT("ATTEMPT", "Lượt thi"),
    SUPPORT("SUPPORT", "Hỗ trợ"),
    REPORT("REPORT", "Báo cáo"),
    AI_CONFIG("AI_CONFIG", "Cấu hình AI"),
    ANNOUNCEMENT("ANNOUNCEMENT", "Thông báo");

    private final String code;
    private final String displayName;

    PermissionObject(String code, String displayName) {
        this.code = code;
        this.displayName = displayName;
    }

    public String code() {
        return code;
    }

    public String displayName() {
        return displayName;
    }
}
