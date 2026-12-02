package vn.unicom.thi360.attempt.tsa;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;
import vn.unicom.thi360.attempt.api.AnswerChange;
import vn.unicom.thi360.attempt.api.ClaimSessionRequest;
import vn.unicom.thi360.attempt.api.FinalAnswerChange;
import vn.unicom.thi360.attempt.api.FinishPartRequest;
import vn.unicom.thi360.attempt.api.SaveAnswersRequest;
import vn.unicom.thi360.attempt.domain.AnswerValue;
import vn.unicom.thi360.attempt.domain.Attempt;
import vn.unicom.thi360.attempt.domain.AttemptItem;
import vn.unicom.thi360.attempt.domain.AttemptPart;
import vn.unicom.thi360.attempt.domain.AttemptState;
import vn.unicom.thi360.attempt.domain.EndReason;
import vn.unicom.thi360.attempt.domain.PartCloseReason;
import vn.unicom.thi360.attempt.domain.PartState;
import vn.unicom.thi360.commerce.entitlement.application.GrantOrderResult;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort.VersionKey;
import vn.unicom.thi360.questionbank.spi.QuestionType;
import vn.unicom.thi360.support.ForbiddenKeysAssert;

/**
 * Integration tests for TSA {@code PER_PART} attempt lifecycle, session takeover, boundary race,
 * parallel learners, and automatic grading (T18 AC-3, AC-5; TSA AC 37, 54, 55, 56, 59).
 */
class TsaAttemptFlowIT extends AbstractTsaAttemptIT {

