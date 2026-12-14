package vn.unicom.thi360.realtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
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
                e2ePublisher.afterCommit(new Signal(Topic.ATTEMPT, "delivered-4", owner));

                int pingCount = 0;
                List<String> attemptKeys = new ArrayList<>();
                List<String> unexpectedEvents = new ArrayList<>();
                long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
                while (System.nanoTime() < deadline
                        && (pingCount == 0 || !attemptKeys.containsAll(List.of("delivered-3", "delivered-4")))) {
                    RealtimeStreamClient.SseFrame frame = conn.nextFrame(Duration.ofSeconds(2));
                    assertThat(frame).isNotNull();
                    if ("ping".equals(frame.event())) {
                        pingCount++;
                    } else if ("attempt".equals(frame.event())) {
                        attemptKeys.add(frame.key());
                    } else {
                        unexpectedEvents.add(frame.event());
                    }
                }
                assertThat(unexpectedEvents).as("must not receive resync or other unexpected events").isEmpty();
                assertThat(pingCount).as("channel must keep receiving ping").isGreaterThanOrEqualTo(1);
                assertThat(attemptKeys)
                        .as("must drop exact count (dropped-1, dropped-2) and deliver only delivered-3, delivered-4")
                        .containsExactlyInAnyOrder("delivered-3", "delivered-4");
            }
        }
    }
}
