package vn.unicom.thi360.attempt.application.grading;

import java.time.Instant;
import java.time.ZoneId;
import vn.unicom.thi360.attempt.domain.Attempt;
import vn.unicom.thi360.attempt.domain.AttemptItem;
import vn.unicom.thi360.attempt.domain.AttemptState;
import vn.unicom.thi360.attempt.domain.EssayAssignment;
import vn.unicom.thi360.attempt.domain.EssayGradeState;
import vn.unicom.thi360.attempt.domain.ItemOutcome;
import vn.unicom.thi360.attempt.domain.grading.GradingAccessPolicy;
import vn.unicom.thi360.attempt.domain.grading.ItemAccess;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.questionbank.spi.QuestionType;
import vn.unicom.thi360.shared.security.CurrentUser;
import vn.unicom.thi360.shared.security.PermissionSet;
import vn.unicom.thi360.shared.security.Realm;

public final class GradingPolicySupport {

    public static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    private GradingPolicySupport() {}

    public static GradingAccessPolicy.Actor toActor(CurrentUser user) {
        boolean platformAdmin = user.realm() == Realm.MASTER || user.permissions().isAllGranted();
        PermissionSet perms = user.permissions();
        return new GradingAccessPolicy.Actor(
                user.id(),
                platformAdmin,
                perms.hasCode(Permissions.GRADING_VIEW),
                perms.hasCode(Permissions.GRADING_MODIFY),
                perms.hasCode(Permissions.GRADING_MANAGE));
    }

    public static boolean canReadAll(GradingAccessPolicy.Actor actor) {
        return actor.platformAdmin() || actor.canManage();
    }

    public static ItemAccess accessOf(CurrentUser user, EssayAssignment assignment) {
        GradingAccessPolicy.Assignment target = assignment == null
                ? GradingAccessPolicy.Assignment.UNASSIGNED
                : new GradingAccessPolicy.Assignment(assignment.getAssigneeId());
        return GradingAccessPolicy.of(toActor(user), target);
    }

    public static boolean isOverdue(
            ItemOutcome outcome, EssayGradeState gradeState, Instant dueAt, Instant now) {
        return outcome == ItemOutcome.PENDING_REVIEW
                && gradeState != EssayGradeState.FINAL
                && dueAt != null
                && now.isAfter(dueAt);
    }

    public static boolean isOverdue(
            String outcome, String gradeState, Instant dueAt, Instant now) {
        return "PENDING_REVIEW".equals(outcome)
                && !"FINAL".equals(gradeState)
                && dueAt != null
                && now.isAfter(dueAt);
    }

    public static boolean isEligibleEssayItem(Attempt attempt, AttemptItem item) {
        return item.getQuestionType() == QuestionType.ESSAY
                && item.isInScope()
                && item.getOutcome() != null
                && item.getOutcome() != ItemOutcome.BLANK
                && (attempt.getState() == AttemptState.PENDING_REVIEW
                        || attempt.getState() == AttemptState.SCORED);
    }
}
