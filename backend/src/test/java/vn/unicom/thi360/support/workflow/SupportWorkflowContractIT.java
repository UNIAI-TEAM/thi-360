package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;

import java.util.UUID;

class SupportWorkflowContractIT extends SupportHttpFixture {
    private static final String DESK = "/api/v1/admin/support/tickets";

    @Test
    void filteredSearchAndAcceptedDeskListRemainSeparateLiveOperations() throws Exception {
        var learner = login(false, ANDROID);
        UUID ticket = create(learner, ANDROID), owner = account.getId();
        newAccount();
        staff(QUEUE, "SUPPORT.VIEW");
        var viewer = login(true, null);
        var desk = ok(read(viewer, DESK));
        assertThat(desk.required("items").get(0).required("ticket").required("ticketId").asText())
                .isEqualTo(ticket.toString());
        var filtered =
                ok(
                        read(
                                viewer,
                                DESK
                                        + "/search?filterVersion=1&accountId="
                                        + owner
                                        + "&unassigned=true"));
        assertThat(filtered.required("total").asLong()).isEqualTo(1);
        assertThat(filtered.required("items").get(0).required("ticketId").asText())
                .isEqualTo(ticket.toString());
        read(viewer, DESK + "/search?filterVersion=9").andExpect(status().isBadRequest());
        var paths = ok(read(viewer, "/v3/api-docs")).required("paths");
        assertThat(paths.required(DESK).required("get").required("operationId").asText())
                .isEqualTo("listSupportQueue");
        assertThat(
                        paths.required(DESK + "/search")
                                .required("get")
                                .required("operationId")
                                .asText())
                .isEqualTo("searchSupportQueue");
        assertThat(paths.required(DESK + "/{id}").required("get").required("operationId").asText())
                .isEqualTo("getSupportDeskTicket");
    }
}
