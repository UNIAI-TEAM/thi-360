package vn.unicom.thi360.identity.push.application;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import org.springframework.stereotype.Service;
import vn.unicom.thi360.identity.push.domain.PushDeviceInactiveReason;
import vn.unicom.thi360.identity.spi.Delivery;

@Service
public class PushDeviceService {

    public record RegisterCommand(
            UUID userId,
            String sessionId,
            UUID installationId,
            long sequence,
            Delivery.Platform platform,
            String token,
            String apnsEnvironment,
            String appVersion,
            String appLocale,
            Instant receivedAt
    ) {
        public RegisterCommand {
            Objects.requireNonNull(userId, "userId must not be null");
            Objects.requireNonNull(sessionId, "sessionId must not be null");
            Objects.requireNonNull(installationId, "installationId must not be null");
            Objects.requireNonNull(platform, "platform must not be null");
            Objects.requireNonNull(token, "token must not be null");
            Objects.requireNonNull(receivedAt, "receivedAt must not be null");
        }

        @Override
        public String toString() {
            return "RegisterCommand[userId=" + userId
                    + ", installationId=" + installationId
                    + ", sequence=" + sequence
                    + ", platform=" + platform
                    + ", token=[REDACTED]"
                    + ", apnsEnvironment=" + apnsEnvironment
                    + ", appVersion=" + appVersion
                    + ", appLocale=" + appLocale + "]";
        }
    }

    public int register(RegisterCommand command) {
        return 1;
    }

    public void unregister(UUID userId, UUID installationId, int registrationVersion, long sequence) {}

    public boolean rotateSession(UUID userId, String oldSid, String newSid, BooleanSupplier luaRotation) {
        return luaRotation.getAsBoolean();
    }

    public void invalidateBySession(UUID userId, String sessionId) {}

    public void invalidateAllForUser(UUID userId, PushDeviceInactiveReason reason) {}
}
