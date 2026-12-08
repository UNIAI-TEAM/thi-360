package vn.unicom.thi360.identity;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSObject;
import com.nimbusds.jose.Payload;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;
import vn.unicom.thi360.identity.application.ClientAuthority;
import vn.unicom.thi360.shared.config.VerifiedIntakeChannel;

public final class FixtureClient {
    private final ECKey issuerKey;
    private final ECKey holderKey;
    public final ClientAuthority authority;
    public static final String AUDIENCE = "thi360:intake-client:v1";

    public FixtureClient(VerifiedIntakeChannel channel) throws JOSEException {
        this(channel, new ECKeyGenerator(Curve.P_256).generate());
    }

    private FixtureClient(VerifiedIntakeChannel channel, ECKey issuerKey) throws JOSEException {
        this.issuerKey = issuerKey;
        holderKey = new ECKeyGenerator(Curve.P_256).generate();
        authority = new ClientAuthority(channel, "fixture:" + channel, "fixture.app." + channel, issuerKey.toPublicJWK());
    }

    FixtureClient newHolder() throws JOSEException {
        return new FixtureClient(authority.channel(), issuerKey);
    }

    public String proof(UUID owner, String sid, String method, String path, UUID nonce) throws JOSEException {
        var claims = claims(owner, sid, method, path, nonce);
        return sign(claims, holderKey);
    }

    public JWTClaimsSet.Builder claims(UUID owner, String sid, String method, String path, UUID nonce) {
        return new JWTClaimsSet.Builder().issuer(authority.issuer()).audience(AUDIENCE).subject(authority.appId())
                .claim("channel", authority.channel().name()).claim("owner", owner.toString()).claim("sid", sid)
                .claim("method", method).claim("path", path).jwtID(nonce.toString())
                .claim("holder", holderKey.toPublicJWK().toJSONObject())
                .expirationTime(Date.from(Instant.now().plusSeconds(45)));
    }

    public String sign(JWTClaimsSet.Builder claims, ECKey signingHolder) throws JOSEException {
        var header = new JWSHeader(JWSAlgorithm.ES256);
        var attestation = new SignedJWT(header, claims.build());
        attestation.sign(new ECDSASigner(issuerKey));
        var presentation = new JWSObject(header, new Payload(attestation.serialize()));
        presentation.sign(new ECDSASigner(signingHolder));
        return presentation.serialize();
    }

    public String sign(JWTClaimsSet.Builder claims) throws JOSEException {
        return sign(claims, holderKey);
    }
}
