package vn.unicom.thi360.support.evidence;

import jakarta.servlet.*;
import jakarta.servlet.http.*;

import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;

import vn.unicom.thi360.identity.spi.VerifiedChannelProvider;
import vn.unicom.thi360.shared.security.SecurityErrorWriter;

import java.util.Set;

@Configuration(proxyBeanMethods = false)
class EvidenceIngress {
    static final Set<String> TYPES = Set.of("image/jpeg", "image/png", "application/pdf");

    @Bean
    FilterRegistrationBean<Filter> supportUploadBoundary(
            VerifiedChannelProvider policy, SecurityErrorWriter errors) {
        Filter filter =
                (request, response, next) -> {
                    HttpServletRequest http = (HttpServletRequest) request;
                    var reply = (HttpServletResponse) response;
                    reply.setHeader("Cache-Control", "private, no-store");
                    if ("PUT".equals(http.getMethod())) {
                        if (!policy.permitsIntake()) {
                            errors.write(
                                    http, reply, HttpStatus.FORBIDDEN, "FORBIDDEN", "FORBIDDEN");
                            return;
                        }
                        if (http.getContentType() == null
                                || !TYPES.contains(http.getContentType())) {
                            errors.write(
                                    http,
                                    reply,
                                    HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                                    "FILE_FORMAT",
                                    "VALIDATION_FAILED");
                            return;
                        }
                    } else if (http.getContentType() != null) {
                        errors.write(
                                http,
                                reply,
                                HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                                "FILE_FORMAT",
                                "VALIDATION_FAILED");
                        return;
                    }
                    next.doFilter(request, response);
                };
        var registration = new FilterRegistrationBean<>(filter);
        registration.addUrlPatterns("/api/v1/me/support/uploads/*");
        return registration;
    }
}
