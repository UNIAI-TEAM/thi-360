package vn.unicom.thi360.shared.security;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import vn.unicom.thi360.shared.config.VerifiedIntakeChannel;

public class CurrentUserAuthenticationToken extends AbstractAuthenticationToken {

    private final CurrentUser principal;
    private final String sessionId;
    private final LoginChannel channel;
    private final VerifiedIntakeChannel verifiedChannel;

    public CurrentUserAuthenticationToken(CurrentUser principal, String sessionId) {
        this(principal, sessionId, LoginChannel.WEB);
    }

    public CurrentUserAuthenticationToken(CurrentUser principal, String sessionId, LoginChannel channel) {
        this(principal, sessionId, channel, VerifiedIntakeChannel.UNKNOWN);
    }

    CurrentUserAuthenticationToken(CurrentUser principal, String sessionId, LoginChannel channel,
            VerifiedIntakeChannel verifiedChannel) {
        super(buildAuthorities(principal));
        this.verifiedChannel = Objects.requireNonNull(verifiedChannel);
        this.principal = Objects.requireNonNull(principal, "principal must not be null");
        this.sessionId = sessionId;
        this.channel = Objects.requireNonNull(channel, "channel must not be null");
        setAuthenticated(true);
    }

    private static List<GrantedAuthority> buildAuthorities(CurrentUser user) {
        List<GrantedAuthority> authorities = new ArrayList<>();
        authorities.add(new SimpleGrantedAuthority("ACCESS_" + user.access().name()));
        authorities.add(new SimpleGrantedAuthority("REALM_" + user.realm().name()));
        for (String code : user.permissions().codes()) {
            authorities.add(new SimpleGrantedAuthority("PERM_" + code));
        }
        return authorities;
    }

    @Override
    public Object getCredentials() {
        return "";
    }

    @Override
    public CurrentUser getPrincipal() {
        return principal;
    }

    public String getSessionId() {
        return sessionId;
    }

    public VerifiedIntakeChannel getVerifiedChannel() {
        return verifiedChannel;
    }

    public LoginChannel getChannel() {
        return channel;
    }
}
