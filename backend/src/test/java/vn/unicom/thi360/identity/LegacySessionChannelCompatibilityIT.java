package vn.unicom.thi360.identity;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import vn.unicom.thi360.shared.security.SessionStore;

class LegacySessionChannelCompatibilityIT extends IntakeSessionFixture {
    @Autowired SessionStore sessions;
    @Autowired StringRedisTemplate redis;

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void legacyRedisSessionsWorkAcrossRefreshAndLogoutRevokesBothCredentials(boolean web) throws Exception {
        var old = login(web);
        redis.opsForHash().put("sess:" + old.sid(), "clientBinding", "legacy-binding-value");
        readProfile(old);
        writes(old, web ? null : ANDROID, 204);
        if (!web) {
            writes(old, null, 403);
        }
        var next = refresh(old);
        readProfile(next);
        writes(next, web ? null : ANDROID, 204);
        mockMvc.perform(tokenRequest(next, "logout")).andExpect(status().isNoContent());
        for (var s : new Session[]{old, next}) {
            mockMvc.perform(s.authorize(get("/api/v1/me"))).andExpect(status().isUnauthorized());
            mockMvc.perform(tokenRequest(s, "refresh")).andExpect(status().isUnauthorized());
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void accountRevocationEndsTheRefreshedFamily(boolean web) throws Exception {
        var session = refresh(login(web));
        readProfile(session);
        sessions.deleteAllSessions(account.getId());
        mockMvc.perform(session.authorize(get("/api/v1/me"))).andExpect(status().isUnauthorized());
        mockMvc.perform(tokenRequest(session, "refresh")).andExpect(status().isUnauthorized());
    }
}
