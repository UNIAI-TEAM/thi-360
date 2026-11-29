package vn.unicom.thi360.attempt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.io.IOException;
import java.io.InputStream;
import java.net.SocketException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MvcResult;
import vn.unicom.thi360.attempt.api.StartAttemptRequest.PreChoiceInput;
import vn.unicom.thi360.attempt.api.SubmitAttemptRequest;
import vn.unicom.thi360.attempt.domain.Attempt;
import vn.unicom.thi360.attempt.domain.AttemptAudioPlay;
import vn.unicom.thi360.attempt.domain.AttemptPart;
import vn.unicom.thi360.attempt.domain.PartState;
import vn.unicom.thi360.attempt.infrastructure.AttemptAudioPlayRepository;
import vn.unicom.thi360.commerce.entitlement.application.GrantOrderResult;
import vn.unicom.thi360.questionbank.domain.QuestionAssetKind;
import vn.unicom.thi360.shared.api.ExternalServiceException;
import vn.unicom.thi360.shared.storage.StoragePoolExhaustedException;
import vn.unicom.thi360.shared.storage.StoredObject;

/** {@code Cache-Control} of attempt assets (spec R-5, AC-30 to AC-34). */
class AttemptAssetCacheHeaderIT extends AbstractAttemptAssetCacheIT {

    private static final String NO_STORE = "private, no-store";

    @Autowired private AttemptAudioPlayRepository attemptAudioPlayRepository;

    @Test
    void inProgressSharedAttemptIsCachedUntilItsDeadlineAtMostOneHour() throws Exception {
        UUID userId = createStudent("cache-shared");
        Attempt attempt = startShared(userId);
        UUID image = storeImage("shared");
        pointItemAt(rootItemIds(firstPart(attempt).getId()).getFirst(), imageQuestion(image), true);

        setAttemptDeadline(attempt.getId(), mutableClock.instant().plus(Duration.ofHours(2)));
        assertThat(cacheControl(getAsset(userId, attempt.getId(), image))).isEqualTo("private, max-age=3600");
        MvcResult partial =
                mockMvc.perform(
                                get("/api/v1/me/attempts/{attemptId}/assets/{assetId}", attempt.getId(), image)
                                        .header(HttpHeaders.RANGE, "bytes=0-3")
                                        .with(AttemptTestFixtures.asExamUser(userId, "learner")))
                        .andReturn();
        assertThat(partial.getResponse().getStatus()).isEqualTo(206);
        assertThat(cacheControl(partial)).isEqualTo("private, max-age=3600");

        setAttemptDeadline(attempt.getId(), mutableClock.instant().plusMillis(1_234_600));
        assertThat(cacheControl(getAsset(userId, attempt.getId(), image))).isEqualTo("private, max-age=1234");

        jdbc.update("UPDATE attempt.attempt SET deadline_at = NULL WHERE id = ?", attempt.getId());
        assertThat(cacheControl(getAsset(userId, attempt.getId(), image))).isEqualTo("private, max-age=3600");
    }

