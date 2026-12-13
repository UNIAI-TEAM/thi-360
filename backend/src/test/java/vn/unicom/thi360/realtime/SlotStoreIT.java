package vn.unicom.thi360.realtime;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.realtime.bus.SlotStore;
import vn.unicom.thi360.shared.security.Realm;

class SlotStoreIT extends AbstractIntegrationTest {

    @Autowired
    private SlotStore slotStore;

    @Autowired
    private StringRedisTemplate redisTemplate;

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
        assertThat(slotStore.isMember(Realm.APP, accountId, "ch-1")).isFalse();
        assertThat(slotStore.isMember(Realm.APP, accountId, "ch-11")).isTrue();
    }

    @Test
    void deadNodeExpiredMemberPurgedOnNextAcquire() {
        UUID accountId = UUID.randomUUID();
        Instant expired = Instant.now().minusSeconds(10);
        Instant liveCloseAt = Instant.now().plusSeconds(1800);

        slotStore.acquire(Realm.APP, accountId, "dead-1", expired);
        slotStore.acquire(Realm.APP, accountId, "dead-2", expired);
        slotStore.acquire(Realm.APP, accountId, "dead-3", expired);

        for (int i = 1; i <= 10; i++) {
            List<String> evicted = slotStore.acquire(Realm.APP, accountId, "live-" + i, liveCloseAt);
            assertThat(evicted).isEmpty();
        }

        assertThat(slotStore.isMember(Realm.APP, accountId, "dead-1")).isFalse();
        for (int i = 1; i <= 10; i++) {
            assertThat(slotStore.isMember(Realm.APP, accountId, "live-" + i)).isTrue();
        }
    }

    @Test
    void repeatedReleaseIsIdempotentAndDoesNotRemoveOtherMembers() {
        UUID accountId = UUID.randomUUID();
        Instant closeAt = Instant.now().plusSeconds(1800);

        slotStore.acquire(Realm.APP, accountId, "ch-a", closeAt);
        slotStore.acquire(Realm.APP, accountId, "ch-b", closeAt);

        slotStore.release(Realm.APP, accountId, "ch-a");
        slotStore.release(Realm.APP, accountId, "ch-a");

        assertThat(slotStore.isMember(Realm.APP, accountId, "ch-a")).isFalse();
        assertThat(slotStore.isMember(Realm.APP, accountId, "ch-b")).isTrue();
    }

    @Test
    void expHashMatchesZsetMembersAndAllThreeKeysShareTtlAfterChurn() {
        UUID accountId = UUID.randomUUID();
        Instant liveCloseAt = Instant.now().plusSeconds(1800);
        Instant deadCloseAt = Instant.now().minusSeconds(5);

        slotStore.acquire(Realm.APP, accountId, "dead-x", deadCloseAt);
        for (int i = 1; i <= 12; i++) {
            slotStore.acquire(Realm.APP, accountId, "ch-" + i, liveCloseAt);
        }
        slotStore.release(Realm.APP, accountId, "ch-5");
        slotStore.release(Realm.APP, accountId, "ch-5");
        slotStore.acquire(Realm.APP, accountId, "ch-13", liveCloseAt);
        slotStore.acquire(Realm.APP, accountId, "ch-14", liveCloseAt);

        String slotsKey = SlotStore.slotsKey(Realm.APP, accountId);
        String expKey = SlotStore.expKey(Realm.APP, accountId);
        String seqKey = SlotStore.seqKey(Realm.APP, accountId);

        Set<String> zsetMembers = redisTemplate.opsForZSet().range(slotsKey, 0, -1);
        Set<Object> hashFields = redisTemplate.opsForHash().keys(expKey);
        assertThat(zsetMembers).hasSize(10);
        assertThat(hashFields).map(Object::toString).containsExactlyInAnyOrderElementsOf(zsetMembers);

        Long slotsTtl = redisTemplate.getExpire(slotsKey, TimeUnit.SECONDS);
        Long expTtl = redisTemplate.getExpire(expKey, TimeUnit.SECONDS);
        Long seqTtl = redisTemplate.getExpire(seqKey, TimeUnit.SECONDS);
        assertThat(slotsTtl).isGreaterThan(0L).isLessThanOrEqualTo(1860L);
        assertThat(expTtl).isGreaterThan(0L).isLessThanOrEqualTo(1860L);
        assertThat(seqTtl).isGreaterThan(0L).isLessThanOrEqualTo(1860L);
        assertThat(Math.abs(slotsTtl - expTtl)).isLessThanOrEqualTo(2L);
        assertThat(Math.abs(slotsTtl - seqTtl)).isLessThanOrEqualTo(2L);
    }
}
