package vn.unicom.thi360.shared.storage;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties(prefix = "thi360.s3")
public record S3Properties(
        @DefaultValue("s3") String mode,
        String endpoint,
        String bucket,
        String accessKey,
        String secretKey,
        @DefaultValue("us-east-1") String region,
        @DefaultValue("false") boolean autoCreateBucket,
        @DefaultValue("200") int poolMax,
        @DefaultValue("10s") Duration poolAcquireTimeout
) {

    @ConstructorBinding
    public S3Properties {
    }

    /** For callers that build a store from connection settings alone, such as the avatar bucket; pool settings take their defaults. */
    public S3Properties(
            String mode,
            String endpoint,
            String bucket,
            String accessKey,
            String secretKey,
            String region,
            boolean autoCreateBucket) {
        this(mode, endpoint, bucket, accessKey, secretKey, region, autoCreateBucket, 200, Duration.ofSeconds(10));
    }
}
