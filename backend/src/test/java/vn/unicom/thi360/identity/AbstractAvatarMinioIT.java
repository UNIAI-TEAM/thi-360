package vn.unicom.thi360.identity;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.math.BigDecimal;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.model.S3Object;
import vn.unicom.thi360.AbstractKeycloakIntegrationTest;
import vn.unicom.thi360.identity.PasswordResetTestSupport.Account;
import vn.unicom.thi360.identity.infrastructure.KeycloakIdentityClient;
import vn.unicom.thi360.identity.infrastructure.UserAccountRepository;
import vn.unicom.thi360.shared.security.TestSecurity.SimulatedPrincipal;
import vn.unicom.thi360.shared.security.TokenPepperProperties;

@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
public abstract class AbstractAvatarMinioIT extends AbstractKeycloakIntegrationTest {

    protected static final String PRIVATE_BUCKET = "thi360-it-private";
    protected static final String AVATAR_BUCKET = "thi360-it-avatars";
    private static final String MINIO_USER = "thi360it";
    private static final String MINIO_PASS = "thi360it-secret-key";

    public record TestAccount(UUID id, String username, String email, String password) {
    }

    static final GenericContainer<?> MINIO =
            new GenericContainer<>(DockerImageName.parse("cgr.dev/chainguard/minio:latest"))
                    .withCommand("server", "/data")
                    .withEnv("MINIO_ROOT_USER", MINIO_USER)
                    .withEnv("MINIO_ROOT_PASSWORD", MINIO_PASS)
                    .withExposedPorts(9000)
                    .waitingFor(Wait.forHttp("/minio/health/live").forPort(9000)
                            .withStartupTimeout(Duration.ofSeconds(60)));

    static {
        MINIO.start();
    }

    @DynamicPropertySource
    static void registerMinioProperties(DynamicPropertyRegistry registry) {
        registry.add("thi360.s3.mode", () -> "s3");
        registry.add("thi360.s3.endpoint", AbstractAvatarMinioIT::endpoint);
        registry.add("thi360.s3.bucket", () -> PRIVATE_BUCKET);
        registry.add("thi360.s3.access-key", () -> MINIO_USER);
        registry.add("thi360.s3.secret-key", () -> MINIO_PASS);
        registry.add("thi360.s3.auto-create-bucket", () -> "true");
        registry.add("thi360.avatar.bucket", () -> AVATAR_BUCKET);
    }

    static String endpoint() {
        return "http://" + MINIO.getHost() + ":" + MINIO.getMappedPort(9000);
    }

    @Autowired
    protected JdbcTemplate jdbc;
    @Autowired
    protected StringRedisTemplate redis;
    @Autowired
    protected KeycloakIdentityClient keycloakClient;
    @Autowired
    protected UserAccountRepository userAccountRepository;
    @Autowired
    protected TokenPepperProperties pepper;

    protected PasswordResetTestSupport support;
    private S3Client s3;

    @BeforeEach
    void setUpSupport() {
        support = new PasswordResetTestSupport(keycloakClient, userAccountRepository, jdbc, redis, pepper.pepper());
        s3 = S3Client.builder()
                .endpointOverride(URI.create(endpoint()))
                .forcePathStyle(true)
                .region(Region.US_EAST_1)
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(MINIO_USER, MINIO_PASS)))
                .build();
    }

    protected static final UUID PLATFORM_ADMIN_TEST_ID = UUID.fromString("00000000-0000-7000-8000-0000000000ff");

    @AfterEach
    void cleanupSupport() {
        jdbc.update("DELETE FROM identity.user_avatar WHERE user_id = ?", PLATFORM_ADMIN_TEST_ID);
        jdbc.update("DELETE FROM identity.platform_admin WHERE id = ?", PLATFORM_ADMIN_TEST_ID);
        support.cleanup();
        s3.close();
    }

    protected TestAccount createAccount(String prefix) {
        Account acc = support.eligible(prefix);
        return new TestAccount(acc.id(), acc.username(), acc.email(), acc.password());
    }

    protected RequestPostProcessor sessionOf(Account account) {
        return asUser(account.id(), account.username());
    }

    protected RequestPostProcessor sessionOf(TestAccount account) {
        return asUser(account.id(), account.username());
    }

    protected RequestPostProcessor studentSessionOf(TestAccount account) {
        return testSecuritySupport.apply(
                new SimulatedPrincipal(account.id(), account.username(), "STUDENT", false, List.of()));
    }

    protected MockHttpServletRequestBuilder putAvatar(byte[] content, String fileName, String contentType) {
        return multipart(HttpMethod.PUT, "/api/v1/me/avatar")
                .file(new MockMultipartFile("file", fileName, contentType, content));
    }

    protected MockHttpServletRequestBuilder putAvatarFocus(String assetId, BigDecimal x, BigDecimal y) {
        String body = "{\"assetId\":\"" + assetId + "\",\"x\":" + x + ",\"y\":" + y + "}";
        return put("/api/v1/me/avatar/focus")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
    }

    protected String sourceIdOf(UUID userId) {
        List<String> rows = jdbc.queryForList(
                "SELECT source_id::text FROM identity.user_avatar WHERE user_id = ?", String.class, userId);
        return rows.isEmpty() ? null : rows.getFirst();
    }

    protected int pendingCleanup(String objectKey) {
        Integer count = jdbc.queryForObject(
                "SELECT count(*) FROM identity.avatar_object_cleanup WHERE object_key = ?", Integer.class, objectKey);
        return count == null ? 0 : count;
    }

    protected int countAuditOutbox(String action, UUID targetId) {
        Integer count = jdbc.queryForObject(
                "SELECT count(*) FROM shared.outbox_event"
                        + " WHERE topic = 'audit' AND payload->>'action' = ? AND payload->>'targetId' = ?",
                Integer.class,
                action,
                targetId.toString());
        return count == null ? 0 : count;
    }

    protected boolean objectExists(String bucket, String key) {
        try {
            s3.headObject(HeadObjectRequest.builder().bucket(bucket).key(key).build());
            return true;
        } catch (S3Exception ex) {
            if (ex.statusCode() == 404) {
                return false;
            }
            throw ex;
        }
    }

    protected List<String> objectKeys(String bucket) {
        try {
            return s3.listObjectsV2(ListObjectsV2Request.builder().bucket(bucket).build())
                    .contents().stream().map(S3Object::key).toList();
        } catch (S3Exception ex) {
            if (ex.statusCode() == 404) {
                return List.of();
            }
            throw ex;
        }
    }

    protected static String avatarKey(String assetId) {
        UUID.fromString(assetId);
        return assetId + ".png";
    }

    protected static String sourceKey(String sourceId) {
        UUID.fromString(sourceId);
        return "source/" + sourceId + ".png";
    }
}
