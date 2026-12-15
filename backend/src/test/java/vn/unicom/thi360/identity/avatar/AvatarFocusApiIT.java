package vn.unicom.thi360.identity.avatar;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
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

class AvatarFocusApiIT extends AbstractAvatarMinioIT {

    @Autowired
    private ObjectMapper objectMapper;
    @MockitoSpyBean(name = "avatarObjectStorage")
    private ObjectStorage avatarStorage;

    @AfterEach
    void resetStorageSpy() {
        reset(avatarStorage);
    }

    private String upload(TestAccount account, byte[] content) throws Exception {
        MvcResult result = mockMvc.perform(putAvatar(content, "avatar.png", "image/png").with(sessionOf(account)))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).get("avatarAssetId").asText();
    }

    @Test
    void sourceEndpointEnforcesOwnershipCacheControlAndNeverServesViaPublicAvatarPath() throws Exception {
        TestAccount owner = createAccount("avatar.src.owner");
        TestAccount other = createAccount("avatar.src.other");

        String assetId = upload(owner, AvatarTestImages.png(400, 200));
        String sourceId = sourceIdOf(owner.id());
        String expectedSourceUrl = "/api/v1/me/avatar/source/" + sourceId;
        assertThat(sourceId).isNotBlank().isNotEqualTo(assetId);

        mockMvc.perform(get("/api/v1/me").with(sessionOf(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.avatarSourceUrl").value(expectedSourceUrl))
                .andExpect(jsonPath("$.avatarFocus").doesNotExist());
        mockMvc.perform(get("/api/v1/me/profile").with(sessionOf(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.avatarSourceUrl").value(expectedSourceUrl))
                .andExpect(jsonPath("$.avatarFocus").doesNotExist());

        mockMvc.perform(get("/api/v1/me/avatar/source/{id}", sourceId)).andExpect(status().isUnauthorized());

        MockHttpServletResponse ok = mockMvc.perform(
                        get("/api/v1/me/avatar/source/{id}", sourceId).with(sessionOf(owner)))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse();
        assertThat(ok.getContentType()).isEqualTo("image/png");
        assertThat(ok.getHeader("Cache-Control")).contains("private").contains("no-store");
        assertThat(ok.getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
        BufferedImage sourceImg = ImageIO.read(new ByteArrayInputStream(ok.getContentAsByteArray()));
        assertThat(sourceImg.getWidth()).isEqualTo(400);
        assertThat(sourceImg.getHeight()).isEqualTo(200);

        mockMvc.perform(get("/api/v1/me/avatar/source/{id}", sourceId).with(sessionOf(other)))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/avatars/{id}", sourceId).with(sessionOf(owner)))
                .andExpect(status().isNotFound());

        upload(owner, AvatarTestImages.png(300, 300));
        String newSourceId = sourceIdOf(owner.id());
        assertThat(newSourceId).isNotEqualTo(sourceId);
        mockMvc.perform(get("/api/v1/me/avatar/source/{id}", sourceId).with(sessionOf(owner)))
                .andExpect(status().isNotFound());

        mockMvc.perform(delete("/api/v1/me/avatar").with(sessionOf(owner))).andExpect(status().isNoContent());
        mockMvc.perform(get("/api/v1/me/avatar/source/{id}", newSourceId).with(sessionOf(owner)))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/me").with(sessionOf(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.avatarSourceUrl").doesNotExist())
                .andExpect(jsonPath("$.avatarFocus").doesNotExist());
    }

    @Test
    void focusUpdateValidatesCoordinatesMissingSourceStaleAssetAndAuditsOnlyOnSuccess() throws Exception {
        TestAccount account = createAccount("avatar.focus");
        String assetId = upload(account, AvatarTestImages.strip8to1(100));
        String sourceId = sourceIdOf(account.id());

        mockMvc.perform(putAvatarFocus(assetId, new BigDecimal("-0.001"), new BigDecimal("0.500")).with(sessionOf(account)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.fieldErrors[0].field").value("x"))
                .andExpect(jsonPath("$.fieldErrors[0].code").value("OUT_OF_RANGE"));
        mockMvc.perform(putAvatarFocus(assetId, new BigDecimal("0.500"), new BigDecimal("1.001")).with(sessionOf(account)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.fieldErrors[0].field").value("y"))
                .andExpect(jsonPath("$.fieldErrors[0].code").value("OUT_OF_RANGE"));
        assertThat(countAuditOutbox("AVATAR_FOCUS_CHANGED", account.id())).isZero();

        mockMvc.perform(putAvatarFocus(UUID.randomUUID().toString(), new BigDecimal("0.200"), new BigDecimal("0.500"))
                        .with(sessionOf(account)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("AVATAR_CHANGED"));
        assertThat(countAuditOutbox("AVATAR_FOCUS_CHANGED", account.id())).isZero();

        MvcResult updated = mockMvc.perform(putAvatarFocus(assetId, new BigDecimal("0.000"), new BigDecimal("0.500"))
                        .with(sessionOf(account)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.avatarSourceUrl").value("/api/v1/me/avatar/source/" + sourceId))
                .andExpect(jsonPath("$.avatarFocus.x").value(0.0))
                .andExpect(jsonPath("$.avatarFocus.y").value(0.5))
                .andReturn();
        String newAssetId = objectMapper.readTree(updated.getResponse().getContentAsString())
                .get("avatarAssetId").asText();
        assertThat(newAssetId).isNotEqualTo(assetId);
        assertThat(sourceIdOf(account.id())).isEqualTo(sourceId);
        mockMvc.perform(get("/api/v1/me").with(sessionOf(account)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.avatarUrl").value("/api/v1/avatars/" + newAssetId))
                .andExpect(jsonPath("$.avatarSourceUrl").value("/api/v1/me/avatar/source/" + sourceId))
                .andExpect(jsonPath("$.avatarFocus.x").value(0.0))
                .andExpect(jsonPath("$.avatarFocus.y").value(0.5));
        assertThat(jdbc.queryForObject(
                "SELECT focus_x FROM identity.user_avatar WHERE user_id = ?", BigDecimal.class, account.id()))
                .isEqualByComparingTo("0.000");
        assertThat(jdbc.queryForObject(
                "SELECT focus_y FROM identity.user_avatar WHERE user_id = ?", BigDecimal.class, account.id()))
                .isEqualByComparingTo("0.500");
        assertThat(countAuditOutbox("AVATAR_FOCUS_CHANGED", account.id())).isEqualTo(1);

        mockMvc.perform(putAvatarFocus(assetId, new BigDecimal("1.000"), new BigDecimal("0.500"))
                        .with(sessionOf(account)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("AVATAR_CHANGED"));
        assertThat(countAuditOutbox("AVATAR_FOCUS_CHANGED", account.id())).isEqualTo(1);

        jdbc.update(
                "UPDATE identity.user_avatar SET source_id = NULL, source_object_key = NULL WHERE user_id = ?",
                account.id());
        mockMvc.perform(get("/api/v1/me/profile").with(sessionOf(account)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.avatarSourceUrl").doesNotExist());
        mockMvc.perform(putAvatarFocus(newAssetId, new BigDecimal("0.500"), new BigDecimal("0.500"))
                        .with(sessionOf(account)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("AVATAR_SOURCE_MISSING"));
        assertThat(countAuditOutbox("AVATAR_FOCUS_CHANGED", account.id())).isEqualTo(1);
    }

    @Test
    void concurrentFocusUpdatesWithSameAssetIdAllowOnlyOneWinner() throws Exception {
        TestAccount account = createAccount("avatar.focus.race");
        String initialAssetId = upload(account, AvatarTestImages.strip8to1(100));
        String sourceId = sourceIdOf(account.id());
        List<String> keysBefore = objectKeys(AVATAR_BUCKET);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        List<Integer> statuses = Collections.synchronizedList(new ArrayList<>());
        List<String> conflictCodes = Collections.synchronizedList(new ArrayList<>());
        try {
            Future<?> first = pool.submit(() -> {
                ready.countDown();
                start.await();
                MockHttpServletResponse res = mockMvc.perform(
                                putAvatarFocus(initialAssetId, BigDecimal.ZERO, new BigDecimal("0.500"))
                                        .with(sessionOf(account)))
                        .andReturn()
                        .getResponse();
                statuses.add(res.getStatus());
                if (res.getStatus() == 409) {
                    conflictCodes.add(objectMapper.readTree(res.getContentAsString()).path("code").asText());
                }
                return null;
            });
            Future<?> second = pool.submit(() -> {
                ready.countDown();
                start.await();
                MockHttpServletResponse res = mockMvc.perform(
                                putAvatarFocus(initialAssetId, BigDecimal.ONE, new BigDecimal("0.500"))
                                        .with(sessionOf(account)))
                        .andReturn()
                        .getResponse();
                statuses.add(res.getStatus());
                if (res.getStatus() == 409) {
                    conflictCodes.add(objectMapper.readTree(res.getContentAsString()).path("code").asText());
                }
                return null;
            });
            ready.await();
            start.countDown();
            first.get();
            second.get();
        } finally {
            pool.shutdownNow();
        }

        assertThat(statuses).containsExactlyInAnyOrder(200, 409);
        assertThat(conflictCodes).containsExactly("AVATAR_CHANGED");
        assertThat(countAuditOutbox("AVATAR_FOCUS_CHANGED", account.id())).isEqualTo(1);

        String winningAssetId = jdbc.queryForObject(
                "SELECT asset_id::text FROM identity.user_avatar WHERE user_id = ?", String.class, account.id());
        assertThat(winningAssetId).isNotEqualTo(initialAssetId);
        assertThat(sourceIdOf(account.id())).isEqualTo(sourceId);

        List<String> currentKeys = new ArrayList<>(objectKeys(AVATAR_BUCKET));
        List<String> baselineWithoutOld = new ArrayList<>(keysBefore);
        baselineWithoutOld.remove(avatarKey(initialAssetId));
        currentKeys.removeAll(baselineWithoutOld);
        assertThat(currentKeys).containsExactly(avatarKey(winningAssetId));
    }

    @Test
    void platformAdminCanReadSourceAndUpdateFocus() throws Exception {
        MvcResult upload = mockMvc.perform(
                        putAvatar(AvatarTestImages.strip8to1(100), "admin.png", "image/png").with(asPlatformAdmin()))
                .andExpect(status().isOk())
                .andReturn();
        String assetId = objectMapper.readTree(upload.getResponse().getContentAsString()).get("avatarAssetId").asText();
        String sourceId = sourceIdOf(PLATFORM_ADMIN_TEST_ID);

        mockMvc.perform(get("/api/v1/me/avatar/source/{id}", sourceId).with(asPlatformAdmin()))
                .andExpect(status().isOk());
        MvcResult focus = mockMvc.perform(
                        putAvatarFocus(assetId, BigDecimal.ONE, new BigDecimal("0.500")).with(asPlatformAdmin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.avatarSourceUrl").value("/api/v1/me/avatar/source/" + sourceId))
                .andExpect(jsonPath("$.avatarFocus.x").value(1.0))
                .andExpect(jsonPath("$.avatarFocus.y").value(0.5))
                .andReturn();
        JsonNode body = objectMapper.readTree(focus.getResponse().getContentAsString());
        assertThat(body.get("avatarAssetId").asText()).isNotEqualTo(assetId);
        assertThat(sourceIdOf(PLATFORM_ADMIN_TEST_ID)).isEqualTo(sourceId);
        assertThat(countAuditOutbox("AVATAR_FOCUS_CHANGED", PLATFORM_ADMIN_TEST_ID)).isEqualTo(1);
    }

    @Test
    void missingSourceBytesAfterConcurrentReplaceReturnsAvatarChangedWithoutAudit() throws Exception {
        TestAccount account = createAccount("avatar.focus.r12.replace");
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
            Future<MockHttpServletResponse> focusFuture = pool.submit(() -> mockMvc.perform(
                            putAvatarFocus(assetA, new BigDecimal("0.250"), new BigDecimal("0.500"))
                                    .with(sessionOf(account)))
                    .andReturn()
                    .getResponse());

            assertThat(getEntered.await(10, TimeUnit.SECONDS)).isTrue();
            upload(account, AvatarTestImages.strip8to1(120));
            assertThat(objectExists(AVATAR_BUCKET, sourceKeyA)).isFalse();
            allowGet.countDown();

            MockHttpServletResponse res = focusFuture.get(15, TimeUnit.SECONDS);
            assertThat(res.getStatus()).isEqualTo(409);
            assertThat(objectMapper.readTree(res.getContentAsString()).path("code").asText())
                    .isEqualTo("AVATAR_CHANGED");
        } finally {
            allowGet.countDown();
            pool.shutdownNow();
        }
        assertThat(countAuditOutbox("AVATAR_FOCUS_CHANGED", account.id())).isZero();
    }

    @Test
    void missingSourceBytesAfterConcurrentDeleteReturnsAvatarChangedWithoutAudit() throws Exception {
        TestAccount account = createAccount("avatar.focus.r12.delete");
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
            Future<MockHttpServletResponse> focusFuture = pool.submit(() -> mockMvc.perform(
                            putAvatarFocus(assetA, new BigDecimal("0.250"), new BigDecimal("0.500"))
                                    .with(sessionOf(account)))
                    .andReturn()
                    .getResponse());

            assertThat(getEntered.await(10, TimeUnit.SECONDS)).isTrue();
            mockMvc.perform(delete("/api/v1/me/avatar").with(sessionOf(account))).andExpect(status().isNoContent());
            assertThat(objectExists(AVATAR_BUCKET, sourceKeyA)).isFalse();
            allowGet.countDown();

            MockHttpServletResponse res = focusFuture.get(15, TimeUnit.SECONDS);
            assertThat(res.getStatus()).isEqualTo(409);
            assertThat(objectMapper.readTree(res.getContentAsString()).path("code").asText())
                    .isEqualTo("AVATAR_CHANGED");
        } finally {
            allowGet.countDown();
            pool.shutdownNow();
        }
        assertThat(countAuditOutbox("AVATAR_FOCUS_CHANGED", account.id())).isZero();
    }

    @Test
    void missingSourceBytesForUnchangedRowReturnsAvatarSourceMissingWithoutAudit() throws Exception {
        TestAccount account = createAccount("avatar.focus.r12.missing");
        String assetA = upload(account, AvatarTestImages.strip8to1(100));
        String sourceKeyA = sourceKey(sourceIdOf(account.id()));

        avatarStorage.delete(sourceKeyA);
        assertThat(objectExists(AVATAR_BUCKET, sourceKeyA)).isFalse();

        mockMvc.perform(putAvatarFocus(assetA, new BigDecimal("0.250"), new BigDecimal("0.500"))
                        .with(sessionOf(account)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("AVATAR_SOURCE_MISSING"));
        assertThat(countAuditOutbox("AVATAR_FOCUS_CHANGED", account.id())).isZero();
    }
}
