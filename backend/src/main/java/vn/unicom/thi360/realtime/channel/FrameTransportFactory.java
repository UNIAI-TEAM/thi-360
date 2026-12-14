package vn.unicom.thi360.realtime.channel;

import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

public interface FrameTransportFactory {

    default SseEmitter createEmitter() {
        return new SseFrameTransport.BoundedSseEmitter();
    }

    FrameTransport create(Channel channel, SseEmitter emitter);
}
