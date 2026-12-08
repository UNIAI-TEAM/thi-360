package vn.unicom.thi360.identity.application;

import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import vn.unicom.thi360.shared.config.VerifiedIntakeChannel;

/** A deployment-approved attestation source for one client application. No default authorities. */
public record ClientAuthority(VerifiedIntakeChannel channel, String issuer, String appId, ECKey verificationKey) {
    public ClientAuthority {
        if (channel == null || channel == VerifiedIntakeChannel.UNKNOWN || issuer == null || issuer.isBlank()
                || appId == null || appId.isBlank() || verificationKey == null || verificationKey.isPrivate()
                || !Curve.P_256.equals(verificationKey.getCurve())) {
            throw new IllegalArgumentException("Invalid client authority");
        }
    }
}
