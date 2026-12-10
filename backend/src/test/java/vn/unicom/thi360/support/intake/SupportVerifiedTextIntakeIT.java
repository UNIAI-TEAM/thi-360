package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import vn.unicom.thi360.shared.config.VerifiedIntakeChannel;

import java.util.Map;

class SupportVerifiedTextIntakeIT extends SupportHttpFixture {
    @Test
    void textOnlyWritesAndRetriesRequireAnOpenChannelOnEveryPost() throws Exception {
        var mobile = login(false);
        var web = login(true);
        var create = createBody(key());
        releases(ANDROID);
        var receipt = ok(send(mobile, ANDROID, TICKETS, create));
        String path = TICKETS + "/" + receipt.required("ticketId").asText() + "/messages";
        var message = Map.of("messageKey", key(), "text", "Only text");
        var sent = ok(send(mobile, ANDROID, path, message));
        for (var entry :
                java.util.List.of(
                        Map.entry(mobile, IOS),
                        Map.entry(mobile, WEB),
                        Map.entry(web, ANDROID),
                        Map.entry(web, WEB))) {
            denyBoth(entry.getKey(), entry.getValue(), create, path, message);
        }
        denyBoth(mobile, null, create, path, message);
        denyBoth(web, null, create, path, message);
        releases(IOS);
        denyBoth(mobile, ANDROID, create, path, message);
        var before = counts();
        assertThat(ok(send(mobile, IOS, TICKETS, create))).isEqualTo(receipt);
        assertThat(ok(send(mobile, IOS, path, message))).isEqualTo(sent);
        assertThat(counts()).isEqualTo(before);
        create(mobile, IOS);
        ok(send(mobile, IOS, path, Map.of("messageKey", key(), "text", "iOS addition")));
        releases();
        assertThat(ok(read(mobile, ROOT + "/receipts/" + create.get("requestKey"))))
                .isEqualTo(receipt);
    }

    private void denyBoth(
            Session session,
            VerifiedIntakeChannel platform,
            Map<String, Object> create,
            String path,
            Map<String, String> message)
            throws Exception {
        var before = counts();
        send(session, platform, TICKETS, create).andExpect(status().isForbidden());
        send(session, platform, path, message).andExpect(status().isForbidden());
        send(session, platform, TICKETS, createBody(key())).andExpect(status().isForbidden());
        send(session, platform, path, Map.of("messageKey", key(), "text", "Denied"))
                .andExpect(status().isForbidden());
        assertThat(counts()).isEqualTo(before);
    }
}