    @Test
    void perPartAttemptUsesTheEarliestDeadlineAmongVisiblePartsHoldingTheAsset() throws Exception {
        UUID userId = createStudent("cache-per-part");
        GrantOrderResult.Line line = grant(userId, "DS-HSA-FULL-MINI", 2, List.of());
        Attempt attempt = startAndAwaitOpen(userId, "cache-per-part", line.entitlementId(), null);
        List<AttemptPart> parts = attemptPartRepository.findByAttemptIdOrderByOrdAsc(attempt.getId());
        AttemptPart p0 = parts.get(0);
        AttemptPart p1 = parts.get(1);
        UUID shared = storeImage("in-both");
        UUID onlyP1 = storeImage("only-p1");
        pointItemAt(rootItemIds(p0.getId()).getFirst(), imageQuestion(shared), true);
        pointItemAt(rootItemIds(p1.getId()).getFirst(), imageQuestion(shared, onlyP1), true);

        UUID sid = claimSession(userId, attempt.getId());
        mutableClock.advance(Duration.ofMinutes(1));
        assertThat(performFinishPart(userId, attempt.getId(), p0.getId(), sid, null).getResponse().getStatus())
                .isEqualTo(200);
        assertThat(attemptPartRepository.findById(p1.getId()).orElseThrow().getState()).isEqualTo(PartState.OPEN);

        Instant now = mutableClock.instant();
        jdbc.update("UPDATE attempt.attempt_part SET deadline_at = ? WHERE id = ?", Timestamp.from(now.plusSeconds(600)), p0.getId());
        jdbc.update("UPDATE attempt.attempt_part SET deadline_at = ? WHERE id = ?", Timestamp.from(now.plusSeconds(1800)), p1.getId());

        assertThat(cacheControl(getAsset(userId, attempt.getId(), onlyP1))).isEqualTo("private, max-age=1800");
        assertThat(cacheControl(getAsset(userId, attempt.getId(), shared))).isEqualTo("private, max-age=600");
    }

    @Test
    void finishedAttemptIsCachedForFiveMinutes() throws Exception {
        UUID userId = createStudent("cache-finished");
        GrantOrderResult.Line line = grant(userId, "DS-HSA-PART-MATH-MINI", 2, List.of());
        Attempt attempt = startAndAwaitOpen(userId, "cache-finished", line.entitlementId(), null);
        UUID image = storeImage("finished");
        pointItemAt(rootItemIds(firstPart(attempt).getId()).getFirst(), imageQuestion(image), true);
        assertThat(status(userId, attempt.getId(), image)).isEqualTo(200);

        UUID sid = claimSession(userId, attempt.getId());
        assertThat(performSubmit(userId, attempt.getId(), "cache-fin-" + UUID.randomUUID(), sid, new SubmitAttemptRequest(List.of()))
                        .getResponse()
                        .getStatus())
                .isEqualTo(200);

        MvcResult res = getAsset(userId, attempt.getId(), image);
        assertThat(res.getResponse().getStatus()).isEqualTo(200);
        assertThat(cacheControl(res)).isEqualTo("private, max-age=300");
    }

    @Test
    void audioIsNeverStored() throws Exception {
        UUID userId = createStudent("cache-audio");
        Attempt attempt = startShared(userId);
        AttemptPart p0 = firstPart(attempt);
        UUID audio = storeAsset(QuestionAssetKind.ATTACHMENT, "listen.mp3", "audio/mpeg", "ID3-AUDIO-BYTES".getBytes());
        UUID playId = UUID.randomUUID();
        Instant now = mutableClock.instant();
        AttemptAudioPlay play = AttemptAudioPlay.createIdle(UUID.randomUUID(), attempt.getId(), p0.getId(), audio, 30_000L, now);
        play.openNewPlay(playId, "cache-audio", now, now.plusSeconds(45));
        attemptAudioPlayRepository.saveAndFlush(play);

        MvcResult full = getAudio(userId, attempt.getId(), audio, playId, null);
        assertThat(full.getResponse().getStatus()).isEqualTo(200);
        assertThat(cacheControl(full)).isEqualTo(NO_STORE);

        MvcResult range = getAudio(userId, attempt.getId(), audio, playId, "bytes=0-3");
        assertThat(range.getResponse().getStatus()).isEqualTo(206);
        assertThat(cacheControl(range)).isEqualTo(NO_STORE);
    }

