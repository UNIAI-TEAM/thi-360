package vn.unicom.thi360.attempt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import vn.unicom.thi360.commerce.spi.EntitlementPort;
import vn.unicom.thi360.exam.spi.PublishedExamPort;
import vn.unicom.thi360.exam.spi.PublishedExamPort.ServingExam;
import vn.unicom.thi360.exam.spi.PublishedExamPort.ServingPath;

class DepletedPurchasePrepareIT extends AbstractAttemptDsIT {
    @Autowired EntitlementPort port;
    @MockitoSpyBean PublishedExamPort servingSource;

    @Test
    void lastPurchaseKeepsItsCardRangeButCannotPrepareOrCreateUsage() throws Exception {
        UUID owner = createStudent("p31-depleted");
        String code = "DS-SPT-INFORMATICS-MINI";
        var a = grant(owner, code, 1, List.of("CS"));
        var b = grant(owner, code, 1, List.of("ICT"));
        ServingExam source = servingSource.findServing(a.examId()).orElseThrow();
        var paths = source.servingPaths().stream().map(p -> {
            boolean second = p.choices().stream().anyMatch(c -> c.code().equals("ICT"));
            return new ServingPath(p.pathId(), p.versionNo(), p.choices(), second ? 50 : 48, p.maxPoints(),
                    second ? 75 : 60, p.parts(), p.combinations());
        }).toList();
        doReturn(Optional.of(new ServingExam(a.examId(), source.status(), source.version(), paths)))
                .when(servingSource).findServing(a.examId());
        JsonNode before = card(owner, a.entitlementId());
        assertRange(before, 48, 60, 2);
        for (var grant : List.of(a, b)) {
            UUID consumed = UUID.randomUUID();
            assertThat(port.reserve(owner, a.entitlementId(), consumed).grantId()).isEqualTo(grant.grantId());
            port.confirmUse(consumed);
        }
        assertRange(card(owner, b.entitlementId()), 50, 75, 0);
        int usageBefore = usage(b.entitlementId());
        assertThat(usageBefore).isEqualTo(2);
        var prepared = performPrepare(owner, b.entitlementId());
        assertThat(prepared.getResponse().getStatus()).isEqualTo(200);
        assertThat(json(prepared).path("attemptsLeft").asInt()).isZero();
        assertThat(json(prepared).hasNonNull("preparationToken")).isFalse();
        assertThat(json(prepared).at("/afterStartChoices/0/options")).isEmpty();
        assertThat(performStart(owner, UUID.randomUUID().toString(), a.entitlementId(), null)
                .getResponse().getStatus()).isEqualTo(409);
        assertThat(usage(b.entitlementId())).isEqualTo(usageBefore);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM attempt.attempt WHERE user_id=?", Integer.class, owner)).isZero();
    }

    private JsonNode card(UUID owner, UUID entitlement) throws Exception {
        var result = mockMvc.perform(get("/api/v1/me/exams").with(AttemptTestFixtures.asExamUser(owner, "learner"))).andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        for (JsonNode card : json(result).path("items")) {
            if (entitlement.toString().equals(card.path("entitlementId").asText())) return card;
        }
        throw new AssertionError("Missing owned entitlement card");
    }

    private static void assertRange(JsonNode card, int count, int minutes, int left) {
        assertThat(card.path("attemptsLeft").intValue()).isEqualTo(left);
        for (String bound : List.of("min", "max")) {
            assertThat(card.path("questionCount").path(bound).intValue()).isEqualTo(count);
            assertThat(card.path("durationMinutes").path(bound).intValue()).isEqualTo(minutes);
        }
    }

    private int usage(UUID entitlement) {
        return jdbc.queryForObject("""
                SELECT count(*) FROM commerce.entitlement_usage u JOIN commerce.entitlement_grant g ON g.id=u.grant_id
                WHERE g.entitlement_id=?
                """, Integer.class, entitlement);
    }
}
