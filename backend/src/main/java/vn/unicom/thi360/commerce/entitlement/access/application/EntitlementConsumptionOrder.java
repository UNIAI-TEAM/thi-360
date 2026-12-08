package vn.unicom.thi360.commerce.entitlement.access.application;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import vn.unicom.thi360.commerce.classassignment.application.AssignmentStartWindowSource.Window;
import vn.unicom.thi360.commerce.entitlement.access.infrastructure.ExamAccessReadRepository.EntitlementRow;
import vn.unicom.thi360.commerce.entitlement.application.GrantStartWindowResolver.Candidate;
import vn.unicom.thi360.commerce.entitlement.application.GrantStartWindowResolver.Selection;

/**
 * Thứ tự tiêu lượt khi học viên có nhiều nguồn quyền cho cùng một bài thi (UNI-1791):
 * <ol>
 *   <li>Ưu tiên lượt lớp ({@code CLASS}) trước lượt mua ({@code PURCHASE}) vì lượt lớp có thể có hạn bắt đầu
 *       ({@link Window.Until}) hoặc bị thu hồi khi lớp thu hồi đợt giao / học viên rời lớp, trong khi lượt mua là tài
 *       sản vô hạn của học viên.</li>
 *   <li>Trong cùng nhóm nguồn: ưu tiên lần cấp có hạn sớm nhất ({@link Window.Until}) trước vô hạn
 *       ({@link Window.Unbounded}).</li>
 *   <li>Hòa tiếp thì theo FIFO ({@code grantedAt} sớm nhất), cuối cùng theo {@code entitlement.id} để tất định.</li>
 * </ol>
 */
final class EntitlementConsumptionOrder {

    record Entry(EntitlementRow entitlement, Selection selection) {
        int attemptsLeft() {
            return selection == null ? 0 : selection.attemptsLeft();
        }

        Candidate nextCandidate() {
            return selection == null ? null : selection.first();
        }

        boolean isClass() {
            return "CLASS".equals(entitlement.source());
        }
    }

    private static final Comparator<Entry> CONSUMABLE_COMPARATOR = Comparator
            .comparingInt((Entry e) -> e.isClass() ? 0 : 1)
            .thenComparing(e -> deadlineOf(e.nextCandidate()), Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(e -> grantedAtOf(e.nextCandidate()), Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(e -> e.entitlement().id());

    private EntitlementConsumptionOrder() {
    }

    static Optional<Entry> pickNextConsumable(List<Entry> entries) {
        return entries.stream()
                .filter(e -> e.attemptsLeft() > 0)
                .min(CONSUMABLE_COMPARATOR);
    }

    private static Instant deadlineOf(Candidate candidate) {
        if (candidate != null && candidate.window() instanceof Window.Until until) {
            return until.exclusive();
        }
        return null;
    }

    private static Instant grantedAtOf(Candidate candidate) {
        return candidate == null ? null : candidate.grantedAt();
    }
}
