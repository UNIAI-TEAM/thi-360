package vn.unicom.thi360.support.intake;

import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.mobilecontract.MobileFixtureCertifier;

class SupportMobileBoundaryTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final Path root = MobileFixtureCertifier.contractsMobileDir();

    @Test void mobileSpecAndResponseFixturesContainOnlyLearnerData() throws Exception {
        var spec=mapper.readTree(root.resolve("openapi-mobile.json").toFile());
        publicSpec(spec);
        var fixture=mapper.readTree(root.resolve("api/support-listMySupportMessages-200-attached.json").toFile());
        publicConversation(fixture);
        ObjectNode fields=(ObjectNode) fixture.required("items").get(0);
        fields.put("internalNote","fixture-only");
        assertThatThrownBy(()->publicConversation(fixture)).isInstanceOf(AssertionError.class).hasMessageContaining("internalNote");
        ((ObjectNode)spec.required("paths")).putObject("/api/v1/admin/support/tickets");
        assertThatThrownBy(()->publicSpec(spec)).isInstanceOf(AssertionError.class).hasMessageContaining("/api/v1/admin/support/tickets");
    }
    private void publicSpec(JsonNode spec) {
        assertThat(spec.required("paths").properties().stream().map(Map.Entry::getKey).filter(s->s.startsWith("/api/v1/admin/")).toList()).isEmpty();
        var schemas=spec.required("components").required("schemas");
        assertThat(schemas.properties().stream().map(Map.Entry::getKey)).doesNotContain("DeskMessage","DeskTicket","StaffMessage","PageDeskMessage");
        fields(schemas.required("PublicMessage").required("properties"),"messageId","author","receivedAt","text","files");
        fields(schemas.required("VisibleFile").required("properties"),"id","name");
    }
    private void publicConversation(JsonNode response) {
        fields(response,"items","nextCursor");
        for (var item:response.required("items")) {
            fields(item,"messageId","author","receivedAt","text","files");
            assertThat(item.required("author").asText()).isIn("LEARNER","STAFF");
            for(var file:item.required("files")) fields(file,"id","name");
        }
    }
    private void fields(JsonNode n,String... names) {
        assertThat(n.properties().stream().map(Map.Entry::getKey)).containsExactlyInAnyOrder(names);
    }
}
