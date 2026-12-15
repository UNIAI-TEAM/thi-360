package vn.unicom.thi360.identity.avatar;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MvcResult;
import vn.unicom.thi360.identity.AbstractAvatarMinioIT;
import vn.unicom.thi360.identity.AvatarTestImages;

/** SPEC-A AC-43, AC-44: legacy client uploads, center square crop, cache headers, and focus-driven asset rotation. */
class AvatarLegacyClientIT extends AbstractAvatarMinioIT {

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void vertical300x900ThreeStripesRendersCenterTopAndBottomWithNewAssetIds() throws Exception {
        TestAccount account = createAccount("avatar.legacy.vert");
        byte[] jpeg = AvatarTestImages.horizontalStripes3(300, 900, 0xE02020, 0x20C020, 0x2040E0, "jpg");

        MvcResult upload = mockMvc.perform(putAvatar(jpeg, "portrait.jpg", "image/jpeg").with(sessionOf(account)))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode uploadBody = objectMapper.readTree(upload.getResponse().getContentAsString());
        String centerAssetId = uploadBody.get("avatarAssetId").asText();
        String centerUrl = uploadBody.get("avatarUrl").asText();
        assertThat(centerUrl).isEqualTo("/api/v1/avatars/" + centerAssetId);

        BufferedImage centerImg = fetchRenderedPng(account, centerUrl);
        assertInteriorMatchesColor(centerImg, 'G');

        MvcResult topRes = mockMvc.perform(
                        putAvatarFocus(centerAssetId, new BigDecimal("0.500"), BigDecimal.ZERO).with(sessionOf(account)))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode topBody = objectMapper.readTree(topRes.getResponse().getContentAsString());
        String topAssetId = topBody.get("avatarAssetId").asText();
        assertThat(topAssetId).isNotEqualTo(centerAssetId);
        assertInteriorMatchesColor(fetchRenderedPng(account, topBody.get("avatarUrl").asText()), 'R');
        mockMvc.perform(get(centerUrl).with(sessionOf(account))).andExpect(status().isNotFound());

        MvcResult bottomRes = mockMvc.perform(
                        putAvatarFocus(topAssetId, new BigDecimal("0.500"), BigDecimal.ONE).with(sessionOf(account)))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode bottomBody = objectMapper.readTree(bottomRes.getResponse().getContentAsString());
        String bottomAssetId = bottomBody.get("avatarAssetId").asText();
        assertThat(bottomAssetId).isNotEqualTo(topAssetId);
        assertInteriorMatchesColor(fetchRenderedPng(account, bottomBody.get("avatarUrl").asText()), 'B');
    }

    @Test
    void horizontal900x300ThreeStripesRendersCenterLeftAndRight() throws Exception {
        TestAccount account = createAccount("avatar.legacy.horiz");
        byte[] jpeg = AvatarTestImages.verticalStripes3(900, 300, 0xE02020, 0x20C020, 0x2040E0, "jpg");

        MvcResult upload = mockMvc.perform(putAvatar(jpeg, "landscape.jpg", "image/jpeg").with(sessionOf(account)))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode uploadBody = objectMapper.readTree(upload.getResponse().getContentAsString());
        String centerAssetId = uploadBody.get("avatarAssetId").asText();
        assertInteriorMatchesColor(fetchRenderedPng(account, uploadBody.get("avatarUrl").asText()), 'G');

        MvcResult leftRes = mockMvc.perform(
                        putAvatarFocus(centerAssetId, BigDecimal.ZERO, new BigDecimal("0.500")).with(sessionOf(account)))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode leftBody = objectMapper.readTree(leftRes.getResponse().getContentAsString());
        String leftAssetId = leftBody.get("avatarAssetId").asText();
        assertInteriorMatchesColor(fetchRenderedPng(account, leftBody.get("avatarUrl").asText()), 'R');

        MvcResult rightRes = mockMvc.perform(
                        putAvatarFocus(leftAssetId, BigDecimal.ONE, new BigDecimal("0.500")).with(sessionOf(account)))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode rightBody = objectMapper.readTree(rightRes.getResponse().getContentAsString());
        assertInteriorMatchesColor(fetchRenderedPng(account, rightBody.get("avatarUrl").asText()), 'B');
    }

    private BufferedImage fetchRenderedPng(TestAccount account, String avatarUrl) throws Exception {
        MockHttpServletResponse res = mockMvc.perform(get(avatarUrl).with(sessionOf(account)))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse();
        assertThat(res.getContentType()).isEqualTo("image/png");
        assertThat(res.getHeader("Cache-Control")).contains("private").contains("max-age=300");
        BufferedImage img = ImageIO.read(new ByteArrayInputStream(res.getContentAsByteArray()));
        assertThat(img.getWidth()).isEqualTo(256);
        assertThat(img.getHeight()).isEqualTo(256);
        return img;
    }

    private static void assertInteriorMatchesColor(BufferedImage img, char expectedChannel) {
        int[] coords = {48, 128, 208};
        for (int x : coords) {
            for (int y : coords) {
                Color c = new Color(img.getRGB(x, y));
                switch (expectedChannel) {
                    case 'R' -> {
                        assertThat(c.getRed()).isGreaterThan(170);
                        assertThat(c.getGreen()).isLessThan(90);
                        assertThat(c.getBlue()).isLessThan(90);
                    }
                    case 'G' -> {
                        assertThat(c.getGreen()).isGreaterThan(140);
                        assertThat(c.getRed()).isLessThan(90);
                        assertThat(c.getBlue()).isLessThan(90);
                    }
                    case 'B' -> {
                        assertThat(c.getBlue()).isGreaterThan(170);
                        assertThat(c.getRed()).isLessThan(90);
                        assertThat(c.getGreen()).isLessThan(100);
                    }
                    default -> throw new IllegalArgumentException("Unknown channel: " + expectedChannel);
                }
            }
        }
    }
}
