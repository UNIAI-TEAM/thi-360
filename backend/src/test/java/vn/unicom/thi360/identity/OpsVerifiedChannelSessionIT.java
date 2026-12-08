package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;

class OpsVerifiedChannelSessionIT extends IntakeSessionFixture {
    @Autowired StringRedisTemplate redis;
    @Autowired vn.unicom.thi360.shared.security.SessionStore sessions;

    @Test
    void releaseDecisionsFollowEachProvenSessionBeforeAndAfterRefresh() throws Exception {
        var web = login(true, WEB);
        var android = login(false, ANDROID);
        var ios = login(false, IOS);
        for (int round = 0; round < 2; round++) {
            releases(WEB);
            writes(web, WEB, 204);
            writes(android, ANDROID, 403);
            writes(ios, IOS, 403);
            releases(ANDROID);
            writes(android, ANDROID, 204);
            writes(ios, IOS, 403);
            releases(IOS);
            writes(android, ANDROID, 403);
            writes(ios, IOS, 204);
            releases(ANDROID, IOS);
            writes(android, ANDROID, 204);
            writes(ios, IOS, 204);
            writes(web, WEB, 403);
            if (round == 0) {
                web = refresh(web, WEB);
                android = refresh(android, ANDROID);
                ios = refresh(ios, IOS);
            }
        }
    }

    @Test
    void aRequestNeedsTheSessionOwnerClientKeyAndAnUnusedChallenge() throws Exception {
        var android = login(false, ANDROID);
        var second = login(false, ANDROID);
        writes(android, null, 403);
        writes(android, WEB, 403);
        writes(android, IOS, 403);
        writes(android, ANDROID.newHolder(), 403);
        for (String path : new String[]{MESSAGE, BYTES}) {
            checkWrite(android.authorize(ingressRequest(path)).header("X-Platform", "WEB"), path, 403);
            var wrongSession = ANDROID.proof(account.getId(), second.sid(), "POST", path, challenges.issue());
            checkWrite(android.authorize(ingressRequest(path)).header(HEADER, wrongSession), path, 403);
            var wrongOwner = ANDROID.proof(UUID.randomUUID(), android.sid(), "POST", path, challenges.issue());
            checkWrite(android.authorize(ingressRequest(path)).header(HEADER, wrongOwner), path, 403);
            var fresh = ANDROID.proof(account.getId(), android.sid(), "POST", path, challenges.issue());
            checkWrite(android.authorize(ingressRequest(path)).header(HEADER, fresh), path, 204);
            checkWrite(android.authorize(ingressRequest(path)).header(HEADER, fresh), path, 403);
        }
        readProfile(android);
    }

    @Test
    void mismatchedCreateOrRefreshCannotMoveOrRestoreTheBinding() throws Exception {
        writes(login(true, ANDROID), ANDROID, 403);
        writes(login(false, WEB), WEB, 403);
        var unbound = refresh(login(true, null), WEB);
        readProfile(unbound);
        writes(unbound, WEB, 403);
        var changed = refresh(login(false, ANDROID), IOS);
        writes(changed, IOS, 403);
        writes(changed, ANDROID, 403);
        readProfile(changed);
        var missing = refresh(login(false, IOS), null);
        writes(missing, IOS, 403);
        writes(refresh(missing, IOS), IOS, 403);
    }

    @Test
    void changedSidRetiresOldCredentialsAndCannotRestoreADemotedBinding() throws Exception {
        var credentials = login(false, ANDROID);
        var snapshot = sessions.findSession(credentials.sid()).orElseThrow();
        String nextSid = UUID.randomUUID().toString();
        long generation = sessions.currentRevocationGeneration(account.getId());
        assertThat(snapshot.clientBinding()).isNotEmpty();
        assertThat(sessions.refreshSession(snapshot, nextSid, generation, snapshot.clientBinding())).isTrue();
        var rotated = sessions.findSession(nextSid).orElseThrow();
        assertThat(rotated.clientBinding()).isEqualTo(snapshot.clientBinding());
        mockMvc.perform(credentials.authorize(get("/api/v1/me"))).andExpect(status().isUnauthorized());
        mockMvc.perform(tokenRequest(credentials, "refresh")).andExpect(status().isUnauthorized());

        assertThat(sessions.refreshSession(rotated, nextSid, generation, "")).isTrue();
        String finalSid = UUID.randomUUID().toString();
        assertThat(sessions.refreshSession(rotated, finalSid, generation, rotated.clientBinding())).isTrue();
        assertThat(sessions.findSession(finalSid).orElseThrow().clientBinding()).isEmpty();
    }

    @Test
    void erasedBindingDoesNotAcquireDefaultWebIdentity() throws Exception {
        var web = login(true, WEB);
        writes(web, WEB, 204);
        redis.opsForHash().delete("sess:" + web.sid(), "channel", "clientBinding");
        readProfile(web);
        writes(web, WEB, 403);
        writes(refresh(web, WEB), WEB, 403);
    }
}
