package vn.unicom.thi360.attempt.spi;

import java.util.UUID;

public interface EssayDraftSink {

    boolean recordAutoDecision(UUID itemId, DraftAutoDecision decision);

    void markGenerating(UUID itemId, String resultKey);

    void markFailed(UUID itemId, String resultKey, String failure);

    void publish(UUID itemId, String resultKey, DraftResult result, UUID outputId);
}
