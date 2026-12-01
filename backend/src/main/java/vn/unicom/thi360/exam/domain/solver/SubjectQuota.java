package vn.unicom.thi360.exam.domain.solver;

import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Chỉ tiêu cấp môn (B9, spec 5.2): tính trên mọi đơn vị đếm của mọi nhóm trong môn, kể cả câu con
 * của chùm. Mỗi thành phần để {@code null} nghĩa là môn không kiểm soát thành phần đó; đã khai thì
 * tổng quy ra số câu phải bằng số câu của môn.
 *
 * @param answerQuotas chỉ tiêu theo dạng trả lời (D22), ví dụ Toán HSA SINGLE_CHOICE 35 +
 *                     SHORT_ANSWER 15; null khi môn không kiểm soát dạng trả lời
 * @param matrix       chỉ tiêu lớp × độ khó của môn; null khi không kiểm soát
 * @param caps         cận trên số đơn vị mang một MAPID (UNI-2758), của cả môn hoặc của một nhóm
 * @param mapidMatrix  true khi mọi chỉ tiêu chủ đề của môn đến từ luật MAPID (mapidMode MATRIX): các số tối thiểu
 *                     đó là cứng, nên cắt 17 → 16 không được phá chúng; chỉ tiêu chủ đề cũ giữ cách dự phòng H3.
 *                     Là cờ mode của section, không phải bằng chứng có chỉ tiêu — PathSearch tự kiểm tra nội
 *                     dung qua {@link TopicQuota#mapid}
 * @param topicMatrix  ô Bắt buộc của bảng chuyên đề × độ khó (TSA R-5): phạm vi gán riêng {@code TOPIC_MATRIX},
 *                     độc lập với {@code topicQuotas}; rỗng khi môn không có bảng
 */
public record SubjectQuota(AnswerQuotas answerQuotas, MatrixQuota matrix, List<TopicQuota> topicQuotas,
        List<ExamDimensionQuota> examQuotas, List<TopicCap> caps, boolean mapidMatrix, List<TopicCell> topicMatrix) {

    public SubjectQuota {
        topicQuotas = topicQuotas == null ? List.of() : List.copyOf(topicQuotas);
        examQuotas = examQuotas == null ? List.of() : List.copyOf(examQuotas);
        caps = caps == null ? List.of() : List.copyOf(caps);
        topicMatrix = topicMatrix == null ? List.of() : List.copyOf(topicMatrix);
        if (topicMatrix.stream().map(TopicCell::id).distinct().count() != topicMatrix.size()) {
            throw new IllegalArgumentException("duplicate topic matrix cell");
        }
    }

    public SubjectQuota(AnswerQuotas answerQuotas, MatrixQuota matrix, List<TopicQuota> topicQuotas,
            List<ExamDimensionQuota> examQuotas, List<TopicCap> caps, boolean mapidMatrix) {
        this(answerQuotas, matrix, topicQuotas, examQuotas, caps, mapidMatrix, List.of());
    }

    public SubjectQuota(AnswerQuotas answerQuotas, MatrixQuota matrix, List<TopicQuota> topicQuotas,
            List<ExamDimensionQuota> examQuotas, List<TopicCap> caps) {
        this(answerQuotas, matrix, topicQuotas, examQuotas, caps, false);
    }

    public SubjectQuota(AnswerQuotas answerQuotas, MatrixQuota matrix, List<TopicQuota> topicQuotas,
            List<ExamDimensionQuota> examQuotas) {
        this(answerQuotas, matrix, topicQuotas, examQuotas, List.of());
    }

    public SubjectQuota(AnswerQuotas answerQuotas, MatrixQuota matrix, List<TopicQuota> topicQuotas) {
        this(answerQuotas, matrix, topicQuotas, List.of());
    }

    public SubjectQuota(AnswerQuotas answerQuotas, MatrixQuota matrix) {
        this(answerQuotas, matrix, List.of());
    }

    /** Môn không có chỉ tiêu cấp môn nào. */
    public static final SubjectQuota NONE = new SubjectQuota(null, null);

    /**
     * Chỉ tiêu dạng trả lời của môn: dãy (mã dạng trả lời theo D22, giá trị) theo thứ tự khai báo —
     * thứ tự này quyết định xử lý hòa của phần dư lớn nhất khi {@code unit} là
     * {@link QuotaUnit#PERCENT}.
     *
     * @param items (answerType, giá trị) theo thứ tự khai báo; {@code code} của
     *              {@link DimensionQuota} mang mã dạng trả lời
     * @param unit  đơn vị của mọi giá trị
     * @param terms toán tử và tập định dạng của từng mục, song song theo chỉ số với {@code items}
     */
    public record AnswerQuotas(List<DimensionQuota> items, QuotaUnit unit, List<AnswerTerm> terms) {

        /** Mọi mục "Đúng N", mọi định dạng: đầu vào của mọi kỳ trước TSA. */
        public AnswerQuotas(List<DimensionQuota> items, QuotaUnit unit) {
            this(items, unit, null);
        }

        public AnswerQuotas {
            Objects.requireNonNull(items, "items must not be null");
            items = List.copyOf(items);
            Objects.requireNonNull(unit, "unit must not be null");
            terms = terms == null ? Collections.nCopies(items.size(), AnswerTerm.EXACT_ANY) : List.copyOf(terms);
            if (terms.size() != items.size()) {
                throw new IllegalArgumentException("terms must be index-aligned with items");
            }
            for (int i = 0; i < items.size(); i++) {
                for (int j = 0; j < i; j++) {
                    if (items.get(i).code().equals(items.get(j).code()) && terms.get(i).overlaps(terms.get(j))) {
                        throw new IllegalArgumentException("duplicate answer type quota " + items.get(i).code());
                    }
                }
                if (terms.get(i).atLeast() && unit != QuotaUnit.COUNT) {
                    throw new IllegalArgumentException("an AT_LEAST answer type quota must be resolved to COUNT");
                }
            }
        }

        /** Có mục "Ít nhất" hoặc tập định dạng không rỗng: bộ giải dựng phân hoạch EXACT + REST (B1). */
        public boolean hasTerms() {
            for (AnswerTerm term : terms) {
                if (term.atLeast() || !term.formats().isEmpty()) {
                    return true;
                }
            }
            return false;
        }
    }
}
