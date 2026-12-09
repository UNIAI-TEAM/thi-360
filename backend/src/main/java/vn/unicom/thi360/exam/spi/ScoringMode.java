package vn.unicom.thi360.exam.spi;

import com.fasterxml.jackson.annotation.JsonAlias;

/**
 * Phương thức chấm điểm của một quy tắc trong biểu điểm bài thi (UNI-1744 v2).
 */
public enum ScoringMode {
    /**
     * Điểm cố định mỗi câu: đúng được {@code points}, sai được {@code wrongPoints} (mặc định 0, số âm là trừ điểm),
     * bỏ trống được {@code blankPoints} (mặc định 0). Giữ alias {@code WHOLE_ITEM} để đọc bản chụp cũ.
     */
    @JsonAlias("WHOLE_ITEM")
    FIXED_POINTS,
    /** Bậc thang theo số ý đúng: {@code levels[k]} là điểm khi đúng {@code k} ý (từ 0 đến đủ số ý). */
    COUNT_TABLE,
    /** Tuyến tính theo từng ý hoặc cặp: mỗi ý/cặp đúng được {@code unitPoints}, hoặc {@code points} chia đều cho số ý. */
    PER_UNIT,
    /** Đúng hết mới được điểm: đúng toàn bộ các ý/vị trí/phương án mới được {@code points}; sai được {@code wrongPoints}. */
    ALL_OR_NOTHING,
    /**
     * Nhiều đáp án đúng: cấu hình riêng bảng điểm theo số đáp án đúng chọn được (tách theo câu có 2, 3, 4 đáp án đúng)
     * và cách xử lý khi chọn sai (không ảnh hưởng / trừ điểm mỗi đáp án sai / mất điểm cả câu) kèm điểm không âm.
     */
    MULTI_ANSWER,
    /** Chấm tay (tự luận): điểm tối đa {@code points}; ngoài phạm vi chấm tự động. */
    MANUAL,
    /**
     * Chỉ dùng cho bản chụp bài đã công bố trước UNI-3061 khi chưa có số liệu để tái tạo quy tắc: lấy điểm của chính
     * phiên bản câu được giao.
     */
    QUESTION_POINTS
}
