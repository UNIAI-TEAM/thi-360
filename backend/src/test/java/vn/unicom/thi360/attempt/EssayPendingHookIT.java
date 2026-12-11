package vn.unicom.thi360.attempt;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MvcResult;
import vn.unicom.thi360.attempt.api.FinalAnswerChange;
import vn.unicom.thi360.attempt.api.FinishPartRequest;
import vn.unicom.thi360.attempt.api.SubmitAttemptRequest;
import vn.unicom.thi360.attempt.application.AttemptGradingService;
import vn.unicom.thi360.attempt.application.EssayPendingListener;
import vn.unicom.thi360.attempt.domain.AnswerValue;
import vn.unicom.thi360.attempt.domain.Attempt;
import vn.unicom.thi360.attempt.domain.AttemptItem;
import vn.unicom.thi360.attempt.domain.AttemptPart;
import vn.unicom.thi360.attempt.domain.AttemptState;
import vn.unicom.thi360.attempt.domain.ItemOutcome;
import vn.unicom.thi360.attempt.domain.PartState;
import vn.unicom.thi360.commerce.entitlement.application.GrantOrderResult;
import vn.unicom.thi360.questionbank.spi.QuestionType;
import vn.unicom.thi360.shared.ids.Ids;

@Import(EssayPendingHookIT.RecordingListenerConfig.class)
class EssayPendingHookIT extends AbstractAttemptDsIT {

    private static final String ESSAY_PENDING_TOPIC = "attempt.essay-pending";

    @Autowired private AttemptGradingService attemptGradingService;
    @Autowired private RecordingListener recordingListener;

    @BeforeEach
    void resetListener() {
        recordingListener.reset();
    }

    @Test
    void autoGradingPublishesSingleOutboxEventForNonBlankEssaysOnly() throws Exception {
        SubmittedEssays submitted = submitAttemptWithTwoNonBlankAndOneBlankEssay("essay-hook-ac3");

        attemptGradingService.gradeFinishedAttempt(submitted.attemptId());

        Attempt graded = attemptRepository.findById(submitted.attemptId()).orElseThrow();
        assertThat(graded.getState()).isEqualTo(AttemptState.PENDING_REVIEW);
        assertThat(attemptItemRepository.findById(submitted.essay1Id()).orElseThrow().getOutcome())
                .isEqualTo(ItemOutcome.PENDING_REVIEW);
        assertThat(attemptItemRepository.findById(submitted.essay2Id()).orElseThrow().getOutcome())
                .isEqualTo(ItemOutcome.PENDING_REVIEW);
        assertThat(attemptItemRepository.findById(submitted.blankEssayId()).orElseThrow().getOutcome())
                .isEqualTo(ItemOutcome.BLANK);

        Integer outboxCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM shared.outbox_event WHERE topic = ? AND payload->>'attemptId' = ?",
                Integer.class,
                ESSAY_PENDING_TOPIC,
                submitted.attemptId().toString());
        int count = outboxCount == null ? 0 : outboxCount;
        assertThat(count)
                .withFailMessage("expected 1 outbox event attempt.essay-pending but found %d", count)
                .isEqualTo(1);

        String payloadText = jdbc.queryForObject(
                "SELECT payload::text FROM shared.outbox_event WHERE topic = ? AND payload->>'attemptId' = ?",
                String.class,
                ESSAY_PENDING_TOPIC,
                submitted.attemptId().toString());
        JsonNode payload = objectMapper.readTree(payloadText);
        assertThat(payload.path("attemptId").asText()).isEqualTo(submitted.attemptId().toString());
        List<String> emittedItemIds = new ArrayList<>();
        for (JsonNode node : payload.path("itemIds")) {
            emittedItemIds.add(node.asText());
        }
        assertThat(emittedItemIds).containsExactly(submitted.essay1Id().toString(), submitted.essay2Id().toString());
        assertThat(emittedItemIds).doesNotContain(submitted.blankEssayId().toString());

        assertThat(recordingListener.callsFor(submitted.attemptId())).hasSize(1);
        assertThat(recordingListener.callsFor(submitted.attemptId()).getFirst())
                .containsExactly(submitted.essay1Id(), submitted.essay2Id());

        attemptGradingService.gradeFinishedAttempt(submitted.attemptId());
        Integer afterSecondCall = jdbc.queryForObject(
                "SELECT COUNT(*) FROM shared.outbox_event WHERE topic = ? AND payload->>'attemptId' = ?",
                Integer.class,
                ESSAY_PENDING_TOPIC,
                submitted.attemptId().toString());
        assertThat(afterSecondCall).isEqualTo(1);
        assertThat(recordingListener.callsFor(submitted.attemptId())).hasSize(1);

        jdbc.update("UPDATE attempt.attempt SET state = 'GRADING' WHERE id = ?", submitted.attemptId());
        attemptGradingService.gradeFinishedAttempt(submitted.attemptId());

