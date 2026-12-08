package vn.unicom.thi360.support.evidence;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import vn.unicom.thi360.shared.storage.*;

import java.util.UUID;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "thi360.support.evidence.bucket")
class EvidenceObjects {
    @Bean(defaultCandidate = false)
    ObjectStorage supportEvidenceStore(
            S3Properties s3, @Value("${thi360.support.evidence.bucket}") String bucket) {
        if (bucket.isBlank() || bucket.equals(s3.bucket()))
            throw new IllegalArgumentException("Dedicated evidence bucket required");
        return new S3ObjectStorage(
                new S3Properties(
                        s3.mode(),
                        s3.endpoint(),
                        bucket,
                        s3.accessKey(),
                        s3.secretKey(),
                        s3.region(),
                        false,
                        s3.poolMax(),
                        s3.poolAcquireTimeout()),
                null);
    }

    static String key(UUID id) {
        return "support/" + id;
    }
}