    @Test
    void fullPerPartExpiryTakeoverScienceFreeNavAndAutoSubmit() throws Exception {
        String fullCode = tsaExamCode("fullExam");
        UUID student = createStudent("tsa-flow-ac3");
        GrantOrderResult.Line line = grant(student, fullCode, 2);

        Attempt attempt = startAndAwaitOpen(student, "tsa-ac3", line.entitlementId());
        UUID attemptId = attempt.getId();

        MvcResult initialRes = performGetState(student, attemptId);
        assertThat(initialRes.getResponse().getStatus()).isEqualTo(200);
        JsonNode initialState = json(initialRes);
        ForbiddenKeysAssert.assertNoAttemptForbiddenKeys(initialState);
        assertThat(initialState.path("examKindCode").asText()).isEqualTo("TSA");
        assertThat(initialState.path("timing").asText()).isEqualTo("PER_PART");
        assertThat(initialState.path("navigationMode").asText()).isEqualTo("SEQUENTIAL");
        assertThat(initialState.path("maxScore").decimalValue()).isEqualByComparingTo("100");

        JsonNode initialParts = initialState.path("parts");
        assertThat(initialParts).hasSize(3);
        assertThat(initialParts.get(0).path("state").asText()).isEqualTo("OPEN");
        assertThat(initialParts.get(0).path("durationMinutes").asInt()).isEqualTo(60);
        assertThat(initialParts.get(0).path("questionCount").asInt()).isEqualTo(40);
        assertThat(initialParts.get(1).path("state").asText()).isEqualTo("PENDING");
        assertThat(initialParts.get(1).path("durationMinutes").asInt()).isEqualTo(30);
        assertThat(initialParts.get(1).path("questionCount").asInt()).isEqualTo(20);
        assertThat(initialParts.get(1).path("items")).isEmpty();
        assertThat(initialParts.get(2).path("state").asText()).isEqualTo("PENDING");
        assertThat(initialParts.get(2).path("durationMinutes").asInt()).isEqualTo(60);
        assertThat(initialParts.get(2).path("questionCount").asInt()).isEqualTo(40);
        assertThat(initialParts.get(2).path("items")).isEmpty();

        List<AttemptPart> dbParts = attemptPartRepository.findByAttemptIdOrderByOrdAsc(attemptId);
        AttemptPart p0 = dbParts.get(0);
        AttemptPart p1 = dbParts.get(1);
        AttemptPart p2 = dbParts.get(2);
        Instant p0Deadline = p0.getDeadlineAt();
        assertThat(p0Deadline).isEqualTo(p0.getStartedAt().plus(Duration.ofMinutes(60)));

        UUID sidA = claimSession(student, attemptId);

        // Save 30 correct + 10 wrong answers on Part 0 (Math)
        List<AttemptItem> p0All = attemptItemRepository.findByPartIdOrderByOrdAsc(p0.getId());
        List<AttemptItem> p0Answerable = answerableItems(p0All);
        assertThat(p0Answerable).hasSize(40);
        assertContiguousDisplayNumbers(p0Answerable, 1, 40);

        Map<VersionKey, JsonNode> p0Snaps = loadSnapshots(p0All);
        List<AnswerChange> mathChanges = buildScoredChanges(p0Answerable, 30, 1L, p0Snaps);
        AttemptItem firstMathItem = p0Answerable.getFirst();
        AnswerValue firstMathExpected = mathChanges.getFirst().answer();
        AnswerValue firstMathAlt = buildWrongAnswer(firstMathItem, p0Snaps);

        mutableClock.advance(Duration.ofMinutes(10));
        saveAnswersInBatches(student, attemptId, sidA, mathChanges);

        // TSA AC 54: Math expires at p0Deadline -> Part 0 CLOSED (answers kept), Reading OPEN (30 min), closed-part PUT rejected
        mutableClock.setAt(p0Deadline);
        MvcResult afterP0Res = performGetState(student, attemptId);
        assertThat(afterP0Res.getResponse().getStatus()).isEqualTo(200);
        JsonNode afterP0 = json(afterP0Res);
        assertThat(afterP0.path("state").asText()).isEqualTo("IN_PROGRESS");
        assertThat(afterP0.path("parts").get(0).path("state").asText()).isEqualTo("CLOSED");
        assertThat(Instant.parse(afterP0.path("parts").get(0).path("closedAt").asText()))
                .isEqualTo(p0Deadline);

        JsonNode firstMathView = findItemView(afterP0.path("parts").get(0).path("items"), firstMathItem.getId());
        assertThat(objectMapper.treeToValue(firstMathView.path("answer"), AnswerValue.class))
                .isEqualTo(firstMathExpected);

        JsonNode openP1View = afterP0.path("parts").get(1);
        assertThat(openP1View.path("state").asText()).isEqualTo("OPEN");
        assertThat(Instant.parse(openP1View.path("startedAt").asText())).isEqualTo(p0Deadline);
        Instant p1Deadline = p0Deadline.plus(Duration.ofMinutes(30));
        assertThat(Instant.parse(openP1View.path("deadlineAt").asText())).isEqualTo(p1Deadline);
        assertThat(afterP0.path("parts").get(2).path("state").asText()).isEqualTo("PENDING");

        MvcResult writeClosedMath =
                performPutAnswers(
                        student,
                        attemptId,
                        sidA,
                        new SaveAnswersRequest(
                                List.of(new AnswerChange(firstMathItem.getId(), 2L, firstMathAlt)),
                                null,
                                null));
        assertThat(writeClosedMath.getResponse().getStatus()).isEqualTo(200);
        assertThat(json(writeClosedMath).path("results").get(0).path("status").asText())
                .isEqualTo("REJECTED");
        assertThat(json(writeClosedMath).path("results").get(0).path("reason").asText())
                .isEqualTo("TIME_UP");
        assertThat(attemptItemRepository.findById(firstMathItem.getId()).orElseThrow().getAnswer())
                .isEqualTo(firstMathExpected);

        // TSA AC 55: Save 6 Reading answers on Device A, advance 5m, take over on Device B -> 25m remaining & answers kept
        List<AttemptItem> p1All = attemptItemRepository.findByPartIdOrderByOrdAsc(p1.getId());
        assertThat(p1All).filteredOn(i -> i.getQuestionType() == QuestionType.QUESTION_SET).hasSize(2);
        List<AttemptItem> p1Answerable = answerableItems(p1All);
        assertThat(p1Answerable).hasSize(20);
        assertContiguousDisplayNumbers(p1Answerable, 41, 60);
        List<UUID> readingItemIds = p1Answerable.stream().map(AttemptItem::getId).toList();

        Map<VersionKey, JsonNode> p1Snaps = loadSnapshots(p1All);
        List<AnswerChange> readingChanges = buildScoredChanges(p1Answerable, 12, 1L, p1Snaps);
        saveAnswersInBatches(student, attemptId, sidA, readingChanges.subList(0, 6));

        Instant resumeAt = p0Deadline.plus(Duration.ofMinutes(5));
        mutableClock.setAt(resumeAt);

        UUID sidB = UUID.randomUUID();
        MvcResult conflictClaim =
                performClaimSession(student, attemptId, new ClaimSessionRequest(sidB, false));
        assertThat(conflictClaim.getResponse().getStatus()).isEqualTo(409);
        assertThat(json(conflictClaim).path("code").asText()).isEqualTo("ATTEMPT_OPEN_ELSEWHERE");

        MvcResult takeoverClaim =
                performClaimSession(student, attemptId, new ClaimSessionRequest(sidB, true));
        assertThat(takeoverClaim.getResponse().getStatus()).isEqualTo(200);
        assertThat(UUID.fromString(json(takeoverClaim).path("sessionId").asText())).isEqualTo(sidB);

        MvcResult oldSessionPut =
                performPutAnswers(
                        student,
                        attemptId,
                        sidA,
                        new SaveAnswersRequest(
                                List.of(readingChanges.get(6)),
                                null,
                                null));
        assertThat(oldSessionPut.getResponse().getStatus()).isEqualTo(409);
        assertThat(json(oldSessionPut).path("code").asText()).isEqualTo("ATTEMPT_SESSION_REVOKED");

        MvcResult resumedRes = performGetState(student, attemptId);
        assertThat(resumedRes.getResponse().getStatus()).isEqualTo(200);
        JsonNode resumedState = json(resumedRes);
        Instant serverNow = Instant.parse(resumedState.path("serverNow").asText());
        assertThat(serverNow).isEqualTo(resumeAt);
        JsonNode resumedP1 = resumedState.path("parts").get(1);
        assertThat(resumedP1.path("state").asText()).isEqualTo("OPEN");
        Instant resumedDeadline = Instant.parse(resumedP1.path("deadlineAt").asText());
        assertThat(Duration.between(serverNow, resumedDeadline)).isEqualTo(Duration.ofMinutes(25));

        List<UUID> resumedReadingIds = new ArrayList<>();
        for (JsonNode itemView : resumedP1.path("items")) {
            if (!"QUESTION_SET".equals(itemView.path("questionType").asText())) {
                resumedReadingIds.add(UUID.fromString(itemView.path("itemId").asText()));
            }
        }
        assertThat(resumedReadingIds).containsExactlyElementsOf(readingItemIds);
        for (int i = 0; i < 6; i++) {
            JsonNode itemView = findItemView(resumedP1.path("items"), p1Answerable.get(i).getId());
            assertThat(objectMapper.treeToValue(itemView.path("answer"), AnswerValue.class))
                    .isEqualTo(readingChanges.get(i).answer());
        }

        saveAnswersInBatches(student, attemptId, sidB, readingChanges.subList(6, 20));

        // Reading expires at p1Deadline -> Part 2 (Science) opens with one 60-minute clock
        mutableClock.setAt(p1Deadline);
        MvcResult afterP1Res = performGetState(student, attemptId);
        assertThat(afterP1Res.getResponse().getStatus()).isEqualTo(200);
        JsonNode afterP1 = json(afterP1Res);
        assertThat(afterP1.path("parts").get(1).path("state").asText()).isEqualTo("CLOSED");
        assertThat(Instant.parse(afterP1.path("parts").get(1).path("closedAt").asText()))
                .isEqualTo(p1Deadline);
        JsonNode openP2View = afterP1.path("parts").get(2);
        assertThat(openP2View.path("state").asText()).isEqualTo("OPEN");
        assertThat(Instant.parse(openP2View.path("startedAt").asText())).isEqualTo(p1Deadline);
        Instant p2Deadline = p1Deadline.plus(Duration.ofMinutes(60));
        assertThat(Instant.parse(openP2View.path("deadlineAt").asText())).isEqualTo(p2Deadline);

        MvcResult writeClosedReading =
                performPutAnswers(
                        student,
                        attemptId,
                        sidB,
                        new SaveAnswersRequest(
                                List.of(new AnswerChange(
                                        p1Answerable.getFirst().getId(),
                                        2L,
                                        buildWrongAnswer(p1Answerable.getFirst(), p1Snaps))),
                                null,
                                null));
        assertThat(writeClosedReading.getResponse().getStatus()).isEqualTo(200);
        assertThat(json(writeClosedReading).path("results").get(0).path("status").asText())
                .isEqualTo("REJECTED");
        assertThat(json(writeClosedReading).path("results").get(0).path("reason").asText())
                .isEqualTo("TIME_UP");
        assertThat(attemptItemRepository.findById(p1Answerable.getFirst().getId()).orElseThrow().getAnswer())
                .isEqualTo(readingChanges.getFirst().answer());

        // TSA AC 56: Science free navigation across LY/HOA/SINH under single 60-minute clock
        List<AttemptItem> p2All = attemptItemRepository.findByPartIdOrderByOrdAsc(p2.getId());
        assertThat(p2All).filteredOn(i -> i.getQuestionType() == QuestionType.QUESTION_SET)
                .hasSizeGreaterThanOrEqualTo(6);
        List<AttemptItem> p2Answerable = answerableItems(p2All);
        assertThat(p2Answerable).hasSize(40);
        assertContiguousDisplayNumbers(p2Answerable, 61, 100);

        Map<String, List<AttemptItem>> bySubject = new LinkedHashMap<>();
        for (AttemptItem item : p2Answerable) {
            bySubject.computeIfAbsent(item.getComponentCode(), k -> new ArrayList<>()).add(item);
        }
        assertThat(bySubject.keySet()).containsExactlyInAnyOrder("LY", "HOA", "SINH");
        assertContiguousDisplayNumbers(bySubject.get("LY"), 61, 74);
        assertContiguousDisplayNumbers(bySubject.get("HOA"), 75, 87);
        assertContiguousDisplayNumbers(bySubject.get("SINH"), 88, 100);

        AttemptItem q90 =
                p2Answerable.stream()
                        .filter(i -> Integer.valueOf(90).equals(i.getDisplayNo()))
                        .findFirst()
                        .orElseThrow();
        AttemptItem q62 =
                p2Answerable.stream()
                        .filter(i -> Integer.valueOf(62).equals(i.getDisplayNo()))
                        .findFirst()
                        .orElseThrow();
        assertThat(q90.getComponentCode()).isEqualTo("SINH");
        assertThat(q62.getComponentCode()).isEqualTo("LY");

        Map<VersionKey, JsonNode> p2Snaps = loadSnapshots(p2All);
        Set<UUID> correctIds = new HashSet<>();
        correctIds.add(q62.getId());
        pickAdditionalIds(bySubject.get("LY"), q62.getId(), 8, correctIds);
        pickAdditionalIds(bySubject.get("HOA"), null, 8, correctIds);
        correctIds.add(q90.getId());
        pickAdditionalIds(bySubject.get("SINH"), q90.getId(), 7, correctIds);

        AnswerValue q90Correct = buildCorrectAnswer(q90, p2Snaps);
        AnswerValue q62Wrong = buildWrongAnswer(q62, p2Snaps);
        AnswerValue q62Correct = buildCorrectAnswer(q62, p2Snaps);

        saveAnswersInBatches(
                student,
                attemptId,
                sidB,
                List.of(
                        new AnswerChange(q90.getId(), 1L, q90Correct),
                        new AnswerChange(q62.getId(), 1L, q62Wrong)));

        mutableClock.advance(Duration.ofMinutes(2));
        saveAnswersInBatches(
                student, attemptId, sidB, List.of(new AnswerChange(q62.getId(), 2L, q62Correct)));

        MvcResult midScienceRes = performGetState(student, attemptId);
        assertThat(midScienceRes.getResponse().getStatus()).isEqualTo(200);
        JsonNode midScienceP2 = json(midScienceRes).path("parts").get(2);
        assertThat(Instant.parse(midScienceP2.path("deadlineAt").asText())).isEqualTo(p2Deadline);
        assertThat(
                        objectMapper.treeToValue(
                                findItemView(midScienceP2.path("items"), q62.getId()).path("answer"),
                                AnswerValue.class))
                .isEqualTo(q62Correct);
        assertThat(
                        objectMapper.treeToValue(
                                findItemView(midScienceP2.path("items"), q90.getId()).path("answer"),
                                AnswerValue.class))
                .isEqualTo(q90Correct);

        List<AnswerChange> remainingScience = new ArrayList<>();
        for (AttemptItem item : p2Answerable) {
            if (item.getId().equals(q62.getId()) || item.getId().equals(q90.getId())) {
                continue;
            }
            AnswerValue value =
                    correctIds.contains(item.getId())
                            ? buildCorrectAnswer(item, p2Snaps)
                            : buildWrongAnswer(item, p2Snaps);
            remainingScience.add(new AnswerChange(item.getId(), 1L, value));
        }
        saveAnswersInBatches(student, attemptId, sidB, remainingScience);

        // TSA AC 59 & AC 37: Part 2 expires -> auto-submit & immediate SCORED result (30/40, 12/20, 25/40 = 67/100)
        mutableClock.setAt(p2Deadline);
        MvcResult autoSubmitRes = performGetState(student, attemptId);
        assertThat(autoSubmitRes.getResponse().getStatus()).isEqualTo(200);
        assertThat(json(autoSubmitRes).path("state").asText()).isEqualTo("GRADING");

        drainOutbox();

        Attempt scored = attemptRepository.findById(attemptId).orElseThrow();
        assertThat(scored.getState()).isEqualTo(AttemptState.SCORED);
        assertThat(scored.getEndReason()).isEqualTo(EndReason.TIME_UP);
        assertThat(scored.getFinishedAt()).isEqualTo(p2Deadline);

        MvcResult resultRes = performGetResult(student, attemptId);
        assertThat(resultRes.getResponse().getStatus()).isEqualTo(200);
        JsonNode result = json(resultRes);
        ForbiddenKeysAssert.assertNoAttemptForbiddenKeys(result);
        assertThat(result.path("examKindCode").asText()).isEqualTo("TSA");
        assertThat(result.path("state").asText()).isEqualTo("SCORED");
        assertThat(result.path("pendingReviewLabel").isMissingNode() || result.path("pendingReviewLabel").isNull())
                .isTrue();
        assertThat(result.path("rawScore").decimalValue()).isEqualByComparingTo("67.00");
        assertThat(result.path("displayScore").decimalValue()).isEqualByComparingTo("67.00");
        assertThat(result.path("rawMaxScore").decimalValue()).isEqualByComparingTo("100.00");
        assertThat(result.path("scaleMax").decimalValue()).isEqualByComparingTo("100.00");

        JsonNode stats = result.path("statistics");
        assertThat(stats.path("correctCount").asInt()).isEqualTo(67);
        assertThat(stats.path("partialCount").asInt()).isZero();
        assertThat(stats.path("wrongCount").asInt()).isEqualTo(33);
        assertThat(stats.path("blankCount").asInt()).isZero();
        assertThat(stats.path("pendingReviewCount").asInt()).isZero();
        assertThat(stats.path("totalCount").asInt()).isEqualTo(100);

        JsonNode partResults = result.path("parts");
        assertThat(partResults).hasSize(3);
        assertThat(UUID.fromString(partResults.get(0).path("partId").asText())).isEqualTo(p0.getId());
        assertThat(partResults.get(0).path("score").decimalValue()).isEqualByComparingTo("30.00");
        assertThat(partResults.get(0).path("maxScore").decimalValue()).isEqualByComparingTo("40.00");
        assertThat(UUID.fromString(partResults.get(1).path("partId").asText())).isEqualTo(p1.getId());
        assertThat(partResults.get(1).path("score").decimalValue()).isEqualByComparingTo("12.00");
        assertThat(partResults.get(1).path("maxScore").decimalValue()).isEqualByComparingTo("20.00");
        assertThat(UUID.fromString(partResults.get(2).path("partId").asText())).isEqualTo(p2.getId());
        assertThat(partResults.get(2).path("score").decimalValue()).isEqualByComparingTo("25.00");
        assertThat(partResults.get(2).path("maxScore").decimalValue()).isEqualByComparingTo("40.00");

        Map<String, JsonNode> subjectsByCode = new LinkedHashMap<>();
        for (JsonNode s : result.path("subjects")) {
            subjectsByCode.put(s.path("code").asText(), s);
        }
        assertThat(subjectsByCode).containsKeys("LY", "HOA", "SINH");
        assertThat(subjectsByCode.get("LY").path("score").decimalValue()).isEqualByComparingTo("9.00");
        assertThat(subjectsByCode.get("LY").path("maxScore").decimalValue()).isEqualByComparingTo("14.00");
        assertThat(subjectsByCode.get("HOA").path("score").decimalValue()).isEqualByComparingTo("8.00");
        assertThat(subjectsByCode.get("HOA").path("maxScore").decimalValue()).isEqualByComparingTo("13.00");
        assertThat(subjectsByCode.get("SINH").path("score").decimalValue()).isEqualByComparingTo("8.00");
        assertThat(subjectsByCode.get("SINH").path("maxScore").decimalValue()).isEqualByComparingTo("13.00");
    }

