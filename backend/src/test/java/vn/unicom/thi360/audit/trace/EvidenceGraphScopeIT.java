package vn.unicom.thi360.audit.trace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;

import vn.unicom.thi360.audit.spi.AuditEvent;

import java.util.Map;

class EvidenceGraphScopeIT extends TraceGraphHttpFixture {
    @Test
    void revokedLiveAuditDeniesPublishedLegacyListAndCount() throws Exception {
        var target = id();
        tx.executeWithoutResult(txn -> recorder.record(AuditEvent.success(
                "identity", "PROFILE_CHANGED", "USER", target.toString(), "profile", Map.of("marker", "legacy-private"))));
        outbox.relayBatch(100);
        var query = request(PATH).param("targetType", "USER").param("targetId", target.toString());
        var before = read(query);
        assertThat(before.required("totalItems").asLong()).isOne();
        assertThat(before.required("items").get(0).required("targetId").asText()).isEqualTo(target.toString());
        revoke("AUDIT.VIEW"); // The request principal still advertises its original permissions.
        var body = mockMvc.perform(request(PATH).param("targetType","USER").param("targetId", target.toString()))
                .andExpect(status().isForbidden()).andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("totalItems", "legacy-private", target.toString());
    }

    @Test
    void publishedVersionMatchesOnlyTheAuthorizedDirectExam() throws Exception {
        var other = id();
        tx.executeWithoutResult(
                t -> {
                    recorder.record(
                            AuditEvent.success(
                                    "EXAM",
                                    "EXAM.PUBLISH",
                                    "exam",
                                    exam.toString(),
                                    "fixture",
                                    Map.of("version", 3)));
                    recorder.record(
                            AuditEvent.success(
                                    "EXAM",
                                    "EXAM.PUBLISH",
                                    "exam",
                                    exam.toString(),
                                    "fixture",
                                    Map.of("version", 4)));
                    recorder.record(
                            AuditEvent.success(
                                    "EXAM",
                                    "EXAM.PUBLISH",
                                    "exam",
                                    other.toString(),
                                    "fixture",
                                    Map.of("version", 3)));
                });
        outbox.relayBatch(100);
        var req =
                request(PATH)
                        .param("targetType", "exam")
                        .param("targetId", exam.toString())
                        .param("targetVersion", "3");
        var page = read(req);
        assertThat(page.required("totalItems").asLong()).isOne();
        var item = page.required("items").get(0);
        assertThat(item.required("targetId").asText()).isEqualTo(exam.toString());
        assertThat(item.path("after").isMissingNode() || item.path("after").isNull()).isTrue();
        revoke("EXAM.VIEW");
        assertThat(read(req).required("totalItems").asLong()).isZero();
    }

    @Test
    void revokedIntermediateDestinationStopsTheBranchAndPreviousContinuation() throws Exception {
        var issued = chain(paymentEvent, "FORWARD", "GRANT");
        var next = chain(paymentEvent, "FORWARD", "ATTEMPT", step(issued));
        var via = step(next);
        assertThat(next.required("targets").get(0).required("id").asText())
                .isEqualTo(attempt.toString());
        revoke("ATTEMPT.VIEW");
        var restricted = json.readTree("{\"state\":\"RESTRICTED\"}");
        assertThat(chain(paymentEvent, "FORWARD", "ATTEMPT", step(issued))).isEqualTo(restricted);
        assertThat(chain(paymentEvent, "FORWARD", "EXAM_SNAPSHOT", step(issued), via))
                .isEqualTo(restricted);
        var count =
                read(
                        request(PATH)
                                .param("targetType", "ATTEMPT")
                                .param("targetId", attempt.toString()));
        assertThat(count.required("totalItems").asLong()).isZero();
        assertThat(count.required("items").isEmpty()).isTrue();
        mockMvc.perform(request(PATH + "/" + attemptEvent)).andExpect(status().isNotFound());
        mockMvc.perform(request(PATH + "/" + attemptEvent + "/chain"))
                .andExpect(status().isNotFound());
        revoke("AUDIT.VIEW");
        mockMvc.perform(request(PATH).param("module", "commerce"))
                .andExpect(status().isForbidden());
        mockMvc.perform(request(PATH + "/" + paymentEvent)).andExpect(status().isForbidden());
        mockMvc.perform(request(PATH + "/" + paymentEvent + "/chain"))
                .andExpect(status().isForbidden());
    }
}
