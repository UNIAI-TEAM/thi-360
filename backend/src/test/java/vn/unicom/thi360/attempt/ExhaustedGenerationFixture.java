package vn.unicom.thi360.attempt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.util.List;
import java.util.UUID;
import vn.unicom.thi360.attempt.api.AttemptChoiceController.ConfirmPartChoiceRequest;
import vn.unicom.thi360.attempt.api.FinishPartRequest;
import vn.unicom.thi360.attempt.domain.Attempt;
import vn.unicom.thi360.attempt.domain.AttemptEventType;
import vn.unicom.thi360.attempt.domain.PartState;
import vn.unicom.thi360.exam.spi.PaperSolverPort;
import vn.unicom.thi360.exam.spi.PaperGenerationException;
import vn.unicom.thi360.attempt.api.AttemptChoiceController.RetryPartRequest;
import vn.unicom.thi360.attempt.application.PartGenerationRetryWorker;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** Only the selected part's solver fails. The normal attempt pipeline records the errors. */
abstract class ExhaustedGenerationFixture extends AbstractAttemptDsIT {
    @MockitoSpyBean private PaperSolverPort solver;

    protected UUID exhaustSelectedPart(UUID learner, Attempt attempt, UUID session) throws Exception {
        var parts = attemptPartRepository.findByAttemptIdOrderByOrdAsc(attempt.getId());
        for (int i = 0; i < 2; i++) {
            assertThat(performFinishPart(learner, attempt.getId(), parts.get(i).getId(), session,
                    new FinishPartRequest(List.of())).getResponse().getStatus()).isEqualTo(200);
        }
        var part = awaitPartState(parts.get(2).getId(), PartState.AWAITING_CHOICE);
        doThrow(new PaperGenerationException(PaperGenerationException.Reason.GENERATION_TIMEOUT, "fixture solver timeout"))
                .when(solver).generate(eq(attempt.getExamId()), eq(attempt.getExamVersionNo()),
                        eq(List.of(part.getPartCode())), any(), anyLong(), any());
        try {
            assertThat(performChoice(learner, attempt.getId(), part.getId(), UUID.randomUUID().toString(),
                    session, new ConfirmPartChoiceRequest("ANH", null)).getResponse().getStatus()).isEqualTo(202);
            awaitPartState(part.getId(), PartState.GENERATION_FAILED);
            for (var delay : PartGenerationRetryWorker.RETRY_DELAYS) {
                mutableClock.advance(delay);
                assertThat(performRetry(learner, attempt.getId(), part.getId(), UUID.randomUUID().toString(),
                        session, new RetryPartRequest(null)).getResponse().getStatus()).isEqualTo(202);
                awaitPartState(part.getId(), PartState.GENERATION_FAILED);
            }
            return attemptEventRepository.findByAttemptIdOrderByAtAscIdAsc(attempt.getId()).stream()
                    .filter(e -> e.getType() == AttemptEventType.GENERATION_FAILED && part.getId().equals(e.getPartId()))
                    .filter(e -> ((Number)e.getData().get("generationTries")).intValue() > PartGenerationRetryWorker.RETRY_DELAYS.size())
                    .findFirst().orElseThrow().getId();
        } finally {
            reset(solver);
        }
    }
}
