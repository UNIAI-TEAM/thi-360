package vn.unicom.thi360.identity.spi;

import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vn.unicom.thi360.shared.config.VerifiedIntakeChannel;
import vn.unicom.thi360.shared.security.LoginChannel;

public record ClientPresentation(VerifiedIntakeChannel channel, UUID owner, String sid, String bindingId) {
    public static final String ATTRIBUTE = ClientPresentation.class.getName();

    public static ClientPresentation from(HttpServletRequest request) {
        return request.getAttribute(ATTRIBUTE) instanceof ClientPresentation verified ? verified : null;
    }

    public static String currentBinding(UUID owner, String sid, LoginChannel transport) {
        if (!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs)) return "";
        var proof = from(attrs.getRequest());
        return proof != null && proof.matches(owner, sid, transport) ? proof.bindingId() : "";
    }

    public boolean matches(UUID userId, String sessionId, LoginChannel loginChannel) {
        return owner.equals(userId) && sid.equals(sessionId) && switch (channel) {
            case WEB -> loginChannel == LoginChannel.WEB;
            case ANDROID, IOS -> loginChannel == LoginChannel.MOBILE;
            case UNKNOWN -> false;
        };
    }
}
