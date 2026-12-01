package vn.unicom.thi360.exam.domain.solver;

/**
 * Định danh có cấu trúc của một chỉ tiêu cấp môn liên quan tới thất bại (spec 5.4: INVALID kèm
 * môn và chỉ tiêu; R2-23). Chỉ mô tả chỉ tiêu phía môn; thất bại phía nhóm vẫn mang ở
 * {@link PathResult#groupId()}.
 *
 * @param subjectCode mã môn của bài toán con chứa chỉ tiêu
 * @param sectionId   id của môn ({@link SectionOnPath#sectionId()}) khai báo chỉ tiêu; với môn
 *                    gộp từ nhiều ExamSection cùng mã, đây là section sở hữu chỉ tiêu
 * @param kind        loại chỉ tiêu: {@code ANSWER} (dạng trả lời "Đúng N"), {@code ANSWER_AT_LEAST}
 *                    (dạng trả lời "Ít nhất N"), {@code CELL} (ô lớp × độ khó), {@code GRADE} (chiều khối
 *                    lớp), {@code DIFFICULTY} (chiều độ khó), {@code TOPIC_CAP} (cận MAPID),
 *                    {@code TOPIC_CELL} (ô bảng chuyên đề), {@code SET_TOTAL} (tổng số chùm của môn)
 * @param key         mã của mục chỉ tiêu: khóa của mục dạng trả lời (tên dạng khi tập định dạng rỗng,
 *                    ngược lại {@code DẠNG{ĐỊNH_DẠNG,…}} sắp theo tên), mã khối lớp / độ khó,
 *                    {@code "grade/difficulty"} với ô, id luật với cận MAPID, {@link TopicCell#id()} với ô
 *                    bảng chuyên đề, {@code "min-max"} với tổng số chùm
 */
public record QuotaRef(String subjectCode, String sectionId, String kind, String key) {
}
