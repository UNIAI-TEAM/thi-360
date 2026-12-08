package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;

class DeskSourceRoutingIT extends SupportHttpFixture {
    @Test void staffMayOpenOnlyTheVerifiedOrderAndOnlyWithCurrentPermissions() throws Exception {
        var order=UUID.randomUUID();var code="DESK-"+order.toString().substring(0,8);
        CommerceTestFixtures.insertMinimalStubOrder(jdbc,order,account.getId(),UUID.randomUUID(),code);
        var learner=login(false,ANDROID);
        var ticket=ok(send(learner,ANDROID,TICKETS,Map.of("category","ORDER","description","Order enquiry","requestKey",key(),
                "source",Map.of("kind","ORDER","id",order)))).required("ticketId").asText();
        var path="/api/v1/admin/support/tickets/"+ticket;
        newAccount();staff(QUEUE,"SUPPORT.VIEW");
        assertThat(ok(read(login(true,null),path)).has("destination")).isFalse();
        newAccount();staff(QUEUE,"SUPPORT.VIEW","ORDER.VIEW");
        var allowed=login(true,null);
        var found=ok(read(allowed,path));
        assertThat(found.at("/destination/kind").asText()).isEqualTo("ORDER");
        assertThat(found.at("/destination/key").asText()).isEqualTo(code);
        assertThat(found.required("ticket").path("source").isObject()).isFalse();
        var nav=ok(read(allowed,"/api/v1/admin/operations/entries"));
        assertThat(nav.required("desk").asBoolean()).isTrue();
        assertThat(nav.required("reports").asBoolean()).isFalse();
        assertThat(nav.required("journal").asBoolean()).isFalse();
        jdbc.update("DELETE FROM identity.ops_group_grant WHERE principal_id=? AND kind='QUEUE'",account.getId());
        assertThat(ok(read(allowed,"/api/v1/admin/operations/entries")).required("desk").asBoolean()).isFalse();
        read(allowed,path).andExpect(status().isNotFound());
    }
}
