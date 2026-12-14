package vn.unicom.thi360.realtime.emit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.TestPropertySource;
import vn.unicom.thi360.identity.domain.ImportBatch;
import vn.unicom.thi360.identity.domain.ImportRow;
import vn.unicom.thi360.identity.domain.ImportRowRaw;
import vn.unicom.thi360.identity.infrastructure.ImportBatchRepository;
import vn.unicom.thi360.identity.infrastructure.ImportRowRepository;
import vn.unicom.thi360.identity.realtime.ImportBatchKeyAccess;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.realtime.bus.RedisSignalTransport;
import vn.unicom.thi360.realtime.bus.SignalTransport;
import vn.unicom.thi360.realtime.spi.Audience;
import vn.unicom.thi360.realtime.spi.ResourceRef;
import vn.unicom.thi360.realtime.spi.Signal;
import vn.unicom.thi360.realtime.spi.StaffPermissionCodes;
import vn.unicom.thi360.realtime.spi.Topic;
import vn.unicom.thi360.realtime.support.AbstractRealtimeStreamIT;
import vn.unicom.thi360.realtime.support.RecordingSignalSink;
import vn.unicom.thi360.shared.ids.Ids;

@Import(AdminJobSignalsIT.TransportConfig.class)
@TestPropertySource(properties = {
    "thi360.realtime.windows.default=250ms"
})
class AdminJobSignalsIT extends AbstractRealtimeStreamIT {

    @TestConfiguration
    static class TransportConfig {
        @Bean
        RecordingSignalSink adminJobSignalSink() {
            return new RecordingSignalSink();
        }

        @Bean
        @Primary
        SignalTransport adminJobForwardingTransport(
                RecordingSignalSink adminJobSignalSink, RedisSignalTransport redisSignalTransport) {
            return new SignalTransport() {
                @Override
                public void publishSignal(Signal signal) {
                    adminJobSignalSink.publishSignal(signal);
                    redisSignalTransport.publishSignal(signal);
                }

                @Override
                public void publishResync() {
                    adminJobSignalSink.publishResync();
                    redisSignalTransport.publishResync();
                }
            };
        }
    }

    @Autowired
    private RecordingSignalSink signalSink;

    @Autowired
    private ImportBatchRepository importBatchRepository;

    @Autowired
    private ImportRowRepository importRowRepository;

    @Autowired
    private ImportBatchKeyAccess importBatchKeyAccess;

    private final List<UUID> createdBatchIds = new ArrayList<>();
    private final List<String> createdIdempotencyKeys = new ArrayList<>();

    @BeforeEach
    void clearSink() {
        signalSink.clear();
    }

    @AfterEach
    void cleanupFixtures() {
        for (UUID batchId : createdBatchIds) {
            jdbcTemplate.update("DELETE FROM identity.import_row WHERE batch_id = ?", batchId);
            jdbcTemplate.update("DELETE FROM identity.import_batch WHERE id = ?", batchId);
        }
        createdBatchIds.clear();
        for (String key : createdIdempotencyKeys) {
            jdbcTemplate.update("DELETE FROM shared.idempotency_record WHERE idempotency_key = ?", key);
        }
        createdIdempotencyKeys.clear();
    }

