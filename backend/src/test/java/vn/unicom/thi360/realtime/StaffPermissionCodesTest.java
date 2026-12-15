package vn.unicom.thi360.realtime;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.core.annotation.AnnotatedElementUtils;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.realtime.api.AdminEventsController;
import vn.unicom.thi360.realtime.spi.StaffPermissionCodes;
import vn.unicom.thi360.shared.security.RequirePermission;

class StaffPermissionCodesTest {

    @Test
    void constantsMatchIdentityPermissionsExactly() {
        assertThat(StaffPermissionCodes.SUPPORT_VIEW).isEqualTo(Permissions.SUPPORT_VIEW);
        assertThat(StaffPermissionCodes.ORDER_VIEW).isEqualTo(Permissions.ORDER_VIEW);
        assertThat(StaffPermissionCodes.GRADING_VIEW).isEqualTo(Permissions.GRADING_VIEW);
        assertThat(StaffPermissionCodes.GRADING_MODIFY).isEqualTo(Permissions.GRADING_MODIFY);
        assertThat(StaffPermissionCodes.GRADING_MANAGE).isEqualTo(Permissions.GRADING_MANAGE);
        assertThat(StaffPermissionCodes.USER_MODIFY).isEqualTo(Permissions.USER_MODIFY);
        assertThat(StaffPermissionCodes.EXAM_VIEW).isEqualTo(Permissions.EXAM_VIEW);
        assertThat(StaffPermissionCodes.AUDIT_VIEW).isEqualTo(Permissions.AUDIT_VIEW);

        assertThat(StaffPermissionCodes.ALL).containsExactly(
                Permissions.SUPPORT_VIEW,
                Permissions.ORDER_VIEW,
                Permissions.GRADING_VIEW,
                Permissions.GRADING_MODIFY,
                Permissions.GRADING_MANAGE,
                Permissions.USER_MODIFY,
                Permissions.EXAM_VIEW,
                Permissions.AUDIT_VIEW);
    }

    @Test
    void adminEventsControllerAnyOfMatchesAllList() throws Exception {
        Method handler = AdminEventsController.class.getMethod(
                "streamAdminEvents",
                jakarta.servlet.http.HttpServletRequest.class,
                jakarta.servlet.http.HttpServletResponse.class);
        RequirePermission annotation = AnnotatedElementUtils.findMergedAnnotation(handler, RequirePermission.class);
        assertThat(annotation).isNotNull();
        assertThat(annotation.value()).isEmpty();
        assertThat(List.of(annotation.anyOf())).containsExactlyInAnyOrderElementsOf(StaffPermissionCodes.ALL);
    }
}
