package vn.unicom.thi360.realtime.api;

import java.util.Objects;
import org.springframework.core.MethodParameter;
import org.springframework.lang.Nullable;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodReturnValueHandler;
import org.springframework.web.method.support.ModelAndViewContainer;
import vn.unicom.thi360.realtime.channel.ChannelRegistry;

public final class RealtimeSseReturnValueHandler implements HandlerMethodReturnValueHandler {

    private final HandlerMethodReturnValueHandler delegate;
    private final ChannelRegistry channelRegistry;

    public RealtimeSseReturnValueHandler(
            HandlerMethodReturnValueHandler delegate, ChannelRegistry channelRegistry) {
        this.delegate = Objects.requireNonNull(delegate, "delegate must not be null");
        this.channelRegistry = Objects.requireNonNull(channelRegistry, "channelRegistry must not be null");
    }

    @Override
    public boolean supportsReturnType(MethodParameter returnType) {
        return delegate.supportsReturnType(returnType);
    }

    @Override
    public void handleReturnValue(
            @Nullable Object returnValue,
            MethodParameter returnType,
            ModelAndViewContainer mavContainer,
            NativeWebRequest webRequest)
            throws Exception {
        delegate.handleReturnValue(returnValue, returnType, mavContainer, webRequest);
    }
}
