package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;

import java.util.Map;

class SupportVerifiedTextIntakeIT extends SupportHttpFixture {
    @Test
    void textOnlyWritesAndRetriesRequireAnOpenVerifiedChannelOnEveryPost() throws Exception {
        var android = login(false, ANDROID);
        var ios = login(false, IOS);
        var old = login(false, null);
        var nativeAtWeb = login(true, ANDROID);
        var create = createBody(key());
        releases(ANDROID);
        var receipt = ok(send(android, ANDROID, TICKETS, create));
        String path = TICKETS + "/" + receipt.required("ticketId").asText() + "/messages";
        var message = Map.of("messageKey", key(), "text", "Only text");
        var sent = ok(send(android, ANDROID, path, message));
        for (var entry :
                java.util.List.of(
                        Map.entry(ios, IOS),
                        Map.entry(android, WEB),
                        Map.entry(old, ANDROID),
                        Map.entry(nativeAtWeb, WEB))) {
            denyBoth(entry.getKey(), entry.getValue(), create, path, message);
        }
        denyBoth(android, null, create, path, message);
        releases(IOS);
        denyBoth(android, ANDROID, create, path, message);
        var before = counts();
        assertThat(ok(send(ios, IOS, TICKETS, create))).isEqualTo(receipt);
        assertThat(ok(send(ios, IOS, path, message))).isEqualTo(sent);
        assertThat(counts()).isEqualTo(before);
        create(ios, IOS);
        ok(send(ios, IOS, path, Map.of("messageKey", key(), "text", "iOS addition")));
        releases();
        assertThat(ok(read(android, ROOT + "/receipts/" + create.get("requestKey"))))
                .isEqualTo(receipt);
    }

    private void denyBoth(
            Session session,
            FixtureClient proof,
            Map<String, Object> create,
            String path,
            Map<String, String> message)
            throws Exception {
        var before = counts();
        send(session, proof, TICKETS, create).andExpect(status().isForbidden());
        send(session, proof, path, message).andExpect(status().isForbidden());
        send(session, proof, TICKETS, createBody(key())).andExpect(status().isForbidden());
        send(session, proof, path, Map.of("messageKey", key(), "text", "Denied"))
                .andExpect(status().isForbidden());
        assertThat(counts()).isEqualTo(before);
    }
}