    @Test
    void twoSessionsRacingAtPartExpiryBoundaryNeverLoseOrWriteClosedPart() throws Exception {
        String fullCode = tsaExamCode("fullExam");
        UUID student = createStudent("tsa-boundary-race");
        GrantOrderResult.Line line = grant(student, fullCode, 2);

        Attempt attempt = startAndAwaitOpen(student, "tsa-bnd", line.entitlementId());
        UUID attemptId = attempt.getId();
        UUID sidA = claimSession(student, attemptId);

        List<AttemptPart> parts = attemptPartRepository.findByAttemptIdOrderByOrdAsc(attemptId);
        AttemptPart p0 = parts.get(0);
        AttemptPart p1 = parts.get(1);
        Instant p0Deadline = p0.getDeadlineAt();

        List<AttemptItem> p0All = attemptItemRepository.findByPartIdOrderByOrdAsc(p0.getId());
        List<AttemptItem> p0Answerable = answerableItems(p0All);
        assertThat(p0Answerable.size()).isGreaterThanOrEqualTo(2);
        AttemptItem item1 = p0Answerable.get(0);
        AttemptItem item2 = p0Answerable.get(1);

        Map<VersionKey, JsonNode> snaps = loadSnapshots(List.of(item1, item2));
        AnswerValue ansBefore = buildCorrectAnswer(item1, snaps);
        AnswerValue ansOverwrite = buildWrongAnswer(item1, snaps);
        AnswerValue ansNew = buildCorrectAnswer(item2, snaps);

        mutableClock.setAt(p0Deadline.minusSeconds(1));
        saveAnswersInBatches(
                student, attemptId, sidA, List.of(new AnswerChange(item1.getId(), 1L, ansBefore)));

        mutableClock.setAt(p0Deadline);
        UUID sidB = UUID.randomUUID();
        record SessionBOutcome(MvcResult claimRes, MvcResult putRes, MvcResult finishRes) {}
        CyclicBarrier barrier = new CyclicBarrier(2);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<MvcResult> sessionAFuture =
                    pool.submit(
                            () -> {
                                barrier.await(10, TimeUnit.SECONDS);
                                return performPutAnswers(
                                        student,
                                        attemptId,
                                        sidA,
                                        new SaveAnswersRequest(
                                                List.of(
                                                        new AnswerChange(item1.getId(), 2L, ansOverwrite),
                                                        new AnswerChange(item2.getId(), 1L, ansNew)),
                                                null,
                                                null));
                            });
            Future<SessionBOutcome> sessionBFuture =
                    pool.submit(
                            () -> {
                                barrier.await(10, TimeUnit.SECONDS);
                                MvcResult claimRes =
                                        performClaimSession(
                                                student, attemptId, new ClaimSessionRequest(sidB, true));
                                MvcResult putBRes =
                                        performPutAnswers(
                                                student,
                                                attemptId,
                                                sidB,
                                                new SaveAnswersRequest(
                                                        List.of(
                                                                new AnswerChange(
                                                                        item1.getId(), 3L, ansOverwrite),
                                                                new AnswerChange(item2.getId(), 2L, ansNew)),
                                                        null,
                                                        null));
                                MvcResult finishBRes =
                                        performFinishPart(
                                                student,
                                                attemptId,
                                                p0.getId(),
                                                sidB,
                                                new FinishPartRequest(
                                                        List.of(
                                                                new FinalAnswerChange(
                                                                        item1.getId(), 4L, ansOverwrite))));
                                return new SessionBOutcome(claimRes, putBRes, finishBRes);
                            });

            MvcResult sessionARes = sessionAFuture.get(15, TimeUnit.SECONDS);
            SessionBOutcome sessionB = sessionBFuture.get(15, TimeUnit.SECONDS);

            int statusA = sessionARes.getResponse().getStatus();
            assertThat(statusA).isLessThan(500).isIn(200, 409);
            if (statusA == 200) {
                JsonNode resultsA = json(sessionARes).path("results");
                assertThat(resultsA).hasSize(2);
                for (JsonNode entry : resultsA) {
                    assertThat(entry.path("status").asText()).isEqualTo("REJECTED");
                    assertThat(entry.path("reason").asText()).isIn("TIME_UP", "PART_CLOSED");
                }
            } else {
                assertThat(json(sessionARes).path("code").asText()).isEqualTo("ATTEMPT_SESSION_REVOKED");
            }

            assertThat(sessionB.claimRes().getResponse().getStatus()).isEqualTo(200);
            assertThat(UUID.fromString(json(sessionB.claimRes()).path("sessionId").asText())).isEqualTo(sidB);

            assertThat(sessionB.putRes().getResponse().getStatus()).isEqualTo(200);
            JsonNode resultsB = json(sessionB.putRes()).path("results");
            assertThat(resultsB).hasSize(2);
            for (JsonNode entry : resultsB) {
                assertThat(entry.path("status").asText()).isEqualTo("REJECTED");
                assertThat(entry.path("reason").asText()).isIn("TIME_UP", "PART_CLOSED");
            }

            assertThat(sessionB.finishRes().getResponse().getStatus()).isEqualTo(200);
            JsonNode finishB = json(sessionB.finishRes());
            assertThat(finishB.path("closedPart").path("state").asText()).isEqualTo("CLOSED");
            assertThat(finishB.path("nextPart").path("state").asText()).isEqualTo("OPEN");
            assertThat(finishB.path("results")).noneSatisfy(
                    entry -> assertThat(entry.path("status").asText()).isEqualTo("SAVED"));
        } finally {
            pool.shutdownNow();
        }

