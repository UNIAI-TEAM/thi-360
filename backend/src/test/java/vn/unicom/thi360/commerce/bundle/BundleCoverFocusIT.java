package vn.unicom.thi360.commerce.bundle;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockMultipartFile;
import vn.unicom.thi360.commerce.bundle.domain.BundleCoverAsset;
import vn.unicom.thi360.shared.storage.CoverTestImages;
import vn.unicom.thi360.shared.storage.ObjectStorage;

/**
 * A1 AC-4, AC-5 (bundle): coverFocus create/update rules, range validation, audit logging, and publish/storefront
 * isolation on bundles.
 */
class BundleCoverFocusIT extends AbstractBundleIT {

    @Autowired
    private ObjectStorage storage;

    private final List<UUID> trackedCoverIds = new ArrayList<>();
    private final List<UUID> trackedBundleIds = new ArrayList<>();

    @AfterEach
    void cleanCovers() {
        for (UUID bundleId : trackedBundleIds) {
            jdbc.update("UPDATE commerce.bundle SET cover_asset_id = NULL WHERE id = ?", bundleId);
        }
        trackedBundleIds.clear();
        for (UUID assetId : trackedCoverIds) {
            storage.delete(BundleCoverAsset.KEY_PREFIX + assetId);
            jdbc.update("DELETE FROM commerce.bundle_cover_asset WHERE id = ?", assetId);
        }
        trackedCoverIds.clear();
    }

    @Test
    void enforcesBundleCoverFocusRulesAuditAndPublishIsolation() throws Exception {
        var auth = bundleAdmin();
        UUID hsaId = kindItem("HSA");
        BundleExamBuilder e1 = partExam("HSA", "TOAN");
        BundleExamBuilder e2 = subjectExam("HSA", "LY");
        serve(e1);
        serve(e2);

        UUID coverA = uploadCover(auth);
        UUID coverB = uploadCover(auth);
        UUID coverC = uploadCover(auth);

        // 1. Out-of-range focus -> 422 BUNDLE_COVER_INVALID / coverFocus OUT_OF_RANGE
        String code = "FOC-B-" + shortToken();
        Map<String, Object> badReq = createPayload(code, "Bo de Focus", hsaId, List.of(e1.examId, e2.examId));
        badReq.put("coverAssetId", coverA);
        badReq.put("coverFocus", Map.of("x", 1.2, "y", 0.5));
        performCreate(badReq, auth)
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("BUNDLE_COVER_INVALID"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("coverFocus"))
                .andExpect(jsonPath("$.fieldErrors[0].code").value("OUT_OF_RANGE"));

        // 2. Create with cover A + focus (0.25, 0.75) -> persists & audits
        Map<String, Object> createReq = createPayload(code, "Bo de Focus", hsaId, List.of(e1.examId, e2.examId));
        createReq.put("coverAssetId", coverA);
        createReq.put("coverFocus", Map.of("x", 0.25, "y", 0.75));
        JsonNode created = createBundle(createReq, auth);
        UUID bundleId = UUID.fromString(created.path("id").asText());
        trackedBundleIds.add(bundleId);
        assertThat(created.path("coverFocus").path("x").decimalValue()).isEqualByComparingTo("0.250");
        assertThat(created.path("coverFocus").path("y").decimalValue()).isEqualByComparingTo("0.750");

        String createAudit = jdbc.queryForObject(
                "SELECT payload::text FROM shared.outbox_event WHERE topic = 'audit' "
                        + "AND payload->>'action' = 'BUNDLE_CREATED' AND payload->>'targetId' = ? "
                        + "ORDER BY created_at DESC LIMIT 1",
                String.class, bundleId.toString());
        assertThat(mapper.readTree(createAudit).path("after").path("coverFocus").path("x").decimalValue())
                .isEqualByComparingTo("0.250");

        // 3. Switch cover A -> B WITH focus (0.15, 0.85) in one update
        Map<String, Object> switchWithFocus = createPayload(code, "Bo de Focus", hsaId, List.of(e1.examId, e2.examId));
        switchWithFocus.put("expectedRevision", created.path("revision").asLong());
        switchWithFocus.put("coverAssetId", coverB);
        switchWithFocus.put("coverFocus", Map.of("x", 0.15, "y", 0.85));
        JsonNode updated1 = mapper.readTree(performUpdate(bundleId, switchWithFocus, auth)
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(updated1.path("coverAssetId").asText()).isEqualTo(coverB.toString());
        assertThat(updated1.path("coverFocus").path("x").decimalValue()).isEqualByComparingTo("0.150");
        assertThat(updated1.path("coverFocus").path("y").decimalValue()).isEqualByComparingTo("0.850");

        // Publish v1 -> storefront ProductDetail and ProductCard reflect (0.15, 0.85)
        JsonNode published1 = mapper.readTree(performPublish(bundleId, updated1.path("revision").asLong(), auth)
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        JsonNode detail1 = mapper.readTree(mockMvc.perform(get(STOREFRONT_BASE + "/products/" + code)
                        .header("X-Forwarded-For", newClientIp()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(detail1.path("coverFocus").path("x").decimalValue()).isEqualByComparingTo("0.150");
        assertThat(detail1.path("coverFocus").path("y").decimalValue()).isEqualByComparingTo("0.850");

        // 4. Switch cover B -> C WITHOUT focus -> resets to null; storefront stays at v1 until republish
        Map<String, Object> switchNoFocus = createPayload(code, "Bo de Focus", hsaId, List.of(e1.examId, e2.examId));
        switchNoFocus.put("expectedRevision", published1.path("revision").asLong());
        switchNoFocus.put("coverAssetId", coverC);
        JsonNode updated2 = mapper.readTree(performUpdate(bundleId, switchNoFocus, auth)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.coverFocus").value(nullValue()))
                .andExpect(jsonPath("$.hasUnpublishedChanges").value(true))
                .andReturn().getResponse().getContentAsString());

        JsonNode detailStillV1 = mapper.readTree(mockMvc.perform(get(STOREFRONT_BASE + "/products/" + code)
                        .header("X-Forwarded-For", newClientIp()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(detailStillV1.path("coverFocus").path("x").decimalValue()).isEqualByComparingTo("0.150");

        // 5. Remove cover even when coverFocus is sent -> focus discarded to null
        Map<String, Object> removeCover = createPayload(code, "Bo de Focus", hsaId, List.of(e1.examId, e2.examId));
        removeCover.put("expectedRevision", updated2.path("revision").asLong());
        removeCover.put("coverFocus", Map.of("x", 0.3, "y", 0.7));
        performUpdate(bundleId, removeCover, auth)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.coverAssetId").value(nullValue()))
                .andExpect(jsonPath("$.coverFocus").value(nullValue()));
    }

    private UUID uploadCover(org.springframework.test.web.servlet.request.RequestPostProcessor auth) throws Exception {
        String body = mockMvc.perform(multipart(ADMIN_BASE + "/covers")
                        .file(new MockMultipartFile("file", "c.png", "image/png", CoverTestImages.rgbPng(640, 360)))
                        .with(auth))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        UUID id = UUID.fromString(mapper.readTree(body).path("assetId").asText());
        trackedCoverIds.add(id);
        return id;
    }
}
