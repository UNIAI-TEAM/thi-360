package vn.unicom.thi360.identity.avatar;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MvcResult;
import vn.unicom.thi360.identity.AbstractAvatarMinioIT;
import vn.unicom.thi360.identity.AvatarTestImages;
import vn.unicom.thi360.shared.storage.ObjectStorage;

/** SPEC-A AC-40a: server-side two-device conflict and source-identity invariants (a..e). */
class AvatarTwoDevicesIT extends AbstractAvatarMinioIT {

    @Autowired
    private ObjectMapper objectMapper;
    @MockitoSpyBean(name = "avatarObjectStorage")
    private ObjectStorage avatarStorage;

    @AfterEach
    void resetStorageSpy() {
        reset(avatarStorage);
    }

    private String upload(TestAccount account, byte[] content) throws Exception {
        MvcResult result = mockMvc.perform(putAvatar(content, "photo.png", "image/png").with(sessionOf(account)))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).get("avatarAssetId").asText();
    }

    private BufferedImage fetchSourceImage(TestAccount account, String sourceId) throws Exception {
        byte[] bytes = mockMvc.perform(get("/api/v1/me/avatar/source/{id}", sourceId).with(sessionOf(account)))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsByteArray();
        return ImageIO.read(new ByteArrayInputStream(bytes));
    }

    @Test
    void caseA_deviceALosesResponseOnFocusP_deviceBReplacesAndSetsSameP_profileRevealsNewSource() throws Exception {
        TestAccount account = createAccount("avatar.2dev.a");
        String assetA = upload(account, AvatarTestImages.strip8to1(100));
        String sourceA = sourceIdOf(account.id());
        String sourceUrlA = "/api/v1/me/avatar/source/" + sourceA;

        BigDecimal focusPx = new BigDecimal("0.250");
        BigDecimal focusPy = new BigDecimal("0.500");

        mockMvc.perform(putAvatarFocus(assetA, focusPx, focusPy).with(sessionOf(account)))
                .andExpect(status().isOk());

        String assetB = upload(account, AvatarTestImages.strip8to1(120));
        String sourceB = sourceIdOf(account.id());
        String sourceUrlB = "/api/v1/me/avatar/source/" + sourceB;
        assertThat(sourceB).isNotEqualTo(sourceA);

        MvcResult deviceBSave = mockMvc.perform(putAvatarFocus(assetB, focusPx, focusPy).with(sessionOf(account)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.avatarSourceUrl").value(sourceUrlB))
                .andExpect(jsonPath("$.avatarFocus.x").value(0.25))
                .andExpect(jsonPath("$.avatarFocus.y").value(0.5))
                .andReturn();
        String assetBAfterP = objectMapper.readTree(deviceBSave.getResponse().getContentAsString())
                .get("avatarAssetId").asText();

        mockMvc.perform(get("/api/v1/me/profile").with(sessionOf(account)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.avatarAssetId").value(assetBAfterP))
                .andExpect(jsonPath("$.avatarUrl").value("/api/v1/avatars/" + assetBAfterP))
                .andExpect(jsonPath("$.avatarSourceUrl").value(sourceUrlB))
                .andExpect(jsonPath("$.avatarFocus.x").value(0.25))
                .andExpect(jsonPath("$.avatarFocus.y").value(0.5));
        mockMvc.perform(get("/api/v1/me").with(sessionOf(account)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.avatarUrl").value("/api/v1/avatars/" + assetBAfterP))
                .andExpect(jsonPath("$.avatarSourceUrl").value(sourceUrlB))
                .andExpect(jsonPath("$.avatarFocus.x").value(0.25))
                .andExpect(jsonPath("$.avatarFocus.y").value(0.5));
        assertThat(sourceUrlB).isNotEqualTo(sourceUrlA);

        mockMvc.perform(get("/api/v1/me/avatar/source/{id}", sourceA).with(sessionOf(account)))
                .andExpect(status().isNotFound());
        BufferedImage servedSourceB = fetchSourceImage(account, sourceB);
        assertThat(servedSourceB.getWidth()).isEqualTo(960);
        assertThat(servedSourceB.getHeight()).isEqualTo(120);

        mockMvc.perform(putAvatarFocus(assetA, focusPx, focusPy).with(sessionOf(account)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("AVATAR_CHANGED"));
        assertThat(jdbc.queryForObject(
                "SELECT asset_id::text FROM identity.user_avatar WHERE user_id = ?", String.class, account.id()))
                .isEqualTo(assetBAfterP);
        assertThat(sourceIdOf(account.id())).isEqualTo(sourceB);
    }

    @Test
    void sameCoordinatesSavedTwiceNeverReturnsWrongSource() throws Exception {
        TestAccount account = createAccount("avatar.2dev.samecoord");
        String assetA0 = upload(account, AvatarTestImages.strip8to1(100));
        String sourceA = sourceIdOf(account.id());
        String sourceUrlA = "/api/v1/me/avatar/source/" + sourceA;
        BigDecimal focusX = new BigDecimal("0.300");
        BigDecimal focusY = new BigDecimal("0.700");

        String assetA1 = objectMapper.readTree(mockMvc.perform(
                                putAvatarFocus(assetA0, focusX, focusY).with(sessionOf(account)))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.avatarSourceUrl").value(sourceUrlA))
                        .andExpect(jsonPath("$.avatarFocus.x").value(0.3))
                        .andExpect(jsonPath("$.avatarFocus.y").value(0.7))
                        .andReturn()
                        .getResponse()
                        .getContentAsString())
                .get("avatarAssetId").asText();
        String assetA2 = objectMapper.readTree(mockMvc.perform(
                                putAvatarFocus(assetA1, focusX, focusY).with(sessionOf(account)))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.avatarSourceUrl").value(sourceUrlA))
                        .andExpect(jsonPath("$.avatarFocus.x").value(0.3))
                        .andExpect(jsonPath("$.avatarFocus.y").value(0.7))
                        .andReturn()
                        .getResponse()
                        .getContentAsString())
                .get("avatarAssetId").asText();
        assertThat(assetA2).isNotEqualTo(assetA1).isNotEqualTo(assetA0);
        BufferedImage servedA = fetchSourceImage(account, sourceA);
        assertThat(servedA.getWidth()).isEqualTo(800);
        assertThat(servedA.getHeight()).isEqualTo(100);

        String assetB0 = upload(account, AvatarTestImages.strip8to1(120));
        String sourceB = sourceIdOf(account.id());
        String sourceUrlB = "/api/v1/me/avatar/source/" + sourceB;
        assertThat(sourceB).isNotEqualTo(sourceA);

        String assetB1 = objectMapper.readTree(mockMvc.perform(
                                putAvatarFocus(assetB0, focusX, focusY).with(sessionOf(account)))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.avatarSourceUrl").value(sourceUrlB))
                        .andExpect(jsonPath("$.avatarFocus.x").value(0.3))
                        .andExpect(jsonPath("$.avatarFocus.y").value(0.7))
                        .andReturn()
                        .getResponse()
                        .getContentAsString())
                .get("avatarAssetId").asText();

        mockMvc.perform(get("/api/v1/me/profile").with(sessionOf(account)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.avatarAssetId").value(assetB1))
                .andExpect(jsonPath("$.avatarSourceUrl").value(sourceUrlB))
                .andExpect(jsonPath("$.avatarFocus.x").value(0.3))
                .andExpect(jsonPath("$.avatarFocus.y").value(0.7));
        mockMvc.perform(get("/api/v1/me/avatar/source/{id}", sourceA).with(sessionOf(account)))
                .andExpect(status().isNotFound());
        BufferedImage servedB = fetchSourceImage(account, sourceB);
        assertThat(servedB.getWidth()).isEqualTo(960);
        assertThat(servedB.getHeight()).isEqualTo(120);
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

    @Test
    void caseC_midFlightDeleteWhileDeviceAReadsSourceReturnsAvatarChanged() throws Exception {
        TestAccount account = createAccount("avatar.2dev.c.race");
        String assetA = upload(account, AvatarTestImages.strip8to1(100));
        String sourceKeyA = sourceKey(sourceIdOf(account.id()));

        CountDownLatch getEntered = new CountDownLatch(1);
        CountDownLatch allowGet = new CountDownLatch(1);
        doAnswer(inv -> {
            getEntered.countDown();
            assertThat(allowGet.await(10, TimeUnit.SECONDS)).isTrue();
            return inv.callRealMethod();
        }).when(avatarStorage).get(sourceKeyA);

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<MockHttpServletResponse> deviceAFocus = pool.submit(() -> mockMvc.perform(
                            putAvatarFocus(assetA, BigDecimal.ZERO, new BigDecimal("0.500"))
                                    .with(sessionOf(account)))
                    .andReturn()
                    .getResponse());

            assertThat(getEntered.await(10, TimeUnit.SECONDS)).isTrue();
            mockMvc.perform(delete("/api/v1/me/avatar").with(sessionOf(account))).andExpect(status().isNoContent());
            allowGet.countDown();

            MockHttpServletResponse res = deviceAFocus.get(15, TimeUnit.SECONDS);
            assertThat(res.getStatus()).isEqualTo(409);
            assertThat(objectMapper.readTree(res.getContentAsString()).path("code").asText())
                    .isEqualTo("AVATAR_CHANGED");
        } finally {
            allowGet.countDown();
            pool.shutdownNow();
        }
        assertThat(countAuditOutbox("AVATAR_FOCUS_CHANGED", account.id())).isZero();
        mockMvc.perform(get("/api/v1/me/profile").with(sessionOf(account)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.avatarAssetId").doesNotExist())
                .andExpect(jsonPath("$.avatarSourceUrl").doesNotExist());
    }
}
