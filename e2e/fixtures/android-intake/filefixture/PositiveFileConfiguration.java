package filefixture;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;
import vn.unicom.thi360.support.evidence.EvidenceInspection;

/** Test classpath only. No component scanning, production registration or general scanner. */
public final class PositiveFileConfiguration {
    static final String PROJECT = "uni3030-web-positive-r1";
    static final String ENDPOINT = "http://127.0.0.1:23107";
    static final String EVIDENCE = PROJECT + "-evidence";
    static final Map<String, String> SAMPLES = Map.of(
            "application/pdf", "586f1d2bd480d48e42b385658e437499add33dd2cac02495c800e26f6e22b74d",
            "image/png", "1310f9fe292ea6162a311c0a9e18e7423541dae1ebf52107647792ae7a23851a");
    static final Map<String, String> SETTINGS = Map.of(
            "server.address", "127.0.0.1", "server.port", "23106",
            "spring.datasource.url", "jdbc:postgresql://127.0.0.1:23108/thi360",
            "thi360.s3.endpoint", ENDPOINT, "thi360.s3.bucket", PROJECT,
            "thi360.support.evidence.bucket", EVIDENCE);

    @Bean
    EvidenceInspection knownFiles(Environment env) {
        if (!Set.copyOf(Arrays.asList(env.getActiveProfiles())).equals(Set.of("api", "worker", "dev", "e2e"))
                || !PROJECT.equals(System.getenv("COMPOSE_PROJECT_NAME"))
                || !SETTINGS.entrySet().stream().allMatch(e -> e.getValue().equals(env.getProperty(e.getKey())))) {
            throw new IllegalStateException("Expected loopback development stack and separate evidence bucket");
        }
        return inspector(Instant.parse(System.getenv("FILE_FIXTURE_EXPIRES_AT")), Clock.systemUTC());
    }

    static EvidenceInspection inspector(Instant expires, Clock clock) {
        Instant created = clock.instant();
        if (!expires.isAfter(created) || expires.isAfter(created.plusSeconds(3600))) {
            throw new IllegalArgumentException("Invalid fixture lifetime");
        }
        return (mime, bytes) -> {
            if (bytes == null || mime == null || !SAMPLES.containsKey(mime) || !expires.isAfter(clock.instant()))
                return EvidenceInspection.Verdict.UNAVAILABLE;
            try {
                byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
                return MessageDigest.isEqual(digest, HexFormat.of().parseHex(SAMPLES.get(mime)))
                        ? EvidenceInspection.Verdict.SAFE : EvidenceInspection.Verdict.UNAVAILABLE;
            } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
        };
    }
}
