package vn.unicom.thi360.shared.push;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.interfaces.ECPrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class ApnsJwtSigner {

    private static final Logger log = LoggerFactory.getLogger(ApnsJwtSigner.class);
    private static final Duration CACHE_TTL = Duration.ofMinutes(50);

    sealed interface TokenResult permits TokenResult.Signed, TokenResult.Unavailable {
        record Signed(String jwt, long generation, Instant issuedAt) implements TokenResult {
            @Override
            public String toString() {
                return "Signed[state=READY, generation=" + generation + "]";
            }
        }

        record Unavailable(ChannelState state) implements TokenResult {}
    }

    private final PushProperties.Apns config;
    private final Clock clock;
    private final AtomicLong refreshRequestedGeneration = new AtomicLong(0);
    private volatile TokenResult published = new TokenResult.Unavailable(ChannelState.NOT_CONFIGURED);
    private ECPrivateKey cachedKey;
    private long lastGeneration;

    public ApnsJwtSigner(PushProperties.Apns config, Clock clock) {
        this.config = config;
        this.clock = clock;
    }

    public boolean isConfigured() {
        if (config.keyId() == null || config.teamId() == null || config.keyPath() == null) {
            return false;
        }
        try {
            return Files.exists(Path.of(config.keyPath()));
        } catch (InvalidPathException ex) {
            return false;
        }
    }

    public synchronized ChannelState prepare() {
        Instant now = clock.instant();
        if (published instanceof TokenResult.Signed current
                && current.generation() > refreshRequestedGeneration.get()
                && !now.isBefore(current.issuedAt())
                && now.isBefore(current.issuedAt().plus(CACHE_TTL))) {
            return ChannelState.READY;
        }
        if (!isConfigured()) {
            published = new TokenResult.Unavailable(ChannelState.NOT_CONFIGURED);
            return ChannelState.NOT_CONFIGURED;
        }
        ECPrivateKey key = cachedKey;
        if (key == null) {
            try {
                key = loadPrivateKey(Path.of(config.keyPath()));
                cachedKey = key;
            } catch (IOException | GeneralSecurityException | IllegalArgumentException ex) {
                log.warn("Push channel {} configuration error: reason=key_load_failed", PushChannel.Platform.IOS);
                published = new TokenResult.Unavailable(ChannelState.CONFIG_ERROR);
                return ChannelState.CONFIG_ERROR;
            }
        }
        try {
            JWSHeader header = new JWSHeader.Builder(JWSAlgorithm.ES256)
                    .keyID(config.keyId())
                    .build();
            JWTClaimsSet claims = new JWTClaimsSet.Builder()
                    .issuer(config.teamId())
                    .issueTime(Date.from(now))
                    .build();
            SignedJWT jwt = new SignedJWT(header, claims);
            jwt.sign(new ECDSASigner(key));
            long generation = ++lastGeneration;
            published = new TokenResult.Signed(jwt.serialize(), generation, now);
            return ChannelState.READY;
        } catch (JOSEException | IllegalArgumentException ex) {
            log.warn("Push channel {} configuration error: reason=jwt_sign_failed", PushChannel.Platform.IOS);
            published = new TokenResult.Unavailable(ChannelState.CONFIG_ERROR);
            return ChannelState.CONFIG_ERROR;
        }
    }

    TokenResult currentToken() {
        return published;
    }

    void markRefreshNeeded(long generation) {
        refreshRequestedGeneration.accumulateAndGet(generation, Math::max);
    }

    private static ECPrivateKey loadPrivateKey(Path path) throws IOException, GeneralSecurityException {
        String pem = Files.readString(path, StandardCharsets.UTF_8);
        byte[] der = decodePemPrivateKey(pem);
        PrivateKey privateKey = KeyFactory.getInstance("EC").generatePrivate(new PKCS8EncodedKeySpec(der));
        if (!(privateKey instanceof ECPrivateKey ecKey)) {
            throw new IllegalArgumentException("Expected EC private key");
        }
        if (ecKey.getParams().getOrder().bitLength() != 256) {
            throw new IllegalArgumentException("Expected P-256 EC private key");
        }
        return ecKey;
    }

    static byte[] decodePemPrivateKey(String pem) {
        if (pem == null || pem.isBlank()) {
            throw new IllegalArgumentException("Empty PEM");
        }
        StringBuilder base64 = new StringBuilder();
        for (String line : pem.split("\\R")) {
            String trimmed = line.strip();
            if (trimmed.isEmpty() || trimmed.startsWith("-----")) {
                continue;
            }
            base64.append(trimmed);
        }
        if (base64.isEmpty()) {
            throw new IllegalArgumentException("Missing PEM body");
        }
        return Base64.getDecoder().decode(base64.toString());
    }
}
