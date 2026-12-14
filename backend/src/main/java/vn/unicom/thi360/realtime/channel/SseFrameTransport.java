package vn.unicom.thi360.realtime.channel;

import java.io.IOException;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.http.MediaType;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

public class SseFrameTransport implements FrameTransport {

    public static final int MAX_EARLY_FRAMES = 8;

    private final SseEmitter emitter;
    private final Object stateLock = new Object();
    private boolean sending;
    private boolean closeRequested;
    private boolean emitterCompleted;
    private Throwable closeError;

    public SseFrameTransport(SseEmitter emitter) {
        this.emitter = Objects.requireNonNull(emitter, "emitter must not be null");
    }

    @Override
    public void send(String eventName, String jsonData) throws IOException {
        synchronized (stateLock) {
            if (closeRequested) {
                throw new IOException("SSE transport already closed");
            }
            sending = true;
        }
        try {
            emitter.send(SseEmitter.event().name(eventName).data(jsonData, MediaType.TEXT_PLAIN));
        } finally {
            boolean completeNow = false;
            Throwable pendingError = null;
            synchronized (stateLock) {
                sending = false;
                if (closeRequested && !emitterCompleted) {
                    emitterCompleted = true;
                    completeNow = true;
                    pendingError = closeError;
                }
            }
            if (completeNow) {
                completeEmitterNow(pendingError);
            }
        }
    }

    @Override
    public void complete() {
        requestClose(null);
    }

    @Override
    public void completeWithError(Throwable ex) {
        requestClose(ex);
    }

    @Override
    public void abort(Throwable ex) {
        requestClose(ex);
    }

    private void requestClose(Throwable error) {
        boolean completeNow = false;
        Throwable effectiveError;
        synchronized (stateLock) {
            if (!closeRequested) {
                closeRequested = true;
                closeError = error;
            } else if (closeError == null && error != null) {
                closeError = error;
            }
            effectiveError = closeError;
            // SseEmitter.complete/completeWithError acquire writeLock, which is held for the duration
            // of send(). Defer emitter completion to send()'s finally block while sending is active.
            if (!sending && !emitterCompleted) {
                emitterCompleted = true;
                completeNow = true;
            }
        }
        if (completeNow) {
            completeEmitterNow(effectiveError);
        }
    }

    private void completeEmitterNow(Throwable error) {
        try {
            if (error != null) {
                emitter.completeWithError(error);
            } else {
                emitter.complete();
            }
        } catch (RuntimeException ignored) {
        }
    }

    public static class BoundedSseEmitter extends SseEmitter {
        private volatile boolean responseExtended;
        private final AtomicInteger earlyFrames = new AtomicInteger();

        public BoundedSseEmitter() {
            super(0L);
        }

        @Override
        protected void extendResponse(ServerHttpResponse outputMessage) {
            super.extendResponse(outputMessage);
            this.responseExtended = true;
        }

        @Override
        public void send(SseEventBuilder builder) throws IOException {
            // Bound frames buffered in ResponseBodyEmitter.earlySendAttempts before Spring MVC attaches a handler.
            if (!responseExtended && earlyFrames.incrementAndGet() > MAX_EARLY_FRAMES) {
                throw new IOException("Early SSE buffer limit exceeded before response handler attachment");
            }
            super.send(builder);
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
