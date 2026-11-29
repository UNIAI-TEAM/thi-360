package vn.unicom.thi360.attempt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.RedisCallback;
import vn.unicom.thi360.attempt.domain.Attempt;
import vn.unicom.thi360.attempt.domain.AttemptPart;
import vn.unicom.thi360.attempt.domain.PartState;
import vn.unicom.thi360.commerce.entitlement.application.GrantOrderResult;
import vn.unicom.thi360.questionbank.domain.QuestionAssetKind;

/** Per-part asset-set cache behind attempt asset authorization (spec R-6, AC-35 to AC-40). */
class AttemptAssetAuthzCacheIT extends AbstractAttemptAssetCacheIT {

    @Test
    void laterRequestsForThePartReadNeitherItemsNorSnapshots() throws Exception {
        UUID userId = createStudent("authz-cache-hit");
        Attempt attempt = startSinglePart(userId, "authz-cache-hit");
        AttemptPart p0 = firstPart(attempt);
        UUID first = storeImage("first");
        UUID second = storeImage("second");
        UUID foreign = storeImage("foreign");
        pointItemAt(rootItemIds(p0.getId()).getFirst(), imageQuestion(first, second), true);

        assertThat(status(userId, attempt.getId(), first)).isEqualTo(200);
        assertThat(redis.hasKey(setKey(attempt.getId(), p0.getId()))).isTrue();

        clearInvocations(itemRepositorySpy, questionSourcePort);
        long connectionsBefore = redisConnectionsReceived();
        for (int i = 0; i < 10; i++) {
            assertThat(status(userId, attempt.getId(), second)).isEqualTo(200);
            assertThat(status(userId, attempt.getId(), foreign)).isEqualTo(404);
        }
        verifyNoInteractions(itemRepositorySpy, questionSourcePort);
        assertThat(redisConnectionsReceived()).as("cache reads reuse the shared Redis connection").isEqualTo(connectionsBefore);
    }

    private long redisConnectionsReceived() {
        Properties stats = redis.execute((RedisCallback<Properties>) connection -> connection.serverCommands().info("stats"));
        return Long.parseLong(stats.getProperty("total_connections_received"));
    }

    @Test
    void strangerIsRefusedOnTheCachedPath() throws Exception {
        UUID owner = createStudent("authz-cache-owner");
        UUID stranger = createStudent("authz-cache-stranger");
        Attempt attempt = startSinglePart(owner, "authz-cache-owner");
        UUID image = storeImage("owned");
        pointItemAt(rootItemIds(firstPart(attempt).getId()).getFirst(), imageQuestion(image), true);

        assertThat(status(owner, attempt.getId(), image)).isEqualTo(200);
        assertThat(status(stranger, attempt.getId(), image)).isEqualTo(404);
    }

    @Test
    void audioWithoutAPlayIsRefusedBeforeAnyStorageReadOnBothPaths() throws Exception {
        UUID userId = createStudent("authz-audio");
        Attempt attempt = startSinglePart(userId, "authz-audio");
        AttemptPart p0 = firstPart(attempt);
        UUID image = storeImage("with-audio");
        UUID embedded = storeAsset(QuestionAssetKind.ATTACHMENT, "embedded.mp3", "audio/mpeg", "ID3-EMBEDDED".getBytes());
        UUID attached = storeAsset(QuestionAssetKind.ATTACHMENT, "attached.mp3", "audio/mpeg", "ID3-ATTACHED".getBytes());
        UUID question = imageQuestion(image);
        jdbc.update(
                "UPDATE questionbank.question_version SET snapshot = jsonb_set(jsonb_set(snapshot, '{content}', to_jsonb(?::text)),"
                        + " '{attachmentIds}', jsonb_build_array(?::text)) WHERE question_id = ?",
                "<p>Nghe <audio controls data-asset-id=\"" + embedded + "\"></audio> <img data-asset-id=\"" + image + "\"></p>",
                attached.toString(),
                question);
        pointItemAt(rootItemIds(p0.getId()).getFirst(), question, true);

        clearInvocations(objectStorage);
        assertThat(status(userId, attempt.getId(), embedded)).isEqualTo(404);
        assertNoStorageRead();
        assertThat(redis.hasKey(setKey(attempt.getId(), p0.getId()))).isTrue();

        clearInvocations(itemRepositorySpy, questionSourcePort);
        assertThat(status(userId, attempt.getId(), attached)).isEqualTo(404);
        assertThat(status(userId, attempt.getId(), embedded)).isEqualTo(404);
        verifyNoInteractions(itemRepositorySpy, questionSourcePort);
        assertNoStorageRead();

        assertThat(status(userId, attempt.getId(), image)).isEqualTo(200);
    }

