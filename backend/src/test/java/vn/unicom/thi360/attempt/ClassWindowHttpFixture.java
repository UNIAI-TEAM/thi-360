package vn.unicom.thi360.attempt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import vn.unicom.thi360.identity.spi.Permissions;

public abstract class ClassWindowHttpFixture extends AbstractAttemptDsIT {
    protected JsonNode card(UUID owner, UUID entitlement) throws Exception {
        var response = mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/v1/me/exams")
                .with(AttemptTestFixtures.asExamUser(owner, "learner"))).andReturn();
        assertThat(response.getResponse().getStatus()).isEqualTo(200);
        for (var item : json(response).required("items"))
            if (item.required("entitlementId").asText().equals(entitlement.toString())) return item;
        throw new AssertionError("Missing class entitlement card");
    }
    protected record Assignment(UUID id, UUID classId, UUID exam, UUID entitlement, UUID grant) {}

    protected Assignment assign(UUID owner, int count) throws Exception {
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

    protected JsonNode prepare(UUID owner, UUID entitlement) throws Exception {
        var result = performPrepare(owner, entitlement);
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        return json(result);
    }

    protected MvcResult start(UUID user, UUID entitlement, JsonNode prep) throws Exception {
        return mockMvc.perform(post("/api/v1/me/attempts").with(AttemptTestFixtures.asExamUser(user, "learner"))
                .header("Idempotency-Key", UUID.randomUUID()).contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsBytes(Map.of("entitlementId", entitlement,
                        "preparationToken", prep.path("preparationToken").asText())))).andReturn();
    }

    protected int dbCount(UUID owner) {
        return jdbc.queryForObject("SELECT count(*) FROM attempt.attempt WHERE user_id=?", Integer.class, owner);
    }
}
