package vn.unicom.thi360.identity.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import java.time.Clock;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.identity.FixtureClient;
import vn.unicom.thi360.shared.config.VerifiedIntakeChannel;

class ClientAttestationTest {
    @Test
    void onlyTheTrustedApplicationAndHolderCanPresentAFreshRequest() throws Exception {
        var owner = UUID.randomUUID();
        var sid = UUID.randomUUID().toString();
        var nonce = UUID.randomUUID();
        var client = new FixtureClient(VerifiedIntakeChannel.ANDROID);
        var other = new FixtureClient(VerifiedIntakeChannel.ANDROID);
        var challenges = mock(ClientChallenges.class);
        when(challenges.consume(nonce)).thenReturn(true, false);
        var verifier = new ClientAttestationFilter(List.of(client.authority), challenges, Clock.systemUTC());
        String path = "/fixture/message";
        var claims = client.claims(owner, sid, "POST", path, nonce);
        String valid = client.sign(claims);
        assertThat(verifier.verify(other.proof(owner, sid, "POST", path, nonce), "POST", path)).isNull();
        assertThat(verifier.verify(client.sign(claims, new ECKeyGenerator(Curve.P_256).generate()), "POST", path)).isNull();
        assertThat(verifier.verify(valid, "GET", path)).isNull();
        assertThat(verifier.verify(valid, "POST", "/fixture/bytes")).isNull();
        assertThat(verifier.verify(client.sign(claims.audience("different")), "POST", path)).isNull();
        assertThat(verifier.verify(client.sign(claims.audience(FixtureClient.AUDIENCE).subject("different")), "POST", path)).isNull();
        assertThat(verifier.verify(client.sign(claims.subject(client.authority.appId()).expirationTime(Date.from(Instant.EPOCH))),
                "POST", path)).isNull();
        var verified = verifier.verify(valid, "POST", path);
        assertThat(verified).isNotNull();
        assertThat(verified.channel()).isEqualTo(VerifiedIntakeChannel.ANDROID);
        assertThat(verified.owner()).isEqualTo(owner);
        assertThat(verified.sid()).isEqualTo(sid);
        assertThat(verifier.verify(valid, "POST", path)).isNull();
    }
}