    @Test
    void onlyVisiblePartsContributeAndAnOpenedPartIsAllowedAtOnce() throws Exception {
        UUID userId = createStudent("authz-parts");
        Attempt attempt = startPerPart(userId, "authz-parts");
        List<AttemptPart> parts = attemptPartRepository.findByAttemptIdOrderByOrdAsc(attempt.getId());
        AttemptPart p0 = parts.get(0);
        AttemptPart p1 = parts.get(1);
        UUID inP0 = storeImage("in-p0");
        UUID inP1 = storeImage("in-p1");
        pointItemAt(rootItemIds(p0.getId()).getFirst(), imageQuestion(inP0), true);
        pointItemAt(rootItemIds(p1.getId()).getFirst(), imageQuestion(inP1), true);

        assertThat(status(userId, attempt.getId(), inP0)).isEqualTo(200);
        assertThat(status(userId, attempt.getId(), inP1)).isEqualTo(404);
        assertThat(redis.hasKey(setKey(attempt.getId(), p0.getId()))).isTrue();
        assertThat(redis.hasKey(setKey(attempt.getId(), p1.getId()))).isFalse();

        String p1Key = setKey(attempt.getId(), p1.getId());
        redis.opsForSet().add(p1Key, "#", inP1.toString());
        assertThat(status(userId, attempt.getId(), inP1)).as("a PENDING part's set never allows").isEqualTo(404);
        redis.delete(p1Key);

        UUID sid = claimSession(userId, attempt.getId());
        assertThat(performFinishPart(userId, attempt.getId(), p0.getId(), sid, null).getResponse().getStatus())
                .isEqualTo(200);
        assertThat(status(userId, attempt.getId(), inP1)).isEqualTo(200);
        assertThat(status(userId, attempt.getId(), inP0)).isEqualTo(200);
        assertThat(redis.opsForSet().members(p1Key)).contains("#", inP1.toString()).doesNotContain(inP0.toString());
    }

