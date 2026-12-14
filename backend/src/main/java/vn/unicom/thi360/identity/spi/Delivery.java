package vn.unicom.thi360.identity.spi;

import java.util.Objects;

public sealed interface Delivery permits Delivery.Deliverable, Delivery.Undeliverable {

    enum Platform {
        IOS,
        ANDROID
    }

    enum UndeliverableReason {
        REGISTRATION_CHANGED,
        REGISTRATION_INACTIVE,
        SESSION_ENDED,
        ACCOUNT_INACTIVE
    }

    record Deliverable(
            String token,
            Platform platform,
            String apnsEnvironment,
            String locale
    ) implements Delivery {

        public Deliverable {
            Objects.requireNonNull(token, "token must not be null");
            Objects.requireNonNull(platform, "platform must not be null");
            if (platform == Platform.IOS && (apnsEnvironment == null || apnsEnvironment.isBlank())) {
                throw new IllegalArgumentException("apnsEnvironment is required for IOS");
            }
            if (platform == Platform.ANDROID && apnsEnvironment != null) {
                throw new IllegalArgumentException("apnsEnvironment must be null for ANDROID");
            }
            locale = (locale == null || locale.isBlank()) ? "vi" : locale;
        }

        @Override
        public String toString() {
            return "Deliverable[token=[REDACTED], platform=" + platform
                    + ", apnsEnvironment=" + apnsEnvironment
                    + ", locale=" + locale + "]";
        }
    }

    record Undeliverable(UndeliverableReason reason) implements Delivery {

        public Undeliverable {
            Objects.requireNonNull(reason, "reason must not be null");
        }
    }
}