        Integer afterReplay = jdbc.queryForObject(
                "SELECT COUNT(*) FROM shared.outbox_event WHERE topic = ? AND payload->>'attemptId' = ?",
                Integer.class,
                ESSAY_PENDING_TOPIC,
                submitted.attemptId().toString());
        assertThat(afterReplay).isEqualTo(1);
        assertThat(recordingListener.callsFor(submitted.attemptId())).hasSize(1);
    }

    private SubmittedEssays submitAttemptWithTwoNonBlankAndOneBlankEssay(String label) throws Exception {
        UUID student = createStudent(label);
        GrantOrderResult.Line grant = grant(student, "DS-BCA-FULL-MINI", 2, List.of());
        Attempt attempt = startAndAwaitOpen(student, label, grant.entitlementId());
        UUID sessionId = claimSession(student, attempt.getId());

        List<AttemptPart> parts = attemptPartRepository.findByAttemptIdOrderByOrdAsc(attempt.getId());
        List<AttemptItem> part0Items = attemptItemRepository.findByPartIdOrderByOrdAsc(parts.getFirst().getId());
        AttemptItem essay1 = part0Items.stream()
                .filter(i -> i.getQuestionType() == QuestionType.ESSAY)
                .findFirst()
                .orElseThrow();
        int maxOrd = part0Items.stream().mapToInt(AttemptItem::getOrd).max().orElse(0);
        int maxDisplayNo = part0Items.stream()
                .map(AttemptItem::getDisplayNo)
                .filter(n -> n != null)
                .mapToInt(Integer::intValue)
                .max()
                .orElse(0);

        AttemptItem essay2 = AttemptItem.create(
                Ids.newId(),
                attempt.getId(),
                essay1.getPartId(),
                essay1.getSubjectItemId(),
                essay1.getSectionId(),
                essay1.getComponentCode(),
                essay1.getBlockId(),
                essay1.getParentItemId(),
                maxOrd + 1,
                maxDisplayNo + 1,
                essay1.getUnitCount(),
                essay1.getQuestionId(),
                essay1.getQuestionVersionNo(),
                QuestionType.ESSAY,
                essay1.getPointsMax(),
                List.of());
        AttemptItem blankEssay = AttemptItem.create(
                Ids.newId(),
                attempt.getId(),
                essay1.getPartId(),
                essay1.getSubjectItemId(),
                essay1.getSectionId(),
                essay1.getComponentCode(),
                essay1.getBlockId(),
                essay1.getParentItemId(),
                maxOrd + 2,
                maxDisplayNo + 2,
                essay1.getUnitCount(),
                essay1.getQuestionId(),
                essay1.getQuestionVersionNo(),
                QuestionType.ESSAY,
                essay1.getPointsMax(),
                List.of());
        attemptItemRepository.saveAll(List.of(essay2, blankEssay));

        List<FinalAnswerChange> part0Finals = List.of(
                new FinalAnswerChange(essay1.getId(), 1L, new AnswerValue.Essay("<p>Bài viết tự luận 1</p>", 5)),
                new FinalAnswerChange(essay2.getId(), 1L, new AnswerValue.Essay("<p>Bài viết tự luận 2</p>", 5)),
                new FinalAnswerChange(blankEssay.getId(), 1L, new AnswerValue.Essay("<p>&nbsp;</p>", 0)));

        for (int idx = 0; idx < parts.size() - 1; idx++) {
            AttemptPart p = parts.get(idx);
            MvcResult fin = performFinishPart(
                    student,
                    attempt.getId(),
                    p.getId(),
                    sessionId,
                    new FinishPartRequest(idx == 0 ? part0Finals : List.of()));
            assertThat(fin.getResponse().getStatus()).isEqualTo(200);
        }
        AttemptPart lastPart = attemptPartRepository.findById(parts.getLast().getId()).orElseThrow();
        if (lastPart.getState() == PartState.AWAITING_CHOICE) {
            confirmChoiceAndAwaitOpen(student, attempt.getId(), lastPart.getId(), sessionId, "CA2");
        }
        MvcResult submitRes = performSubmit(
                student,
                attempt.getId(),
                UUID.randomUUID().toString(),
                sessionId,
                new SubmitAttemptRequest(List.of()));
        assertThat(submitRes.getResponse().getStatus()).isEqualTo(200);
        return new SubmittedEssays(attempt.getId(), essay1.getId(), essay2.getId(), blankEssay.getId());
    }

    private record SubmittedEssays(UUID attemptId, UUID essay1Id, UUID essay2Id, UUID blankEssayId) {}

    @TestConfiguration(proxyBeanMethods = false)
    static class RecordingListenerConfig {
        @Bean
        RecordingListener recordingEssayPendingListener(JdbcTemplate jdbc) {
            return new RecordingListener(jdbc);
        }
    }

    static class RecordingListener implements EssayPendingListener {

        private final JdbcTemplate jdbc;
        private final List<Call> calls = new CopyOnWriteArrayList<>();

        RecordingListener(JdbcTemplate jdbc) {
            this.jdbc = jdbc;
        }

        @Override
        public void onPending(Attempt attempt, List<AttemptItem> pendingItems, Instant now) {
            List<UUID> ids = pendingItems.stream().map(AttemptItem::getId).toList();
            calls.add(new Call(attempt.getId(), ids));
            for (UUID itemId : ids) {
                jdbc.update("""
                        INSERT INTO attempt.essay_ai_draft (item_id, auto_decision, auto_decided_at, state, updated_at)
                        VALUES (?, 'REQUESTED', ?, 'NONE', ?)
                        ON CONFLICT (item_id) DO NOTHING
                        """, itemId, java.sql.Timestamp.from(now), java.sql.Timestamp.from(now));
            }
        }

        void reset() {
            calls.clear();
        }

        List<List<UUID>> callsFor(UUID attemptId) {
            return calls.stream()
                    .filter(c -> c.attemptId().equals(attemptId))
                    .map(Call::itemIds)
                    .toList();
        }

        private record Call(UUID attemptId, List<UUID> itemIds) {}
    }
}
