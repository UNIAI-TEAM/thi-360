package vn.unicom.thi360.attempt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MvcResult;
import vn.unicom.thi360.attempt.domain.AttemptState;
import vn.unicom.thi360.commerce.classassignment.application.AssignmentStartWindowSource;
import vn.unicom.thi360.commerce.classassignment.application.AssignmentStartWindowSource.Window;
import vn.unicom.thi360.commerce.spi.EntitlementPort;
import vn.unicom.thi360.identity.spi.Permissions;

class AttemptStartSourceDeadlineIT extends AbstractAttemptDsIT {
    @MockitoSpyBean AssignmentStartWindowSource windows;
    @Autowired EntitlementPort port;

    @Test
    void nativeAssignmentIsUnboundedAndSyntheticDeadlineBlocksNewStartsAtItsBoundary() throws Exception {
        var owner = createStudent("deadline-new");
        Assignment a = assign(owner, 2);
        assertThat(windows.resolve(a.id(), a.classId(), a.exam())).isInstanceOf(Window.Unbounded.class);
        var deadline = mutableClock.instant().plusSeconds(60);
        syntheticDeadline(a, deadline);
        var before = prepare(owner, a.entitlement());
        assertThat(before.path("attemptsLeft").intValue()).isEqualTo(2);
        for (Instant now : List.of(deadline, deadline.plusSeconds(1))) {
            mutableClock.setAt(now);
            assertThat(start(owner, a.entitlement(), before).getResponse().getStatus()).isEqualTo(409);
            assertThat(prepare(owner, a.entitlement()).path("attemptsLeft").intValue()).isZero();
        }
        assertThat(countEntitlementUsageForGrant(a.grant(), "RESERVED")).isZero();
        assertThat(dbCount(owner)).isZero();
    }

    @Test
    void attemptOpenedBeforeDeadlineResumesUsingItsOwnClock() throws Exception {
        var owner = createStudent("deadline-resume");
        Assignment a = assign(owner, 1);
        Instant deadline = mutableClock.instant().plusSeconds(2);
        syntheticDeadline(a, deadline);
        mutableClock.setAt(deadline.minusNanos(1));
        var proof = prepare(owner, a.entitlement());
        var started = start(owner, a.entitlement(), proof);
        assertThat(started.getResponse().getStatus()).isEqualTo(202);
        UUID id = UUID.fromString(json(started).path("attemptId").asText());
        var attempt = awaitTerminalStartState(id, AttemptState.IN_PROGRESS);
        mutableClock.setAt(deadline.plusSeconds(1));
        var resumed = start(owner, a.entitlement(), proof);
        assertThat(resumed.getResponse().getStatus()).isEqualTo(200);
        assertThat(json(resumed).path("attemptId").asText()).isEqualTo(id.toString());
        assertThat(attemptRepository.findById(id).orElseThrow().getStartedAt()).isEqualTo(attempt.getStartedAt());
        assertThat(dbCount(owner)).isOne();
    }

    @Test
    void compensationInheritsClassDeadlineAndUnverifiedSourceCannotSupplyAStart() throws Exception {
        var owner = createStudent("deadline-comp");
        Assignment a = assign(owner, 1);
        UUID used = UUID.randomUUID();
        port.reserve(owner, a.entitlement(), used);
        port.confirmUse(used);
        var adjustment = port.compensate(used, UUID.randomUUID(), "verified system fault");
        Instant deadline = mutableClock.instant().plusSeconds(1);
        syntheticDeadline(a, deadline);
        assertThat(port.describe(owner, a.entitlement()).grantId()).isEqualTo(adjustment.grantId());
        mutableClock.setAt(deadline);
        assertThat(port.describe(owner, a.entitlement()).grantId()).isNull();
        doReturn(new Window.Unverified()).when(windows).resolve(a.id(), a.classId(), a.exam());
        assertThat(prepare(owner, a.entitlement()).path("attemptsLeft").intValue()).isZero();
        assertThat(performStart(owner, UUID.randomUUID().toString(), a.entitlement(), null).getResponse().getStatus()).isEqualTo(409);
        assertThat(countEntitlementUsageForGrant(adjustment.grantId(), "RESERVED")).isZero();
    }

    private void syntheticDeadline(Assignment assignment, Instant deadline) {
        doReturn(new Window.Until(deadline)).when(windows).resolve(assignment.id(), assignment.classId(), assignment.exam());
    }

    private record Assignment(UUID id, UUID classId, UUID exam, UUID entitlement, UUID grant) {}

    private Assignment assign(UUID owner, int count) throws Exception {
        UUID exam = AttemptTestFixtures.dsExamId(jdbc, "DS-HSA-PART-MATH-MINI");
        var room = admin("/api/v1/admin/classes", Map.of("code", "EC" + UUID.randomUUID().toString().substring(0, 8),
                "name", "Exam window fixture"), 201);
        UUID classId = UUID.fromString(room.path("id").asText());
        admin("/api/v1/admin/classes/" + classId + "/members", Map.of("userIds", List.of(owner)), 200);
        var assigned = admin("/api/v1/admin/classes/" + classId + "/exam-assignments", Map.of("examIds", List.of(exam),
                "attemptsGranted", count, "resultView", "SCORE", "autoGrantNewMembers", false), 201);
        UUID id = UUID.fromString(assigned.at("/assignments/0/id").asText());
        return jdbc.queryForObject("""
                SELECT e.id, g.id FROM commerce.entitlement_grant g JOIN commerce.entitlement e ON e.id=g.entitlement_id
                WHERE g.class_assignment_id=? AND e.user_id=?
                """, (rs,n) -> new Assignment(id,classId,exam,rs.getObject(1,UUID.class),rs.getObject(2,UUID.class)), id, owner);
    }

    private JsonNode admin(String path, Object payload, int expected) throws Exception {
        var result = mockMvc.perform(post(path).with(asUser(Permissions.CLASS_MODIFY)).header("Idempotency-Key", UUID.randomUUID())
                .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsBytes(payload))).andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(expected);
        return json(result);
    }

    private JsonNode prepare(UUID owner, UUID entitlement) throws Exception {
        var result = performPrepare(owner, entitlement);
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        return json(result);
    }

    private MvcResult start(UUID user, UUID entitlement, JsonNode prep) throws Exception {
        return mockMvc.perform(post("/api/v1/me/attempts").with(AttemptTestFixtures.asExamUser(user, "learner"))
                .header("Idempotency-Key", UUID.randomUUID()).contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsBytes(Map.of("entitlementId", entitlement,
                        "preparationToken", prep.path("preparationToken").asText())))).andReturn();
    }

    private int dbCount(UUID owner) {
        return jdbc.queryForObject("SELECT count(*) FROM attempt.attempt WHERE user_id=?", Integer.class, owner);
    }
}
