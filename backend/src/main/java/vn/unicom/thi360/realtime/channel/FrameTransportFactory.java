package vn.unicom.thi360.realtime.channel;

import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

public interface FrameTransportFactory {

    default SseEmitter createEmitter() {
        return new SseEmitter(0L);
    }

    FrameTransport create(Channel channel, SseEmitter emitter);
}
