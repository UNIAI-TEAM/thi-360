package filefixture;

import java.nio.file.*;
import java.time.*;
import java.util.HashMap;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import static vn.unicom.thi360.support.evidence.EvidenceInspection.Verdict.*;

public final class CheckSamples {
    static void require(boolean ok) { if (!ok) throw new AssertionError(); }
    static void refuse(Runnable f) {
        try { f.run(); } catch (IllegalStateException | IllegalArgumentException expected) { return; }
        throw new AssertionError("Unexpected fixture activation");
    }
    public static void main(String[] args) throws Exception {
        var settings = new HashMap<String,Object>(PositiveFileConfiguration.SETTINGS);
        var env = new StandardEnvironment();
        env.getPropertySources().addFirst(new MapPropertySource("test", settings));
        env.setActiveProfiles("api", "worker", "dev", "e2e");
        var fixture = new PositiveFileConfiguration();
        var inspector = fixture.knownFiles(env);
        for (var file : new String[]{"pdf", "png"}) {
            var bytes = Files.readAllBytes(Path.of(args[0], "sample." + file));
            String mime = file.equals("pdf") ? "application/pdf" : "image/png";
            require(inspector.inspect(mime, bytes) == SAFE);
            require(inspector.inspect(file.equals("pdf") ? "image/png" : "application/pdf", bytes) == UNAVAILABLE);
            bytes[bytes.length / 2] ^= 1;
            require(inspector.inspect(mime, bytes) == UNAVAILABLE);
        }
        settings.put("thi360.support.evidence.bucket", PositiveFileConfiguration.PROJECT);
        refuse(() -> fixture.knownFiles(env));
        settings.putAll(PositiveFileConfiguration.SETTINGS);
        env.setActiveProfiles("api", "worker", "dev", "e2e", "prod"); refuse(() -> fixture.knownFiles(env));
        var now = Instant.now(); var clock = Clock.fixed(now, ZoneOffset.UTC);
        refuse(() -> PositiveFileConfiguration.inspector(now, clock));
        refuse(() -> PositiveFileConfiguration.inspector(now.plusSeconds(3601), clock));
        System.out.println("Verified PDF/PNG bytes, mutated files, wrong MIME, shared bucket, profile and lifetime");
    }
}
