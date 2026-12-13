package vn.unicom.thi360.shared.push;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.interfaces.RSAPrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class FcmAccessTokenProvider {

    private static final Logger log = LoggerFactory.getLogger(FcmAccessTokenProvider.class);
    private static final String FCM_SCOPE = "https://www.googleapis.com/auth/firebase.messaging";
    private static final String GRANT_TYPE = "urn:ietf:params:oauth:grant-type:jwt-bearer";
    private static final Duration ASSERTION_LIFETIME = Duration.ofHours(1);
    private static final Duration REFRESH_MARGIN = Duration.ofMinutes(5);
    private static final long DEFAULT_EXPIRES_IN_SECONDS = 3600L;

    sealed interface AccessTokenResult permits AccessTokenResult.Ready, AccessTokenResult.Unavailable {
        record Ready(
                String projectId,
                String accessToken,
                long generation,
                Instant issuedAt,
                Instant refreshAt,
                Instant expiresAt)
                implements AccessTokenResult {
            @Override
            public String toString() {
                return "Ready[state=READY, generation=" + generation + "]";
            }
        }

        record Unavailable(ChannelState state) implements AccessTokenResult {}
    }

    record ServiceAccount(
            String projectId, String clientEmail, String privateKeyId, RSAPrivateKey privateKey, String tokenUri) {
        @Override
        public String toString() {
            return "ServiceAccount[loaded=true]";
        }
    }

    private final PushProperties.Fcm config;
    private final Duration requestTimeout;
    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final AtomicLong refreshRequestedGeneration = new AtomicLong(0);
    private volatile AccessTokenResult published = new AccessTokenResult.Unavailable(ChannelState.NOT_CONFIGURED);

    private ServiceAccount cachedAccount;
    private long lastGeneration;

    public FcmAccessTokenProvider(
            PushProperties.Fcm config,
            Duration requestTimeout,
            HttpClient httpClient,
            ObjectMapper objectMapper,
            Clock clock) {
        this.config = config;
        this.requestTimeout = requestTimeout;
        this.httpClient = httpClient;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    public boolean isConfigured() {
        if (config.serviceAccountPath() == null) {
            return false;
        }
        try {
            return Files.exists(Path.of(config.serviceAccountPath()));
        } catch (InvalidPathException ex) {
            return false;
        }
    }

    public synchronized ChannelState prepare() {
        Instant now = clock.instant();
        if (published instanceof AccessTokenResult.Ready current
                && current.generation() > refreshRequestedGeneration.get()
                && !now.isBefore(current.issuedAt())
                && now.isBefore(current.refreshAt())) {
            return ChannelState.READY;
        }
        if (!isConfigured()) {
            published = new AccessTokenResult.Unavailable(ChannelState.NOT_CONFIGURED);
            return ChannelState.NOT_CONFIGURED;
        }

        ServiceAccount account = cachedAccount;
        if (account == null) {
            try {
                account = loadServiceAccount(Path.of(config.serviceAccountPath()));
                cachedAccount = account;
            } catch (IOException | GeneralSecurityException | IllegalArgumentException ex) {
                log.warn(
                        "Push channel {} configuration error: reason=service_account_invalid",
                        PushChannel.Platform.ANDROID);
                published = new AccessTokenResult.Unavailable(ChannelState.CONFIG_ERROR);
                return ChannelState.CONFIG_ERROR;
            }
        }

        String assertion;
        try {
            assertion = signAssertion(account, now);
        } catch (JOSEException | IllegalArgumentException ex) {
            log.warn("Push channel {} configuration error: reason=oauth_jwt_sign_failed", PushChannel.Platform.ANDROID);
            published = new AccessTokenResult.Unavailable(ChannelState.CONFIG_ERROR);
            return ChannelState.CONFIG_ERROR;
        }

        String form = "grant_type="
                + URLEncoder.encode(GRANT_TYPE, StandardCharsets.UTF_8)
                + "&assertion="
                + URLEncoder.encode(assertion, StandardCharsets.UTF_8);

        HttpRequest request;
        try {
            request = HttpRequest.newBuilder(URI.create(account.tokenUri()))
                    .timeout(requestTimeout)
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(form, StandardCharsets.UTF_8))
                    .build();
        } catch (IllegalArgumentException ex) {
            log.warn("Push channel {} configuration error: reason=oauth_uri_invalid", PushChannel.Platform.ANDROID);
            published = new AccessTokenResult.Unavailable(ChannelState.CONFIG_ERROR);
            return ChannelState.CONFIG_ERROR;
        }

        // HttpRequest.timeout only covers response headers on JDK 21; bound total header+body time explicitly.
        CompletableFuture<HttpResponse<String>> future =
                httpClient.sendAsync(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        HttpResponse<String> response;
        try {
            response = future.get(Math.max(1L, requestTimeout.toMillis()), TimeUnit.MILLISECONDS);
        } catch (TimeoutException ex) {
            future.cancel(true);
            log.warn("Push channel {} OAuth unavailable: reason=timeout", PushChannel.Platform.ANDROID);
            return handleTransientOAuthFailure();
        } catch (ExecutionException ex) {
            Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
            if (cause instanceof HttpTimeoutException || cause instanceof TimeoutException) {
                log.warn("Push channel {} OAuth unavailable: reason=timeout", PushChannel.Platform.ANDROID);
            } else {
                log.warn(
                        "Push channel {} OAuth unavailable: reason={}",
                        PushChannel.Platform.ANDROID,
                        cause.getClass().getSimpleName());
            }
            return handleTransientOAuthFailure();
        } catch (InterruptedException ex) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            log.warn("Push channel {} OAuth unavailable: reason=interrupted", PushChannel.Platform.ANDROID);
            return handleTransientOAuthFailure();
        }

        int status = response.statusCode();
        if (status >= 200 && status < 300) {
            return parseAndPublishToken(account, response.body(), now);
        }
        if (status == 429 || (status >= 500 && status < 600)) {
            log.warn("Push channel {} OAuth unavailable: httpStatus={}", PushChannel.Platform.ANDROID, status);
            return handleTransientOAuthFailure();
        }
        log.warn(
                "Push channel {} configuration error: reason=oauth_rejected httpStatus={}",
                PushChannel.Platform.ANDROID,
                status);
        published = new AccessTokenResult.Unavailable(ChannelState.CONFIG_ERROR);
        return ChannelState.CONFIG_ERROR;
    }

    AccessTokenResult currentToken() {
        return published;
    }

    void markRefreshNeeded(long generation) {
        refreshRequestedGeneration.accumulateAndGet(generation, Math::max);
    }

    private ChannelState handleTransientOAuthFailure() {
        Instant now = clock.instant();
        if (published instanceof AccessTokenResult.Ready current && isUsable(current, now)) {
            return ChannelState.READY;
        }
        published = new AccessTokenResult.Unavailable(ChannelState.TEMPORARILY_UNAVAILABLE);
        return ChannelState.TEMPORARILY_UNAVAILABLE;
    }

    private boolean isUsable(AccessTokenResult.Ready current, Instant now) {
        return current.generation() > refreshRequestedGeneration.get()
                && !now.isBefore(current.issuedAt())
                && now.isBefore(current.expiresAt());
    }

    private ChannelState parseAndPublishToken(ServiceAccount account, String body, Instant now) {
        try {
            JsonNode root = objectMapper.readTree(body);
            String token = textOrNull(root.get("access_token"));
            if (token == null || token.isBlank()) {
                log.warn(
                        "Push channel {} configuration error: reason=oauth_response_invalid",
                        PushChannel.Platform.ANDROID);
                published = new AccessTokenResult.Unavailable(ChannelState.CONFIG_ERROR);
                return ChannelState.CONFIG_ERROR;
            }
            long expiresIn = root.path("expires_in").asLong(DEFAULT_EXPIRES_IN_SECONDS);
            if (expiresIn <= 0) {
                expiresIn = DEFAULT_EXPIRES_IN_SECONDS;
            }
            Instant expiresAt = now.plusSeconds(expiresIn);
            Instant refreshAt = expiresIn > REFRESH_MARGIN.toSeconds()
                    ? expiresAt.minus(REFRESH_MARGIN)
                    : now.plusSeconds(Math.max(1L, expiresIn / 2));

            long generation = ++lastGeneration;
            published = new AccessTokenResult.Ready(account.projectId(), token, generation, now, refreshAt, expiresAt);
            return ChannelState.READY;
        } catch (Exception ex) {
            log.warn(
                    "Push channel {} configuration error: reason=oauth_response_invalid",
                    PushChannel.Platform.ANDROID);
            published = new AccessTokenResult.Unavailable(ChannelState.CONFIG_ERROR);
            return ChannelState.CONFIG_ERROR;
        }
    }

    private ServiceAccount loadServiceAccount(Path path) throws IOException, GeneralSecurityException {
        JsonNode root = objectMapper.readTree(Files.readString(path, StandardCharsets.UTF_8));
        String projectId = requireNonBlank(root, "project_id");
        String clientEmail = requireNonBlank(root, "client_email");
        String privateKeyPem = requireNonBlank(root, "private_key");
        String privateKeyId = textOrNull(root.get("private_key_id"));
        String tokenUri = config.tokenUriOverride();
        if (tokenUri == null) {
            String fromFile = textOrNull(root.get("token_uri"));
            tokenUri = (fromFile == null || fromFile.isBlank())
                    ? PushProperties.DEFAULT_FCM_TOKEN_URI
                    : fromFile.strip();
        }
        byte[] der = ApnsJwtSigner.decodePemPrivateKey(privateKeyPem);
        PrivateKey key = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(der));
        if (!(key instanceof RSAPrivateKey rsaKey)) {
            throw new IllegalArgumentException("Expected RSA private key");
        }
        return new ServiceAccount(projectId, clientEmail, privateKeyId, rsaKey, tokenUri);
    }

    private static String signAssertion(ServiceAccount account, Instant now) throws JOSEException {
        JWSHeader.Builder header = new JWSHeader.Builder(JWSAlgorithm.RS256).type(JOSEObjectType.JWT);
        if (account.privateKeyId() != null && !account.privateKeyId().isBlank()) {
            header.keyID(account.privateKeyId());
        }
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer(account.clientEmail())
                .subject(account.clientEmail())
                .audience(account.tokenUri())
                .claim("scope", FCM_SCOPE)
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plus(ASSERTION_LIFETIME)))
                .build();
        SignedJWT jwt = new SignedJWT(header.build(), claims);
        jwt.sign(new RSASSASigner(account.privateKey()));
        return jwt.serialize();
    }

    private static String requireNonBlank(JsonNode root, String field) {
        String value = textOrNull(root.get(field));
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Missing required field: " + field);
        }
        return value.strip();
    }

    private static String textOrNull(JsonNode node) {
        return node != null && node.isTextual() ? node.asText() : null;
    }
}
