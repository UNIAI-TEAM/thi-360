package vn.unicom.thi360.realtime.spi;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.lang.Nullable;
import vn.unicom.thi360.shared.security.Realm;

public sealed interface Audience permits Audience.Owner, Audience.Staff {

    @Nullable
    ResourceRef resource();

    record Owner(UUID accountId, Realm realm, @Nullable ResourceRef resource) implements Audience {
        public Owner {
            Objects.requireNonNull(accountId, "accountId must not be null");
            Objects.requireNonNull(realm, "realm must not be null");
        }
    }

    record Staff(Set<String> anyOfPermissionCodes, @Nullable ResourceRef resource) implements Audience {
        public Staff {
            Objects.requireNonNull(anyOfPermissionCodes, "anyOfPermissionCodes must not be null");
            anyOfPermissionCodes = Set.copyOf(anyOfPermissionCodes);
            if (anyOfPermissionCodes.isEmpty()) {
                throw new IllegalArgumentException("anyOfPermissionCodes must not be empty");
            }
        }
    }
}
