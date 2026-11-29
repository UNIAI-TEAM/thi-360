package vn.unicom.thi360.shared.storage;

import jakarta.annotation.PreDestroy;
import java.io.FilterInputStream;
import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import org.apache.http.conn.ConnectionPoolTimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.awscore.retry.AwsRetryStrategy;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.apache.ApacheHttpClient;
import software.amazon.awssdk.metrics.MetricPublisher;
import software.amazon.awssdk.retries.api.AcquireInitialTokenRequest;
import software.amazon.awssdk.retries.api.AcquireInitialTokenResponse;
import software.amazon.awssdk.retries.api.RecordSuccessRequest;
import software.amazon.awssdk.retries.api.RecordSuccessResponse;
import software.amazon.awssdk.retries.api.RefreshRetryTokenRequest;
import software.amazon.awssdk.retries.api.RefreshRetryTokenResponse;
import software.amazon.awssdk.retries.api.RetryStrategy;
import software.amazon.awssdk.retries.api.TokenAcquisitionFailedException;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.BucketAlreadyExistsException;
import software.amazon.awssdk.services.s3.model.BucketAlreadyOwnedByYouException;
import software.amazon.awssdk.services.s3.model.CreateBucketRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.HeadBucketRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.NoSuchBucketException;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import vn.unicom.thi360.shared.api.ExternalServiceException;

@Component
@ConditionalOnProperty(name = "thi360.s3.mode", havingValue = "s3", matchIfMissing = true)
public class S3ObjectStorage implements ObjectStorage {

    private static final Logger externalLog = LoggerFactory.getLogger("thi360.external");

    private final S3Properties properties;
    private final S3Client s3Client;
    private final String bucket;
    private final AtomicBoolean bucketEnsured = new AtomicBoolean(false);

