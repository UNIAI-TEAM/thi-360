package vn.unicom.thi360.commerce.bundle;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import vn.unicom.thi360.commerce.bundle.application.BundleCoverCleanup;
import vn.unicom.thi360.commerce.bundle.domain.BundleCoverAsset;
import vn.unicom.thi360.commerce.storefront.application.StorefrontProjector;
import vn.unicom.thi360.shared.storage.CoverTestImages;
import vn.unicom.thi360.shared.storage.ImageLimits;
import vn.unicom.thi360.shared.storage.ImageNormalizer;
import vn.unicom.thi360.shared.storage.ObjectStorage;

/**
 * UNI-1786 + A1 AC-1, AC-2 (SPEC-A AC-30..AC-33): bundle cover upload normalization, validation boundaries,
 * attach/detach/cross-bundle rejection, public storefront serving, and orphan cleanup.
 */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class BundleCoverIT extends AbstractBundleIT {

    @MockitoSpyBean
    private ObjectStorage storage;

    @Autowired
    private BundleCoverCleanup cleanup;

    private final List<UUID> trackedCoverIds = new ArrayList<>();
    private final List<UUID> coverBundleIds = new ArrayList<>();

    @BeforeEach
    void resetStorageSpy() {
        Mockito.reset(storage);
    }

    @AfterEach
    void cleanCovers() {
        Mockito.reset(storage);
        for (UUID bundleId : coverBundleIds) {
            jdbc.update("UPDATE commerce.bundle SET cover_asset_id = NULL WHERE id = ?", bundleId);
        }
        coverBundleIds.clear();
        for (UUID assetId : trackedCoverIds) {
            storage.delete(BundleCoverAsset.KEY_PREFIX + assetId);
            jdbc.update("DELETE FROM commerce.bundle_cover_asset WHERE id = ?", assetId);
        }
        trackedCoverIds.clear();
    }

    @Test
    void uploadNormalizeAttachPublishServePubliclyAndRejectCrossBundleOrClaimedCover() throws Exception {
        var auth = bundleAdmin();
        UUID hsaId = kindItem("HSA");
        BundleExamBuilder e1 = partExam("HSA", "TOAN");
        BundleExamBuilder e2 = subjectExam("HSA", "LY");
        serve(e1);
        serve(e2);

        // AC-30: JPEG 4032x3024 12 MB EXIF 6 + GPS -> 201, stored JPEG 1920x2560 rotated, stripped EXIF, asset row matches
        byte[] exif6Jpeg12Mb = CoverTestImages.exif6Gps12MbJpeg();
        String exifRespBody = mockMvc.perform(multipart(ADMIN_BASE + "/covers")
                        .file(new MockMultipartFile("file", "photo.jpg", "image/jpeg", exif6Jpeg12Mb))
                        .with(auth))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        JsonNode exifCreated = mapper.readTree(exifRespBody);
        UUID exifCover = UUID.fromString(exifCreated.path("assetId").asText());
        trackedCoverIds.add(exifCover);
        assertThat(exifCreated.path("url").asText()).isEqualTo(ADMIN_BASE + "/covers/" + exifCover);
        var exifRow = jdbc.queryForMap(
                "SELECT content_type, width, height FROM commerce.bundle_cover_asset WHERE id = ?", exifCover);
        assertThat(exifRow).containsEntry("content_type", "image/jpeg")
                .containsEntry("width", 1920)
                .containsEntry("height", 2560);
        var exifPreview = mockMvc.perform(get(exifCreated.path("url").asText()).with(auth))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andReturn().getResponse();
        byte[] servedExifBytes = exifPreview.getContentAsByteArray();
        assertThat(exifPreview.getContentType()).isEqualTo("image/jpeg");
        assertThat(ImageNormalizer.exifOrientation(servedExifBytes, "image/jpeg")).isEqualTo(1);
        assertThat(new String(servedExifBytes, StandardCharsets.ISO_8859_1)).doesNotContain("Exif");
        assertThat(storage.get(BundleCoverAsset.KEY_PREFIX + exifCover).orElseThrow())
                .isEqualTo(servedExifBytes);
        BufferedImage rotatedImg = ImageIO.read(new ByteArrayInputStream(servedExifBytes));
        assertThat(rotatedImg.getWidth()).isEqualTo(1920);
        assertThat(rotatedImg.getHeight()).isEqualTo(2560);
        assertThat(new Color(rotatedImg.getRGB(1600, 300)).getRed()).isGreaterThan(200);
        assertThat(new Color(rotatedImg.getRGB(300, 300)).getBlue()).isGreaterThan(200);

        // 1. Opaque WEBP (renamed to .bin) is accepted by signature and normalized to JPEG 600x500
        byte[] webp = new ClassPathResource("exam/cover-600x500.webp").getContentAsByteArray();
        UUID cover1 = uploadCover("renamed.bin", "application/octet-stream", webp, auth);
        var preview = mockMvc.perform(get(ADMIN_BASE + "/covers/" + cover1).with(auth))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andReturn().getResponse();
        assertThat(preview.getContentType()).isEqualTo("image/jpeg");
        BufferedImage previewImg = ImageIO.read(new ByteArrayInputStream(preview.getContentAsByteArray()));
        assertThat(previewImg.getWidth()).isEqualTo(600);
        assertThat(previewImg.getHeight()).isEqualTo(500);

        // Transparent PNG 5120x2880 -> stored as PNG 2560x1440 preserving alpha
        UUID alphaCover = uploadCover("alpha.png", "image/png",
                CoverTestImages.streamedRgbaPngWithTransparentCorner(5120, 2880, 256), auth);
        var alphaPreview = mockMvc.perform(get(ADMIN_BASE + "/covers/" + alphaCover).with(auth))
                .andExpect(status().isOk()).andReturn().getResponse();
        assertThat(alphaPreview.getContentType()).isEqualTo("image/png");
        BufferedImage alphaImg = ImageIO.read(new ByteArrayInputStream(alphaPreview.getContentAsByteArray()));
        assertThat(alphaImg.getWidth()).isEqualTo(2560);
        assertThat(alphaImg.getHeight()).isEqualTo(1440);
        assertThat((alphaImg.getRGB(64, 64) >>> 24) & 0xFF).isZero();
        assertThat((alphaImg.getRGB(1280, 720) >>> 24) & 0xFF).isEqualTo(255);

        // Small image 479x479 is accepted (no minimum dimension)
        UUID smallCover = uploadCover("small.png", "image/png", CoverTestImages.rgbPng(479, 479), auth);
        assertThat(coverExists(smallCover)).isTrue();

        // Unpublished cover -> public endpoint returns 404
        mockMvc.perform(get(STOREFRONT_BASE + "/covers/" + cover1).header("X-Forwarded-For", newClientIp()))
                .andExpect(status().isNotFound());

        // 2. Create bundle with cover1 -> bundle_id attached
        String code1 = "CVR-B1-" + shortToken();
        Map<String, Object> req1 = createPayload(code1, "Bộ đề Có Ảnh 1", hsaId, List.of(e1.examId, e2.examId));
        req1.put("coverAssetId", cover1);
        JsonNode created1 = createBundle(req1, auth);
        UUID bundle1Id = UUID.fromString(created1.path("id").asText());
        coverBundleIds.add(bundle1Id);
        assertThat(created1.path("coverAssetId").asText()).isEqualTo(cover1.toString());
        assertThat(created1.path("coverUrl").asText()).isEqualTo(ADMIN_BASE + "/covers/" + cover1);
        assertThat(jdbc.queryForObject("SELECT bundle_id FROM commerce.bundle_cover_asset WHERE id = ?",
                UUID.class, cover1)).isEqualTo(bundle1Id);

        // 3. Reject cross-bundle reuse (422 BUNDLE_COVER_NOT_FOUND)
        Map<String, Object> stealReq = createPayload("CVR-ST-" + shortToken(), "Bộ đề Gắn Chéo", hsaId,
                List.of(e1.examId, e2.examId));
        stealReq.put("coverAssetId", cover1);
        performCreate(stealReq, auth)
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("BUNDLE_COVER_NOT_FOUND"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("coverAssetId"));

        // 4. Reject cover marked for deletion
        UUID claimedCover = uploadCover("claimed.png", "image/png", CoverTestImages.rgbPng(500, 500), auth);
        jdbc.update("UPDATE commerce.bundle_cover_asset SET delete_requested_at = now() WHERE id = ?", claimedCover);
        Map<String, Object> claimedReq = createPayload("CVR-CL-" + shortToken(), "Bộ đề Ảnh Đang Xóa", hsaId,
                List.of(e1.examId, e2.examId));
        claimedReq.put("coverAssetId", claimedCover);
        performCreate(claimedReq, auth)
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("BUNDLE_COVER_NOT_FOUND"));

        // 5. Publish -> storefront serves normalized JPEG publicly
        long rev1 = created1.path("revision").asLong();
        performPublish(bundle1Id, rev1, auth).andExpect(status().isOk());
        String expectedPublicUrl = StorefrontProjector.COVER_URL_PREFIX + cover1;
        mockMvc.perform(get(STOREFRONT_BASE + "/products/" + code1).header("X-Forwarded-For", newClientIp()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.coverUrl").value(expectedPublicUrl));
        var publicImg = mockMvc.perform(get(expectedPublicUrl).header("X-Forwarded-For", newClientIp()))
                .andExpect(status().isOk())
                .andReturn().getResponse();
        assertThat(publicImg.getContentType()).isEqualTo("image/jpeg");
        assertThat(publicImg.getContentAsByteArray()).isEqualTo(preview.getContentAsByteArray());

        // 6. Detach cover -> coverAssetId, coverUrl, coverFocus are null
        JsonNode refreshed = mapper.readTree(mockMvc.perform(get(ADMIN_BASE + "/" + bundle1Id).with(auth))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        Map<String, Object> clearReq = createPayload(code1, "Bộ đề Đã Gỡ Ảnh", hsaId, List.of(e1.examId, e2.examId));
        clearReq.put("expectedRevision", refreshed.path("revision").asLong());
        performUpdate(bundle1Id, clearReq, auth)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.coverAssetId").value(nullValue()))
                .andExpect(jsonPath("$.coverUrl").value(nullValue()))
                .andExpect(jsonPath("$.coverFocus").value(nullValue()));
    }

    @Test
    void rejectsInvalidBundleCoversWithBundleCoverInvalidAndNoSideEffects() throws Exception {
        var auth = bundleAdmin();
        long countBefore = jdbc.queryForObject("SELECT count(*) FROM commerce.bundle_cover_asset", Long.class);
        long auditsBefore = jdbc.queryForObject(
                "SELECT count(*) FROM shared.outbox_event WHERE topic = 'audit' AND payload->>'action' = 'BUNDLE_COVER_UPLOADED'",
                Long.class);

        byte[] png = CoverTestImages.rgbPng(600, 600);
        byte[] directPng = CoverTestImages.rgbPng(640, 1440);
        byte[] bandedPng = CoverTestImages.rgbPng(2561, 1440);
        byte[] over20MiB = new byte[(int) ImageLimits.MAX_BYTES + 1];
        System.arraycopy(png, 0, over20MiB, 0, png.length);

        for (Object[] sample : List.of(
                new Object[] {"empty.png", "image/png", new byte[0], "EMPTY"},
                new Object[] {"over20.png", "image/png", over20MiB, "TOO_LARGE"},
                new Object[] {"anim.webp", "image/webp", CoverTestImages.animatedWebp(600, 400), "UNSUPPORTED_TYPE"},
                new Object[] {"anim.png", "image/png", CoverTestImages.animatedPng(640, 360), "UNSUPPORTED_TYPE"},
                new Object[] {"over50mp.png", "image/png", CoverTestImages.validOver50MpPng(), "DIMENSIONS_TOO_LARGE"},
                new Object[] {"corrupt.png", "image/png", Arrays.copyOf(png, 60), "CORRUPT"},
                new Object[] {"direct-cut1.png", "image/png", Arrays.copyOf(directPng, directPng.length - 1), "CORRUPT"},
                new Object[] {"direct-cut20.png", "image/png", Arrays.copyOf(directPng, directPng.length - 20), "CORRUPT"},
                new Object[] {"banded-cut12.png", "image/png", Arrays.copyOf(bandedPng, bandedPng.length - 12), "CORRUPT"},
                new Object[] {"banded-cut20.png", "image/png", Arrays.copyOf(bandedPng, bandedPng.length - 20), "CORRUPT"})) {
            mockMvc.perform(multipart(ADMIN_BASE + "/covers")
                            .file(new MockMultipartFile("file", (String) sample[0], (String) sample[1], (byte[]) sample[2]))
                            .with(auth))
                    .andExpect(status().isUnprocessableEntity())
                    .andExpect(jsonPath("$.code").value("BUNDLE_COVER_INVALID"))
                    .andExpect(jsonPath("$.fieldErrors[0].field").value("file"))
                    .andExpect(jsonPath("$.fieldErrors[0].code").value((String) sample[3]));
        }

        assertThat(jdbc.queryForObject("SELECT count(*) FROM commerce.bundle_cover_asset", Long.class))
                .isEqualTo(countBefore);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM shared.outbox_event WHERE topic = 'audit' AND payload->>'action' = 'BUNDLE_COVER_UPLOADED'",
                Long.class)).isEqualTo(auditsBefore);
        verify(storage, never()).put(anyString(), any(), anyString());
    }

    @Test
    void cleanupDeletesExpiredAbandonedCoverAndPreservesReferencedCovers() throws Exception {
        var auth = bundleAdmin();
        UUID hsaId = kindItem("HSA");
        BundleExamBuilder e1 = partExam("HSA", "TOAN");
        BundleExamBuilder e2 = subjectExam("HSA", "LY");
        serve(e1);
        serve(e2);

        UUID freshAbandoned = uploadCover("fresh.png", "image/png", CoverTestImages.rgbPng(500, 500), auth);
        UUID expiredAbandoned = uploadCover("expired.png", "image/png", CoverTestImages.rgbPng(500, 500), auth);
        UUID publishedCover = uploadCover("published.png", "image/png", CoverTestImages.rgbPng(500, 500), auth);
        UUID workingCover = uploadCover("working.png", "image/png", CoverTestImages.rgbPng(500, 500), auth);

        String code = "CVR-CLN-" + shortToken();
        Map<String, Object> req = createPayload(code, "Bộ đề Dọn Rác", hsaId, List.of(e1.examId, e2.examId));
        req.put("coverAssetId", publishedCover);
        JsonNode created = createBundle(req, auth);
        UUID bundleId = UUID.fromString(created.path("id").asText());
        coverBundleIds.add(bundleId);
        String pubJson = performPublish(bundleId, created.path("revision").asLong(), auth)
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        long revAfterPub = mapper.readTree(pubJson).path("revision").asLong();

        Map<String, Object> upd = createPayload(code, "Bộ đề Dọn Rác v2", hsaId, List.of(e1.examId, e2.examId));
        upd.put("expectedRevision", revAfterPub);
        upd.put("coverAssetId", workingCover);
        performUpdate(bundleId, upd, auth).andExpect(status().isOk());

        Timestamp oldStamp = Timestamp.from(Instant.now().minus(Duration.ofDays(8)));
        jdbc.update("UPDATE commerce.bundle_cover_asset SET orphaned_at = ? WHERE id IN (?, ?, ?)",
                oldStamp, expiredAbandoned, publishedCover, workingCover);

        cleanup.run();

        assertThat(coverExists(expiredAbandoned)).isFalse();
        assertThat(storage.exists(BundleCoverAsset.KEY_PREFIX + expiredAbandoned)).isFalse();

        assertThat(coverExists(freshAbandoned)).isTrue();
        assertThat(jdbc.queryForObject("SELECT orphaned_at FROM commerce.bundle_cover_asset WHERE id = ?",
                Timestamp.class, freshAbandoned)).isNotNull();

        assertThat(coverExists(publishedCover)).isTrue();
        assertThat(storage.exists(BundleCoverAsset.KEY_PREFIX + publishedCover)).isTrue();
        assertThat(jdbc.queryForObject("SELECT orphaned_at FROM commerce.bundle_cover_asset WHERE id = ?",
                Timestamp.class, publishedCover)).isNull();

        assertThat(coverExists(workingCover)).isTrue();
        assertThat(storage.exists(BundleCoverAsset.KEY_PREFIX + workingCover)).isTrue();
        assertThat(jdbc.queryForObject("SELECT orphaned_at FROM commerce.bundle_cover_asset WHERE id = ?",
                Timestamp.class, workingCover)).isNull();
    }

    private UUID uploadCover(
            String filename,
            String contentType,
            byte[] bytes,
            org.springframework.test.web.servlet.request.RequestPostProcessor auth) throws Exception {
        String body = mockMvc.perform(multipart(ADMIN_BASE + "/covers")
                        .file(new MockMultipartFile("file", filename, contentType, bytes))
                        .with(auth))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        UUID id = UUID.fromString(mapper.readTree(body).path("assetId").asText());
        trackedCoverIds.add(id);
        return id;
    }

    private boolean coverExists(UUID id) {
        return jdbc.queryForObject("SELECT count(*) FROM commerce.bundle_cover_asset WHERE id = ?", Long.class, id) == 1;
    }
}
