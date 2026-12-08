package vn.unicom.thi360.attempt;

import vn.unicom.thi360.audit.TracePathHttp;
import org.junit.jupiter.api.extension.RegisterExtension;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import vn.unicom.thi360.attempt.api.AttemptChoiceController.ConfirmPartChoiceRequest;
import vn.unicom.thi360.attempt.api.CompensateAttemptRequest;
import vn.unicom.thi360.attempt.api.FaultAttemptRequest;
import vn.unicom.thi360.attempt.api.FinishPartRequest;
import vn.unicom.thi360.attempt.api.StartAttemptRequest;
import vn.unicom.thi360.attempt.domain.Attempt;
import vn.unicom.thi360.attempt.domain.AttemptEventType;
import vn.unicom.thi360.attempt.domain.AttemptState;
import vn.unicom.thi360.attempt.domain.EndReason;
import vn.unicom.thi360.attempt.domain.PartState;
import vn.unicom.thi360.commerce.entitlement.application.GrantOrderResult;
import vn.unicom.thi360.exam.spi.PaperSolverPort;
import vn.unicom.thi360.exam.spi.PaperGenerationException;
import vn.unicom.thi360.attempt.api.AttemptChoiceController.RetryPartRequest;
import vn.unicom.thi360.attempt.application.AttemptLifecycleService;
import vn.unicom.thi360.attempt.application.PartGenerationRetryWorker;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.outbox.OutboxRelay;

class CompensationTraceIT extends AbstractAttemptDsIT {

    @MockitoSpyBean private PaperSolverPort solver;
    @Autowired private AttemptLifecycleService lifecycle;
    @Autowired private OutboxRelay outboxRelay;
    @RegisterExtension final TracePathHttp trace = new TracePathHttp("AUDIT.VIEW","ORDER.VIEW","CLASS.VIEW","ATTEMPT.VIEW");
    @Test void verifiedFaultLinksOnlyTheReplacementGrant() throws Exception {
        produceCompensation();
    }

    record CompensationPath(UUID forward, UUID adjustment, UUID grant, UUID reverse, UUID original) {}
    CompensationPath produceCompensation() throws Exception {
        UUID student = createStudent("ops-comp-student");
        UUID operator = createManager("ops-comp-admin");
        GrantOrderResult.Line grant = grant(student, "DS-HSA-FULL-MINI", 1, List.of());
        Attempt attempt = startAndAwaitOpen(student, UUID.randomUUID().toString(), grant.entitlementId(), null);
        UUID sessionId = claimSession(student, attempt.getId());
        UUID evidence = exhaustSelectedPart(student, attempt, sessionId);
        lifecycle.closeAttempt(attempt.getId(), EndReason.FAULT_CLOSED, mutableClock.instant());
        drainAllOutbox();

        // Mark fault
        assertThat(mockMvc.perform(post("/api/v1/admin/attempts/{id}/fault", attempt.getId())
                        .with(asUser(operator, "ops", Permissions.ATTEMPT_COMPENSATE))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new FaultAttemptRequest("Lỗi hệ thống", evidence))))
                .andReturn().getResponse().getStatus()).isEqualTo(200);

        // Compensate -> 200 + 1 COMPENSATION grant + COMPENSATED event + student result updated
        MvcResult compRes = mockMvc.perform(
                        post("/api/v1/admin/attempts/{id}/compensate", attempt.getId())
                                .with(asUser(operator, "ops", Permissions.ATTEMPT_COMPENSATE))
                                .header("Idempotency-Key", UUID.randomUUID().toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(new CompensateAttemptRequest("Cấp bù sự cố"))))
                .andReturn();
        assertThat(compRes.getResponse().getStatus()).isEqualTo(200);
        JsonNode compJson = json(compRes);
        UUID replacement=UUID.fromString(compJson.required("grantId").asText());
        drainAllOutbox();
        UUID event=jdbc.queryForObject("select id from audit.audit_event where action='ATTEMPT_COMPENSATED' and target_id=?",UUID.class,attempt.getId().toString());
        UUID adjustment=jdbc.queryForObject("select id from attempt.attempt_event where attempt_id=? and type='COMPENSATED'",UUID.class,attempt.getId());
        String via=TracePathHttp.edge(trace.chain(mockMvc,event,"FORWARD","COMPENSATION",null),adjustment);
        TracePathHttp.edge(trace.chain(mockMvc,event,"FORWARD","GRANT",null,via),replacement);
        var prepared = performPrepare(student, grant.entitlementId());
        assertThat(prepared.getResponse().getStatus()).isEqualTo(200);
        String token = json(prepared).required("preparationToken").textValue();
        assertThat(token).isNotBlank();
        var start = mockMvc.perform(post("/api/v1/me/attempts")
                        .with(AttemptTestFixtures.asExamUser(student, "learner"))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(
                                new StartAttemptRequest(grant.entitlementId(), null, token))))
                .andReturn();
        assertThat(start.getResponse().getStatus()).isEqualTo(202);
        UUID usedId = UUID.fromString(json(start).required("attemptId").textValue());
        var used = awaitTerminalStartState(usedId, AttemptState.IN_PROGRESS);
        assertThat(used.getGrantId()).isEqualTo(replacement);
        UUID secondSession=claimSession(student,used.getId());
        UUID secondFault=exhaustSelectedPart(student,used,secondSession);
        lifecycle.closeAttempt(used.getId(),EndReason.FAULT_CLOSED,mutableClock.instant());
        mockMvc.perform(post("/api/v1/admin/attempts/{id}/fault",used.getId())
                .with(asUser(operator,"ops",Permissions.ATTEMPT_COMPENSATE)).contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsBytes(new FaultAttemptRequest("Recorded fault",secondFault))))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
        drainAllOutbox();
        UUID secondEvent=jdbc.queryForObject("select id from audit.audit_event where action='ATTEMPT_FAULT_MARKED' and target_id=?",UUID.class,used.getId().toString());
        String debit=TracePathHttp.edge(trace.chain(mockMvc,secondEvent,"REVERSE","GRANT",null),replacement);
        String adjustmentStep=TracePathHttp.edge(trace.chain(mockMvc,secondEvent,"REVERSE","COMPENSATION",null,debit),adjustment);
        TracePathHttp.edge(trace.chain(mockMvc,secondEvent,"REVERSE","ATTEMPT",null,debit,adjustmentStep),attempt.getId());
        return new CompensationPath(event,adjustment,replacement,secondEvent,attempt.getId());

    }
    private UUID exhaustSelectedPart(UUID learner, Attempt attempt, UUID session) throws Exception {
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

    private void drainAllOutbox() {
        int batch;
        do {
            batch = outboxRelay.relayBatch(500);
        } while (batch > 0);
    }
}
