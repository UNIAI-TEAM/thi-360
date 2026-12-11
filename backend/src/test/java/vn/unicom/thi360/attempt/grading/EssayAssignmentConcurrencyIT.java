package vn.unicom.thi360.attempt.grading;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;
import vn.unicom.thi360.attempt.api.FinalizeEssayRequest;
import vn.unicom.thi360.attempt.domain.EssayAssignment;
import vn.unicom.thi360.attempt.domain.EssayGrade;
import vn.unicom.thi360.attempt.domain.EssayGradeState;

class EssayAssignmentConcurrencyIT extends AbstractGradingOpsIT {

    @Test
    void bulkAssignRacingWithFinalizeNeverHalfAssigns() throws Exception {
        UUID st1 = createStudent("conc-asg-st1");
        UUID st2 = createStudent("conc-asg-st2");
        UUID st3 = createStudent("conc-asg-st3");
        UUID graderA = createEligibleGrader("conc-asg-a", "Giám khảo Được Giao", "conc.asg.a@test.local");
        UUID graderB = createEligibleGrader("conc-asg-b", "Giám khảo Đang Chốt", "conc.asg.b@test.local");
        UUID manager = createGraderAccount("conc-asg-m", "Quản Lý Đồng Thời", "conc.asg.m@test.local");

        EssaySubmission sub1 = submitBcaEssay(st1, "<p>Câu 1</p>");
        EssaySubmission sub2 = submitBcaEssay(st2, "<p>Câu 2 đua chốt</p>");
        EssaySubmission sub3 = submitBcaEssay(st3, "<p>Câu 3</p>");

        assertThat(performClaim(asModifyOnly(graderB, "grader.b"), sub2.essayItemId()).getResponse().getStatus())
                .isEqualTo(200);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch go = new CountDownLatch(1);
            Future<MvcResult> finalizeFut = pool.submit(() -> {
                ready.countDown();
                go.await();
                return performFinalize(
                        asModifyOnly(graderB, "grader.b"),
                        sub2.essayItemId(),
                        new FinalizeEssayRequest(null, null, new BigDecimal("12.00"), "Chốt đồng thời"));
            });
            Future<MvcResult> assignFut = pool.submit(() -> {
                ready.countDown();
                go.await();
                return performAssign(
                        asManageOnly(manager, "mgr"),
                        List.of(sub1.essayItemId(), sub2.essayItemId(), sub3.essayItemId()),
                        graderA,
                        null);
            });
            ready.await();
            go.countDown();

            MvcResult finRes = finalizeFut.get();
            MvcResult assignRes = assignFut.get();
            assertThat(assignRes.getResponse().getStatus()).isEqualTo(200);

            JsonNode results = json(assignRes).path("results");
            assertThat(results).hasSize(3);
            assertThat(results.get(0).path("outcome").asText()).isEqualTo("ASSIGNED");
            assertThat(results.get(2).path("outcome").asText()).isEqualTo("ASSIGNED");

            String midOutcome = results.get(1).path("outcome").asText();
            EssayAssignment a1 = essayAssignmentRepository.findById(sub1.essayItemId()).orElseThrow();
            EssayAssignment a2 = essayAssignmentRepository.findById(sub2.essayItemId()).orElseThrow();
            EssayAssignment a3 = essayAssignmentRepository.findById(sub3.essayItemId()).orElseThrow();
            EssayGrade g2 = essayGradeRepository.findByAttemptItemIdAndSupersededByIsNull(sub2.essayItemId())
                    .orElseThrow();

            assertThat(a1.getAssigneeId()).isEqualTo(graderA);
            assertThat(a3.getAssigneeId()).isEqualTo(graderA);

            if (finRes.getResponse().getStatus() == 200) {
                assertThat(midOutcome).isEqualTo("ESSAY_ALREADY_FINALIZED");
                assertThat(a2.getAssigneeId()).isNull();
                assertThat(g2.getState()).isEqualTo(EssayGradeState.FINAL);
            } else {
                assertThat(finRes.getResponse().getStatus()).isEqualTo(409);
                assertThat(midOutcome).isEqualTo("ASSIGNED");
                assertThat(a2.getAssigneeId()).isEqualTo(graderA);
                assertThat(g2.getState()).isEqualTo(EssayGradeState.DRAFT);
                assertThat(g2.getGraderId()).isEqualTo(graderA);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void bulkAssignThreeItemsWhenOneAlreadyFinalizedReturnsTwoAssignedOneFinalized() throws Exception {
        UUID st1 = createStudent("bulk-fin-st1");
        UUID st2 = createStudent("bulk-fin-st2");
        UUID st3 = createStudent("bulk-fin-st3");
        UUID graderA = createEligibleGrader("bulk-fin-a", "Giám khảo Giao Lô", "bulk.fin.a@test.local");
        UUID manager = createGraderAccount("bulk-fin-m", "Quản Lý Lô", "bulk.fin.m@test.local");

        EssaySubmission sub1 = submitBcaEssay(st1, "<p>Câu lô 1</p>");
        EssaySubmission sub2 = submitBcaEssay(st2, "<p>Câu lô 2 đã chốt</p>");
        EssaySubmission sub3 = submitBcaEssay(st3, "<p>Câu lô 3</p>");

        assertThat(performClaim(asModifyOnly(graderA, "grader.a"), sub2.essayItemId()).getResponse().getStatus())
                .isEqualTo(200);
        assertThat(performFinalize(
                asModifyOnly(graderA, "grader.a"),
                sub2.essayItemId(),
                new FinalizeEssayRequest(null, null, new BigDecimal("10.00"), "Đã chốt"))
                .getResponse().getStatus()).isEqualTo(200);

        MvcResult assignRes = performAssign(
                asManageOnly(manager, "mgr"),
                List.of(sub1.essayItemId(), sub2.essayItemId(), sub3.essayItemId()),
                graderA,
                null);
        assertThat(assignRes.getResponse().getStatus()).isEqualTo(200);
        JsonNode results = json(assignRes).path("results");
        assertThat(results).hasSize(3);
        assertThat(results.get(0).path("outcome").asText()).isEqualTo("ASSIGNED");
        assertThat(results.get(1).path("outcome").asText()).isEqualTo("ESSAY_ALREADY_FINALIZED");
        assertThat(results.get(2).path("outcome").asText()).isEqualTo("ASSIGNED");

        assertThat(essayAssignmentRepository.findById(sub1.essayItemId()).orElseThrow().getAssigneeId())
                .isEqualTo(graderA);
        assertThat(essayAssignmentRepository.findById(sub2.essayItemId()).orElseThrow().getAssigneeId())
                .isNull();
        assertThat(essayAssignmentRepository.findById(sub3.essayItemId()).orElseThrow().getAssigneeId())
                .isEqualTo(graderA);
    }
}
