package vn.unicom.thi360.attempt.domain.grading;

import java.util.Collection;
import java.util.Objects;
import java.util.UUID;
import vn.unicom.thi360.identity.spi.Permissions;

public final class GradingAccessPolicy {

    private GradingAccessPolicy() {}

    public static ItemAccess of(Actor actor, Assignment assignment) {
        Objects.requireNonNull(actor, "actor");
        if (actor.platformAdmin()) {
            return ItemAccess.GRADABLE;
        }
        boolean withinPersonalScope =
                assignment == null
                        || assignment.assigneeId() == null
                        || Objects.equals(actor.userId(), assignment.assigneeId());
        if (actor.canModify() && withinPersonalScope) {
            return ItemAccess.GRADABLE;
        }
        if (actor.canManage()) {
            return ItemAccess.READ_ONLY;
        }
        if (actor.canView() && withinPersonalScope) {
            return ItemAccess.READ_ONLY;
        }
        return ItemAccess.HIDDEN;
    }

    public record Actor(
            UUID userId,
            boolean platformAdmin,
            boolean canView,
            boolean canModify,
            boolean canManage) {

        public static Actor of(UUID userId, boolean platformAdmin, Collection<String> permissions) {
            boolean view = permissions != null && permissions.contains(Permissions.GRADING_VIEW);
            boolean modify = permissions != null && permissions.contains(Permissions.GRADING_MODIFY);
            boolean manage = permissions != null && permissions.contains(Permissions.GRADING_MANAGE);
            return new Actor(userId, platformAdmin, view, modify, manage);
        }
    }

    public record Assignment(UUID assigneeId) {

        public static final Assignment UNASSIGNED = new Assignment(null);
    }
}