        AttemptItem reloaded1 = attemptItemRepository.findById(item1.getId()).orElseThrow();
        AttemptItem reloaded2 = attemptItemRepository.findById(item2.getId()).orElseThrow();
        assertThat(reloaded1.getAnswerSeq()).isEqualTo(1L);
        assertThat(reloaded1.getAnswer()).isEqualTo(ansBefore);
        assertThat(reloaded2.getAnswerSeq()).isZero();
        assertThat(reloaded2.getAnswer()).isNull();

        AttemptPart closedP0 = attemptPartRepository.findById(p0.getId()).orElseThrow();
        AttemptPart openedP1 = attemptPartRepository.findById(p1.getId()).orElseThrow();
        assertThat(closedP0.getState()).isEqualTo(PartState.CLOSED);
        assertThat(closedP0.getCloseReason()).isEqualTo(PartCloseReason.TIME_UP);
        assertThat(closedP0.getClosedAt()).isEqualTo(p0Deadline);
        assertThat(openedP1.getState()).isEqualTo(PartState.OPEN);
        assertThat(openedP1.getStartedAt()).isEqualTo(p0Deadline);
        assertThat(openedP1.getDeadlineAt()).isEqualTo(p0Deadline.plus(Duration.ofMinutes(30)));

        MvcResult stateAfterRaceRes = performGetState(student, attemptId);
        assertThat(stateAfterRaceRes.getResponse().getStatus()).isEqualTo(200);
        JsonNode stateAfterRace = json(stateAfterRaceRes);
        JsonNode closedP0Items = stateAfterRace.path("parts").get(0).path("items");
        assertThat(
                        objectMapper.treeToValue(
                                findItemView(closedP0Items, item1.getId()).path("answer"),
                                AnswerValue.class))
                .isEqualTo(ansBefore);
        assertThat(findItemView(closedP0Items, item2.getId()).path("answer").isNull()).isTrue();
        JsonNode openP1AfterRace = stateAfterRace.path("parts").get(1);
        assertThat(openP1AfterRace.path("state").asText()).isEqualTo("OPEN");
        assertThat(openP1AfterRace.path("durationMinutes").asInt()).isEqualTo(30);
        assertThat(Instant.parse(openP1AfterRace.path("deadlineAt").asText()))
                .isEqualTo(p0Deadline.plus(Duration.ofMinutes(30)));
    }

    @Test
    void twoStudentsRunFullAttemptsConcurrentlyWithoutCrossTalkAndCrossReadIsBlocked()
            throws Exception {
        String fullCode = tsaExamCode("fullExam");
        UUID studentA = createStudent("tsa-par-a");
        UUID studentB = createStudent("tsa-par-b");
        GrantOrderResult.Line lineA = grant(studentA, fullCode, 2);
        GrantOrderResult.Line lineB = grant(studentB, fullCode, 2);

        Instant t0 = mutableClock.instant();
        Attempt attemptA = startAndAwaitOpen(studentA, "tsa-par-a", lineA.entitlementId());
        mutableClock.setAt(t0.plus(Duration.ofMinutes(7)));
        Attempt attemptB = startAndAwaitOpen(studentB, "tsa-par-b", lineB.entitlementId());

        List<AttemptPart> partsA = attemptPartRepository.findByAttemptIdOrderByOrdAsc(attemptA.getId());
        List<AttemptPart> partsB = attemptPartRepository.findByAttemptIdOrderByOrdAsc(attemptB.getId());
        Instant p0DeadlineA = partsA.get(0).getDeadlineAt();
        Instant p0DeadlineB = partsB.get(0).getDeadlineAt();
        assertThat(Duration.between(p0DeadlineA, p0DeadlineB)).isEqualTo(Duration.ofMinutes(7));

        // Cross-student read blocked while attempts are active
        assertThat(performGetState(studentB, attemptA.getId()).getResponse().getStatus()).isEqualTo(404);
        assertThat(performGetState(studentA, attemptB.getId()).getResponse().getStatus()).isEqualTo(404);

        // Keep clock fixed inside the parallel window before either Part 0 deadline
        mutableClock.setAt(t0.plus(Duration.ofMinutes(10)));

        record RunSummary(List<UUID> itemIds, List<Instant> deadlines) {}
        CyclicBarrier barrier = new CyclicBarrier(2);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<RunSummary> futureA =
                    pool.submit(
                            () -> {
                                barrier.await(10, TimeUnit.SECONDS);
                                List<UUID> itemIds = new ArrayList<>(100);
                                List<Instant> deadlines = new ArrayList<>(3);
                                runFullAttempt(studentA, attemptA.getId(), 32, 15, 28, itemIds, deadlines);
                                return new RunSummary(itemIds, deadlines);
                            });
            Future<RunSummary> futureB =
                    pool.submit(
                            () -> {
                                barrier.await(10, TimeUnit.SECONDS);
                                List<UUID> itemIds = new ArrayList<>(100);
                                List<Instant> deadlines = new ArrayList<>(3);
                                runFullAttempt(studentB, attemptB.getId(), 10, 6, 14, itemIds, deadlines);
                                return new RunSummary(itemIds, deadlines);
                            });

            RunSummary summaryA = futureA.get(60, TimeUnit.SECONDS);
            RunSummary summaryB = futureB.get(60, TimeUnit.SECONDS);
            assertThat(summaryA.itemIds()).hasSize(100);
            assertThat(summaryB.itemIds()).hasSize(100);
            assertThat(Collections.disjoint(summaryA.itemIds(), summaryB.itemIds())).isTrue();

            assertThat(summaryA.deadlines().get(0)).isEqualTo(p0DeadlineA);
            assertThat(summaryB.deadlines().get(0)).isEqualTo(p0DeadlineB);
            assertThat(summaryA.deadlines().get(1)).isEqualTo(t0.plus(Duration.ofMinutes(40)));
            assertThat(summaryB.deadlines().get(1)).isEqualTo(t0.plus(Duration.ofMinutes(40)));
            assertThat(summaryA.deadlines().get(2)).isEqualTo(t0.plus(Duration.ofMinutes(70)));
            assertThat(summaryB.deadlines().get(2)).isEqualTo(t0.plus(Duration.ofMinutes(70)));
        } finally {
            pool.shutdownNow();
        }

        drainOutbox();

        JsonNode resultA = json(performGetResult(studentA, attemptA.getId()));
        assertThat(resultA.path("state").asText()).isEqualTo("SCORED");
        assertThat(resultA.path("rawScore").decimalValue()).isEqualByComparingTo("75.00");
        assertThat(resultA.path("parts").get(0).path("score").decimalValue()).isEqualByComparingTo("32.00");
        assertThat(resultA.path("parts").get(1).path("score").decimalValue()).isEqualByComparingTo("15.00");
        assertThat(resultA.path("parts").get(2).path("score").decimalValue()).isEqualByComparingTo("28.00");

        JsonNode resultB = json(performGetResult(studentB, attemptB.getId()));
        assertThat(resultB.path("state").asText()).isEqualTo("SCORED");
        assertThat(resultB.path("rawScore").decimalValue()).isEqualByComparingTo("30.00");
        assertThat(resultB.path("parts").get(0).path("score").decimalValue()).isEqualByComparingTo("10.00");
        assertThat(resultB.path("parts").get(1).path("score").decimalValue()).isEqualByComparingTo("6.00");
        assertThat(resultB.path("parts").get(2).path("score").decimalValue()).isEqualByComparingTo("14.00");

        // Cross-student read blocked after scoring as well
        assertThat(performGetResult(studentB, attemptA.getId()).getResponse().getStatus()).isEqualTo(404);
        assertThat(performGetReview(studentB, attemptA.getId()).getResponse().getStatus()).isEqualTo(404);
        assertThat(performGetResult(studentA, attemptB.getId()).getResponse().getStatus()).isEqualTo(404);
        assertThat(performGetReview(studentA, attemptB.getId()).getResponse().getStatus()).isEqualTo(404);
    }

    private void runFullAttempt(
            UUID student,
            UUID attemptId,
            int mathCorrect,
            int readingCorrect,
            int scienceCorrect,
            List<UUID> collectedItemIds,
            List<Instant> collectedDeadlines)
            throws Exception {
        UUID sid = claimSession(student, attemptId);
        List<AttemptPart> parts = attemptPartRepository.findByAttemptIdOrderByOrdAsc(attemptId);
        assertThat(parts).hasSize(3);

        int[] targets = {mathCorrect, readingCorrect, scienceCorrect};
        int expectedStartDisplay = 1;
        for (int idx = 0; idx < 3; idx++) {
            AttemptPart part = attemptPartRepository.findById(parts.get(idx).getId()).orElseThrow();
            assertThat(part.getState()).isEqualTo(PartState.OPEN);
            collectedDeadlines.add(part.getDeadlineAt());

            List<AttemptItem> partAll = attemptItemRepository.findByPartIdOrderByOrdAsc(part.getId());
            List<AttemptItem> answerable = answerableItems(partAll);
            assertThat(answerable).isNotEmpty();
            assertContiguousDisplayNumbers(
                    answerable, expectedStartDisplay, expectedStartDisplay + answerable.size() - 1);
            expectedStartDisplay += answerable.size();
            for (AttemptItem item : answerable) {
                collectedItemIds.add(item.getId());
            }

            Map<VersionKey, JsonNode> snaps = loadSnapshots(partAll);
            List<AnswerChange> changes = buildScoredChanges(answerable, targets[idx], 1L, snaps);
            saveAnswersInBatches(student, attemptId, sid, changes);

            if (idx < 2) {
                MvcResult fin = performFinishPart(student, attemptId, part.getId(), sid, null);
                assertThat(fin.getResponse().getStatus()).isEqualTo(200);
                assertThat(json(fin).path("nextPart").path("state").asText()).isEqualTo("OPEN");
            } else {
                MvcResult sub =
                        performSubmit(
                                student, attemptId, "tsa-par-sub-" + UUID.randomUUID(), sid, null);
                assertThat(sub.getResponse().getStatus()).isEqualTo(200);
                assertThat(json(sub).path("state").asText()).isEqualTo("GRADING");
            }
        }
    }

    private List<AttemptItem> answerableItems(List<AttemptItem> all) {
        return all.stream()
                .filter(i -> i.getQuestionType() != QuestionType.QUESTION_SET)
                .toList();
    }

    private List<AnswerChange> buildScoredChanges(
            List<AttemptItem> answerable,
            int correctCount,
            long seq,
            Map<VersionKey, JsonNode> snaps) {
        assertThat(answerable.size()).isGreaterThanOrEqualTo(correctCount);
        List<AnswerChange> changes = new ArrayList<>(answerable.size());
        for (int i = 0; i < answerable.size(); i++) {
            AttemptItem item = answerable.get(i);
            AnswerValue value =
                    i < correctCount ? buildCorrectAnswer(item, snaps) : buildWrongAnswer(item, snaps);
            changes.add(new AnswerChange(item.getId(), seq, value));
        }
        return changes;
    }

    private static void assertContiguousDisplayNumbers(
            List<AttemptItem> items, int expectedFrom, int expectedTo) {
        List<Integer> actual = items.stream().map(AttemptItem::getDisplayNo).toList();
        List<Integer> expected = IntStream.rangeClosed(expectedFrom, expectedTo).boxed().toList();
        assertThat(actual).containsExactlyElementsOf(expected);
    }

    private static void pickAdditionalIds(
            List<AttemptItem> candidates, UUID alreadyPickedId, int needed, Set<UUID> sink) {
        int added = 0;
        for (AttemptItem item : candidates) {
            if (item.getId().equals(alreadyPickedId)) {
                continue;
            }
            if (added < needed) {
                sink.add(item.getId());
                added++;
            }
        }
        assertThat(added).isEqualTo(needed);
    }

    private static JsonNode findItemView(JsonNode itemsArray, UUID itemId) {
        String idText = itemId.toString();
        for (JsonNode item : itemsArray) {
            if (idText.equals(item.path("itemId").asText())) {
                return item;
            }
        }
        throw new AssertionError("AttemptItemView not found in state response: " + idText);
    }
}
