package vn.unicom.thi360.shared.push;

import java.util.Objects;
import java.util.UUID;

public record PushMessage(
        String token,
        String apnsEnvironment,
        UUID notificationId,
        String kind,
        String title,
        String body) {

    public PushMessage {
        Objects.requireNonNull(token, "token");
        Objects.requireNonNull(notificationId, "notificationId");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(title, "title");
        Objects.requireNonNull(body, "body");
    }

    @Override
    public String toString() {
        return "PushMessage[notificationId=" + notificationId
                + ", kind=" + kind
                + ", apnsEnvironment=" + apnsEnvironment + "]";
    }
}
