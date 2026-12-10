package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import vn.unicom.thi360.shared.security.SessionStore;

class OpsVerifiedChannelSessionIT extends IntakeSessionFixture {
    @Autowired StringRedisTemplate redis;
    @Autowired SessionStore sessions;

    @Test
    void releaseDecisionsFollowServerSessionAndMobilePlatformHeaderBeforeAndAfterRefresh() throws Exception {
        var web = login(true);
        var mobile = login(false);
        for (int round = 0; round < 2; round++) {
            releases(WEB);
            writes(web, null, 204);
            writes(web, IOS, 204);
            writes(mobile, ANDROID, 403);
            writes(mobile, IOS, 403);

            releases(ANDROID);
            writes(web, ANDROID, 403);
            writes(mobile, ANDROID, 204);
            writes(mobile, IOS, 403);
            writes(mobile, null, 403);

            releases(IOS);
            writes(web, IOS, 403);
            writes(mobile, ANDROID, 403);
            writes(mobile, IOS, 204);
            writes(mobile, null, 403);

            releases(ANDROID, IOS);
            writes(mobile, ANDROID, 204);
            writes(mobile, IOS, 204);
            writes(web, null, 403);
            writes(web, IOS, 403);

            if (round == 0) {
                web = refresh(web);
                mobile = refresh(mobile);
            }
        }
    }

    @Test
    void mobilePlatformHeaderIsCaseInsensitiveAndRejectsMissingInvalidOrWebValues() throws Exception {
        var mobile = login(false);
        releases(WEB, ANDROID, IOS);

        for (String path : new String[]{MESSAGE, BYTES}) {
            checkWrite(mobile.authorize(ingressRequest(path)).header(PLATFORM_HEADER, "android"), path, 204);
            checkWrite(mobile.authorize(ingressRequest(path)).header(PLATFORM_HEADER, "iOs"), path, 204);
            checkWrite(mobile.authorize(ingressRequest(path)), path, 403);
            checkWrite(mobile.authorize(ingressRequest(path)).header(PLATFORM_HEADER, ""), path, 403);
            checkWrite(mobile.authorize(ingressRequest(path)).header(PLATFORM_HEADER, "WEB"), path, 403);
            checkWrite(mobile.authorize(ingressRequest(path)).header(PLATFORM_HEADER, "DESKTOP"), path, 403);
            checkWrite(mobile.authorize(ingressRequest(path)).header("X-Platform", "ANDROID"), path, 403);
            checkWrite(mobile.authorize(ingressRequest(path))
                    .header(PLATFORM_HEADER, "ANDROID")
                    .header(PLATFORM_HEADER, "IOS"), path, 403);
        }
        readProfile(mobile);
    }

    @Test
    void closedFlagVersionMismatchAndUnauthenticatedRequestsAreRejected() throws Exception {
        var web = login(true);
        var mobile = login(false);

        releases();
        writes(web, null, 403);
        writes(mobile, ANDROID, 403);

        releases.settings().setProperty("thi360.operations.intake.web.enabled", "true");
        releases.settings().setProperty("thi360.operations.intake.web.version", "wrong-version");
        writes(web, null, 403);

        releases(WEB, ANDROID, IOS);
        for (String path : new String[]{MESSAGE, BYTES}) {
            mockMvc.perform(ingressRequest(path).header(PLATFORM_HEADER, "ANDROID"))
                    .andExpect(status().isUnauthorized());
        }
    }

    @Test
    void legacyRedisSessionWithClientBindingRemainsReadableAndRotatesCleanly() throws Exception {
        var web = login(true);
        var mobile = login(false);
        redis.opsForHash().put("sess:" + web.sid(), "clientBinding", "legacy-binding-web");
        redis.opsForHash().put("sess:" + mobile.sid(), "clientBinding", "legacy-binding-mobile");

        releases(WEB, ANDROID);
        readProfile(web);
        readProfile(mobile);
        writes(web, null, 204);
        writes(mobile, ANDROID, 204);

        var snapshot = sessions.findSession(mobile.sid()).orElseThrow();
        String nextSid = UUID.randomUUID().toString();
        long generation = sessions.currentRevocationGeneration(account.getId());
        assertThat(sessions.refreshSession(snapshot, nextSid, generation)).isTrue();
        assertThat(sessions.findSession(nextSid)).isPresent();
        mockMvc.perform(mobile.authorize(get("/api/v1/me"))).andExpect(status().isUnauthorized());
        mockMvc.perform(tokenRequest(mobile, "refresh")).andExpect(status().isUnauthorized());
    }
}
