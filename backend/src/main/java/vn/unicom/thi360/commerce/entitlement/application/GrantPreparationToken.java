package vn.unicom.thi360.commerce.entitlement.application;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.commerce.classassignment.application.AssignmentStartWindowSource.Window;
import vn.unicom.thi360.commerce.entitlement.application.GrantStartWindowResolver.Candidate;
import vn.unicom.thi360.shared.api.ConflictException;
import vn.unicom.thi360.shared.security.CtxProperties;

@Component
public class GrantPreparationToken {
    private final SecretKeySpec key;
    private final Clock clock;

    public GrantPreparationToken(CtxProperties config, Clock clock) {
        this.key = new SecretKeySpec(config.secret().getBytes(StandardCharsets.UTF_8), "HmacSHA256");
        this.clock = clock;
    }

    /** Đủ cho học viên đọc hướng dẫn và thử âm thanh; chữ ký đã gắn với lần cấp, hạn và lựa chọn. */
    private static final long VALIDITY_SECONDS = 3_600;

    public String issue(UUID owner, UUID entitlement, Candidate candidate) {
        long expires = clock.instant().plusSeconds(VALIDITY_SECONDS).getEpochSecond();
        return expires + "." + signature(owner, entitlement, candidate, expires);
    }

    public void verify(String token, UUID owner, UUID entitlement, Candidate candidate) {
        if (token.length() <= 64 && candidate != null) {
            int dot = token.indexOf('.');
            if (dot > 0) {
                try {
                    long expires = Long.parseLong(token.substring(0, dot));
                    if (clock.instant().isBefore(Instant.ofEpochSecond(expires))
                            && MessageDigest.isEqual(signature(owner, entitlement, candidate, expires)
                                    .getBytes(StandardCharsets.US_ASCII),
                                    token.substring(dot + 1).getBytes(StandardCharsets.US_ASCII))) return;
                } catch (NumberFormatException | java.time.DateTimeException ignored) {
                    // Malformed and stale preparations share the same refresh response.
                }
            }
        }
        throw new ConflictException("PREPARATION_STALE");
    }

    private String signature(UUID owner, UUID entitlement, Candidate candidate, long expires) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            String scope = "thi360.exam.prepare.v1:" + owner + ":" + entitlement + ":" + candidate.id()
                    + ":" + expires + ":" + (candidate.window() instanceof Window.Until deadline
                            ? deadline.exclusive().toString() : "unbounded");
            if (candidate.window() instanceof Window.Until until && until.evidence() != null) {
                var policy = until.evidence();
                scope += ":" + policy.scope() + ":" + policy.revision() + ":" + policy.decisionId();
            }
            mac.update(scope.getBytes(StandardCharsets.UTF_8));
            for (String option : candidate.options().stream().sorted().toList()) {
                mac.update((byte) 0);
                mac.update(option.getBytes(StandardCharsets.UTF_8));
            }
            return Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Cannot sign exam preparation", e);
        }
    }
}
