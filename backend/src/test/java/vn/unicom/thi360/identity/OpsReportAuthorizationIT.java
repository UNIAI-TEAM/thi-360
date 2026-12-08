package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Set;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.identity.spi.OperationsAccess.MetricGroup;
import vn.unicom.thi360.identity.spi.OperationsAccess.ReportDetail;
import vn.unicom.thi360.shared.api.ForbiddenException;

class OpsReportAuthorizationIT extends OperationsAccessFixture {
    @Test
    void neitherBitAloneAndNoUnassignedGroupOrFinancialDetails() throws Exception {
        String totals = "/export?group=COMMERCE&detail=TOTALS";
        for (String only : new String[]{"REPORT.VIEW", "REPORT.EXPORT"}) {
            Actor single = actor(only);
            group(single, "METRIC", "COMMERCE");
            request(single, totals).andExpect(status().isForbidden());
        }
        Actor both = actor("REPORT.VIEW", "REPORT.EXPORT");
        request(both, totals).andExpect(status().isForbidden());
        group(both, "METRIC", "COMMERCE");
        assertThat(access.reportGroups(both.session())).containsExactly(MetricGroup.COMMERCE);
        assertThatThrownBy(() -> access.authorizeExport(both.session(),
                Set.of(MetricGroup.COMMERCE, MetricGroup.AI), ReportDetail.TOTALS))
                .isInstanceOf(ForbiddenException.class);
        request(both, totals).andExpect(status().isOk());
        request(both, "/export?group=AI&detail=TOTALS").andExpect(status().isForbidden());
        String details = "/export?group=COMMERCE&detail=ORDER_DETAILS";
        request(both, details).andExpect(status().isForbidden());
        grant(both.role(), "ORDER.VIEW");
        request(both, details).andExpect(status().isOk());
    }
    @Test
    void ticketDetailIsSupportOnlyAndRestoringTheRoleCannotReviveTheGrant() throws Exception {
        String ticket = "/export?group=SUPPORT&detail=TICKET_DETAILS";
        for (String missing : Set.of("REPORT.VIEW", "REPORT.EXPORT", "SUPPORT.VIEW")) {
            Actor partial = actor(java.util.stream.Stream.of("REPORT.VIEW", "REPORT.EXPORT", "SUPPORT.VIEW")
                    .filter(code -> !code.equals(missing)).toArray(String[]::new));
            group(partial, "METRIC", "SUPPORT");
            request(partial, ticket).andExpect(status().isForbidden());
            if (missing.equals("SUPPORT.VIEW")) {
                request(partial, "/export?group=SUPPORT&detail=TOTALS").andExpect(status().isOk());
            }
        }
        Actor owner = actor("REPORT.VIEW", "REPORT.EXPORT", "SUPPORT.VIEW");
        group(owner, "METRIC", "COMMERCE");
        request(owner, ticket).andExpect(status().isForbidden());
        group(owner, "METRIC", "SUPPORT");
        request(owner, "/export?group=COMMERCE&detail=TICKET_DETAILS").andExpect(status().isForbidden());
        request(owner, "/export?group=COMMERCE&detail=ORDER_DETAILS").andExpect(status().isForbidden());
        assertThatThrownBy(() -> access.authorizeExport(owner.session(), Set.of(MetricGroup.SUPPORT,
                MetricGroup.COMMERCE), ReportDetail.TICKET_DETAILS)).isInstanceOf(ForbiddenException.class);

        var id = java.util.UUID.fromString(request(owner, ticket).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString().replace("\"", ""));
        probe.runJob(id);
        request(owner, "/download/" + id).andExpect(status().isOk());
        jdbc.update("""
                DELETE FROM identity.role_permission WHERE role_id = ? AND permission_id =
                    (SELECT id FROM identity.permission WHERE code = 'SUPPORT.VIEW')
                """, owner.role());
        assertThatThrownBy(() -> probe.runJob(id)).isInstanceOf(ForbiddenException.class);
        grant(owner.role(), "SUPPORT.VIEW");
        request(owner, ticket).andExpect(status().isOk());
        assertThatThrownBy(() -> probe.runJob(id)).isInstanceOf(ForbiddenException.class);
        request(owner, "/download/" + id).andExpect(status().isForbidden());
    }
}
