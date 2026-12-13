package vn.unicom.thi360.realtime.channel;

import java.io.IOException;
import java.util.Objects;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

public class SseFrameTransport implements FrameTransport {

    private final SseEmitter emitter;

    public SseFrameTransport(SseEmitter emitter) {
        this.emitter = Objects.requireNonNull(emitter, "emitter must not be null");
    }

    @Override
    public void send(String eventName, String jsonData) throws IOException {
        emitter.send(SseEmitter.event().name(eventName).data(jsonData, MediaType.TEXT_PLAIN));
    }

    @Override
    public void complete() {
        try {
            emitter.complete();
        } catch (RuntimeException ignored) {
        }
    }

    @Override
    public void completeWithError(Throwable ex) {
        try {
            emitter.completeWithError(ex);
        } catch (RuntimeException ignored) {
        }
    }

    @Component
    public static class DefaultFactory implements FrameTransportFactory {
        @Override
        public FrameTransport create(Channel channel, SseEmitter emitter) {
            return new SseFrameTransport(emitter);
        }
    }
}