    @Test
    void solutionImageIsNeverStored() throws Exception {
        UUID userId = createStudent("cache-solution");
        UUID solutionImage = storeImage("solution");
        UUID question = readyQuestion("<p>Stem</p>", List.of(), "<p>Sol <img data-asset-id=\"" + solutionImage + "\"></p>");
        UUID examId = AttemptTestFixtures.dsExamId(jdbc, "DS-HSA-PART-MATH-MINI");
        GrantOrderResult.Line line =
                AttemptTestFixtures.grantExam(
                        grantService,
                        userId,
                        examId,
                        2,
                        List.of(),
                        "FULL_SOLUTION",
                        publishedExamPort.findServing(examId).orElseThrow().version().versionNo());
        Attempt attempt = startAndAwaitOpen(userId, "cache-solution", line.entitlementId(), null);
        pointItemAt(rootItemIds(firstPart(attempt).getId()).getFirst(), question, true);
        UUID sid = claimSession(userId, attempt.getId());
        performSubmit(userId, attempt.getId(), "cache-sol-" + UUID.randomUUID(), sid, new SubmitAttemptRequest(List.of()));
        jdbc.update("UPDATE attempt.attempt SET state = 'SCORED', regrading = false, graded_at = now() WHERE id = ?", attempt.getId());

        MvcResult res =
                mockMvc.perform(
                                get("/api/v1/me/attempts/{attemptId}/solution-assets/{assetId}", attempt.getId(), solutionImage)
                                        .with(AttemptTestFixtures.asExamUser(userId, "learner")))
                        .andReturn();
        assertThat(res.getResponse().getStatus()).isEqualTo(200);
        assertThat(cacheControl(res)).isEqualTo(NO_STORE);
    }

    @Test
    void lessThanOneSecondToTheDeadlineIsNotStored() throws Exception {
        UUID userId = createStudent("cache-last-second");
        Attempt attempt = startShared(userId);
        UUID image = storeImage("last-second");
        pointItemAt(rootItemIds(firstPart(attempt).getId()).getFirst(), imageQuestion(image), true);
        Instant deadline = attemptRepository.findById(attempt.getId()).orElseThrow().getDeadlineAt();

        mutableClock.setAt(deadline.minusMillis(1_000));
        assertThat(cacheControl(getAsset(userId, attempt.getId(), image))).isEqualTo("private, max-age=1");

        mutableClock.setAt(deadline.minusMillis(999));
        MvcResult res = getAsset(userId, attempt.getId(), image);
        assertThat(res.getResponse().getStatus()).isEqualTo(200);
        assertThat(cacheControl(res)).isEqualTo(NO_STORE);
    }

    @Test
    void errorResponsesAreNotCacheable() throws Exception {
        UUID userId = createStudent("cache-errors");
        Attempt attempt = startShared(userId);
        UUID image = storeImage("errors");
        UUID foreign = storeImage("foreign");
        pointItemAt(rootItemIds(firstPart(attempt).getId()).getFirst(), imageQuestion(image), true);

        MvcResult unauthenticated =
                mockMvc.perform(get("/api/v1/me/attempts/{attemptId}/assets/{assetId}", attempt.getId(), image))
                        .andReturn();
        assertThat(unauthenticated.getResponse().getStatus()).isEqualTo(401);
        assertNotCacheable(unauthenticated);

        MvcResult notFound = getAsset(userId, attempt.getId(), foreign);
        assertThat(notFound.getResponse().getStatus()).isEqualTo(404);
        assertNotCacheable(notFound);

        MvcResult unsatisfiable =
                mockMvc.perform(
                                get("/api/v1/me/attempts/{attemptId}/assets/{assetId}", attempt.getId(), image)
                                        .header(HttpHeaders.RANGE, "bytes=100000-")
                                        .with(AttemptTestFixtures.asExamUser(userId, "learner")))
                        .andReturn();
        assertThat(unsatisfiable.getResponse().getStatus()).isEqualTo(416);
        assertNotCacheable(unsatisfiable);

        long imageLength = "PNG-errors".getBytes().length;
        doAnswer(invocation -> Optional.of(new StoredObject(new FailingStream(), imageLength, imageLength)))
                .when(objectStorage)
                .open(anyString());
        MvcResult brokenRead = getAssetTraced(userId, attempt.getId(), image, "perf3b-broken-read");
        assertThat(brokenRead.getResponse().getStatus()).isEqualTo(500);
        assertNotCacheable(brokenRead);
        assertThat(brokenRead.getResponse().getHeader(HttpHeaders.CONTENT_LENGTH)).isNotEqualTo(Long.toString(imageLength));
        assertThat(brokenRead.getResponse().getHeader("X-Request-Id")).isEqualTo("perf3b-broken-read");

        doReturn(Optional.empty()).when(objectStorage).open(anyString());
        MvcResult objectMissing = getAssetTraced(userId, attempt.getId(), image, "perf3b-object-missing");
        assertThat(objectMissing.getResponse().getStatus()).isEqualTo(404);
        assertNotCacheable(objectMissing);
        assertThat(objectMissing.getResponse().getHeader("X-Request-Id")).isEqualTo("perf3b-object-missing");

        doThrow(new ExternalServiceException("INTERNAL_ERROR", null, new SocketException("Broken pipe")))
                .when(objectStorage)
                .open(anyString());
        MvcResult storageDown = getAssetTraced(userId, attempt.getId(), image, "perf3b-storage-down");
        assertThat(storageDown.getResponse().getStatus()).isEqualTo(502);
        assertNotCacheable(storageDown);
        assertThat(storageDown.getResponse().getHeader("X-Request-Id")).isEqualTo("perf3b-storage-down");

        doThrow(new StoragePoolExhaustedException(new IllegalStateException("pool")))
                .when(objectStorage)
                .open(anyString());
        MvcResult busy = getAssetTraced(userId, attempt.getId(), image, "perf3b-pool-busy");
        assertThat(busy.getResponse().getStatus()).isEqualTo(503);
        assertNotCacheable(busy);
        assertThat(busy.getResponse().getHeader("X-Request-Id")).isEqualTo("perf3b-pool-busy");
    }

