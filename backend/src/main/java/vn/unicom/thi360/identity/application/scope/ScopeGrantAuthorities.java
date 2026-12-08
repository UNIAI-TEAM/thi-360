package vn.unicom.thi360.identity.application.scope;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.boot.context.properties.ConfigurationProperties;
import vn.unicom.thi360.identity.spi.OperationsAccess.MetricGroup;
import vn.unicom.thi360.shared.security.Realm;

@ConfigurationProperties("thi360.identity.operations")
public record ScopeGrantAuthorities(List<Authority> scopeAdministrators) {
    public ScopeGrantAuthorities {
        scopeAdministrators = scopeAdministrators == null ? List.of() : List.copyOf(scopeAdministrators);
    }

    public record Authority(Realm realm, UUID principalId, Set<UUID> queues, Set<MetricGroup> metrics) {
        public Authority {
            Objects.requireNonNull(realm);
            Objects.requireNonNull(principalId);
            queues = queues == null ? Set.of() : Set.copyOf(queues);
            metrics = metrics == null ? Set.of() : Set.copyOf(metrics);
        }
    }
}
