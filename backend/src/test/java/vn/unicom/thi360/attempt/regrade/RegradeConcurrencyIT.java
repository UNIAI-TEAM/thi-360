package vn.unicom.thi360.attempt.regrade;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;
import vn.unicom.thi360.attempt.api.RegradeDecisionRequest.Decision;
import vn.unicom.thi360.attempt.domain.grading.RegradeState;
import vn.unicom.thi360.identity.spi.Permissions;

class RegradeConcurrencyIT extends AbstractRegradeIT {

    @Test
    void twoConcurrentApprovalsSucceedOnceAndSecondGetsVersionConflict() throws Exception {
        UUID student = createStudent("conc-s1");
        UUID graderA = createEligibleGrader("conc-a1", "Giám khảo A1", "conc-a1@thi360.test");
        UUID graderB = createEligibleGrader("conc-b1", "Giám khảo B1", "conc-b1@thi360.test");
        UUID manager1 = createManageAccount("conc-m1", "Quản lý 1", "conc-m1@thi360.test");
        UUID manager2 = createManageAccount("conc-m2", "Quản lý 2", "conc-m2@thi360.test");

        EssaySubmission sub = submitBcaEssay(student, "<p>Bài làm đua duyệt song song</p>");
        claimAndFinalize(graderA, sub.essayItemId(), "7", "Chấm lần 1");

        MvcResult reqRes = requestStaffRegrade(
                graderA, sub.attemptId(), List.of(sub.essayItemId()), "Yêu cầu đua duyệt song song");
        assertThat(reqRes.getResponse().getStatus()).isEqualTo(200);
        UUID caseId = UUID.fromString(json(reqRes).path("id").asText());
        long version = json(reqRes).path("version").asLong();

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch go = new CountDownLatch(1);
            Future<MvcResult> f1 = pool.submit(() -> {
                ready.countDown();
                go.await();
                return decideStaffRegrade(
                        asUser(manager1, "m1", Permissions.GRADING_MANAGE),
                        caseId,
                        Decision.APPROVE,
                        graderB,
                        null,
                        version);
            });
            Future<MvcResult> f2 = pool.submit(() -> {
                ready.countDown();
                go.await();
                return decideStaffRegrade(
                        asUser(manager2, "m2", Permissions.GRADING_MANAGE),
                        caseId,
                        Decision.APPROVE,
                        graderB,
                        null,
                        version);
            });
            ready.await();
            go.countDown();

            List<MvcResult> results = List.of(f1.get(), f2.get());
            assertThat(results.stream().filter(r -> r.getResponse().getStatus() == 200)).hasSize(1);
            List<MvcResult> conflicts = results.stream().filter(r -> r.getResponse().getStatus() == 409).toList();
            assertThat(conflicts).hasSize(1);
            assertThat(json(conflicts.getFirst()).path("code").asText()).isEqualTo("VERSION_CONFLICT");

            Integer activeCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM attempt.essay_grade WHERE attempt_item_id = ? AND superseded_by IS NULL",
                    Integer.class,
                    sub.essayItemId());
            assertThat(activeCount).isEqualTo(1);
            assertThat(regradeCaseRepository.findById(caseId).orElseThrow().getState())
                    .isEqualTo(RegradeState.APPROVED);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void concurrentApproveAndRejectAllowExactlyOneWinner() throws Exception {
        UUID student = createStudent("conc-s2");
        UUID graderA = createEligibleGrader("conc-a2", "Giám khảo A2", "conc-a2@thi360.test");
        UUID graderB = createEligibleGrader("conc-b2", "Giám khảo B2", "conc-b2@thi360.test");
        UUID manager1 = createManageAccount("conc-m3", "Quản lý 3", "conc-m3@thi360.test");
        UUID manager2 = createManageAccount("conc-m4", "Quản lý 4", "conc-m4@thi360.test");

        EssaySubmission sub = submitBcaEssay(student, "<p>Bài làm đua duyệt và từ chối</p>");
        claimAndFinalize(graderA, sub.essayItemId(), "6", "Chấm lần 1");

        MvcResult appealRes = submitAppeal(
                student,
                sub.attemptId(),
                List.of(sub.essayItemId()),
                "Em xin phúc khảo câu tự luận để được xem xét lại điểm",
                "idem-conc-2");
        assertThat(appealRes.getResponse().getStatus()).isEqualTo(200);
        UUID caseId = regradeCaseRepository.findOpenByAttemptId(sub.attemptId()).orElseThrow().getId();
        long version = regradeCaseRepository.findById(caseId).orElseThrow().getVersion();

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch go = new CountDownLatch(1);
            Future<MvcResult> approveFut = pool.submit(() -> {
                ready.countDown();
                go.await();
                return decideAppeal(
                        asUser(manager1, "m3", Permissions.GRADING_MANAGE),
                        caseId,
                        Decision.APPROVE,
                        graderB,
                        null,
                        version);
            });
            Future<MvcResult> rejectFut = pool.submit(() -> {
                ready.countDown();
                go.await();
                return decideAppeal(
                        asUser(manager2, "m4", Permissions.GRADING_MANAGE),
                        caseId,
                        Decision.REJECT,
                        null,
                        "Điểm đã phù hợp",
                        version);
            });
            ready.await();
            go.countDown();

            List<MvcResult> results = List.of(approveFut.get(), rejectFut.get());
            assertThat(results.stream().filter(r -> r.getResponse().getStatus() == 200)).hasSize(1);
            List<MvcResult> conflicts = results.stream().filter(r -> r.getResponse().getStatus() == 409).toList();
            assertThat(conflicts).hasSize(1);
            assertThat(json(conflicts.getFirst()).path("code").asText()).isEqualTo("VERSION_CONFLICT");

            RegradeState finalState = regradeCaseRepository.findById(caseId).orElseThrow().getState();
            assertThat(finalState).isIn(RegradeState.APPROVED, RegradeState.REJECTED);
        } finally {
            pool.shutdownNow();
        }
    }
}
