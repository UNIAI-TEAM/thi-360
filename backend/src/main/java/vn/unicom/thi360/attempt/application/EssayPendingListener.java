package vn.unicom.thi360.attempt.application;

import java.time.Instant;
import java.util.List;
import vn.unicom.thi360.attempt.domain.Attempt;
import vn.unicom.thi360.attempt.domain.AttemptItem;

public interface EssayPendingListener {

    void onPending(Attempt attempt, List<AttemptItem> pendingItems, Instant now);
}
