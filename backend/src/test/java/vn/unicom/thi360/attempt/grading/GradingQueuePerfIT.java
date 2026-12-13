package vn.unicom.thi360.attempt.grading;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.fasterxml.jackson.databind.JsonNode;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;
import vn.unicom.thi360.attempt.domain.AttemptItem;
import vn.unicom.thi360.shared.ids.Ids;

@Tag("perf")
class GradingQueuePerfIT extends AbstractGradingOpsIT {

    private static final int TOTAL_ITEMS = 10_000;
    private static final int WARMUP_RUNS = 3;
    private static final int MEASURED_RUNS = 25;

    @Test
    void queueTenThousandItemsWithOverdueAssigneeAiFiltersUnder500msP95() throws Exception {
        UUID student = createStudent("perf-queue-st");
        UUID graderA = createEligibleGrader("perf-queue-a", "Giám khảo Perf A", "perf.a@test.local");
        UUID graderB = createEligibleGrader("perf-queue-b", "Giám khảo Perf B", "perf.b@test.local");
        UUID manager = createGraderAccount("perf-queue-m", "Quản Lý Perf", "perf.m@test.local");

        EssaySubmission seed = submitBcaEssay(student, "<p>Bài mẫu perf</p>");
        AttemptItem template = attemptItemRepository.findById(seed.essayItemId()).orElseThrow();
        Instant now = mutableClock.instant();
        Timestamp pastDue = Timestamp.from(now.minus(Duration.ofHours(2)));
        Timestamp futureDue = Timestamp.from(now.plus(Duration.ofDays(2)));
        Timestamp slaStart = Timestamp.from(now.minus(Duration.ofDays(4)));
        Timestamp nowTs = Timestamp.from(now);

        List<Object[]> itemRows = new ArrayList<>(TOTAL_ITEMS);
        List<Object[]> assignmentRows = new ArrayList<>(TOTAL_ITEMS);
        List<Object[]> aiRows = new ArrayList<>(TOTAL_ITEMS / 2);

        for (int i = 0; i < TOTAL_ITEMS; i++) {
            UUID itemId = Ids.newId();
            itemRows.add(new Object[] {
                itemId,
                seed.attemptId(),
                template.getPartId(),
                template.getSubjectItemId(),
                template.getSectionId(),
                template.getComponentCode(),
                template.getBlockId(),
                template.getOrd() + 1000 + i,
                i + 1,
                template.getQuestionId(),
                template.getQuestionVersionNo()
            });

            UUID assignee = (i % 3 == 0) ? graderA : (i % 3 == 1 ? graderB : null);
            Timestamp due = (i % 2 == 0) ? pastDue : futureDue;
            assignmentRows.add(new Object[] {
                itemId,
                assignee,
                assignee != null ? manager : null,
                assignee != null ? nowTs : null,
                slaStart,
                due
            });

            if (i % 4 == 0) {
                aiRows.add(new Object[] {
                    itemId,
                    nowTs,
                    "READY",
                    "{\"criteria\":[],\"points\":6,\"summary\":\"low\",\"confidence\":\"LOW\"}",
                    nowTs
                });
            } else if (i % 4 == 2) {
                aiRows.add(new Object[] {
                    itemId,
                    nowTs,
                    "FAILED",
                    null,
                    nowTs
                });
            }
        }

        jdbc.batchUpdate(
                """
                INSERT INTO attempt.attempt_item (
                    id, attempt_id, part_id, subject_item_id, section_id, component_code, block_id,
                    ord, display_no, unit_count, question_id, question_version_no, question_type,
                    points_max, in_scope, answer, answer_seq, flagged, outcome, grading_detail, version
                )
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 1, ?, ?, 'ESSAY', 10.0000, true, '{"type":"ESSAY","html":"<p>perf</p>","wordCount":1}'::jsonb, 1, false, 'PENDING_REVIEW', '{"wordCount":1}'::jsonb, 0)
                """,
                itemRows);

        jdbc.batchUpdate(
                """
                INSERT INTO attempt.essay_assignment (
                    item_id, assignee_id, assigned_by, assigned_at, round, sla_start_at, due_at, version
                )
                VALUES (?, ?, ?, ?, 'FIRST', ?, ?, 0)
                """,
                assignmentRows);

        jdbc.batchUpdate(
                """
                INSERT INTO attempt.essay_ai_draft (
                    item_id, auto_decision, auto_decided_at, state, draft, version, updated_at
                )
                VALUES (?, 'REQUESTED', ?, ?, ?::jsonb, 0, ?)
                """,
                aiRows);

        for (int i = 0; i < WARMUP_RUNS; i++) {
            MvcResult res = mockMvc.perform(
                            get("/api/v1/admin/grading/items")
                                    .param("overdue", "true")
                                    .param("assignee", graderA.toString())
                                    .param("ai", "UNCERTAIN")
                                    .param("sort", "due")
                                    .param("size", "20")
                                    .with(asManageOnly(manager, "mgr")))
                    .andReturn();
            assertThat(res.getResponse().getStatus()).isEqualTo(200);
        }

        List<Double> latenciesMs = new ArrayList<>(MEASURED_RUNS);
        long matchedTotal = 0L;
        for (int i = 0; i < MEASURED_RUNS; i++) {
            long start = System.nanoTime();
            MvcResult res = mockMvc.perform(
                            get("/api/v1/admin/grading/items")
                                    .param("overdue", "true")
                                    .param("assignee", graderA.toString())
                                    .param("ai", "UNCERTAIN")
                                    .param("sort", "due")
                                    .param("size", "20")
                                    .with(asManageOnly(manager, "mgr")))
                    .andReturn();
            double elapsedMs = (System.nanoTime() - start) / 1_000_000.0;
            assertThat(res.getResponse().getStatus()).isEqualTo(200);
            JsonNode body = json(res);
            matchedTotal = body.path("totalItems").asLong();
            latenciesMs.add(elapsedMs);
        }

        Collections.sort(latenciesMs);
        int p95Index = (int) Math.ceil(0.95 * latenciesMs.size()) - 1;
        double p95Ms = latenciesMs.get(Math.max(0, p95Index));
        System.out.printf(
                "GradingQueuePerfIT: totalSeeded=%d matched=%d runs=%d p50=%.2fms p95=%.2fms max=%.2fms%n",
                TOTAL_ITEMS,
                matchedTotal,
                MEASURED_RUNS,
                latenciesMs.get(latenciesMs.size() / 2),
                p95Ms,
                latenciesMs.getLast());

        assertThat(matchedTotal).isGreaterThan(0L);
        assertThat(p95Ms).as("p95 latency must be < 500ms").isLessThan(500.0);
    }
}
