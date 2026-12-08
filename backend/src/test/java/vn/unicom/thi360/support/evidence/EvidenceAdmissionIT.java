package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.concurrent.*;

public class EvidenceAdmissionIT extends EvidenceHttpFixture {
    @Test
    void concurrentTwoObjectSubmissionAndLostResponseReplayKeepOneReceiptAndOriginalObjects()
            throws Exception {
        var android = login(false, ANDROID);
        var ios = login(false, IOS);
        String intent = key(), text = "Two real objects";
        UUID a = accepted(upload(android, ANDROID, intent, "image", "image/png", PNG));
        byte[] pdf = EvidenceSamples.pdf();
        UUID b = accepted(upload(ios, IOS, intent, "document", "application/pdf", pdf));
        var barrier = new CyclicBarrier(2);
        UUID ticket;
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first =
                    pool.submit(
                            () -> {
                                barrier.await(10, TimeUnit.SECONDS);
                                return bind(android, ANDROID, intent, text, a, b);
                            });
            var second =
                    pool.submit(
                            () -> {
                                barrier.await(10, TimeUnit.SECONDS);
                                return bind(ios, IOS, intent, text, a, b);
                            });
            ticket = first.get(30, TimeUnit.SECONDS);
            assertThat(second.get(30, TimeUnit.SECONDS)).isEqualTo(ticket);
        }
        assertThat(bind(ios, IOS, intent, text, a, b)).isEqualTo(ticket);
        String route = BASE + "/tickets/" + ticket + "/receipts/" + intent;
        var receipt =
                mockMvc.perform(android.authorize(get(route)))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse();
        var replay =
                mockMvc.perform(ios.authorize(get(route)))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse();
        assertThat(mapper.readTree(replay.getContentAsByteArray()))
                .isEqualTo(mapper.readTree(receipt.getContentAsByteArray()));
        var ids = mapper.readTree(receipt.getContentAsByteArray()).required("fileIds");
        assertThat(ids)
                .extracting(com.fasterxml.jackson.databind.JsonNode::asText)
                .containsExactlyInAnyOrder(a.toString(), b.toString());
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM support.ticket WHERE owner_id=? AND"
                                    + " request_key=?",
                                Long.class,
                                account.getId(),
                                intent))
                .isOne();
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM support.message WHERE ticket_id=?",
                                Long.class,
                                ticket))
                .isOne();
        assertThat(
                        jdbc.queryForList(
                                "SELECT f.file_id FROM support.message_file f JOIN support.message"
                                    + " m ON m.id=f.message_id WHERE m.ticket_id=?",
                                UUID.class,
                                ticket))
                .containsExactlyInAnyOrder(a, b);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM shared.outbox_event WHERE"
                                    + " payload->>'targetId'=?",
                                Long.class,
                                ticket.toString()))
                .isOne();
        assertThat(
                        bucket.getObjectAsBytes(req -> req.bucket(BUCKET).key("support/" + a))
                                .asByteArray())
                .isEqualTo(PNG);
        assertThat(
                        bucket.getObjectAsBytes(req -> req.bucket(BUCKET).key("support/" + b))
                                .asByteArray())
                .isEqualTo(pdf);
    }

    public static final class Fixtures {
        private Fixtures() {}

        public static final Set<String> SET =
                Set.of(
                        "api/evidence-putMySupportUpload-415-unsupported-type.json",
                        "api/evidence-putMySupportUpload-200.json",
                        "api/evidence-getMySupportUpload-200.json",
                        "api/evidence-removeMySupportUpload-204.json",
                        "api/evidence-headMySupportFile-200.json",
                        "api/evidence-getMySupportFile-404-unknown.json");
    }

    @Test
    void learnerOperationsMatchWireFixturesIncludingUnsupportedMediaAndEmptyBodies()
            throws Exception {
        var s = login(false, ANDROID);
        var fixture = new vn.unicom.thi360.mobilecontract.MobileFixtureCertifier(mapper);
        String intent = key(), fileKey = key(), path = BASE + "/uploads/" + intent + "/" + fileKey;
        var declared =
                upload(s, ANDROID, intent, fileKey, "text/plain", PNG)
                        .andExpect(status().isUnsupportedMediaType())
                        .andExpect(jsonPath("$.code").value("FILE_FORMAT"))
                        .andReturn();
        fixture.certify(
                "api/evidence-putMySupportUpload-415-unsupported-type.json",
                415,
                declared,
                Set.of("traceId"));
        var put = upload(s, ANDROID, intent, fileKey, "image/png", PNG);
        UUID fileId = accepted(put);
        fixture.certify(
                "api/evidence-putMySupportUpload-200.json", 200, put.andReturn(), Set.of("fileId"));
        fixture.certify(
                "api/evidence-getMySupportUpload-200.json",
                200,
                mockMvc.perform(s.authorize(get(path))).andReturn(),
                Set.of("fileId"));
        String unused = key();
        accepted(upload(s, ANDROID, intent, unused, "image/png", PNG));
        var drop =
                mockMvc.perform(s.authorize(delete(BASE + "/uploads/" + intent + "/" + unused)))
                        .andExpect(content().bytes(new byte[0]))
                        .andReturn();
        fixture.certify("api/evidence-removeMySupportUpload-204.json", 204, drop, Set.of());
        bind(s, ANDROID, intent, "fixture", fileId);
        var head =
                mockMvc.perform(s.authorize(head(file(fileId))))
                        .andExpect(content().bytes(new byte[0]))
                        .andExpect(header().longValue("Content-Length", PNG.length))
                        .andReturn();
        fixture.certify("api/evidence-headMySupportFile-200.json", 200, head, Set.of());
        fixture.certify(
                "api/evidence-getMySupportFile-404-unknown.json",
                404,
                mockMvc.perform(s.authorize(get(file(UUID.randomUUID())))).andReturn(),
                Set.of("traceId"));
        fixture.assertCertifiedExactly(Fixtures.SET);
    }

    @Test
    void downloadRepresentationMatchesSelectedFileWithoutTextEncoding() throws Exception {
        var session = login(false, ANDROID);
        for (var sample :
                Map.of(
                                "image/png",
                                EvidenceSamples.png(1024),
                                "image/jpeg",
                                EvidenceSamples.jpeg(),
                                "application/pdf",
                                EvidenceSamples.pdf())
                        .entrySet()) {
            byte[] original = sample.getValue();
            String type = sample.getKey(), intent = key();
            UUID id = accepted(upload(session, ANDROID, intent, key(), type, original));
            bind(session, ANDROID, intent, "raw fixture", id);
            var bytes =
                    mockMvc.perform(session.authorize(get(file(id))).accept(type))
                            .andExpect(status().isOk())
                            .andExpect(content().contentType(type))
                            .andExpect(content().bytes(original))
                            .andReturn()
                            .getResponse()
                            .getContentAsByteArray();
            if (type.startsWith("image/"))
                assertThat(javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(bytes)))
                        .isNotNull();
            else
                assertThat(new String(bytes, java.nio.charset.StandardCharsets.US_ASCII))
                        .startsWith("%PDF-1.4")
                        .endsWith("%%EOF\n");
            mockMvc.perform(session.authorize(head(file(id))))
                    .andExpect(status().isOk())
                    .andExpect(header().longValue("Content-Length", original.length))
                    .andExpect(content().bytes(new byte[0]));
        }
    }

    @Test
    void bothVerifiedNativeChannelsFollowTheirOwnReleaseAndWritesAreObservable() throws Exception {
        var android = login(false, ANDROID);
        var ios = login(false, IOS);
        var unknown = login(false, null);
        var nativeAtWeb = login(true, ANDROID);
        for (var enabled : List.of(ANDROID, IOS)) {
            releases(enabled);
            var admitted = enabled == ANDROID ? android : ios;
            var closed = enabled == ANDROID ? ios : android;
            var closedProof = enabled == ANDROID ? IOS : ANDROID;
            String intent = key();
            var file = accepted(upload(admitted, enabled, intent, key(), "image/png", PNG));
            assertThat(exists(file)).isTrue();
            bind(admitted, enabled, intent, "admitted", file);
            var rows = storageCounts();
            int keys = bucket.listObjectsV2(b -> b.bucket(BUCKET)).keyCount();
            for (var denied :
                    List.of(
                            Map.entry(closed, closedProof),
                            Map.entry(unknown, enabled),
                            Map.entry(admitted, closedProof),
                            Map.entry(nativeAtWeb, WEB))) {
                upload(denied.getKey(), denied.getValue(), key(), key(), "image/png", PNG)
                        .andExpect(status().isForbidden());
            }
            assertThat(storageCounts()).isEqualTo(rows);
            assertThat(bucket.listObjectsV2(b -> b.bucket(BUCKET)).keyCount()).isEqualTo(keys);
        }
    }

    @Test
    void concurrentPutsEnforceThreeAndReplayBindsOnlyOriginalBytes() throws Exception {
        var s = login(false, ANDROID);
        String intent = key();
        byte[] bytes = EvidenceSamples.png(10 * 1024 * 1024);
        var start = new CyclicBarrier(4);
        var ids = new ArrayList<UUID>();
        String replay = null;
        try (var pool = Executors.newFixedThreadPool(4)) {
            var requests =
                    new ArrayList<Future<org.springframework.mock.web.MockHttpServletResponse>>();
            for (int i = 0; i < 4; i++) {
                String fileKey = Integer.toString(i);
                requests.add(
                        pool.submit(
                                () -> {
                                    start.await(10, TimeUnit.SECONDS);
                                    return upload(s, ANDROID, intent, fileKey, "image/png", bytes)
                                            .andReturn()
                                            .getResponse();
                                }));
            }
            for (int i = 0; i < 4; i++) {
                var response = requests.get(i).get(45, TimeUnit.SECONDS);
                if (response.getStatus() == 409) continue;
                assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(200);
                replay = Integer.toString(i);
                ids.add(
                        UUID.fromString(
                                mapper.readTree(response.getContentAsByteArray())
                                        .required("fileId")
                                        .asText()));
            }
        }
        assertThat(ids).hasSize(3);
        assertThat(accepted(upload(s, ANDROID, intent, replay, "image/png", bytes)))
                .isEqualTo(ids.getLast());
        upload(s, ANDROID, intent, replay, "image/png", PNG).andExpect(status().isConflict());
        bind(s, ANDROID, intent, "three files", ids.toArray(UUID[]::new));
        for (UUID id : ids) {
            assertThat(exists(id)).isTrue();
            mockMvc.perform(s.authorize(head(file(id))))
                    .andExpect(status().isOk())
                    .andExpect(header().longValue("Content-Length", bytes.length));
        }
    }

    @Test
    void rejectsSizeAndTypeAndNeverServesPendingOrRejectedBytes() throws Exception {
        var s = login(false, ANDROID);
        String intent = key();
        upload(s, ANDROID, intent, key(), "image/png", Arrays.copyOf(PNG, 10485761))
                .andExpect(status().is4xxClientError());
        upload(s, ANDROID, intent, key(), "image/jpeg", PNG)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        for (int value : new int[] {98, 99}) {
            byte[] input = Arrays.copyOf(PNG, PNG.length + 1);
            input[PNG.length] = (byte) value;
            var result =
                    upload(s, ANDROID, intent, key(), "image/png", input)
                            .andExpect(status().isOk())
                            .andExpect(
                                    jsonPath("$.state").value(value == 98 ? "PENDING" : "REJECTED"))
                            .andReturn()
                            .getResponse();
            UUID id =
                    UUID.fromString(
                            mapper.readTree(result.getContentAsString())
                                    .required("fileId")
                                    .asText());
            mockMvc.perform(s.authorize(get(file(id)))).andExpect(status().isNotFound());
        }
        bind(s, ANDROID, key(), "text only");
    }
}
