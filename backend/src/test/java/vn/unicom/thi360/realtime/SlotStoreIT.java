package vn.unicom.thi360.realtime;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.realtime.bus.SlotStore;
import vn.unicom.thi360.shared.security.Realm;

class SlotStoreIT extends AbstractIntegrationTest {

    @Autowired
    private SlotStore slotStore;

    @Test
    void eleventhAcquireReturnsOldest() {
        UUID accountId = UUID.randomUUID();
        Instant closeAt = Instant.now().plusSeconds(1800);

        for (int i = 1; i <= 10; i++) {
            List<String> evicted = slotStore.acquire(Realm.APP, accountId, "ch-" + i, closeAt);
            assertThat(evicted).isEmpty();
        }

        List<String> evicted = slotStore.acquire(Realm.APP, accountId, "ch-11", closeAt);
        assertThat(evicted).containsExactly("ch-1");
    }
}
