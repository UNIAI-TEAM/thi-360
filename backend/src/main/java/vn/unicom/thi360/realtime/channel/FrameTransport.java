package vn.unicom.thi360.realtime.channel;

import java.io.IOException;

public interface FrameTransport {

    void send(String eventName, String jsonData) throws IOException;

    void complete();

    void completeWithError(Throwable ex);
}
