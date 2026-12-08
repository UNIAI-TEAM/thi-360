package vn.unicom.thi360.identity.spi;

import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vn.unicom.thi360.shared.config.OpsChannelPolicy;
import vn.unicom.thi360.shared.config.VerifiedIntakeChannel;
import vn.unicom.thi360.shared.security.CurrentUserAuthenticationToken;

@Component
public final class VerifiedChannelProvider {
    private final OpsChannelPolicy policy;

    public VerifiedChannelProvider(OpsChannelPolicy policy) {
        this.policy = policy;
    }

    public boolean permitsIntake() {
        return policy.permits(currentChannel());
    }

    public VerifiedIntakeChannel currentChannel() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        return RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes request
                && auth instanceof CurrentUserAuthenticationToken current && current.isAuthenticated()
                && auth == request.getRequest().getAttribute(CurrentUserAuthenticationToken.class.getName())
                ? current.getVerifiedChannel() : VerifiedIntakeChannel.UNKNOWN;
    }
}
