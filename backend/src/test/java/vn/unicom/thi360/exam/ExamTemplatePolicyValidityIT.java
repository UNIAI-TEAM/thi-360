package vn.unicom.thi360.exam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.exam.application.ExamCheckValidity;
import vn.unicom.thi360.identity.spi.Permissions;

/** Saved checks stamped under an older rules version become NEEDS_RECHECK (RULES_CHANGED) under UNI_1769. */
@Transactional
class ExamTemplatePolicyValidityIT extends AbstractIntegrationTest {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private ExamCheckValidity validity;
    @jakarta.persistence.PersistenceContext private jakarta.persistence.EntityManager entityManager;

    @Test
    void olderRulesStampBecomesNeedsRecheckUntilRechecked() throws Exception {
        UUID id = examId("TEST-THPTQG-02");
        JsonNode initial = check(id);
        assertThat(initial.path("status").asText()).isEqualTo("VALID");
        assertThat(initial.path("groups").findValuesAsText("code")).doesNotContain("TEMPLATE_NOT_PUBLISHABLE");
        assertThat(policy(id)).isNull();
        assertThat(validity.assess(List.of(id)).get(id).status()).isEqualTo("VALID");

        // Simulate a persisted check run from before UNI-1769 (stamped with FTM_R12).
        jdbc.update("UPDATE exam.exam_check_run SET result = jsonb_set(result, '{rulesStamp}', '\"FTM_R12\"'::jsonb) "
                + "WHERE exam_id = ?", id);
        entityManager.clear();

        var assessment = validity.assess(List.of(id)).get(id);
        assertThat(assessment.status()).isEqualTo("NEEDS_RECHECK");
        assertThat(assessment.invalidReason()).isEqualTo("RULES_CHANGED");
        assertThat(listedAs(id, "NEEDS_RECHECK")).isTrue();
        String refused = mockMvc.perform(publish(id, null)).andExpect(status().isConflict())
                .andReturn().getResponse().getContentAsString();
        assertThat(refused).contains("CHECK_REQUIRED");

        JsonNode recheck = check(id);
        assertThat(recheck.path("status").asText()).isEqualTo("VALID");
        assertThat(validity.assess(List.of(id)).get(id).status()).isEqualTo("VALID");
        mockMvc.perform(publish(id, recheck)).andExpect(status().isOk());
    }

    @Test
    void savedValidCheckOfADefaultPolicyTemplateStaysValidAndPublishes() throws Exception {
        UUID id = examId("TEST-THPTQG-01");
        JsonNode result = check(id);
        assertThat(result.path("status").asText()).isEqualTo("VALID");
        assertThat(policy(id)).isNull();
        assertThat(validity.assess(List.of(id)).get(id).status()).isEqualTo("VALID");
        assertThat(listedAs(id, "VALID")).isTrue();

        mockMvc.perform(publish(id, result)).andExpect(status().isOk());
    }

    private MockHttpServletRequestBuilder publish(UUID id, JsonNode checked) throws Exception {
        JsonNode exam = json(get(url(id)).with(asUser(Permissions.EXAM_VIEW)));
        ExamListingFixture.fill(jdbc, id);
        var body = mapper.createObjectNode().put("expectedRevision", exam.path("revision").asLong());
        var paths = body.putArray("pathIds");
        if (checked == null) paths.add("default");
        else checked.path("paths").forEach(path -> paths.add(path.path("pathId").asText()));
        return post(url(id) + "/publish").with(asUser(Permissions.EXAM_PUBLISH))
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON).content(body.toString());
    }

    private boolean listedAs(UUID id, String checkStatus) throws Exception {
        JsonNode page = json(get("/api/v1/admin/exams?checkStatus=" + checkStatus + "&size=200")
                .with(asUser(Permissions.EXAM_VIEW)));
        return page.findValuesAsText("id").contains(id.toString());
    }

    private JsonNode check(UUID id) throws Exception {
        return json(post(url(id) + "/check").with(asUser(Permissions.EXAM_MODIFY)));
    }

    private String policy(UUID id) {
        return jdbc.queryForObject("SELECT (config_snapshot -> 'templatePolicy')::text FROM exam.exam_check_run"
                + " WHERE exam_id = ?", String.class, id);
    }

    private UUID examId(String code) {
        return jdbc.queryForObject("SELECT id FROM exam.exam WHERE code_normalized = ?", UUID.class,
                code.toLowerCase(Locale.ROOT));
    }

    private static String url(UUID id) {
        return "/api/v1/admin/exams/" + id;
    }

    private JsonNode json(MockHttpServletRequestBuilder request) throws Exception {
        return mapper.readTree(mockMvc.perform(request).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
    }
}
