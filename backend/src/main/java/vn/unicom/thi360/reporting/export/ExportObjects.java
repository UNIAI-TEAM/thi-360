package vn.unicom.thi360.reporting.export;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import vn.unicom.thi360.shared.storage.*;

@Configuration(proxyBeanMethods=false)
@ConditionalOnProperty(name="thi360.reporting.export.bucket")
class ExportObjects {
    /** Deployment provisions this private bucket. Never auto-create it or publish object URLs. */
    @Bean(defaultCandidate=false)
    ObjectStorage reportExportStorage(S3Properties s3,@Value("${thi360.reporting.export.bucket}") String bucket) {
        if (bucket.isBlank() || bucket.equals(s3.bucket())) throw new IllegalArgumentException("Private export bucket required");
        return new S3ObjectStorage(new S3Properties(s3.mode(),s3.endpoint(),bucket,s3.accessKey(),s3.secretKey(),
                s3.region(),false,s3.poolMax(),s3.poolAcquireTimeout()),null);
    }
}
