package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;

import software.amazon.awssdk.auth.credentials.*;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;

import vn.unicom.thi360.support.evidence.EvidenceInspection;

import java.net.URI;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@TestPropertySource(
        properties = "thi360.operations.intake.queue-id=19d6cd60-b238-4c77-939b-e772ec80e37e")
@Import(EvidenceHttpFixture.Inspector.class)
abstract class EvidenceHttpFixture extends IntakeSessionFixture {
    static final String BASE = "/api/v1/me/support",
            BUCKET = "ops-file-" + UUID.randomUUID(),
            USER = "file-fixture",
            SECRET = UUID.randomUUID().toString();
    static final byte[] PNG =
            Base64.getDecoder()
                    .decode(
                            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+X2ZkAAAAASUVORK5CYII=");
    static final GenericContainer<?> minio =
            new GenericContainer<>("cgr.dev/chainguard/minio:latest")
                    .withEnv("MINIO_ROOT_USER", USER)
                    .withEnv("MINIO_ROOT_PASSWORD", SECRET)
                    .withCommand("server", "/data")
                    .withExposedPorts(9000)
                    .waitingFor(Wait.forHttp("/minio/health/live").forPort(9000));
    static final String endpoint;
    static final S3Client bucket;

    static {
        minio.start();
        endpoint = "http://" + minio.getHost() + ":" + minio.getMappedPort(9000);
        bucket =
                S3Client.builder()
                        .endpointOverride(URI.create(endpoint))
                        .region(Region.US_EAST_1)
                        .credentialsProvider(
                                StaticCredentialsProvider.create(
                                        AwsBasicCredentials.create(USER, SECRET)))
                        .forcePathStyle(true)
                        .build();
        bucket.createBucket(b -> b.bucket(BUCKET));
    }

    @TestConfiguration
    static class Inspector {
        @Bean
        EvidenceInspection fixtureInspection() {
            return (type, bytes) ->
                    switch (bytes[bytes.length - 1]) {
                        case 99 -> EvidenceInspection.Verdict.UNSAFE;
                        case 98 -> EvidenceInspection.Verdict.UNAVAILABLE;
                        default -> EvidenceInspection.Verdict.SAFE;
                    };
        }
    }

    @DynamicPropertySource
    static void evidenceBucket(DynamicPropertyRegistry r) {
        r.add("thi360.s3.endpoint", () -> endpoint);
        r.add("thi360.s3.access-key", () -> USER);
        r.add("thi360.s3.secret-key", () -> SECRET);
        r.add("thi360.s3.bucket", () -> "different-bucket");
        r.add("thi360.support.evidence.bucket", () -> BUCKET);
    }

    ResultActions upload(
            Session s, FixtureClient proof, String intent, String key, String type, byte[] bytes)
            throws Exception {
        return upload(s, proof, intent, key, type, bytes, null);
    }

    ResultActions upload(
            Session s,
            FixtureClient proof,
            String intent,
            String key,
            String type,
            byte[] bytes,
            String selectedName)
            throws Exception {
        String path = BASE + "/uploads/" + intent + "/" + key;
        var req = s.authorize(put(path)).contentType(type).content(bytes);
        if (selectedName != null)
            req.header("Content-Disposition", "attachment; filename=\"" + selectedName + "\"");
        if (proof != null)
            req.header(
                    HEADER, proof.proof(account.getId(), s.sid(), "PUT", path, challenges.issue()));
        return mockMvc.perform(req);
    }

    UUID accepted(ResultActions request) throws Exception {
        var response = request.andReturn().getResponse();
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(200);
        var data = mapper.readTree(response.getContentAsByteArray());
        assertThat(data.path("state").asText()).isEqualTo("READY");
        return UUID.fromString(data.required("fileId").asText());
    }

    UUID bind(Session s, FixtureClient proof, String key, String text, UUID... ids)
            throws Exception {
        String path = BASE + "/tickets";
        var req =
                s.authorize(post(path))
                        .contentType("application/json")
                        .content(
                                mapper.writeValueAsBytes(
                                        Map.of(
                                                "requestKey",
                                                key,
                                                "category",
                                                "OTHER",
                                                "description",
                                                text,
                                                "fileIds",
                                                List.of(ids))));
        attach(req, proof, s.sid(), path);
        var result = mockMvc.perform(req).andReturn().getResponse();
        assertThat(result.getStatus()).as(result.getContentAsString()).isEqualTo(200);
        return UUID.fromString(
                mapper.readTree(result.getContentAsByteArray()).required("ticketId").asText());
    }

    String key() {
        return UUID.randomUUID().toString();
    }

    List<Long> storageCounts() {
        return jdbc.queryForList(
                """
SELECT n FROM (VALUES
 (1,(SELECT count(*) FROM support.ticket)),(2,(SELECT count(*) FROM support.message)),
 (3,(SELECT count(*) FROM support.message_file)),(4,(SELECT count(*) FROM support.evidence)),
 (5,(SELECT count(*) FROM shared.outbox_event WHERE payload->>'module'='support'))) x(i,n)
ORDER BY i
""",
                Long.class);
    }

    String file(UUID file) {
        return BASE + "/files/" + file + "/content";
    }

    boolean exists(UUID id) {
        return bucket.listObjectsV2(b -> b.bucket(BUCKET).prefix("support/" + id)).keyCount() > 0;
    }
}