    /**
     * {@code poolMetrics} nhận số đo pool HTTP của client này (R-7); {@code null} cho kho không thuộc phòng thi
     * (ảnh đại diện) để pool của nó không ghi đè số đo pool của bucket đề.
     */
    public S3ObjectStorage(S3Properties properties, MetricPublisher poolMetrics) {
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        if (isBlank(properties.endpoint())
                || isBlank(properties.bucket())
                || isBlank(properties.accessKey())
                || isBlank(properties.secretKey())) {
            throw new IllegalStateException(
                    "S3 configuration (endpoint, bucket, access-key, secret-key) must be set when thi360.s3.mode=s3");
        }
        this.bucket = properties.bucket().trim();
        String region = isBlank(properties.region()) ? "us-east-1" : properties.region().trim();
        this.s3Client = S3Client.builder()
                .endpointOverride(URI.create(properties.endpoint().trim()))
                .forcePathStyle(true)
                .region(Region.of(region))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(properties.accessKey(), properties.secretKey())))
                .httpClient(ApacheHttpClient.builder()
                        .maxConnections(properties.poolMax())
                        .connectionAcquisitionTimeout(properties.poolAcquireTimeout())
                        .build())
                .overrideConfiguration(ClientOverrideConfiguration.builder()
                        .apiCallTimeout(Duration.ofSeconds(30))
                        .apiCallAttemptTimeout(S3Properties.CALL_ATTEMPT_TIMEOUT)
                        .retryStrategy(new NoRetryOnPoolTimeout(AwsRetryStrategy.defaultRetryStrategy()))
                        .metricPublishers(poolMetrics == null ? List.of() : List.of(poolMetrics))
                        .build())
                .build();
    }

    @PreDestroy
    public void close() {
        s3Client.close();
    }

    @Override
    public void put(String key, byte[] content, String contentType) {
        Objects.requireNonNull(key, "key must not be null");
        Objects.requireNonNull(content, "content must not be null");
        long startNanos = System.nanoTime();
        try {
            ensureBucketIfConfigured();
            PutObjectRequest request = PutObjectRequest.builder()
                    .bucket(bucket)
                    .key(key)
                    .contentType(contentType != null && !contentType.isBlank()
                            ? contentType
                            : "application/octet-stream")
                    .contentLength((long) content.length)
                    .build();
            s3Client.putObject(request, RequestBody.fromBytes(content));
            logExternal("put", key, "success", startNanos);
        } catch (SdkException ex) {
            logExternalFailure("put", key, startNanos, ex);
            throw mapStorageFailure(ex);
        }
    }

    @Override
    public Optional<byte[]> get(String key) {
        Objects.requireNonNull(key, "key must not be null");
        long startNanos = System.nanoTime();
        try {
            ensureBucketIfConfigured();
            ResponseBytes<GetObjectResponse> bytes = s3Client.getObjectAsBytes(
                    GetObjectRequest.builder().bucket(bucket).key(key).build());
            logExternal("get", key, "success", startNanos);
            return Optional.of(bytes.asByteArray());
        } catch (NoSuchKeyException ex) {
            logExternal("get", key, "not_found", startNanos);
            return Optional.empty();
        } catch (S3Exception ex) {
            if (ex.statusCode() == 404) {
                logExternal("get", key, "not_found", startNanos);
                return Optional.empty();
            }
            logExternalFailure("get", key, startNanos, ex);
            throw mapStorageFailure(ex);
        } catch (SdkException ex) {
            logExternalFailure("get", key, startNanos, ex);
            throw mapStorageFailure(ex);
        }
    }

    @Override
    public Optional<StoredObject> open(String key) {
        return openObject("open", key, null);
    }

    @Override
    public Optional<StoredObject> openRange(String key, long start, long endInclusive) {
        return openObject("openRange", key, new ByteRange(start, endInclusive));
    }

    private Optional<StoredObject> openObject(String operation, String key, ByteRange range) {
        Objects.requireNonNull(key, "key must not be null");
        long startNanos = System.nanoTime();
        try {
            ensureBucketIfConfigured();
            ResponseInputStream<GetObjectResponse> stream = s3Client.getObject(GetObjectRequest.builder()
                    .bucket(bucket)
                    .key(key)
                    .range(range == null ? null : "bytes=" + range.start() + "-" + range.end())
                    .build());
            StoredObject object;
            try {
                object = storedObject(stream, range);
            } catch (RuntimeException ex) {
                stream.abort();
                logExternal(operation, key, "invalid_response", startNanos);
                throw new ExternalServiceException("INTERNAL_ERROR", null, ex);
            }
            logExternal(operation, key, "success", startNanos);
            return Optional.of(object);
        } catch (NoSuchKeyException ex) {
            logExternal(operation, key, "not_found", startNanos);
            return Optional.empty();
        } catch (S3Exception ex) {
            if (ex.statusCode() == 404) {
                logExternal(operation, key, "not_found", startNanos);
                return Optional.empty();
            }
            logExternalFailure(operation, key, startNanos, ex);
            throw mapStorageFailure(ex);
        } catch (SdkException ex) {
            logExternalFailure(operation, key, startNanos, ex);
            throw mapStorageFailure(ex);
        }
    }

    /**
     * Sizes come from {@code Content-Length} and, for a ranged GET, the total after the slash of
     * {@code Content-Range: bytes <first>-<last>/<total>}; a store that omits them is a protocol error.
     */
    private static StoredObject storedObject(ResponseInputStream<GetObjectResponse> stream, ByteRange range) {
        GetObjectResponse response = stream.response();
        long length = response.contentLength();
        long totalLength = range == null
                ? length
                : Long.parseLong(response.contentRange().substring(response.contentRange().lastIndexOf('/') + 1));
        return new StoredObject(new AbortUnlessDrained(stream, length), length, totalLength);
    }

    private static RuntimeException mapStorageFailure(SdkException ex) {
        return isPoolTimeout(ex)
                ? new StoragePoolExhaustedException(ex)
                : new ExternalServiceException("INTERNAL_ERROR", null, ex);
    }

    private static boolean isPoolTimeout(Throwable failure) {
        for (Throwable t = failure; t != null; t = t.getCause()) {
            if (t instanceof ConnectionPoolTimeoutException) {
                return true;
            }
        }
        return false;
    }

    /**
     * Closing an Apache-backed response stream drains the rest of the object so the connection can
     * be reused; a client that disconnects mid-download would make us pull the whole remainder.
     * Abort instead (the connection is discarded) unless the stream was read to the end.
     */
    private static final class AbortUnlessDrained extends FilterInputStream {

        private final ResponseInputStream<GetObjectResponse> response;
        private long remaining;

        AbortUnlessDrained(ResponseInputStream<GetObjectResponse> response, long length) {
            super(response);
            this.response = response;
            this.remaining = length;
        }

        @Override
        public int read() throws IOException {
            int b = super.read();
            if (b >= 0) {
                remaining--;
            }
            return b;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            int n = super.read(buffer, offset, length);
            if (n > 0) {
                remaining -= n;
            }
            return n;
        }

        @Override
        public void close() throws IOException {
            if (remaining > 0) {
                response.abort();
            }
            super.close();
        }
    }

    /**
     * The SDK retries an I/O failure up to three times, so a pool acquire timeout would surface
     * only after four acquire timeouts plus backoff. Fail on the first one so callers get 503 within
     * the configured timeout; every other failure keeps the SDK default retries.
     */
    private static final class NoRetryOnPoolTimeout implements RetryStrategy {

        private final RetryStrategy delegate;

        NoRetryOnPoolTimeout(RetryStrategy delegate) {
            this.delegate = delegate;
        }

        @Override
        public AcquireInitialTokenResponse acquireInitialToken(AcquireInitialTokenRequest request) {
            return delegate.acquireInitialToken(request);
        }

        @Override
        public RefreshRetryTokenResponse refreshRetryToken(RefreshRetryTokenRequest request) {
            if (isPoolTimeout(request.failure())) {
                throw new TokenAcquisitionFailedException(
                        "object storage connection pool exhausted", request.token(), request.failure());
            }
            return delegate.refreshRetryToken(request);
        }

        @Override
        public RecordSuccessResponse recordSuccess(RecordSuccessRequest request) {
            return delegate.recordSuccess(request);
        }

        @Override
        public int maxAttempts() {
            return delegate.maxAttempts();
        }

        @Override
        public boolean useClientDefaults() {
            return false;
        }

        @Override
        public RetryStrategy.Builder<?, ?> toBuilder() {
            throw new UnsupportedOperationException("NoRetryOnPoolTimeout is configured as a whole");
        }
    }

    @Override
    public void delete(String key) {
        Objects.requireNonNull(key, "key must not be null");
        long startNanos = System.nanoTime();
        try {
            ensureBucketIfConfigured();
            s3Client.deleteObject(DeleteObjectRequest.builder().bucket(bucket).key(key).build());
            logExternal("delete", key, "success", startNanos);
        } catch (NoSuchKeyException | NoSuchBucketException ex) {
            logExternal("delete", key, "not_found", startNanos);
        } catch (S3Exception ex) {
            if (ex.statusCode() == 404) {
                logExternal("delete", key, "not_found", startNanos);
                return;
            }
            logExternalFailure("delete", key, startNanos, ex);
            throw new ExternalServiceException("INTERNAL_ERROR", null, ex);
        } catch (SdkException ex) {
            logExternalFailure("delete", key, startNanos, ex);
            throw new ExternalServiceException("INTERNAL_ERROR", null, ex);
        }
    }

    @Override
    public boolean exists(String key) {
        Objects.requireNonNull(key, "key must not be null");
        long startNanos = System.nanoTime();
        try {
            ensureBucketIfConfigured();
            s3Client.headObject(HeadObjectRequest.builder().bucket(bucket).key(key).build());
            logExternal("exists", key, "found", startNanos);
            return true;
        } catch (NoSuchKeyException ex) {
            logExternal("exists", key, "not_found", startNanos);
            return false;
        } catch (S3Exception ex) {
            if (ex.statusCode() == 404) {
                logExternal("exists", key, "not_found", startNanos);
                return false;
            }
            logExternalFailure("exists", key, startNanos, ex);
            throw new ExternalServiceException("INTERNAL_ERROR", null, ex);
        } catch (SdkException ex) {
            logExternalFailure("exists", key, startNanos, ex);
            throw new ExternalServiceException("INTERNAL_ERROR", null, ex);
        }
    }

    private void ensureBucketIfConfigured() {
        if (!properties.autoCreateBucket() || bucketEnsured.get()) {
            return;
        }
        synchronized (bucketEnsured) {
            if (bucketEnsured.get()) {
                return;
            }
            long startNanos = System.nanoTime();
            try {
                s3Client.headBucket(HeadBucketRequest.builder().bucket(bucket).build());
                bucketEnsured.set(true);
            } catch (NoSuchBucketException ex) {
                createBucketIgnoreAlreadyExists();
                bucketEnsured.set(true);
                logExternal("createBucket", bucket, "created", startNanos);
            } catch (S3Exception ex) {
                if (ex.statusCode() == 404) {
                    createBucketIgnoreAlreadyExists();
                    bucketEnsured.set(true);
                    logExternal("createBucket", bucket, "created", startNanos);
                } else {
                    throw ex;
                }
            }
        }
    }

    private void createBucketIgnoreAlreadyExists() {
        try {
            s3Client.createBucket(CreateBucketRequest.builder().bucket(bucket).build());
        } catch (BucketAlreadyOwnedByYouException | BucketAlreadyExistsException ignored) {
            // Concurrent creation succeeded.
        }
    }

    private void logExternal(String operation, String key, String outcome, long startNanos) {
        long durationMs = (System.nanoTime() - startNanos) / 1_000_000L;
        externalLog.atInfo()
                .addKeyValue("target", "s3")
                .addKeyValue("operation", operation)
                .addKeyValue("bucket", bucket)
                .addKeyValue("key", key)
                .addKeyValue("outcome", outcome)
                .addKeyValue("durationMs", durationMs)
                .log("S3 storage operation");
    }

    private void logExternalFailure(String operation, String key, long startNanos, SdkException ex) {
        long durationMs = (System.nanoTime() - startNanos) / 1_000_000L;
        externalLog.atWarn()
                .addKeyValue("target", "s3")
                .addKeyValue("operation", operation)
                .addKeyValue("bucket", bucket)
                .addKeyValue("key", key)
                .addKeyValue("outcome", "error")
                .addKeyValue("errorType", ex.getClass().getSimpleName())
                .addKeyValue("durationMs", durationMs)
                .log("S3 storage operation failed");
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
