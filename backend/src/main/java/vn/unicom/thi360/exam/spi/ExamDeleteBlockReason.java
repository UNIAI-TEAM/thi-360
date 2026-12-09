package vn.unicom.thi360.exam.spi;

/**
 * Lý do chặn xóa bài thi theo thứ tự ưu tiên (UNI-3122).
 * Tên hằng đồng thời là mã lỗi HTTP 409 và giá trị {@code deleteBlockReason} của danh sách bài thi.
 */
public enum ExamDeleteBlockReason {
    EXAM_DELETE_PUBLISHED,
    EXAM_DELETE_HAS_ATTEMPTS,
    EXAM_DELETE_HAS_ORDERS,
    EXAM_DELETE_ASSIGNED_TO_CLASS,
    EXAM_DELETE_IN_BUNDLE;

    public String code() {
        return name();
    }
}
