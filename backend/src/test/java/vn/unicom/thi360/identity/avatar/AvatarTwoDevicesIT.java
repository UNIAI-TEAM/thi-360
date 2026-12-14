package vn.unicom.thi360.identity.avatar;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MvcResult;
import vn.unicom.thi360.identity.AbstractAvatarMinioIT;
import vn.unicom.thi360.identity.AvatarTestImages;

/** SPEC-A AC-40a: server-side two-device conflict and source-identity invariants (a..e). */
class AvatarTwoDevicesIT extends AbstractAvatarMinioIT {

    @Autowired
    private ObjectMapper objectMapper;

    private String upload(TestAccount account, byte[] content) throws Exception {
        MvcResult result = mockMvc.perform(putAvatar(content, "photo.png", "image/png").with(sessionOf(account)))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).get("avatarAssetId").asText();
    }

    @Test
    void caseA_replaceAndSameFocusCreatesNewSourceIdAndRejectsStaleDeviceA() throws Exception {
        TestAccount account = createAccount("avatar.2dev.a");
        String assetA = upload(account, AvatarTestImages.strip8to1(100));
        String sourceA = sourceIdOf(account.id());

        String assetB = upload(account, AvatarTestImages.strip8to1(120));
        String sourceB = sourceIdOf(account.id());
        assertThat(sourceB).isNotEqualTo(sourceA);

        BigDecimal focusP = new BigDecimal("0.250");
        MvcResult deviceBSave = mockMvc.perform(putAvatarFocus(assetB, focusP, new BigDecimal("0.500"))
                        .with(sessionOf(account)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.avatarSourceUrl").value("/api/v1/me/avatar/source/" + sourceB))
                .andExpect(jsonPath("$.avatarFocus.x").value(0.25))
                .andExpect(jsonPath("$.avatarFocus.y").value(0.5))
                .andReturn();
        String assetBAfterP = objectMapper.readTree(deviceBSave.getResponse().getContentAsString())
                .get("avatarAssetId").asText();

        mockMvc.perform(putAvatarFocus(assetA, focusP, new BigDecimal("0.500")).with(sessionOf(account)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("AVATAR_CHANGED"));
        mockMvc.perform(get("/api/v1/me/avatar/source/{id}", sourceA).with(sessionOf(account)))
                .andExpect(status().isNotFound());
        assertThat(jdbc.queryForObject(
                "SELECT asset_id::text FROM identity.user_avatar WHERE user_id = ?", String.class, account.id()))
                .isEqualTo(assetBAfterP);
        assertThat(sourceIdOf(account.id())).isEqualTo(sourceB);
    }

    @Test
    void caseB_sameSourceDeviceBUpdatesToQThenDeviceACannotOverwrite() throws Exception {
        TestAccount account = createAccount("avatar.2dev.b");
        String initialAsset = upload(account, AvatarTestImages.strip8to1(100));
        String sourceId = sourceIdOf(account.id());

        MvcResult deviceB = mockMvc.perform(
                        putAvatarFocus(initialAsset, new BigDecimal("0.800"), new BigDecimal("0.500"))
                                .with(sessionOf(account)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.avatarSourceUrl").value("/api/v1/me/avatar/source/" + sourceId))
                .andExpect(jsonPath("$.avatarFocus.x").value(0.8))
                .andExpect(jsonPath("$.avatarFocus.y").value(0.5))
                .andReturn();
        String assetAfterQ = objectMapper.readTree(deviceB.getResponse().getContentAsString())
                .get("avatarAssetId").asText();

        mockMvc.perform(putAvatarFocus(initialAsset, new BigDecimal("0.100"), new BigDecimal("0.500"))
                        .with(sessionOf(account)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("AVATAR_CHANGED"));

        assertThat(sourceIdOf(account.id())).isEqualTo(sourceId);
        assertThat(jdbc.queryForObject(
                "SELECT asset_id::text FROM identity.user_avatar WHERE user_id = ?", String.class, account.id()))
                .isEqualTo(assetAfterQ);
        assertThat(jdbc.queryForObject(
                "SELECT focus_x FROM identity.user_avatar WHERE user_id = ?", BigDecimal.class, account.id()))
                .isEqualByComparingTo("0.800");
    }

    @Test
    void caseC_deviceBDeletesAvatarThenDeviceAFailsAndProfileHasNoAvatar() throws Exception {
        TestAccount account = createAccount("avatar.2dev.c");
        String assetA = upload(account, AvatarTestImages.strip8to1(100));
        String sourceA = sourceIdOf(account.id());

        mockMvc.perform(delete("/api/v1/me/avatar").with(sessionOf(account))).andExpect(status().isNoContent());

        mockMvc.perform(putAvatarFocus(assetA, BigDecimal.ZERO, new BigDecimal("0.500")).with(sessionOf(account)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("AVATAR_CHANGED"));
        mockMvc.perform(get("/api/v1/me/avatar/source/{id}", sourceA).with(sessionOf(account)))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/me/profile").with(sessionOf(account)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.avatarAssetId").doesNotExist())
                .andExpect(jsonPath("$.avatarUrl").doesNotExist())
                .andExpect(jsonPath("$.avatarSourceUrl").doesNotExist())
                .andExpect(jsonPath("$.avatarFocus").doesNotExist());
    }

    @Test
    void caseD_oldSourceIdReturns404AfterReplaceNeverNewSourceBytes() throws Exception {
        TestAccount account = createAccount("avatar.2dev.d");
        upload(account, AvatarTestImages.png(200, 100));
        String oldSourceId = sourceIdOf(account.id());

        upload(account, AvatarTestImages.png(300, 150));
        String newSourceId = sourceIdOf(account.id());
        assertThat(newSourceId).isNotEqualTo(oldSourceId);

        mockMvc.perform(get("/api/v1/me/avatar/source/{id}", oldSourceId).with(sessionOf(account)))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/me/avatar/source/{id}", newSourceId).with(sessionOf(account)))
                .andExpect(status().isOk());
    }

    @Test
    void caseE_twoConsecutiveFocusUpdatesKeepSourceIdAndRotateAssetId() throws Exception {
        TestAccount account = createAccount("avatar.2dev.e");
        String asset0 = upload(account, AvatarTestImages.strip8to1(100));
        String sourceId = sourceIdOf(account.id());

        String asset1 = objectMapper.readTree(mockMvc.perform(
                                putAvatarFocus(asset0, BigDecimal.ZERO, new BigDecimal("0.500"))
                                        .with(sessionOf(account)))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.avatarSourceUrl").value("/api/v1/me/avatar/source/" + sourceId))
                        .andExpect(jsonPath("$.avatarFocus.x").value(0.0))
                        .andExpect(jsonPath("$.avatarFocus.y").value(0.5))
                        .andReturn()
                        .getResponse()
                        .getContentAsString())
                .get("avatarAssetId").asText();
        assertThat(asset1).isNotEqualTo(asset0);
        assertThat(sourceIdOf(account.id())).isEqualTo(sourceId);

        String asset2 = objectMapper.readTree(mockMvc.perform(
                                putAvatarFocus(asset1, BigDecimal.ONE, new BigDecimal("0.500"))
                                        .with(sessionOf(account)))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.avatarSourceUrl").value("/api/v1/me/avatar/source/" + sourceId))
                        .andExpect(jsonPath("$.avatarFocus.x").value(1.0))
                        .andExpect(jsonPath("$.avatarFocus.y").value(0.5))
                        .andReturn()
                        .getResponse()
                        .getContentAsString())
                .get("avatarAssetId").asText();
        assertThat(asset2).isNotEqualTo(asset1).isNotEqualTo(asset0);
        assertThat(sourceIdOf(account.id())).isEqualTo(sourceId);
    }
}
