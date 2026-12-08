package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.util.Map;
import org.junit.jupiter.api.Test;

class SupportIntakeStateIT extends SupportHttpFixture {
    @Test
    void currentDecisionIsNotCachedAndNeverGrantsAWrite() throws Exception {
        var approved = login(false, ANDROID);
        var legacy = login(false, null);
        var web = login(true, WEB);
        var ticket = create(approved, ANDROID);
        var before = counts();
        releases(ANDROID, WEB);
        state(approved, ANDROID, true);
        state(web, WEB, true);
        state(approved, null, false);
        state(approved, IOS, false);
        state(legacy, ANDROID, false);
        mockMvc.perform(legacy.authorize(get(ROOT + "/intake-state")
                        .param("platform", "ANDROID").header("X-Platform", "ANDROID")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.intakeAllowed").value(false));
        releases();
        state(approved, ANDROID, false);
        send(approved, ANDROID, TICKETS + "/" + ticket + "/messages",
                Map.of("messageKey", key(), "text", "Closed")).andExpect(status().isForbidden());
        read(approved, TICKETS + "/" + ticket).andExpect(status().isOk());
        assertThat(counts()).isEqualTo(before);
        mockMvc.perform(tokenRequest(approved, "logout")).andExpect(status().is2xxSuccessful());
        read(approved, ROOT + "/intake-state").andExpect(status().isUnauthorized());
        mockMvc.perform(get(ROOT + "/intake-state")).andExpect(status().isUnauthorized());
    }

    private void state(Session session, FixtureClient proof, boolean expected) throws Exception {
        var response = intakeState(session, proof).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "private, no-store"))
                .andReturn().getResponse();
        assertThat(mapper.readTree(response.getContentAsByteArray()))
                .isEqualTo(mapper.valueToTree(Map.of("intakeAllowed", expected)));
    }
}
