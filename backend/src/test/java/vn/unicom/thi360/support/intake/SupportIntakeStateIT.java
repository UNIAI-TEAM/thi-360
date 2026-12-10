package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.util.Map;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.shared.config.VerifiedIntakeChannel;

class SupportIntakeStateIT extends SupportHttpFixture {
    @Test
    void currentDecisionIsNotCachedAndNeverGrantsAWrite() throws Exception {
        var mobile = login(false);
        var web = login(true);
        var ticket = create(mobile, ANDROID);
        var before = counts();
        releases(ANDROID, WEB);
        state(mobile, ANDROID, true);
        state(web, null, true);
        state(web, IOS, true);
        state(mobile, null, false);
        state(mobile, IOS, false);
        state(mobile, WEB, false);
        mockMvc.perform(mobile.authorize(get(ROOT + "/intake-state")
                        .param("platform", "ANDROID").header("X-Platform", "ANDROID")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.intakeAllowed").value(false));
        releases();
        state(mobile, ANDROID, false);
        state(web, null, false);
        send(mobile, ANDROID, TICKETS + "/" + ticket + "/messages",
                Map.of("messageKey", key(), "text", "Closed")).andExpect(status().isForbidden());
        read(mobile, TICKETS + "/" + ticket).andExpect(status().isOk());
        assertThat(counts()).isEqualTo(before);
        mockMvc.perform(tokenRequest(mobile, "logout")).andExpect(status().is2xxSuccessful());
        read(mobile, ROOT + "/intake-state").andExpect(status().isUnauthorized());
        mockMvc.perform(get(ROOT + "/intake-state")).andExpect(status().isUnauthorized());
    }

    private void state(Session session, VerifiedIntakeChannel platform, boolean expected) throws Exception {
        var response = intakeState(session, platform).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "private, no-store"))
                .andReturn().getResponse();
        assertThat(mapper.readTree(response.getContentAsByteArray()))
                .isEqualTo(mapper.valueToTree(Map.of("intakeAllowed", expected)));
    }
}
