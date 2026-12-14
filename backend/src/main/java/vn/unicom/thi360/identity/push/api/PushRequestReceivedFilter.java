package vn.unicom.thi360.identity.push.api;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.lang.NonNull;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class PushRequestReceivedFilter extends OncePerRequestFilter {

    public static final String RECEIVED_AT_ATTRIBUTE =
            PushRequestReceivedFilter.class.getName() + ".receivedAt";

    private static final String PREFIX = "/api/v1/me/push-devices/";

    private final Clock clock;

    public PushRequestReceivedFilter(Clock clock) {
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Override
    protected boolean shouldNotFilter(@NonNull HttpServletRequest request) {
        String path = extractPath(request);
        return !path.startsWith(PREFIX);
    }

    @Override
    protected void doFilterInternal(
            @NonNull HttpServletRequest request,
            @NonNull HttpServletResponse response,
            @NonNull FilterChain filterChain)
            throws ServletException, IOException {
        if (request.getAttribute(RECEIVED_AT_ATTRIBUTE) == null) {
            request.setAttribute(RECEIVED_AT_ATTRIBUTE, Instant.now(clock));
        }
        filterChain.doFilter(request, response);
    }

    private static String extractPath(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String ctx = request.getContextPath();
        if (ctx != null && !ctx.isEmpty() && uri.startsWith(ctx)) {
            return uri.substring(ctx.length());
        }
        return uri == null ? "" : uri;
    }
}