    private MvcResult getAssetTraced(UUID userId, UUID attemptId, UUID assetId, String requestId) throws Exception {
        return mockMvc.perform(
                        get("/api/v1/me/attempts/{attemptId}/assets/{assetId}", attemptId, assetId)
                                .header("X-Request-Id", requestId)
                                .with(AttemptTestFixtures.asExamUser(userId, "learner")))
                .andReturn();
    }

    private Attempt startShared(UUID userId) throws Exception {
        GrantOrderResult.Line line = grant(userId, "DS-BCA-FULL-MINI", 2, List.of());
        return startAndAwaitOpen(userId, "cache-shared", line.entitlementId(), new PreChoiceInput("CA2", null));
    }

    private AttemptPart firstPart(Attempt attempt) {
        return attemptPartRepository.findByAttemptIdOrderByOrdAsc(attempt.getId()).getFirst();
    }

    private void setAttemptDeadline(UUID attemptId, Instant deadline) {
        jdbc.update("UPDATE attempt.attempt SET deadline_at = ? WHERE id = ?", Timestamp.from(deadline), attemptId);
    }

    private MvcResult getAudio(UUID userId, UUID attemptId, UUID assetId, UUID playId, String range) throws Exception {
        var req =
                get("/api/v1/me/attempts/{attemptId}/assets/{assetId}", attemptId, assetId)
                        .param("playId", playId.toString())
                        .with(AttemptTestFixtures.asExamUser(userId, "learner"));
        if (range != null) {
            req = req.header(HttpHeaders.RANGE, range);
        }
        return mockMvc.perform(req).andReturn();
    }

    private static String cacheControl(MvcResult res) {
        assertThat(res.getResponse().getStatus()).isIn(200, 206);
        return res.getResponse().getHeader(HttpHeaders.CACHE_CONTROL);
    }

    private static final class FailingStream extends InputStream {
        @Override
        public int read() throws IOException {
            throw new IOException("storage read failed");
        }
    }

    private static void assertNotCacheable(MvcResult res) {
        String cacheControl = res.getResponse().getHeader(HttpHeaders.CACHE_CONTROL);
        if (cacheControl != null) {
            assertThat(cacheControl).contains("no-store").doesNotContainPattern("max-age=[1-9]");
        }
    }
}
