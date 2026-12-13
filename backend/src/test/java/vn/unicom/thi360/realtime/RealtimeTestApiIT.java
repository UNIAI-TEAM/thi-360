package vn.unicom.thi360.realtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import vn.unicom.thi360.realtime.spi.Audience;
import vn.unicom.thi360.realtime.spi.RealtimePublisher;
import vn.unicom.thi360.realtime.spi.Signal;
import vn.unicom.thi360.realtime.spi.Topic;
import vn.unicom.thi360.realtime.support.AbstractRealtimeStreamIT;
import vn.unicom.thi360.realtime.support.RealtimeStreamClient;
import vn.unicom.thi360.realtime.testsupport.RealtimeTestController;
import vn.unicom.thi360.shared.security.Realm;

class RealtimeTestApiIT extends AbstractRealtimeStreamIT {

    private static final String DROP_PATH = "/api/v1/test/realtime/drop";

    @Autowired
    private ApplicationContext context;

    @Test
    void absentWithoutE2eProfileAndNeverInApiDocs() throws Exception {
        mockMvc.perform(post(DROP_PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"topic\":\"attempt\",\"count\":1}"))
                .andExpect(status().isNotFound());

        assertThat(context.getBeanNamesForType(RealtimeTestController.class)).isEmpty();

        String apiDocs = mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
        JsonNode paths = objectMapper.readTree(apiDocs).path("paths");
        assertThat(paths.has(DROP_PATH)).isFalse();
    }

    @Nested
    @ActiveProfiles("e2e")
    @TestPropertySource(properties = {
        "thi360.devdata.published-exams.enabled=false",
        "thi360.realtime.ping=250ms",
        "thi360.realtime.windows.default=50ms"
    })
    class UnderE2e {

        @LocalServerPort
        private int e2ePort;

        @Autowired
        private MockMvc e2eMockMvc;

        @Autowired
        private RealtimePublisher e2ePublisher;

        @Test
        void dropSkipsExactCountWithoutResyncWhilePingContinuesAndEndpointHiddenFromApiDocs() throws Exception {
            String apiDocs = e2eMockMvc.perform(get("/v3/api-docs"))
                    .andExpect(status().isOk())
                    .andReturn()
                    .getResponse()
                    .getContentAsString(StandardCharsets.UTF_8);
            assertThat(objectMapper.readTree(apiDocs).path("paths").has(DROP_PATH)).isFalse();

            LiveSession learner = provisionLearnerAndLogin("rt.e2e.drop");
            RealtimeStreamClient e2eClient = new RealtimeStreamClient(e2ePort);
            try (RealtimeStreamClient.StreamConnection conn = e2eClient.open(
                    "/api/v1/me/events", learner.cookieHeader())) {
                RealtimeStreamClient.SseFrame ready = conn.nextFrame(Duration.ofSeconds(5));
                assertThat(ready).isNotNull();
                assertThat(ready.event()).isEqualTo("ready");

                e2eMockMvc.perform(post(DROP_PATH)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"topic\":\"attempt\",\"count\":2}"))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.topic").value("attempt"))
                        .andExpect(jsonPath("$.remaining").value(2));

                Audience owner = new Audience.Owner(learner.userId(), Realm.APP, null);
                e2ePublisher.afterCommit(new Signal(Topic.ATTEMPT, "dropped-1", owner));
                e2ePublisher.afterCommit(new Signal(Topic.ATTEMPT, "dropped-2", owner));
                e2ePublisher.afterCommit(new Signal(Topic.ATTEMPT, "delivered-3", owner));

                boolean sawPing = false;
                RealtimeStreamClient.SseFrame delivered = null;
                long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
                while (System.nanoTime() < deadline && (!sawPing || delivered == null)) {
                    RealtimeStreamClient.SseFrame frame = conn.nextFrame(Duration.ofSeconds(2));
                    assertThat(frame).isNotNull();
                    assertThat(frame.event()).isNotEqualTo("resync");
                    if ("ping".equals(frame.event())) {
                        sawPing = true;
                    } else if ("attempt".equals(frame.event())) {
                        delivered = frame;
                    }
                }
                assertThat(sawPing).as("channel must keep receiving ping").isTrue();
                assertThat(delivered).isNotNull();
                assertThat(delivered.key()).isEqualTo("delivered-3");
            }
        }
    }
}
