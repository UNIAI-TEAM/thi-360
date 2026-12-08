package vn.unicom.thi360.identity.application.delegation;

import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;
import vn.unicom.thi360.identity.spi.OperationsDelegationReader.Principal;

@ConfigurationProperties("thi360.identity.operations.delegation")
public record DelegationAuthorities(Set<Principal> grantors) {
    public DelegationAuthorities {
        grantors = grantors == null ? Set.of() : Set.copyOf(grantors);
    }
}
