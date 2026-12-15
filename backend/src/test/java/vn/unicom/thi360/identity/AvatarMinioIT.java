package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MvcResult;
import vn.unicom.thi360.identity.PasswordResetTestSupport.Account;
import vn.unicom.thi360.identity.application.AvatarService;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.shared.api.ExternalServiceException;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.shared.storage.ObjectStorage;

class AvatarMinioIT extends AbstractAvatarMinioIT {

    private static final int TWENTY_MB = 20 * 1024 * 1024;

    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private AvatarService avatarService;
    @Autowired
    private OperationsAccess operationsAccess;
    @MockitoSpyBean(name = "avatarObjectStorage")
    private ObjectStorage avatarStorage;

    private String upload(Account account, byte[] content, String fileName, String contentType) throws Exception {
        MvcResult result = mockMvc.perform(putAvatar(content, fileName, contentType).with(sessionOf(account)))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString());
        assertThat(body.get("avatarUrl").asText()).isEqualTo("/api/v1/avatars/" + body.get("avatarAssetId").asText());
        return body.get("avatarAssetId").asText();
    }

    private MockHttpServletResponse uploadExpecting(Account account, byte[] content, String fileName, int status)
            throws Exception {
        MockHttpServletResponse response = mockMvc.perform(
                        putAvatar(content, fileName, "image/jpeg").with(sessionOf(account)))
                .andReturn()
                .getResponse();
        assertThat(response.getStatus()).as(fileName).isEqualTo(status);
        return response;
    }

    @Test
    void requiresSessionAndUnknownAsset404() throws Exception {
        Account owner = support.eligible("avatar.auth");
        String assetId = upload(owner, AvatarTestImages.png(64, 64), "a.png", "image/png");

        mockMvc.perform(putAvatar(AvatarTestImages.png(8, 8), "a.png", "image/png")).andExpect(status().isUnauthorized());
        mockMvc.perform(delete("/api/v1/me/avatar")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/avatars/{id}", assetId)).andExpect(status().isUnauthorized());

        Account other = support.eligible("avatar.other");
        mockMvc.perform(get("/api/v1/avatars/{id}", UUID.randomUUID()).with(sessionOf(other)))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/avatars/{id}", assetId).with(sessionOf(other))).andExpect(status().isOk());
    }

    @Test
    void platformAdminCanUploadReplaceAndRemoveAvatar() throws Exception {
        mockMvc.perform(delete("/api/v1/me/avatar").with(asPlatformAdmin())).andExpect(status().isNoContent());

        MvcResult firstUpload = mockMvc.perform(
                        putAvatar(AvatarTestImages.png(64, 64), "master1.png", "image/png").with(asPlatformAdmin()))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode firstBody = objectMapper.readTree(firstUpload.getResponse().getContentAsString());
        String firstId = firstBody.get("avatarAssetId").asText();
        String firstSourceId = sourceIdOf(PLATFORM_ADMIN_TEST_ID);
        String firstUrl = "/api/v1/avatars/" + firstId;
        assertThat(firstBody.get("avatarUrl").asText()).isEqualTo(firstUrl);
        assertThat(firstSourceId).isNotBlank();
        assertThat(objectExists(AVATAR_BUCKET, avatarKey(firstId))).isTrue();
        assertThat(objectExists(AVATAR_BUCKET, sourceKey(firstSourceId))).isTrue();

        mockMvc.perform(get("/api/v1/me").with(asPlatformAdmin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.avatarUrl").value(firstUrl));
        mockMvc.perform(get("/api/v1/avatars/{id}", firstId).with(asPlatformAdmin()))
                .andExpect(status().isOk());

        var assignees = operationsAccess.eligibleAssignees(UUID.randomUUID(), "platform", 20);
        assertThat(assignees).anySatisfy(candidate -> {
            assertThat(candidate.realm()).isEqualTo(Realm.MASTER);
            assertThat(candidate.id()).isEqualTo(PLATFORM_ADMIN_TEST_ID);
            assertThat(candidate.avatarUrl()).isEqualTo(firstUrl);
        });

        MvcResult secondUpload = mockMvc.perform(
                        putAvatar(AvatarTestImages.jpeg(80, 80), "master2.jpg", "image/jpeg").with(asPlatformAdmin()))
                .andExpect(status().isOk())
                .andReturn();
        String secondId = objectMapper.readTree(secondUpload.getResponse().getContentAsString())
                .get("avatarAssetId").asText();
        String secondSourceId = sourceIdOf(PLATFORM_ADMIN_TEST_ID);
        assertThat(secondId).isNotEqualTo(firstId);
        assertThat(secondSourceId).isNotEqualTo(firstSourceId);
        assertThat(objectExists(AVATAR_BUCKET, avatarKey(firstId))).isFalse();
        assertThat(objectExists(AVATAR_BUCKET, sourceKey(firstSourceId))).isFalse();
        assertThat(objectExists(AVATAR_BUCKET, avatarKey(secondId))).isTrue();
        assertThat(objectExists(AVATAR_BUCKET, sourceKey(secondSourceId))).isTrue();

        mockMvc.perform(delete("/api/v1/me/avatar").with(asPlatformAdmin())).andExpect(status().isNoContent());
        assertThat(objectExists(AVATAR_BUCKET, avatarKey(secondId))).isFalse();
        assertThat(objectExists(AVATAR_BUCKET, sourceKey(secondSourceId))).isFalse();
        mockMvc.perform(get("/api/v1/me").with(asPlatformAdmin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.avatarUrl").doesNotExist());
        mockMvc.perform(delete("/api/v1/me/avatar").with(asPlatformAdmin())).andExpect(status().isNoContent());
    }

    @Test
    void storesSquarePngInAvatarBucket() throws Exception {
        Account account = support.eligible("avatar.store");
        for (var sample : List.of(
                new Sample(AvatarTestImages.jpeg(640, 360), "photo.jpg", "image/jpeg"),
                new Sample(AvatarTestImages.png(300, 500), "photo.png", "image/png"),
                new Sample(AvatarTestImages.webp(), "photo.webp", "image/webp"))) {
            String assetId = upload(account, sample.content(), sample.fileName(), sample.contentType());
            String sourceId = sourceIdOf(account.id());

            MockHttpServletResponse served = mockMvc.perform(get("/api/v1/avatars/{id}", assetId).with(sessionOf(account)))
                    .andExpect(status().isOk())
                    .andReturn()
                    .getResponse();
            assertThat(served.getContentType()).isEqualTo("image/png");
            BufferedImage image = ImageIO.read(new ByteArrayInputStream(served.getContentAsByteArray()));
            assertThat(image.getWidth()).isEqualTo(256);
            assertThat(image.getHeight()).isEqualTo(256);
            assertThat(objectExists(AVATAR_BUCKET, avatarKey(assetId))).as(sample.fileName()).isTrue();
            assertThat(objectExists(AVATAR_BUCKET, sourceKey(sourceId))).as(sample.fileName()).isTrue();
            assertThat(objectKeys(PRIVATE_BUCKET)).as("avatars never go to the shared private bucket")
                    .doesNotContain(avatarKey(assetId), sourceKey(sourceId));
        }
    }

    @Test
    void acceptsSixMegabyteFile() throws Exception {
        Account account = support.eligible("avatar.sixmb");
        byte[] sixMbPng = AvatarTestImages.padded(AvatarTestImages.png(64, 64), 6 * 1024 * 1024);

        MvcResult result = mockMvc.perform(putAvatar(sixMbPng, "six-mb.png", "image/png").with(sessionOf(account)))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString());
        assertThat(body.get("avatarAssetId").asText()).isNotBlank();
    }

    @Test
    void sizeBoundary() throws Exception {
        Account account = support.eligible("avatar.size");
        byte[] png = AvatarTestImages.png(64, 64);

        upload(account, AvatarTestImages.padded(png, TWENTY_MB), "exact-20mb.png", "image/png");

        MockHttpServletResponse tooLarge = uploadExpecting(
                account, AvatarTestImages.padded(png, TWENTY_MB + 1), "over-20mb.png", 413);
        assertThat(tooLarge.getContentAsString()).contains("AVATAR_TOO_LARGE");
    }

    @Test
    void fakeExtensionAndAnimatedWebpRefused() throws Exception {
        Account account = support.eligible("avatar.fake");

        MockHttpServletResponse fake = uploadExpecting(account, AvatarTestImages.text(), "avatar.jpg", 422);
        assertThat(fake.getContentAsString()).contains("AVATAR_INVALID_IMAGE");

        MockHttpServletResponse animated = uploadExpecting(account, AvatarTestImages.animatedWebp(), "anim.webp", 422);
        assertThat(animated.getContentAsString()).contains("AVATAR_INVALID_IMAGE");

        MockHttpServletResponse headerOnly = uploadExpecting(
                account, AvatarTestImages.pngHeaderOnly(64, 64), "header-only.png", 422);
        assertThat(headerOnly.getContentAsString()).contains("AVATAR_INVALID_IMAGE");

        upload(account, AvatarTestImages.png(32, 32), "really-a-png.txt", "text/plain");
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM identity.user_avatar WHERE user_id = ?", Integer.class, account.id())).isEqualTo(1);
    }

    @Test
    void dimensionBoundary() throws Exception {
        Account account = support.eligible("avatar.dims");

        upload(account, AvatarTestImages.png(4097, 4096), "over-old-limit.png", "image/png");

        for (byte[] over : List.of(
                AvatarTestImages.pngHeaderOnly(10000, 5001),
                AvatarTestImages.pngHeaderOnly(8000, 8000))) {
            MockHttpServletResponse response = uploadExpecting(account, over, "over-50mp.png", 422);
            assertThat(response.getContentAsString()).contains("AVATAR_DIMENSIONS_EXCEEDED");
        }
    }

    @Test
    void replaceAndDeleteRemoveObjects() throws Exception {
        Account account = support.eligible("avatar.replace");
        String first = upload(account, AvatarTestImages.png(64, 64), "one.png", "image/png");
        String firstSource = sourceIdOf(account.id());
        assertThat(objectExists(AVATAR_BUCKET, avatarKey(first))).isTrue();
        assertThat(objectExists(AVATAR_BUCKET, sourceKey(firstSource))).isTrue();

        String second = upload(account, AvatarTestImages.jpeg(80, 80), "two.jpg", "image/jpeg");
        String secondSource = sourceIdOf(account.id());

        assertThat(second).isNotEqualTo(first);
        assertThat(secondSource).isNotEqualTo(firstSource);
        assertThat(objectExists(AVATAR_BUCKET, avatarKey(first))).isFalse();
        assertThat(objectExists(AVATAR_BUCKET, sourceKey(firstSource))).isFalse();
        assertThat(objectExists(AVATAR_BUCKET, avatarKey(second))).isTrue();
        assertThat(objectExists(AVATAR_BUCKET, sourceKey(secondSource))).isTrue();
        mockMvc.perform(get("/api/v1/avatars/{id}", first).with(sessionOf(account))).andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/me").with(sessionOf(account)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.avatarUrl").value("/api/v1/avatars/" + second));

        mockMvc.perform(delete("/api/v1/me/avatar").with(sessionOf(account))).andExpect(status().isNoContent());

        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM identity.user_avatar WHERE user_id = ?", Integer.class, account.id())).isZero();
        assertThat(objectExists(AVATAR_BUCKET, avatarKey(second))).isFalse();
        assertThat(objectExists(AVATAR_BUCKET, sourceKey(secondSource))).isFalse();
        mockMvc.perform(get("/api/v1/avatars/{id}", second).with(sessionOf(account))).andExpect(status().isNotFound());
        mockMvc.perform(delete("/api/v1/me/avatar").with(sessionOf(account))).andExpect(status().isNoContent());
        mockMvc.perform(get("/api/v1/me/profile").with(sessionOf(account)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.avatarUrl").doesNotExist());
        mockMvc.perform(get("/api/v1/me").with(sessionOf(account)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.avatarUrl").doesNotExist());
    }

    @Test
    void concurrentReplaceLeavesSingleAvatarPair() throws Exception {
        Account account = support.eligible("avatar.race");
        List<String> keysBefore = objectKeys(AVATAR_BUCKET);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        List<String> assetIds = Collections.synchronizedList(new ArrayList<>());
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                int size = 40 + i * 10;
                futures.add(pool.submit(() -> {
                    start.await();
                    assetIds.add(upload(account, AvatarTestImages.png(size, size), "race.png", "image/png"));
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> future : futures) {
                future.get();
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(assetIds).hasSize(2);
        String current = jdbc.queryForObject(
                "SELECT asset_id::text FROM identity.user_avatar WHERE user_id = ?", String.class, account.id());
        String currentSource = sourceIdOf(account.id());
        assertThat(assetIds).contains(current);
        List<String> delta = new ArrayList<>(objectKeys(AVATAR_BUCKET));
        delta.removeAll(keysBefore);
        assertThat(delta).containsExactlyInAnyOrder(avatarKey(current), sourceKey(currentSource));
        assertThat(objectKeys(AVATAR_BUCKET)).containsAll(keysBefore);
    }

    @Test
    void failedObjectDeleteIsRetriedWithoutTouchingTheCurrentObjects() throws Exception {
        Account account = support.eligible("avatar.cleanup");
        String first = upload(account, AvatarTestImages.png(64, 64), "one.png", "image/png");
        String firstSource = sourceIdOf(account.id());
        doThrow(new ExternalServiceException("INTERNAL_ERROR", null, new RuntimeException("minio down")))
                .when(avatarStorage).delete(anyString());

        String second = upload(account, AvatarTestImages.png(70, 70), "two.png", "image/png");
        String secondSource = sourceIdOf(account.id());

        assertThat(objectExists(AVATAR_BUCKET, avatarKey(first))).isTrue();
        assertThat(objectExists(AVATAR_BUCKET, sourceKey(firstSource))).isTrue();
        assertThat(pendingCleanup(avatarKey(first))).isEqualTo(1);
        assertThat(pendingCleanup(sourceKey(firstSource))).isEqualTo(1);
        assertThat(avatarService.sweepPendingDeletes()).isZero();
        assertThat(jdbc.queryForObject(
                "SELECT attempts FROM identity.avatar_object_cleanup WHERE object_key = ?",
                Integer.class, avatarKey(first))).isEqualTo(1);

        mockMvc.perform(delete("/api/v1/me/avatar").with(sessionOf(account))).andExpect(status().isNoContent());
        assertThat(objectExists(AVATAR_BUCKET, avatarKey(second))).isTrue();
        assertThat(objectExists(AVATAR_BUCKET, sourceKey(secondSource))).isTrue();
        assertThat(pendingCleanup(avatarKey(second))).isEqualTo(1);
        assertThat(pendingCleanup(sourceKey(secondSource))).isEqualTo(1);

        org.mockito.Mockito.doCallRealMethod().when(avatarStorage).delete(anyString());
        assertThat(avatarService.sweepPendingDeletes()).isEqualTo(4);
        assertThat(objectExists(AVATAR_BUCKET, avatarKey(first))).isFalse();
        assertThat(objectExists(AVATAR_BUCKET, sourceKey(firstSource))).isFalse();
        assertThat(objectExists(AVATAR_BUCKET, avatarKey(second))).isFalse();
        assertThat(objectExists(AVATAR_BUCKET, sourceKey(secondSource))).isFalse();
        assertThat(pendingCleanup(avatarKey(first)) + pendingCleanup(sourceKey(firstSource))
                + pendingCleanup(avatarKey(second)) + pendingCleanup(sourceKey(secondSource))).isZero();

        String third = upload(account, AvatarTestImages.png(50, 50), "three.png", "image/png");
        String thirdSource = sourceIdOf(account.id());
        jdbc.update("INSERT INTO identity.avatar_object_cleanup (object_key) VALUES (?)", avatarKey(third));
        jdbc.update("INSERT INTO identity.avatar_object_cleanup (object_key) VALUES (?)", sourceKey(thirdSource));
        assertThat(avatarService.sweepPendingDeletes()).isEqualTo(2);
        assertThat(objectExists(AVATAR_BUCKET, avatarKey(third))).isTrue();
        assertThat(objectExists(AVATAR_BUCKET, sourceKey(thirdSource))).isTrue();
        mockMvc.perform(get("/api/v1/avatars/{id}", third).with(sessionOf(account))).andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/me/avatar/source/{id}", thirdSource).with(sessionOf(account)))
                .andExpect(status().isOk());
        assertThat(pendingCleanup(avatarKey(third)) + pendingCleanup(sourceKey(thirdSource))).isZero();
    }

    @Test
    void storageFailureKeepsCurrentAvatar() throws Exception {
        Account account = support.eligible("avatar.fail");
        String first = upload(account, AvatarTestImages.png(64, 64), "one.png", "image/png");
        String firstSource = sourceIdOf(account.id());
        List<String> keysBefore = objectKeys(AVATAR_BUCKET);
        doThrow(new ExternalServiceException("INTERNAL_ERROR", null, new RuntimeException("minio down")))
                .when(avatarStorage).put(anyString(), any(), anyString());

        MockHttpServletResponse response = mockMvc.perform(
                        putAvatar(AvatarTestImages.png(70, 70), "two.png", "image/png").with(sessionOf(account)))
                .andReturn()
                .getResponse();

        assertThat(response.getStatus()).isEqualTo(502);
        assertThat(jdbc.queryForObject(
                "SELECT asset_id::text FROM identity.user_avatar WHERE user_id = ?", String.class, account.id()))
                .isEqualTo(first);
        assertThat(objectExists(AVATAR_BUCKET, avatarKey(first))).isTrue();
        assertThat(objectExists(AVATAR_BUCKET, sourceKey(firstSource))).isTrue();
        mockMvc.perform(get("/api/v1/avatars/{id}", first).with(sessionOf(account))).andExpect(status().isOk());
        assertThat(objectKeys(AVATAR_BUCKET)).isEqualTo(keysBefore);
    }

    private record Sample(byte[] content, String fileName, String contentType) {
    }
}
