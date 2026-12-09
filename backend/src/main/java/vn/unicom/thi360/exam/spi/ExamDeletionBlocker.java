package vn.unicom.thi360.exam.spi;

import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Cổng ngược để các module khác ({@code attempt}, {@code commerce}) báo lý do chặn xóa bài thi
 * theo lô mà không tạo phụ thuộc vòng giữa các module (RULES mục 4).
 */
public interface ExamDeletionBlocker {

    Map<UUID, Set<ExamDeleteBlockReason>> findBlockers(Collection<UUID> examIds);
}
