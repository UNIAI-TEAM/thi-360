package vn.unicom.thi360.audit;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.assertj.core.api.Assertions.assertThat;

public final class TracePathHttp extends LiveAuditListCaller {
    public TracePathHttp(String... rights) { super(rights); }
    public void remove(String right) { revoke(right); }
    public JsonNode chain(MockMvc http, UUID event, String dir, String kind, UUID after, String... via) throws Exception {
        var req=get("/api/v1/admin/audit-events/{id}/chain",event).with(request())
                .param("direction",dir).param("requestedKind",kind).param("size","1");
        if(after!=null) req.param("after",after.toString());
        if(via.length>0) req.param("via",via);
        return new ObjectMapper().readTree(http.perform(req).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
    }
    public static String edge(JsonNode response, UUID target) {
        var e=response.required("edges").get(0);
        assertThat(e.required("to").required("id").asText()).isEqualTo(target.toString());
        return e.path("to").path("kind").asText()+":"+e.path("evidenceId").asText()+":"+target;
    }
}
