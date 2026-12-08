package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@org.springframework.boot.test.context.SpringBootTest(
        webEnvironment =
                org.springframework.boot.test.context.SpringBootTest.WebEnvironment.RANDOM_PORT)
@org.springframework.context.annotation.Import(
        EvidenceVerifiedChannelAdmissionIT.SpoolControl.class)
class EvidenceVerifiedChannelAdmissionIT extends EvidenceHttpFixture {
    @org.springframework.boot.test.web.server.LocalServerPort int port;
    static final Path spool;

    static {
        try {
            spool = Files.createTempDirectory(Path.of("target").toAbsolutePath(), "file-spool-");
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    @org.springframework.test.context.DynamicPropertySource
    static void spoolLocation(org.springframework.test.context.DynamicPropertyRegistry r) {
        r.add("spring.servlet.multipart.location", spool::toString);
        r.add("spring.servlet.multipart.file-size-threshold", () -> "0");
    }

    @org.springframework.boot.test.context.TestComponent
    @org.springframework.web.bind.annotation.RestController
    static class SpoolControl {
        @org.springframework.web.bind.annotation.PostMapping(
                value = "/api/v1/fixture/evidence/spool-control",
                consumes = "multipart/form-data")
        long check(
                @org.springframework.web.bind.annotation.RequestPart("file")
                        org.springframework.web.multipart.MultipartFile file) {
            return file.getSize();
        }
    }

    @Test
    void embeddedTomcatRejectsBeforeMultipartSpoolingOrAnyPersistentEffect() throws Exception {
        var session = login(false, IOS);
        var http = HttpClient.newHttpClient();
        String origin = "http://localhost:" + port, boundary = "FILE" + key();
        String media = "multipart/form-data; boundary=" + boundary;
        byte[] body =
                ("--"
                                + boundary
                                + "\r\n"
                                + "Content-Disposition: form-data; name=\"file\";"
                                + " filename=\"fixture.png\"\r\n"
                                + "Content-Type: image/png\r\n\r\n"
                                + "a".repeat(131072)
                                + "\r\n--"
                                + boundary
                                + "--\r\n")
                        .getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        try (var watch = spool.getFileSystem().newWatchService()) {
            spool.register(watch, StandardWatchEventKinds.ENTRY_CREATE);
            var control =
                    http.send(
                            HttpRequest.newBuilder(
                                            URI.create(
                                                    origin
                                                            + "/api/v1/fixture/evidence/spool-control"))
                                    .header("Authorization", "Bearer " + session.access())
                                    .header("Content-Type", media)
                                    .POST(HttpRequest.BodyPublishers.ofByteArray(body))
                                    .build(),
                            HttpResponse.BodyHandlers.ofString());
            assertThat(control.statusCode()).isEqualTo(200);
            assertThat(control.body()).isEqualTo("131072");
            var event = watch.poll(5, TimeUnit.SECONDS);
            assertThat(event).isNotNull();
            assertThat(event.pollEvents()).isNotEmpty();
        }
        String path = BASE + "/uploads/" + key() + "/selected";
        var counts = storageCounts();
        var keys = bucket.listObjectsV2(b -> b.bucket(BUCKET)).contents();
        try (var watch = spool.getFileSystem().newWatchService()) {
            spool.register(watch, StandardWatchEventKinds.ENTRY_CREATE);
            for (boolean open : List.of(false, true)) {
                if (open) releases(IOS);
                else releases(ANDROID);
                var request =
                        HttpRequest.newBuilder(URI.create(origin + path))
                                .header("Authorization", "Bearer " + session.access())
                                .header("Content-Type", media)
                                .header(
                                        HEADER,
                                        IOS.proof(
                                                account.getId(),
                                                session.sid(),
                                                "PUT",
                                                path,
                                                challenges.issue()))
                                .PUT(HttpRequest.BodyPublishers.ofByteArray(body))
                                .build();
                assertThat(http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode())
                        .isEqualTo(open ? 415 : 403);
            }
            assertThat(watch.poll(200, TimeUnit.MILLISECONDS)).isNull();
            try (var entries = Files.list(spool)) {
                assertThat(entries).isEmpty();
            }
        }
        assertThat(storageCounts()).isEqualTo(counts);
        assertThat(bucket.listObjectsV2(b -> b.bucket(BUCKET)).contents()).isEqualTo(keys);
    }

    @Test
    void closedVerifiedChannelRefusesUploadBeforeRecordingAnIntent() throws Exception {
        var session = login(false, IOS);
        releases(ANDROID);
        String path = "/api/v1/me/support/uploads/" + UUID.randomUUID() + "/" + UUID.randomUUID();
        var req =
                session.authorize(put(path)).contentType("image/png").content(new byte[] {1, 2, 3});
        req.header(
                HEADER, IOS.proof(account.getId(), session.sid(), "PUT", path, challenges.issue()));
        mockMvc.perform(req).andExpect(status().isForbidden());
    }
}
