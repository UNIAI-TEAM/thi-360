package vn.unicom.thi360.identity.spi;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Enumeration;
import java.util.Locale;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vn.unicom.thi360.shared.config.OpsChannelPolicy;
import vn.unicom.thi360.shared.config.VerifiedIntakeChannel;
import vn.unicom.thi360.shared.security.CurrentUserAuthenticationToken;

@Component
public final class VerifiedChannelProvider {
    public static final String PLATFORM_HEADER = "Thi360-Platform";

    private final OpsChannelPolicy policy;

    public VerifiedChannelProvider(OpsChannelPolicy policy) {
        this.policy = policy;
    }

    public boolean permitsIntake() {
        return policy.permits(currentChannel());
    }

    public VerifiedIntakeChannel currentChannel() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs)
                || !(auth instanceof CurrentUserAuthenticationToken current)
                || !current.isAuthenticated()
                || auth != attrs.getRequest().getAttribute(CurrentUserAuthenticationToken.class.getName())) {
            return VerifiedIntakeChannel.UNKNOWN;
        }
        return switch (current.getChannel()) {
            case WEB -> VerifiedIntakeChannel.WEB;
            case MOBILE -> resolveMobilePlatform(attrs.getRequest());
        };
    }

    private static VerifiedIntakeChannel resolveMobilePlatform(HttpServletRequest request) {
        Enumeration<String> headers = request.getHeaders(PLATFORM_HEADER);
        if (headers == null || !headers.hasMoreElements()) {
            return VerifiedIntakeChannel.UNKNOWN;
        }
        String value = headers.nextElement();
        if (headers.hasMoreElements() || value == null) {
            return VerifiedIntakeChannel.UNKNOWN;
        }
        return switch (value.trim().toUpperCase(Locale.ROOT)) {
            case "ANDROID" -> VerifiedIntakeChannel.ANDROID;
            case "IOS" -> VerifiedIntakeChannel.IOS;
            default -> VerifiedIntakeChannel.UNKNOWN;
        };
    }
}
