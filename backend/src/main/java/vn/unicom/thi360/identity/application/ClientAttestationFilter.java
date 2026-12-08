package vn.unicom.thi360.identity.application;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSObject;
import com.nimbusds.jose.crypto.ECDSAVerifier;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jwt.SignedJWT;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.ParseException;
import java.time.Clock;
import java.util.HexFormat;
import java.util.UUID;
import java.util.List;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import vn.unicom.thi360.identity.spi.ClientPresentation;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 25)
public final class ClientAttestationFilter extends OncePerRequestFilter {
    static final String HEADER = "Thi360-Client-Proof";
    private final List<ClientAuthority> authorities;
    private final ClientChallenges challenges;
    private final Clock clock;

    public ClientAttestationFilter(List<ClientAuthority> authorities, ClientChallenges challenges, Clock clock) {
        this.authorities = List.copyOf(authorities);
        this.challenges = challenges;
        this.clock = clock;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        var proof = request.getHeader(HEADER);
        if (!authorities.isEmpty() && proof != null && proof.length() <= 8192) {
            var verified = verify(proof, request.getMethod(), request.getRequestURI());
            if (verified != null) request.setAttribute(ClientPresentation.ATTRIBUTE, verified);
        }
        chain.doFilter(request, response);
    }

    ClientPresentation verify(String proof, String method, String path) {
        try {
            var holderProof = JWSObject.parse(proof);
            var attestation = SignedJWT.parse(holderProof.getPayload().toString());
            if (!JWSAlgorithm.ES256.equals(attestation.getHeader().getAlgorithm())
                    || !JWSAlgorithm.ES256.equals(holderProof.getHeader().getAlgorithm())) return null;
            var claims = attestation.getJWTClaimsSet();
            var authority = authorities.stream()
                    .filter(a -> a.issuer().equals(claims.getIssuer()) && a.appId().equals(claims.getSubject())
                            && a.channel().name().equals(claims.getClaim("channel")))
                    .findFirst().orElse(null);
            var now = clock.instant();
            if (authority == null || !attestation.verify(new ECDSAVerifier(authority.verificationKey()))
                    || !List.of("thi360:intake-client:v1").equals(claims.getAudience())
                    || claims.getExpirationTime() == null || !now.isBefore(claims.getExpirationTime().toInstant())
                    || claims.getExpirationTime().toInstant().isAfter(now.plusSeconds(60))
                    || (claims.getNotBeforeTime() != null && now.isBefore(claims.getNotBeforeTime().toInstant()))
                    || !method.equals(claims.getStringClaim("method")) || !path.equals(claims.getStringClaim("path"))) {
                return null;
            }
            var jwk = claims.getJSONObjectClaim("holder");
            if (jwk == null) return null;
            var holder = ECKey.parse(jwk);
            if (holder.isPrivate() || !Curve.P_256.equals(holder.getCurve())
                    || !holderProof.verify(new ECDSAVerifier(holder))) return null;
            String owner = claims.getStringClaim("owner");
            String sid = claims.getStringClaim("sid");
            if (owner == null || sid == null || claims.getJWTID() == null) return null;
            var result = new ClientPresentation(authority.channel(), UUID.fromString(owner), sid,
                    bindingId(authority, holder));
            return challenges.consume(UUID.fromString(claims.getJWTID())) ? result : null;
        } catch (ParseException | JOSEException | IllegalArgumentException invalidProof) {
            return null;
        }
    }

    private static String bindingId(ClientAuthority authority, ECKey holder) throws JOSEException {
        var identity = String.join("\0", authority.channel().name(), authority.issuer(), authority.appId(),
                holder.computeThumbprint().toString());
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(identity.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }
}
