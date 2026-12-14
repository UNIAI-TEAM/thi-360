package vn.unicom.thi360.realtime.spi;

import java.util.List;

public final class StaffPermissionCodes {

    public static final String SUPPORT_VIEW = "SUPPORT.VIEW";
    public static final String ORDER_VIEW = "ORDER.VIEW";
    public static final String GRADING_VIEW = "GRADING.VIEW";
    public static final String GRADING_MODIFY = "GRADING.MODIFY";
    public static final String GRADING_MANAGE = "GRADING.MANAGE";
    public static final String USER_MODIFY = "USER.MODIFY";
    public static final String EXAM_VIEW = "EXAM.VIEW";
    public static final String AUDIT_VIEW = "AUDIT.VIEW";

    public static final List<String> ALL = List.of(
            SUPPORT_VIEW,
            ORDER_VIEW,
            GRADING_VIEW,
            GRADING_MODIFY,
            GRADING_MANAGE,
            USER_MODIFY,
            EXAM_VIEW,
            AUDIT_VIEW);

    private StaffPermissionCodes() {}
}
