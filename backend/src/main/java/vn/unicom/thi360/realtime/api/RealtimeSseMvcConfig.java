package vn.unicom.thi360.realtime.api;

import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.method.support.HandlerMethodReturnValueHandler;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerAdapter;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitterReturnValueHandler;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityReturnValueHandler;
import vn.unicom.thi360.realtime.channel.ChannelRegistry;

@Configuration(proxyBeanMethods = false)
public class RealtimeSseMvcConfig {

    @Bean
    SmartInitializingSingleton realtimeSseReturnValueHandlerRegistrar(
            ObjectProvider<RequestMappingHandlerAdapter> handlerAdapters, ChannelRegistry channelRegistry) {
        return () -> handlerAdapters.forEach(adapter -> install(adapter, channelRegistry));
    }

    public static void install(RequestMappingHandlerAdapter adapter, ChannelRegistry channelRegistry) {
        List<HandlerMethodReturnValueHandler> existing = adapter.getReturnValueHandlers();
        if (existing == null || existing.isEmpty()) {
            return;
        }
        boolean changed = false;
        List<HandlerMethodReturnValueHandler> wrapped = new ArrayList<>(existing.size());
        for (HandlerMethodReturnValueHandler handler : existing) {
            if (handler instanceof RealtimeSseReturnValueHandler) {
                wrapped.add(handler);
            } else if (handler instanceof ResponseBodyEmitterReturnValueHandler
                    || handler instanceof ResponseEntityReturnValueHandler) {
                wrapped.add(new RealtimeSseReturnValueHandler(handler, channelRegistry));
                changed = true;
            } else {
                wrapped.add(handler);
            }
        }
        if (changed) {
            adapter.setReturnValueHandlers(wrapped);
        }
    }
}
