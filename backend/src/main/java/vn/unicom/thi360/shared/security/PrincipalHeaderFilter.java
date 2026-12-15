package vn.unicom.thi360.shared.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Objects;
import org.springframework.http.HttpMethod;
import org.springframework.lang.NonNull;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

public class PrincipalHeaderFilter extends OncePerRequestFilter {

    private static final String APPEARANCE_PATH = "/api/v1/appearance";
    private static final String STOREFRONT_PREFIX = "/api/v1/public/storefront";

    private final byte[] keyBytes;

    public PrincipalHeaderFilter(PrincipalKeyProperties principalKeyProperties) {
        this.keyBytes = Objects.requireNonNull(principalKeyProperties, "principalKeyProperties must not be null")
                .keyBytes();
    }

    @Override
    protected boolean shouldNotFilter(@NonNull HttpServletRequest request) {
        return isPublicCacheableRead(request);
    }

    @Override
    protected void doFilterInternal(
            @NonNull HttpServletRequest request,
            @NonNull HttpServletResponse response,
            @NonNull FilterChain filterChain)
            throws ServletException, IOException {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication instanceof CurrentUserAuthenticationToken currentAuth
                && currentAuth.isAuthenticated()) {
            CurrentUser user = currentAuth.getPrincipal();
            // Set header before downstream filters/controllers so SSE streams and 4xx responses include it prior to flush.
            response.setHeader(
                    PrincipalTag.HEADER_NAME,
                    PrincipalTag.of(user.realm(), user.id(), keyBytes).value());
        }
        filterChain.doFilter(request, response);
    }

    private static boolean isPublicCacheableRead(HttpServletRequest request) {
        String method = request.getMethod();
        if (!HttpMethod.GET.matches(method) && !HttpMethod.HEAD.matches(method)) {
            return false;
        }
        String path = normalizePath(request);
        return APPEARANCE_PATH.equals(path)
                || STOREFRONT_PREFIX.equals(path)
                || path.startsWith(STOREFRONT_PREFIX + "/");
    }

    private static String normalizePath(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String contextPath = request.getContextPath();
        String path = (contextPath != null && !contextPath.isEmpty() && uri.startsWith(contextPath))
                ? uri.substring(contextPath.length())
                : uri;
        while (path.length() > 1 && path.endsWith("/")) {
            path = path.substring(0, path.length() - 1);
        }
        return path;
    }
}
