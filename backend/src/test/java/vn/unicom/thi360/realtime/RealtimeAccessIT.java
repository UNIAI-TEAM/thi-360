package vn.unicom.thi360.realtime;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.realtime.spi.StaffPermissionCodes;
import vn.unicom.thi360.realtime.support.AbstractRealtimeStreamIT;
import vn.unicom.thi360.realtime.support.RealtimeStreamClient;

class RealtimeAccessIT extends AbstractRealtimeStreamIT {

    @Test
    void anonymousRejectedWith401OnBothChannels() throws Exception {
        RealtimeStreamClient client = streamClient();
        RealtimeStreamClient.HttpProbe me = client.probe("/api/v1/me/events", Map.of());
        RealtimeStreamClient.HttpProbe admin = client.probe("/api/v1/admin/events", Map.of());

        assertThat(me.status()).isEqualTo(401);
        assertThat(admin.status()).isEqualTo(401);
    }

    @Test
    void learnerOpensMeViaCookieAndBearerAndGets403OnAdmin() throws Exception {
        LiveSession webLearner = provisionLearnerAndLogin("rt.acc.learner");
        LiveSession mobileLearner = loginMobile(webLearner.username(), TEST_PASSWORD);

        try (var webStream = openAndAwaitReady("/api/v1/me/events", webLearner.cookieHeader());
                var bearerStream = openAndAwaitReady("/api/v1/me/events", mobileLearner.bearerHeader())) {
            assertThat(webStream.status()).isEqualTo(200);
            assertThat(bearerStream.status()).isEqualTo(200);
        }

        RealtimeStreamClient.HttpProbe adminProbe =
                streamClient().probe("/api/v1/admin/events", webLearner.cookieHeader());
        assertThat(adminProbe.status()).isEqualTo(403);
    }

    @Test
    void staffWithEachOfEightPermissionsOpensAdminWhileNoneGets403AndPlatformAdminOpensAdminOnly() throws Exception {
        for (String code : StaffPermissionCodes.ALL) {
            LiveSession staff = provisionStaffAndLogin("rt.acc." + code.toLowerCase().replace('.', '_'), code);
            try (var adminStream = openAndAwaitReady("/api/v1/admin/events", staff.cookieHeader())) {
                assertThat(adminStream.status()).as("staff with %s on /admin/events", code).isEqualTo(200);
            }
            RealtimeStreamClient.HttpProbe meProbe =
                    streamClient().probe("/api/v1/me/events", staff.cookieHeader());
            assertThat(meProbe.status()).as("staff with %s on /me/events", code).isEqualTo(403);
        }

        LiveSession staffWithoutAny = provisionStaffAndLogin("rt.acc.none", "USER.VIEW");
        assertThat(streamClient().probe("/api/v1/admin/events", staffWithoutAny.cookieHeader()).status())
                .isEqualTo(403);
        assertThat(streamClient().probe("/api/v1/me/events", staffWithoutAny.cookieHeader()).status())
                .isEqualTo(403);

        LiveSession platform = loginPlatformAdmin();
        try (var platformStream = openAndAwaitReady("/api/v1/admin/events", platform.cookieHeader())) {
            assertThat(platformStream.status()).isEqualTo(200);
        }
        assertThat(streamClient().probe("/api/v1/me/events", platform.cookieHeader()).status())
                .isEqualTo(403);
    }
}