    @Test
    void importBatchKeyFollowsGetCondition() throws Exception {
        LiveSession staffAllowed = provisionStaffAndLogin("rt.imp.allow", StaffPermissionCodes.USER_MODIFY);
        LiveSession staffDenied = provisionStaffAndLogin("rt.imp.deny", StaffPermissionCodes.EXAM_VIEW);
        LiveSession platform = loginPlatformAdmin();

        UUID batchId = insertValidatedBatch(staffAllowed.userId(), staffAllowed.username());
        String idemKey = "rt-confirm-" + UUID.randomUUID();
        createdIdempotencyKeys.add(idemKey);

        signalSink.clear();

        mockMvc.perform(post("/api/v1/admin/import-batches/{id}/confirm", batchId)
                        .header("Idempotency-Key", idemKey)
                        .with(asUser(staffAllowed.userId(), staffAllowed.username(), Permissions.USER_MODIFY)))
                .andExpect(status().isOk());

        List<Signal> batchSignals = awaitTopicSignals(Topic.ADMIN_IMPORT_BATCH, 1, Duration.ofMillis(400));
        assertThat(batchSignals)
                .as("confirming import batch must emit exactly 1 admin.import-batch signal with batchId")
                .hasSize(1);
        assertThat(batchSignals.getFirst().key()).isEqualTo(batchId.toString());
        assertThat(batchSignals.getFirst().audience())
                .isEqualTo(new Audience.Staff(
                        Set.of(StaffPermissionCodes.USER_MODIFY),
                        new ResourceRef(ImportBatchKeyAccess.KIND, batchId.toString())));

        assertThat(httpGetStatus("/api/v1/admin/import-batches/" + batchId, staffAllowed)).isEqualTo(200);
        assertThat(importBatchKeyAccess.canRead(
                staffAllowed.userId(), staffAllowed.realm(), staffAllowed.sid(), batchId.toString())).isTrue();

        assertThat(httpGetStatus("/api/v1/admin/import-batches/" + batchId, staffDenied)).isEqualTo(403);
        assertThat(importBatchKeyAccess.canRead(
                staffDenied.userId(), staffDenied.realm(), staffDenied.sid(), batchId.toString())).isFalse();

        assertThat(httpGetStatus("/api/v1/admin/import-batches/" + batchId, platform)).isEqualTo(200);
        assertThat(importBatchKeyAccess.canRead(
                platform.userId(), platform.realm(), platform.sid(), batchId.toString())).isTrue();

        UUID missingId = UUID.randomUUID();
        assertThat(httpGetStatus("/api/v1/admin/import-batches/" + missingId, staffAllowed)).isEqualTo(404);
        assertThat(importBatchKeyAccess.canRead(
                staffAllowed.userId(), staffAllowed.realm(), staffAllowed.sid(), missingId.toString())).isFalse();
    }

    private UUID insertValidatedBatch(UUID actorId, String actorUsername) {
        UUID batchId = Ids.newId();
        createdBatchIds.add(batchId);
        Instant now = Instant.now();
        ImportBatch batch = new ImportBatch(
                batchId,
                "import-batches/" + batchId + "/source.xlsx",
                "students.xlsx",
                false,
                true,
                actorId,
                actorUsername,
                now);
        batch.markValidated(1, 1, 0, now);
        importBatchRepository.saveAndFlush(batch);

        String uniqueUser = "rtimp" + batchId.toString().replace("-", "").substring(0, 10);
        ImportRow row = new ImportRow(
                Ids.newId(),
                batchId,
                1,
                new ImportRowRaw(uniqueUser, null, "Import Learner", uniqueUser + "@test.local", null, null),
                uniqueUser,
                uniqueUser + "@test.local",
                null,
                null,
                true,
                List.of());
        importRowRepository.saveAndFlush(row);
        return batchId;
    }

    private int httpGetStatus(String path, LiveSession session) throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .header("Cookie", session.cookieHeader().get("Cookie"))
                .GET()
                .build();
        HttpResponse<String> resp = HttpClient.newHttpClient().send(req, HttpResponse.BodyHandlers.ofString());
        return resp.statusCode();
    }

    private List<Signal> awaitTopicSignals(Topic topic, int minCount, Duration maxWait) throws InterruptedException {
        long deadline = System.nanoTime() + maxWait.toNanos();
        while (System.nanoTime() < deadline) {
            List<Signal> matched = signalSink.recorded().stream()
                    .filter(s -> s.topic() == topic)
                    .toList();
            if (matched.size() >= minCount) {
                return matched;
            }
            Thread.sleep(20);
        }
        return signalSink.recorded().stream()
                .filter(s -> s.topic() == topic)
                .toList();
    }
}
