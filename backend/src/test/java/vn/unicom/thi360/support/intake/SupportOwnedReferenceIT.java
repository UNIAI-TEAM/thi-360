package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.node.ObjectNode;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

import java.util.*;

class SupportOwnedReferenceIT extends SupportHttpFixture {
    @Test
    void sourceLinksUseTheCurrentOwnerAndNeverCopyResultContent() throws Exception {
        var a = login(false, ANDROID);
        UUID source = UUID.randomUUID();
        results.scoreOnlyOwners.put(source, account.getId());
        String key = key();
        var request =
                Map.of(
                        "category",
                        "RESULT",
                        "description",
                        "Synthetic score-only result",
                        "requestKey",
                        key,
                        "source",
                        Map.of("kind", "RESULT", "id", source));
        String id = ok(send(a, ANDROID, TICKETS, request)).required("ticketId").asText();
        assertThat(ok(read(a, TICKETS + "/" + id)).required("source").properties()).hasSize(2);
        assertThat(ok(read(a, ROOT + "/sources?kind=RESULT")).toString())
                .contains(source.toString());
        newAccount();
        var b = login(false, IOS);
        var absent = error(read(b, TICKETS + "/" + UUID.randomUUID()));
        assertThat(error(read(b, TICKETS + "/" + id))).isEqualTo(absent);
        assertThat(error(read(b, TICKETS + "/" + id + "/messages"))).isEqualTo(absent);
        assertThat(error(read(b, TICKETS + "/" + id + "/receipts/" + key))).isEqualTo(absent);
        var before = counts();
        for (String kind : List.of("ORDER", "ATTEMPT", "RESULT", "AI")) {
            assertThat(
                            error(
                                    send(
                                            b,
                                            IOS,
                                            TICKETS,
                                            Map.of(
                                                    "requestKey",
                                                    key(),
                                                    "category",
                                                    kind,
                                                    "description",
                                                    "Reference",
                                                    "source",
                                                    Map.of("kind", kind, "id", source)))))
                    .isEqualTo(absent);
            assertThat(ok(read(b, ROOT + "/sources?kind=" + kind)).isEmpty()).isTrue();
        }
        assertThat(ok(read(b, ROOT + "/receipts/" + key)).required("result").asText())
                .isEqualTo("NOT_RECORDED");
        assertThat(ok(read(b, ROOT + "/receipts")).required("items").isEmpty()).isTrue();
        send(b, IOS, TICKETS, Map.of("requestKey", key(), "category", "OTHER", "description", " "))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[0].field").value("description"));
        assertThat(counts()).isEqualTo(before);
        results.scoreOnlyOwners.remove(source);
        assertThat(ok(read(a, TICKETS + "/" + id)).path("source").isObject()).isFalse();
    }

    @Test
    void supportSourcesIncludeDeskLabelWhenAvailable() throws Exception {
        var session = login(false, ANDROID);
        UUID labeled = UUID.randomUUID();
        UUID unlabeled = UUID.randomUUID();
        results.scoreOnlyOwners.put(labeled, account.getId());
        results.labels.put(labeled, "Đề thi HSA mẫu 01");
        results.scoreOnlyOwners.put(unlabeled, account.getId());
        try {
            var list = ok(read(session, ROOT + "/sources?kind=RESULT"));
            assertThat(list).hasSize(2);
            var byId = new HashMap<String, com.fasterxml.jackson.databind.JsonNode>();
            list.forEach(item -> byId.put(item.required("id").asText(), item));
            assertThat(byId.get(labeled.toString()).path("label").asText()).isEqualTo("Đề thi HSA mẫu 01");
            assertThat(byId.get(unlabeled.toString()).has("label")).isFalse();
        } finally {
            results.scoreOnlyOwners.remove(labeled);
            results.labels.remove(labeled);
            results.scoreOnlyOwners.remove(unlabeled);
        }
    }

    private ObjectNode error(ResultActions result) throws Exception {
        var body =
                (ObjectNode)
                        mapper.readTree(
                                result.andExpect(status().isNotFound())
                                        .andReturn()
                                        .getResponse()
                                        .getContentAsByteArray());
        body.remove("traceId");
        return body;
    }
}