    @Test
    void requestsRacingAPartOpeningOnlyEverCacheTheRightSet() throws Exception {
        UUID userId = createStudent("authz-race");
        Attempt attempt = startPerPart(userId, "authz-race");
        List<AttemptPart> parts = attemptPartRepository.findByAttemptIdOrderByOrdAsc(attempt.getId());
        AttemptPart p0 = parts.get(0);
        AttemptPart p1 = parts.get(1);
        UUID inBoth = storeImage("race-both");
        UUID inP1 = storeImage("race-p1");
        UUID outOfScope = storeImage("race-out");
        List<UUID> p1Items = rootItemIds(p1.getId());
        pointItemAt(rootItemIds(p0.getId()).getFirst(), imageQuestion(inBoth), true);
        pointItemAt(p1Items.get(0), imageQuestion(inBoth, inP1), true);
        pointItemAt(p1Items.get(1), imageQuestion(outOfScope), false);
        UUID sid = claimSession(userId, attempt.getId());

        List<Integer> statuses = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(3);
        try {
            List<Future<?>> readers = new ArrayList<>();
            for (int t = 0; t < 2; t++) {
                readers.add(
                        pool.submit(
                                () -> {
                                    go.await();
                                    for (int i = 0; i < 15; i++) {
                                        statuses.add(status(userId, attempt.getId(), inP1));
                                        assertThat(status(userId, attempt.getId(), inBoth)).isEqualTo(200);
                                    }
                                    return null;
                                }));
            }
            Future<Integer> finish =
                    pool.submit(
                            () -> {
                                go.await();
                                return performFinishPart(userId, attempt.getId(), p0.getId(), sid, null)
                                        .getResponse()
                                        .getStatus();
                            });
            go.countDown();
            assertThat(finish.get(60, TimeUnit.SECONDS)).isEqualTo(200);
            for (Future<?> reader : readers) {
                reader.get(60, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(statuses).allMatch(code -> code == 200 || code == 404);
        assertThat(attemptPartRepository.findById(p1.getId()).orElseThrow().getState()).isEqualTo(PartState.OPEN);
        assertThat(status(userId, attempt.getId(), inP1)).isEqualTo(200);
        assertThat(status(userId, attempt.getId(), inBoth)).isEqualTo(200);
        assertThat(status(userId, attempt.getId(), outOfScope)).isEqualTo(404);
        assertThat(redis.opsForSet().members(setKey(attempt.getId(), p1.getId())))
                .contains("#", inBoth.toString(), inP1.toString())
                .doesNotContain(outOfScope.toString());
        assertThat(redis.opsForSet().members(setKey(attempt.getId(), p0.getId())))
                .contains("#", inBoth.toString())
                .doesNotContain(inP1.toString());
    }

    @Test
    void failingCorruptOrSlowCacheFallsBackToTheDatabaseAndNeverAllowsBlindly() throws Exception {
        UUID userId = createStudent("authz-faults");
        Attempt attempt = startSinglePart(userId, "authz-faults");
        AttemptPart p0 = firstPart(attempt);
        List<UUID> items = rootItemIds(p0.getId());
        UUID visible = storeImage("visible");
        UUID hidden = storeImage("hidden");
        pointItemAt(items.get(0), imageQuestion(visible), true);
        pointItemAt(items.get(1), imageQuestion(hidden), false);
        String key = setKey(attempt.getId(), p0.getId());

        assetSetStore.readMode(FaultyAssetSetStore.Mode.THROW);
        assertAllowsOnlyVisible(userId, attempt, visible, hidden);

        assetSetStore.readMode(FaultyAssetSetStore.Mode.HANG);
        long started = System.nanoTime();
        assertAllowsOnlyVisible(userId, attempt, visible, hidden);
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(5));

        assetSetStore.readGarbage(Map.of(p0.getId(), Set.of("#", hidden.toString(), "not-a-uuid")));
        assertAllowsOnlyVisible(userId, attempt, visible, hidden);
        assetSetStore.readGarbage(Map.of(p0.getId(), Set.of(hidden.toString(), visible.toString())));
        assertAllowsOnlyVisible(userId, attempt, visible, hidden);
        assetSetStore.reset();
        assertThat(redis.hasKey(key)).as("failed reads never write").isFalse();

        assetSetStore.writeMode(FaultyAssetSetStore.Mode.THROW);
        assertAllowsOnlyVisible(userId, attempt, visible, hidden);
        assetSetStore.writeMode(FaultyAssetSetStore.Mode.HANG);
        started = System.nanoTime();
        assertAllowsOnlyVisible(userId, attempt, visible, hidden);
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(5));
        assetSetStore.reset();
        assertThat(redis.hasKey(key)).isFalse();

        redis.opsForValue().set(key, "corrupt");
        assertAllowsOnlyVisible(userId, attempt, visible, hidden);
        redis.delete(key);

        redis.opsForSet().add(key, "#", "not-a-uuid", hidden.toString());
        assertAllowsOnlyVisible(userId, attempt, visible, hidden);
        redis.delete(key);

        assertAllowsOnlyVisible(userId, attempt, visible, hidden);
        assertThat(redis.opsForSet().members(key)).contains("#", visible.toString()).doesNotContain(hidden.toString());
    }

    @Test
    void setLivesUntilAnHourAfterTheAttemptDeadline() throws Exception {
        UUID userId = createStudent("authz-ttl");
        GrantOrderResult.Line line = grant(userId, "DS-BCA-FULL-MINI", 2, List.of());
        Attempt attempt =
                startAndAwaitOpen(
                        userId,
                        "authz-ttl",
                        line.entitlementId(),
                        new vn.unicom.thi360.attempt.api.StartAttemptRequest.PreChoiceInput("CA2", null));
        AttemptPart p0 = firstPart(attempt);
        UUID image = storeImage("ttl");
        pointItemAt(rootItemIds(p0.getId()).getFirst(), imageQuestion(image), true);
        Instant deadline = attemptRepository.findById(attempt.getId()).orElseThrow().getDeadlineAt();
        assertThat(deadline).isNotNull();

        assertThat(status(userId, attempt.getId(), image)).isEqualTo(200);
        long expected = Duration.between(mutableClock.instant(), deadline.plus(Duration.ofHours(1))).toMillis();
        assertThat(redis.getExpire(setKey(attempt.getId(), p0.getId()), TimeUnit.MILLISECONDS))
                .isBetween(expected - 10_000, expected);

        UUID otherUser = createStudent("authz-ttl-open");
        Attempt open = startSinglePart(otherUser, "authz-ttl-open");
        assertThat(attemptRepository.findById(open.getId()).orElseThrow().getDeadlineAt()).isNull();
        AttemptPart openP0 = firstPart(open);
        pointItemAt(rootItemIds(openP0.getId()).getFirst(), imageQuestion(image), true);

        assertThat(status(otherUser, open.getId(), image)).isEqualTo(200);
        long day = Duration.ofHours(24).toMillis();
        assertThat(redis.getExpire(setKey(open.getId(), openP0.getId()), TimeUnit.MILLISECONDS))
                .isBetween(day - 10_000, day);
    }

    private void assertAllowsOnlyVisible(UUID userId, Attempt attempt, UUID visible, UUID hidden) throws Exception {
        assertThat(status(userId, attempt.getId(), visible)).isEqualTo(200);
        assertThat(status(userId, attempt.getId(), hidden)).isEqualTo(404);
    }

    private void assertNoStorageRead() {
        verify(objectStorage, never()).open(any());
        verify(objectStorage, never()).openRange(any(), anyLong(), anyLong());
        verify(objectStorage, never()).get(any());
    }

    private Attempt startSinglePart(UUID userId, String key) throws Exception {
        GrantOrderResult.Line line = grant(userId, "DS-HSA-PART-MATH-MINI", 2, List.of());
        return startAndAwaitOpen(userId, key, line.entitlementId(), null);
    }

    private Attempt startPerPart(UUID userId, String key) throws Exception {
        GrantOrderResult.Line line = grant(userId, "DS-HSA-FULL-MINI", 2, List.of());
        return startAndAwaitOpen(userId, key, line.entitlementId(), null);
    }

    private AttemptPart firstPart(Attempt attempt) {
        return attemptPartRepository.findByAttemptIdOrderByOrdAsc(attempt.getId()).getFirst();
    }
}
