package vn.unicom.thi360.exam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.persistence.EntityManager;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.identity.spi.Permissions;

/**
 * A1 AC-4 / SPEC-A AC-38, AC-15..AC-17: coverFocus save rules, range validation, absent vs explicit null semantics,
 * and audit logging on {@code PUT /api/v1/admin/exams/{id}/listing}.
 */
@TestPropertySource(properties = "thi360.exam.listing.min-price-vnd=5000")
@Transactional
class ExamListingCoverFocusIT extends AbstractIntegrationTest {
    private static final UUID EXAM = UUID.fromString("00000000-0000-7000-8700-000000000001");

    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;
    @Autowired EntityManager entityManager;

    private String url() {
        return "/api/v1/admin/exams/" + EXAM + "/listing";
    }

    private JsonNode read() throws Exception {
        return mapper.readTree(mockMvc.perform(get(url()).with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private UUID insertCover() {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO exam.exam_cover_asset (id, exam_id, object_key, content_type, size_bytes, width, height) "
                + "VALUES (?, ?, ?, 'image/jpeg', 1200, 1280, 720)", id, EXAM, "exam-covers/" + id);
        return id;
    }

    private ObjectNode baseBody(long revision, UUID coverAssetId) {
        ObjectNode node = mapper.createObjectNode();
        node.put("summary", "Tom tat bai thi");
        node.put("listPriceVnd", 120_000);
        node.put("attemptsGranted", 3);
        node.put("expectedRevision", revision);
        if (coverAssetId == null) {
            node.putNull("coverAssetId");
        } else {
            node.put("coverAssetId", coverAssetId.toString());
        }
        return node;
    }

    @Test
    void enforcesFocusSaveRulesAbsentVsNullAndRecordsAudit() throws Exception {
        UUID coverA = insertCover();
        UUID coverB = insertCover();
        UUID coverC = insertCover();

        // 1. Attach cover A with focus (0.25, 0.75) in one save
        long rev = read().path("revision").asLong();
        ObjectNode body1 = baseBody(rev, coverA);
        body1.putObject("coverFocus").put("x", 0.25).put("y", 0.75);
        JsonNode saved1 = mapper.readTree(mockMvc.perform(put(url()).with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON).content(body1.toString()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(saved1.path("coverFocus").path("x").decimalValue()).isEqualByComparingTo("0.250");
        assertThat(saved1.path("coverFocus").path("y").decimalValue()).isEqualByComparingTo("0.750");

        // Verify audit payload records coverFocus
        entityManager.flush();
        String auditPayload = jdbc.queryForObject(
                "SELECT payload::text FROM shared.outbox_event WHERE topic = 'audit' "
                        + "AND payload->>'action' = 'EXAM_LISTING_UPDATED' AND payload->>'targetId' = ? "
                        + "ORDER BY created_at DESC LIMIT 1",
                String.class, EXAM.toString());
        JsonNode auditAfter = mapper.readTree(auditPayload).path("after").path("coverFocus");
        assertThat(auditAfter.path("x").decimalValue()).isEqualByComparingTo("0.250");
        assertThat(auditAfter.path("y").decimalValue()).isEqualByComparingTo("0.750");

        // 2. Same cover A, coverFocus ABSENT -> preserves existing focus
        ObjectNode body2 = baseBody(saved1.path("revision").asLong(), coverA);
        body2.put("summary", "Updated summary without coverFocus key");
        JsonNode saved2 = mapper.readTree(mockMvc.perform(put(url()).with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON).content(body2.toString()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(saved2.path("coverFocus").path("x").decimalValue()).isEqualByComparingTo("0.250");
        assertThat(saved2.path("coverFocus").path("y").decimalValue()).isEqualByComparingTo("0.750");

        // 3. Switch cover A -> B WITH focus (0.1234, 0.8765) in one save -> rounds to 3 decimals and persists
        ObjectNode body3 = baseBody(saved2.path("revision").asLong(), coverB);
        body3.putObject("coverFocus").put("x", 0.1234).put("y", 0.8766);
        JsonNode saved3 = mapper.readTree(mockMvc.perform(put(url()).with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON).content(body3.toString()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(saved3.path("coverAssetId").asText()).isEqualTo(coverB.toString());
        assertThat(saved3.path("coverFocus").path("x").decimalValue()).isEqualByComparingTo("0.123");
        assertThat(saved3.path("coverFocus").path("y").decimalValue()).isEqualByComparingTo("0.877");

        // 4. Switch cover B -> C WITHOUT coverFocus -> resets to null (center)
        ObjectNode body4 = baseBody(saved3.path("revision").asLong(), coverC);
        JsonNode saved4 = mapper.readTree(mockMvc.perform(put(url()).with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON).content(body4.toString()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(saved4.path("coverAssetId").asText()).isEqualTo(coverC.toString());
        assertThat(saved4.path("coverFocus").isNull()).isTrue();

        // 5. Same cover C, set focus then explicitly pass coverFocus: null -> resets to null
        ObjectNode body5 = baseBody(saved4.path("revision").asLong(), coverC);
        body5.putObject("coverFocus").put("x", 0.8).put("y", 0.2);
        JsonNode saved5 = mapper.readTree(mockMvc.perform(put(url()).with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON).content(body5.toString()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(saved5.path("coverFocus").path("x").decimalValue()).isEqualByComparingTo("0.800");

        ObjectNode body6 = baseBody(saved5.path("revision").asLong(), coverC);
        body6.putNull("coverFocus");
        JsonNode saved6 = mapper.readTree(mockMvc.perform(put(url()).with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON).content(body6.toString()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(saved6.path("coverFocus").isNull()).isTrue();

        // 6. Remove cover (coverAssetId: null) even with coverFocus present -> focus discarded, stored null
        ObjectNode body7 = baseBody(saved6.path("revision").asLong(), null);
        body7.putObject("coverFocus").put("x", 0.2).put("y", 0.3);
        JsonNode saved7 = mapper.readTree(mockMvc.perform(put(url()).with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON).content(body7.toString()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(saved7.path("coverAssetId").isNull()).isTrue();
        assertThat(saved7.path("coverFocus").isNull()).isTrue();
        var dbFocus = jdbc.queryForMap(
                "SELECT cover_focus_x, cover_focus_y FROM exam.exam_listing WHERE exam_id = ?", EXAM);
        assertThat(dbFocus.get("cover_focus_x")).isNull();
        assertThat(dbFocus.get("cover_focus_y")).isNull();
    }

    @Test
    void rejectsOutOfRangeAndInvalidTypeFocusWith422() throws Exception {
        UUID cover = insertCover();
        long rev = read().path("revision").asLong();

        for (double[] bad : new double[][] {{-0.001, 0.5}, {1.001, 0.5}, {0.5, -0.1}, {0.5, 1.5}}) {
            ObjectNode body = baseBody(rev, cover);
            body.putObject("coverFocus").put("x", bad[0]).put("y", bad[1]);
            mockMvc.perform(put(url()).with(asUser(Permissions.EXAM_MODIFY))
                            .contentType(MediaType.APPLICATION_JSON).content(body.toString()))
                    .andExpect(status().isUnprocessableEntity())
                    .andExpect(jsonPath("$.code").value("EXAM_LISTING_INVALID"))
                    .andExpect(jsonPath("$.fieldErrors[0].field").value("coverFocus"))
                    .andExpect(jsonPath("$.fieldErrors[0].code").value("OUT_OF_RANGE"));
        }

        ObjectNode wrongType = baseBody(rev, cover);
        wrongType.put("coverFocus", "center");
        mockMvc.perform(put(url()).with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON).content(wrongType.toString()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("EXAM_LISTING_INVALID"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("coverFocus"))
                .andExpect(jsonPath("$.fieldErrors[0].code").value("WRONG_TYPE"));
    }
}
