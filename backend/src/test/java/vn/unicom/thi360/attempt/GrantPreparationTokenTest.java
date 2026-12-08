package vn.unicom.thi360.attempt;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.commerce.classassignment.application.AssignmentStartWindowSource.Window;
import vn.unicom.thi360.commerce.entitlement.application.GrantPreparationToken;
import vn.unicom.thi360.commerce.entitlement.application.GrantStartWindowResolver.Candidate;
import vn.unicom.thi360.commerce.spi.GrantSource;
import vn.unicom.thi360.shared.api.ConflictException;
import vn.unicom.thi360.shared.security.CtxProperties;

class GrantPreparationTokenTest {
    private static final Instant NOW = Instant.parse("2026-12-04T00:00:00Z");
    private final UUID owner = UUID.randomUUID();
    private final UUID entitlement = UUID.randomUUID();
    private final UUID grant = UUID.randomUUID();
    private final CtxProperties config = new CtxProperties("synthetic-prepare-token-test-key-only", Duration.ofMinutes(5));

    @Test
    void proofPinsOwnerSourceOptionsAndDeadlineButNotRemainingCount() {
        var tokens = tokensAt(NOW);
        var original = row(grant, List.of("CS", "ICT"), NOW.plusSeconds(600), 1);
        var proof = tokens.issue(owner, entitlement, original);
        assertThatCode(() -> tokens.verify(proof, owner, entitlement,
                row(grant, List.of("ICT", "CS"), NOW.plusSeconds(600), 2))).doesNotThrowAnyException();
        stale(() -> tokens.verify(proof, UUID.randomUUID(), entitlement, original));
        stale(() -> tokens.verify(proof, owner, UUID.randomUUID(), original));
        stale(() -> tokens.verify(proof, owner, entitlement, row(UUID.randomUUID(), original.options(), NOW.plusSeconds(600), 1)));
        stale(() -> tokens.verify(proof, owner, entitlement, row(grant, List.of("CS"), NOW.plusSeconds(600), 1)));
        stale(() -> tokens.verify(proof, owner, entitlement, row(grant, original.options(), NOW.plusSeconds(601), 1)));
    }

    @Test
    void proofExpiresAtTheBoundaryAndMissingSourceNeverValidates() {
        var row = row(grant, List.of("ICT"), NOW.plusSeconds(500), 2);
        var token = tokensAt(NOW).issue(owner, entitlement, row);
        // Một giờ: đủ để đọc hướng dẫn và thử âm thanh trên màn chuẩn bị.
        assertThatCode(() -> tokensAt(NOW.plusSeconds(3_599)).verify(token, owner, entitlement, row))
                .doesNotThrowAnyException();
        stale(() -> tokensAt(NOW.plusSeconds(3_600)).verify(token, owner, entitlement, row));
        stale(() -> tokensAt(NOW).verify(token, owner, entitlement, null));
    }

    private static void stale(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(ConflictException.class,
                error -> org.assertj.core.api.Assertions.assertThat(error.getCode()).isEqualTo("PREPARATION_STALE"));
    }

    private GrantPreparationToken tokensAt(Instant time) {
        return new GrantPreparationToken(config, Clock.fixed(time, ZoneOffset.UTC));
    }

    private Candidate row(UUID id, List<String> codes, Instant deadline, int available) {
        return new Candidate(id, GrantSource.CLASS, codes, null, NOW, available, new Window.Until(deadline));
    }
}
