package vn.unicom.thi360.exam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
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
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import vn.unicom.thi360.AbstractKeycloakIntegrationTest;
import vn.unicom.thi360.identity.infrastructure.KeycloakIdentityClient;
import vn.unicom.thi360.identity.infrastructure.KeycloakIdentityClient.CreateUserCommand;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.security.AuthCookieService;
import vn.unicom.thi360.shared.storage.CoverTestImages;
import vn.unicom.thi360.shared.storage.ImageLimits;
import vn.unicom.thi360.shared.storage.ImageNormalizer;
import vn.unicom.thi360.shared.storage.ObjectStorage;

/**
 * SPEC-A AC-30..AC-33 / A1 AC-1, AC-2: normalization, EXIF orientation & metadata stripping, transparency preservation,
 * validation order, and real Tomcat multipart boundaries (20 MiB, 20 MiB + 1 byte, 22 MiB -> 413 UPLOAD_TOO_LARGE).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ExamCoverApiIT extends AbstractKeycloakIntegrationTest {
    private static final UUID SYSTEM_ADMIN_ROLE_ID = UUID.fromString("00000000-0000-7000-8000-000000000001");

    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;
    @Autowired TestRestTemplate restTemplate;
    @Autowired KeycloakIdentityClient keycloakClient;
    @MockitoSpyBean ObjectStorage storage;

    private final List<UUID> exams = new ArrayList<>();
    private final List<UUID> createdUsers = new ArrayList<>();
    private UUID exam;

    @BeforeEach
    void ownExam() {
        Mockito.reset(storage);
        exam = newExam();
    }

    @AfterEach
    void removeUploads() {
        Mockito.reset(storage);
        for (UUID owned : exams) {
            for (String key : jdbc.queryForList(
                    "SELECT object_key FROM exam.exam_cover_asset WHERE exam_id = ?", String.class, owned)) {
                storage.delete(key);
            }
            jdbc.update("UPDATE exam.exam SET cover_asset_id = NULL WHERE id = ?", owned);
            jdbc.update("DELETE FROM exam.exam_listing WHERE exam_id = ?", owned);
            jdbc.update("DELETE FROM exam.exam_cover_asset WHERE exam_id = ?", owned);
            jdbc.update("DELETE FROM exam.exam WHERE id = ?", owned);
        }
        exams.clear();
        for (UUID userId : createdUsers) {
            jdbc.update("DELETE FROM identity.user_role WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM identity.user_account WHERE id = ?", userId);
            try {
                keycloakClient.deleteUser(userId);
            } catch (Exception ignored) {
            }
        }
        createdUsers.clear();
    }

    private UUID newExam() {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO exam.exam (id, code, code_normalized, name, scope, timing) VALUES (?, ?, ?, 'Cover API test', 'FULL', 'SHARED')",
                id, id.toString(), id.toString());
        exams.add(id);
        return id;
    }

    static byte[] image(String format, int width, int height) throws IOException {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        var out = new ByteArrayOutputStream();
        assertThat(ImageIO.write(image, format, out)).isTrue();
        return out.toByteArray();
    }

    private org.springframework.test.web.servlet.ResultActions upload(
            UUID target, String name, String type, byte[] bytes) throws Exception {
        return mockMvc.perform(multipart("/api/v1/admin/exams/" + target + "/cover")
                .file(new MockMultipartFile("file", name, type, bytes)).with(asUser(Permissions.EXAM_MODIFY)));
    }

    private long covers() {
        return jdbc.queryForObject("SELECT count(*) FROM exam.exam_cover_asset WHERE exam_id = ?", Long.class, exam);
    }

    private long uploadAudits() {
        return jdbc.queryForObject("SELECT count(*) FROM shared.outbox_event WHERE topic='audit' "
                + "AND payload->>'action' = 'EXAM_COVER_UPLOADED' AND payload->>'targetId' = ?",
                Long.class, exam.toString());
    }

    @Test
    void normalizesExif6Gps12MbJpegAndTransparentOrOpaqueFormats() throws Exception {
        long auditsBefore = uploadAudits();

        // AC-30: 4032 x 3024, 12 MB, EXIF 6 + GPS -> JPEG 1920 x 2560, no EXIF, asset row records 1920 x 2560
        byte[] exif6Jpeg12Mb = CoverTestImages.exif6Gps12MbJpeg();

        JsonNode createdJpeg = mapper.readTree(upload(exam, "photo.jpg", "image/jpeg", exif6Jpeg12Mb)
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        UUID jpegAsset = UUID.fromString(createdJpeg.path("assetId").asText());
        assertThat(createdJpeg.path("url").asText()).isEqualTo("/api/v1/admin/exams/" + exam + "/cover/" + jpegAsset);
        var jpegRow = jdbc.queryForMap(
                "SELECT content_type, width, height FROM exam.exam_cover_asset WHERE id = ?", jpegAsset);
        assertThat(jpegRow).containsEntry("content_type", "image/jpeg")
                .containsEntry("width", 1920)
                .containsEntry("height", 2560);
        var servedJpeg = mockMvc.perform(get(createdJpeg.path("url").asText()).with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk()).andReturn().getResponse();
        byte[] servedJpegBytes = servedJpeg.getContentAsByteArray();
        assertThat(servedJpeg.getContentType()).isEqualTo("image/jpeg");
        assertThat(ImageNormalizer.exifOrientation(servedJpegBytes, "image/jpeg")).isEqualTo(1);
        assertThat(new String(servedJpegBytes, StandardCharsets.ISO_8859_1)).doesNotContain("Exif");
        BufferedImage servedJpegImg = ImageIO.read(new ByteArrayInputStream(servedJpegBytes));
        assertThat(servedJpegImg.getWidth()).isEqualTo(1920);
        assertThat(servedJpegImg.getHeight()).isEqualTo(2560);
        assertThat(new Color(servedJpegImg.getRGB(1600, 300)).getRed()).isGreaterThan(200);
        assertThat(new Color(servedJpegImg.getRGB(300, 300)).getBlue()).isGreaterThan(200);

        // AC-31: PNG RGBA, palette tRNS, and WEBP alpha 5120 x 2880 -> PNG 2560 x 1440 with alpha 0 at (64,64) & 255 center
        for (byte[] sample : List.of(
                CoverTestImages.streamedRgbaPngWithTransparentCorner(5120, 2880, 256),
                CoverTestImages.paletteTrnsPngWithTransparentCorner(5120, 2880, 256),
                CoverTestImages.webpAlphaWithTransparentCorner(5120, 2880, 256))) {
            JsonNode created = mapper.readTree(upload(exam, "alpha.bin", "application/octet-stream", sample)
                    .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
            var served = mockMvc.perform(get(created.path("url").asText()).with(asUser(Permissions.EXAM_VIEW)))
                    .andExpect(status().isOk()).andReturn().getResponse();
            assertThat(served.getContentType()).isEqualTo("image/png");
            BufferedImage img = ImageIO.read(new ByteArrayInputStream(served.getContentAsByteArray()));
            assertThat(img.getWidth()).isEqualTo(2560);
            assertThat(img.getHeight()).isEqualTo(1440);
            assertThat((img.getRGB(64, 64) >>> 24) & 0xFF).isZero();
            assertThat((img.getRGB(1280, 720) >>> 24) & 0xFF).isEqualTo(255);
        }

        // Opaque PNG, opaque WEBP, and small images (640x360, 479x479) -> JPEG without upscaling
        byte[] webp = new ClassPathResource("exam/cover-600x500.webp").getContentAsByteArray();
        for (Object[] sample : List.of(
                new Object[] {"opaque.png", "image/png", CoverTestImages.rgbPng(640, 360), 640, 360},
                new Object[] {"small.png", "image/png", CoverTestImages.rgbPng(479, 479), 479, 479},
                new Object[] {"renamed.bin", "application/octet-stream", webp, 600, 500})) {
            JsonNode created = mapper.readTree(upload(exam, (String) sample[0], (String) sample[1], (byte[]) sample[2])
                    .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
            UUID asset = UUID.fromString(created.path("assetId").asText());
            var served = mockMvc.perform(get(created.path("url").asText()).with(asUser(Permissions.EXAM_VIEW)))
                    .andExpect(status().isOk()).andReturn().getResponse();
            assertThat(served.getContentType()).isEqualTo("image/jpeg");
            BufferedImage img = ImageIO.read(new ByteArrayInputStream(served.getContentAsByteArray()));
            assertThat(img.getWidth()).isEqualTo((Integer) sample[3]);
            assertThat(img.getHeight()).isEqualTo((Integer) sample[4]);
            assertThat(storage.exists("exam-covers/" + asset)).isTrue();
        }

        assertThat(covers()).isEqualTo(7);
        assertThat(jdbc.queryForObject("SELECT cover_asset_id FROM exam.exam WHERE id = ?", UUID.class, exam)).isNull();
        assertThat(uploadAudits()).isEqualTo(auditsBefore + 7);
        mockMvc.perform(get("/api/v1/admin/exams/" + exam + "/cover/" + UUID.randomUUID()).with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isNotFound());
    }

    @Test
    void rejectsInvalidImagesWithoutStorageRowOrAudit() throws Exception {
        long auditsBefore = uploadAudits();
        byte[] jpeg = CoverTestImages.rgbJpeg(600, 600);
        byte[] png = CoverTestImages.rgbPng(600, 600);
        byte[] directPng = CoverTestImages.rgbPng(640, 1440);
        byte[] bandedPng = CoverTestImages.rgbPng(2561, 1440);
        byte[] webp = new ClassPathResource("exam/cover-600x500.webp").getContentAsByteArray();

        var cases = List.of(
                new Object[] {"empty file", "cover.png", "image/png", new byte[0], "EMPTY"},
                new Object[] {"text with image extension", "cover.jpg", "image/jpeg", "not an image".getBytes(), "UNSUPPORTED_TYPE"},
                new Object[] {"gif renamed to png", "cover.png", "image/png", image("gif", 600, 600), "UNSUPPORTED_TYPE"},
                new Object[] {"animated webp", "anim.webp", "image/webp", CoverTestImages.animatedWebp(600, 400), "UNSUPPORTED_TYPE"},
                new Object[] {"animated png", "anim.png", "image/png", CoverTestImages.animatedPng(640, 360), "UNSUPPORTED_TYPE"},
                new Object[] {"over 50 MP valid png", "huge.png", "image/png", CoverTestImages.validOver50MpPng(), "DIMENSIONS_TOO_LARGE"},
                new Object[] {"png cut after header", "cover.png", "image/png", Arrays.copyOf(png, 60), "CORRUPT"},
                new Object[] {"png direct cut 1 byte", "cover.png", "image/png", Arrays.copyOf(directPng, directPng.length - 1), "CORRUPT"},
                new Object[] {"png direct cut 20 bytes", "cover.png", "image/png", Arrays.copyOf(directPng, directPng.length - 20), "CORRUPT"},
                new Object[] {"png banded cut 12 bytes", "cover.png", "image/png", Arrays.copyOf(bandedPng, bandedPng.length - 12), "CORRUPT"},
                new Object[] {"png banded cut 20 bytes", "cover.png", "image/png", Arrays.copyOf(bandedPng, bandedPng.length - 20), "CORRUPT"},
                new Object[] {"jpeg truncated tail", "cover.jpg", "image/jpeg", Arrays.copyOf(jpeg, jpeg.length - 16), "CORRUPT"},
                new Object[] {"webp truncated", "cover.webp", "image/webp", Arrays.copyOf(webp, webp.length - 12), "CORRUPT"});
        for (Object[] sample : cases) {
            upload(exam, (String) sample[1], (String) sample[2], (byte[]) sample[3])
                    .andExpect(status().isUnprocessableEntity())
                    .andExpect(jsonPath("$.code").value("EXAM_LISTING_INVALID"))
                    .andExpect(jsonPath("$.fieldErrors[0].field").value("file"))
                    .andExpect(jsonPath("$.fieldErrors[0].code").value((String) sample[4]));
        }

        assertThat(covers()).as("no row for a rejected image").isZero();
        assertThat(uploadAudits()).as("no audit for a rejected image").isEqualTo(auditsBefore);
        verify(storage, never()).put(anyString(), any(), anyString());

        // Non-existent exam returns 404 without writing to storage.
        mockMvc.perform(multipart("/api/v1/admin/exams/" + UUID.randomUUID() + "/cover")
                .file(new MockMultipartFile("file", "a.png", "image/png", png))
                .with(asUser(Permissions.EXAM_MODIFY))).andExpect(status().isNotFound());
        verify(storage, never()).put(anyString(), any(), anyString());
    }

    @Test
    void enforces20MiBAnd22MiBBoundariesOverRealTomcatMultipart() throws Exception {
        String[] session = createAdminAndLogin();
        String path = "/api/v1/admin/exams/" + exam + "/cover";
        byte[] smallJpeg = CoverTestImages.rgbJpeg(640, 360);

        // Exact 20 MiB -> 201 Created
        byte[] exact20MiB = CoverTestImages.jpegOfExactSize(smallJpeg, (int) ImageLimits.MAX_BYTES);
        ResponseEntity<String> okRes = uploadRealMultipart(path, "exact20.jpg", exact20MiB, session[0], session[1]);
        assertThat(okRes.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(mapper.readTree(okRes.getBody()).path("assetId").asText()).isNotBlank();

        // 20 MiB + 1 byte -> reaches service -> 422 EXAM_LISTING_INVALID / file TOO_LARGE
        byte[] over20MiB = new byte[(int) ImageLimits.MAX_BYTES + 1];
        System.arraycopy(smallJpeg, 0, over20MiB, 0, smallJpeg.length);
        ResponseEntity<String> tooLargeService = uploadRealMultipart(path, "over20.jpg", over20MiB, session[0], session[1]);
        assertThat(tooLargeService.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        JsonNode err422 = mapper.readTree(tooLargeService.getBody());
        assertThat(err422.path("code").asText()).isEqualTo("EXAM_LISTING_INVALID");
        assertThat(err422.path("fieldErrors").get(0).path("field").asText()).isEqualTo("file");
        assertThat(err422.path("fieldErrors").get(0).path("code").asText()).isEqualTo("TOO_LARGE");

        // 22 MiB -> rejected by servlet multipart (21 MB cap) -> 413 UPLOAD_TOO_LARGE
        byte[] twentyTwoMiB = new byte[22 * 1024 * 1024];
        ResponseEntity<String> tooLargeServlet = uploadRealMultipart(path, "over22.jpg", twentyTwoMiB, session[0], session[1]);
        assertThat(tooLargeServlet.getStatusCode()).isEqualTo(HttpStatus.PAYLOAD_TOO_LARGE);
        assertThat(mapper.readTree(tooLargeServlet.getBody()).path("code").asText()).isEqualTo("UPLOAD_TOO_LARGE");
    }

    @Test
    void coverOfAnotherExamIsRejected() throws Exception {
        UUID other = newExam();
        JsonNode created = mapper.readTree(upload(other, "cover.png", "image/png", image("png", 600, 600))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        String asset = created.path("assetId").asText();
        long revision = jdbc.queryForObject("SELECT revision FROM exam.exam WHERE id = ?", Long.class, exam);
        String body = "{\"summary\":\"x\",\"coverAssetId\":\"" + asset + "\",\"expectedRevision\":" + revision + "}";
        mockMvc.perform(put("/api/v1/admin/exams/" + exam + "/listing").with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("EXAM_LISTING_INVALID"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("coverAssetId"));
        assertThat(jdbc.queryForObject("SELECT revision FROM exam.exam WHERE id = ?", Long.class, exam)).isEqualTo(revision);
        mockMvc.perform(get("/api/v1/admin/exams/" + exam + "/cover/" + asset).with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isNotFound());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM exam.exam_listing WHERE exam_id = ?", Long.class, exam)).isZero();
    }

    private String[] createAdminAndLogin() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String username = "cover.mp." + suffix;
        String password = "Valid@1234";
        UUID userId = keycloakClient.createUser(new CreateUserCommand(
                username, username + "@thi360.vn", "Cover", "Admin", password, true, false, true));
        createdUsers.add(userId);
        Long seq = jdbc.queryForObject("SELECT nextval('identity.user_code_seq')", Long.class);
        Instant now = Instant.now();
        jdbc.update("""
                INSERT INTO identity.user_account
                    (id, code, username, username_normalized, full_name, email, email_normalized,
                     source, status, must_change_password, created_at, created_by, updated_at, updated_by, version)
                VALUES (?, ?, ?, ?, 'Cover Admin', ?, ?, 1, 2, false, ?, ?, ?, ?, 0)
                """,
                userId, String.format("U%06d", seq), username, username.toLowerCase(),
                username + "@thi360.vn", (username + "@thi360.vn").toLowerCase(),
                Timestamp.from(now), userId, Timestamp.from(now), userId);
        jdbc.update("INSERT INTO identity.user_role (user_id, role_id, assigned_by, assigned_at) VALUES (?, ?, ?, ?)",
                userId, SYSTEM_ADMIN_ROLE_ID, userId, Timestamp.from(now));

        HttpHeaders loginHeaders = new HttpHeaders();
        loginHeaders.setContentType(MediaType.APPLICATION_JSON);
        ResponseEntity<String> loginRes = restTemplate.exchange(
                "/api/v1/auth/login",
                HttpMethod.POST,
                new HttpEntity<>(mapper.writeValueAsString(Map.of("identifier", username, "password", password)), loginHeaders),
                String.class);
        assertThat(loginRes.getStatusCode()).isEqualTo(HttpStatus.OK);
        List<String> setCookies = loginRes.getHeaders().get(HttpHeaders.SET_COOKIE);
        assertThat(setCookies).isNotNull();
        StringBuilder cookieHeader = new StringBuilder();
        String xsrfToken = null;
        for (String sc : setCookies) {
            String nameVal = sc.split(";", 2)[0];
            if (!cookieHeader.isEmpty()) {
                cookieHeader.append("; ");
            }
            cookieHeader.append(nameVal);
            if (nameVal.startsWith(AuthCookieService.XSRF_COOKIE + "=")) {
                xsrfToken = nameVal.substring((AuthCookieService.XSRF_COOKIE + "=").length());
            }
        }
        assertThat(xsrfToken).isNotBlank();
        return new String[] {cookieHeader.toString(), xsrfToken};
    }

    private ResponseEntity<String> uploadRealMultipart(
            String path, String filename, byte[] bytes, String cookieHeader, String xsrfToken) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        headers.add(HttpHeaders.COOKIE, cookieHeader);
        headers.add(AuthCookieService.XSRF_HEADER, xsrfToken);
        headers.add(HttpHeaders.ORIGIN, "http://localhost:3001");

        ByteArrayResource resource = new ByteArrayResource(bytes) {
            @Override
            public String getFilename() {
                return filename;
            }
        };
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("file", resource);
        return restTemplate.exchange(path, HttpMethod.POST, new HttpEntity<>(body, headers), String.class);
    }
}
