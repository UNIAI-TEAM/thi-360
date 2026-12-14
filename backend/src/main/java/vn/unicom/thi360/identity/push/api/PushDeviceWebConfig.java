package vn.unicom.thi360.identity.push.api;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Objects;
import org.springframework.context.annotation.Configuration;
import org.springframework.lang.NonNull;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import vn.unicom.thi360.shared.security.CurrentUserProvider;
import vn.unicom.thi360.shared.web.AppMessages;

@Configuration
public class PushDeviceWebConfig implements WebMvcConfigurer {

    private final CurrentUserProvider currentUserProvider;
    private final AppMessages messages;

    public PushDeviceWebConfig(CurrentUserProvider currentUserProvider, AppMessages messages) {
        this.currentUserProvider = Objects.requireNonNull(currentUserProvider);
        this.messages = Objects.requireNonNull(messages);
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new HandlerInterceptor() {
                    @Override
                    public boolean preHandle(
                            @NonNull HttpServletRequest request,
                            @NonNull HttpServletResponse response,
                            @NonNull Object handler) {
                        MePushDeviceController.requireMobileStudent(currentUserProvider, messages);
                        return true;
                    }
                })
                .addPathPatterns("/api/v1/me/push-devices/**")
                .order(0);
    }
}
