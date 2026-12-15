package vn.unicom.thi360.identity.avatar;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MvcResult;
import vn.unicom.thi360.identity.AbstractAvatarMinioIT;
import vn.unicom.thi360.identity.AvatarTestImages;
import vn.unicom.thi360.identity.application.AvatarService;
import vn.unicom.thi360.identity.infrastructure.UserAvatarRepository;
import vn.unicom.thi360.shared.api.ExternalServiceException;
import vn.unicom.thi360.shared.storage.ObjectStorage;

/** SPEC-A AC-37: cleanup of rendered and source objects across focus, replace, delete, self-delete, and failures. */
class AvatarCleanupIT extends AbstractAvatarMinioIT {

    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private AvatarService avatarService;
    @MockitoSpyBean(name = "avatarObjectStorage")
    private ObjectStorage avatarStorage;
    @MockitoSpyBean
    private UserAvatarRepository avatarRepository;

    @AfterEach
    void resetSpies() {
        reset(avatarStorage, avatarRepository);
    }

    private String upload(TestAccount account, byte[] content) throws Exception {
        MvcResult result = mockMvc.perform(putAvatar(content, "avatar.png", "image/png").with(sessionOf(account)))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).get("avatarAssetId").asText();
    }

    @Test
    void focusUpdateCleansOnlyOldRenderedAndKeepsSourceForConsecutiveEdits() throws Exception {
        TestAccount account = createAccount("avatar.clean.focus");
        String asset0 = upload(account, AvatarTestImages.strip8to1(100));
        String sourceId = sourceIdOf(account.id());

        String asset1 = objectMapper.readTree(mockMvc.perform(
                                putAvatarFocus(asset0, BigDecimal.ZERO, new BigDecimal("0.500"))
                                        .with(sessionOf(account)))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString())
                .get("avatarAssetId").asText();

        assertThat(objectExists(AVATAR_BUCKET, avatarKey(asset0))).isFalse();
        assertThat(objectExists(AVATAR_BUCKET, avatarKey(asset1))).isTrue();
        assertThat(objectExists(AVATAR_BUCKET, sourceKey(sourceId))).isTrue();

        BufferedImage img1 = decodeServed(account, asset1);
        assertThat(new Color(img1.getRGB(128, 128)).getRed()).isGreaterThan(170);

        String asset2 = objectMapper.readTree(mockMvc.perform(
                                putAvatarFocus(asset1, BigDecimal.ONE, new BigDecimal("0.500"))
                                        .with(sessionOf(account)))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString())
                .get("avatarAssetId").asText();

        assertThat(objectExists(AVATAR_BUCKET, avatarKey(asset1))).isFalse();
        assertThat(objectExists(AVATAR_BUCKET, avatarKey(asset2))).isTrue();
        assertThat(objectExists(AVATAR_BUCKET, sourceKey(sourceId))).isTrue();

        BufferedImage img2 = decodeServed(account, asset2);
        assertThat(new Color(img2.getRGB(128, 128)).getBlue()).isGreaterThan(170);
    }

    @Test
    void replaceDeleteAndSelfDeletionCleanBothRenderedAndSourceObjects() throws Exception {
        TestAccount account = createAccount("avatar.clean.lifecycle");
        String asset1 = upload(account, AvatarTestImages.png(80, 80));
        String source1 = sourceIdOf(account.id());

        String asset2 = upload(account, AvatarTestImages.png(90, 90));
        String source2 = sourceIdOf(account.id());
        assertThat(objectExists(AVATAR_BUCKET, avatarKey(asset1))).isFalse();
        assertThat(objectExists(AVATAR_BUCKET, sourceKey(source1))).isFalse();

        mockMvc.perform(delete("/api/v1/me/avatar").with(sessionOf(account))).andExpect(status().isNoContent());
        assertThat(objectExists(AVATAR_BUCKET, avatarKey(asset2))).isFalse();
        assertThat(objectExists(AVATAR_BUCKET, sourceKey(source2))).isFalse();

        String asset3 = upload(account, AvatarTestImages.png(100, 100));
        String source3 = sourceIdOf(account.id());
        assertThat(objectExists(AVATAR_BUCKET, avatarKey(asset3))).isTrue();
        assertThat(objectExists(AVATAR_BUCKET, sourceKey(source3))).isTrue();

        mockMvc.perform(post("/api/v1/me/account/deletion")
                        .with(studentSessionOf(account))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("currentPassword", account.password()))))
                .andExpect(status().isNoContent());

        assertThat(pendingCleanup(avatarKey(asset3))).isEqualTo(1);
        assertThat(pendingCleanup(sourceKey(source3))).isEqualTo(1);
        assertThat(avatarService.sweepPendingDeletes()).isGreaterThanOrEqualTo(2);
        assertThat(objectExists(AVATAR_BUCKET, avatarKey(asset3))).isFalse();
        assertThat(objectExists(AVATAR_BUCKET, sourceKey(source3))).isFalse();
    }

    @Test
    void replaceFirstPutAckLostLeavesNoOrphanAndPreservesExistingAvatar() throws Exception {
        TestAccount account = createAccount("avatar.clean.put1ack");
        String existingAsset = upload(account, AvatarTestImages.png(80, 80));
        String existingSource = sourceIdOf(account.id());
        List<String> keysBefore = objectKeys(AVATAR_BUCKET);

        AtomicInteger putCount = new AtomicInteger();
        doAnswer(inv -> {
            Object result = inv.callRealMethod();
            if (putCount.incrementAndGet() == 1) {
                throw new ExternalServiceException("INTERNAL_ERROR", null, new RuntimeException("put1 ack lost"));
            }
            return result;
        }).when(avatarStorage).put(anyString(), any(), anyString());

        mockMvc.perform(putAvatar(AvatarTestImages.png(64, 64), "ack1.png", "image/png").with(sessionOf(account)))
                .andExpect(status().isBadGateway());
        assertThat(objectKeys(AVATAR_BUCKET)).containsExactlyInAnyOrderElementsOf(keysBefore);
        assertThat(objectExists(AVATAR_BUCKET, avatarKey(existingAsset))).isTrue();
        assertThat(objectExists(AVATAR_BUCKET, sourceKey(existingSource))).isTrue();

        reset(avatarStorage);
        AtomicInteger putCount2 = new AtomicInteger();
        doAnswer(inv -> {
            Object result = inv.callRealMethod();
            if (putCount2.incrementAndGet() == 1) {
                throw new ExternalServiceException("INTERNAL_ERROR", null, new RuntimeException("put1 ack lost"));
            }
            return result;
        }).when(avatarStorage).put(anyString(), any(), anyString());
        doThrow(new ExternalServiceException("INTERNAL_ERROR", null, new RuntimeException("delete down")))
                .when(avatarStorage).delete(anyString());

        mockMvc.perform(putAvatar(AvatarTestImages.png(64, 64), "ack1q.png", "image/png").with(sessionOf(account)))
                .andExpect(status().isBadGateway());
        reset(avatarStorage);
        assertThat(objectKeys(AVATAR_BUCKET)).hasSize(keysBefore.size() + 1);
        assertThat(avatarService.sweepPendingDeletes()).isGreaterThanOrEqualTo(1);
        assertThat(objectKeys(AVATAR_BUCKET)).containsExactlyInAnyOrderElementsOf(keysBefore);
        assertThat(objectExists(AVATAR_BUCKET, avatarKey(existingAsset))).isTrue();
        assertThat(objectExists(AVATAR_BUCKET, sourceKey(existingSource))).isTrue();
    }

    @Test
    void replaceSecondPutAckLostLeavesNoOrphanSourceAndPreservesExistingAvatar() throws Exception {
        TestAccount account = createAccount("avatar.clean.put2ack");
        String existingAsset = upload(account, AvatarTestImages.png(80, 80));
        String existingSource = sourceIdOf(account.id());
        List<String> keysBefore = objectKeys(AVATAR_BUCKET);

        AtomicInteger putCount = new AtomicInteger();
        doAnswer(inv -> {
            Object result = inv.callRealMethod();
            if (putCount.incrementAndGet() == 2) {
                throw new ExternalServiceException("INTERNAL_ERROR", null, new RuntimeException("put2 ack lost"));
            }
            return result;
        }).when(avatarStorage).put(anyString(), any(), anyString());

        mockMvc.perform(putAvatar(AvatarTestImages.png(64, 64), "ack2.png", "image/png").with(sessionOf(account)))
                .andExpect(status().isBadGateway());
        assertThat(objectKeys(AVATAR_BUCKET)).containsExactlyInAnyOrderElementsOf(keysBefore);
        assertThat(objectExists(AVATAR_BUCKET, avatarKey(existingAsset))).isTrue();
        assertThat(objectExists(AVATAR_BUCKET, sourceKey(existingSource))).isTrue();

        reset(avatarStorage);
        AtomicInteger putCount2 = new AtomicInteger();
        doAnswer(inv -> {
            Object result = inv.callRealMethod();
            if (putCount2.incrementAndGet() == 2) {
                throw new ExternalServiceException("INTERNAL_ERROR", null, new RuntimeException("put2 ack lost"));
            }
            return result;
        }).when(avatarStorage).put(anyString(), any(), anyString());
        doThrow(new ExternalServiceException("INTERNAL_ERROR", null, new RuntimeException("delete also down")))
                .when(avatarStorage).delete(anyString());

        mockMvc.perform(putAvatar(AvatarTestImages.png(64, 64), "ack2q.png", "image/png").with(sessionOf(account)))
                .andExpect(status().isBadGateway());
        reset(avatarStorage);
        assertThat(objectKeys(AVATAR_BUCKET)).hasSize(keysBefore.size() + 2);
        assertThat(avatarService.sweepPendingDeletes()).isGreaterThanOrEqualTo(2);
        assertThat(objectKeys(AVATAR_BUCKET)).containsExactlyInAnyOrderElementsOf(keysBefore);
        assertThat(objectExists(AVATAR_BUCKET, avatarKey(existingAsset))).isTrue();
        assertThat(objectExists(AVATAR_BUCKET, sourceKey(existingSource))).isTrue();

        doThrow(new RuntimeException("simulated db error")).when(avatarRepository).saveAndFlush(any());
        doThrow(new ExternalServiceException("INTERNAL_ERROR", null, new RuntimeException("delete down on db fail")))
                .when(avatarStorage).delete(anyString());

        mockMvc.perform(putAvatar(AvatarTestImages.png(64, 64), "dbfail.png", "image/png").with(sessionOf(account)))
                .andExpect(status().isInternalServerError());
        reset(avatarStorage, avatarRepository);
        assertThat(avatarService.sweepPendingDeletes()).isGreaterThanOrEqualTo(2);
        assertThat(objectKeys(AVATAR_BUCKET)).containsExactlyInAnyOrderElementsOf(keysBefore);
    }

    @Test
    void focusPutAckLostLeavesNoOrphanAndPreservesExistingAvatar() throws Exception {
        TestAccount account = createAccount("avatar.clean.focusack");
        String existingAsset = upload(account, AvatarTestImages.strip8to1(100));
        String existingSource = sourceIdOf(account.id());
        List<String> keysBefore = objectKeys(AVATAR_BUCKET);

        doAnswer(inv -> {
            Object result = inv.callRealMethod();
            throw new ExternalServiceException("INTERNAL_ERROR", null, new RuntimeException("focus put ack lost"));
        }).when(avatarStorage).put(anyString(), any(), anyString());

        mockMvc.perform(putAvatarFocus(existingAsset, BigDecimal.ZERO, new BigDecimal("0.500"))
                        .with(sessionOf(account)))
                .andExpect(status().isBadGateway());
        assertThat(objectKeys(AVATAR_BUCKET)).containsExactlyInAnyOrderElementsOf(keysBefore);
        assertThat(objectExists(AVATAR_BUCKET, avatarKey(existingAsset))).isTrue();
        assertThat(objectExists(AVATAR_BUCKET, sourceKey(existingSource))).isTrue();

        reset(avatarStorage);
        doAnswer(inv -> {
            Object result = inv.callRealMethod();
            throw new ExternalServiceException("INTERNAL_ERROR", null, new RuntimeException("focus put ack lost"));
        }).when(avatarStorage).put(anyString(), any(), anyString());
        doThrow(new ExternalServiceException("INTERNAL_ERROR", null, new RuntimeException("delete down")))
                .when(avatarStorage).delete(anyString());

        mockMvc.perform(putAvatarFocus(existingAsset, BigDecimal.ZERO, new BigDecimal("0.500"))
                        .with(sessionOf(account)))
                .andExpect(status().isBadGateway());
        reset(avatarStorage);
        assertThat(objectKeys(AVATAR_BUCKET)).hasSize(keysBefore.size() + 1);
        assertThat(avatarService.sweepPendingDeletes()).isGreaterThanOrEqualTo(1);
        assertThat(objectKeys(AVATAR_BUCKET)).containsExactlyInAnyOrderElementsOf(keysBefore);
        assertThat(objectExists(AVATAR_BUCKET, avatarKey(existingAsset))).isTrue();
        assertThat(objectExists(AVATAR_BUCKET, sourceKey(existingSource))).isTrue();
    }

    private BufferedImage decodeServed(TestAccount account, String assetId) throws Exception {
        byte[] bytes = mockMvc.perform(get("/api/v1/avatars/{id}", assetId).with(sessionOf(account)))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsByteArray();
        return ImageIO.read(new ByteArrayInputStream(bytes));
    }
}
