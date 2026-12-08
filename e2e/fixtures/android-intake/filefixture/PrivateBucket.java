package filefixture;

import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import software.amazon.awssdk.auth.credentials.*;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;

/** Provision only the new private bucket in the dedicated loopback test project. */
public final class PrivateBucket {
    public static void main(String[] args) throws Exception {
        String name = PositiveFileConfiguration.EVIDENCE;
        String url = PositiveFileConfiguration.ENDPOINT;
        Instant deadline = Instant.parse(System.getenv("FILE_FIXTURE_EXPIRES_AT"));
        Instant now = Instant.now();
        if (args.length != 0 || !now.isBefore(deadline) || deadline.isAfter(now.plusSeconds(3600))
                || !PositiveFileConfiguration.PROJECT.equals(System.getenv("COMPOSE_PROJECT_NAME"))
                || !"api,worker,dev,e2e".equals(System.getenv("SPRING_PROFILES_ACTIVE"))
                || !url.equals(System.getenv("THI360_S3_ENDPOINT"))
                || !PositiveFileConfiguration.PROJECT.equals(System.getenv("THI360_S3_BUCKET"))
                || !name.equals(System.getenv("THI360_SUPPORT_EVIDENCE_BUCKET"))) throw new IllegalStateException("Not a fixture bucket");
        var credentials = AwsBasicCredentials.create(System.getenv("THI360_S3_ACCESS_KEY"), System.getenv("THI360_S3_SECRET_KEY"));
        try (var s3 = S3Client.builder().endpointOverride(URI.create(url)).region(Region.US_EAST_1)
                .credentialsProvider(StaticCredentialsProvider.create(credentials)).forcePathStyle(true).build()) {
            if (!s3.listBuckets().buckets().isEmpty()) throw new IllegalStateException("Expected a fresh fixture volume");
            s3.createBucket(b -> b.bucket(name));
            s3.headBucket(b -> b.bucket(name));
            var client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
            var request = HttpRequest.newBuilder(URI.create(url + "/" + name + "?list-type=2")).timeout(Duration.ofSeconds(5)).GET().build();
            if (client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode() != 403)
                throw new IllegalStateException("Anonymous listing was not denied");
        }
    }
}
