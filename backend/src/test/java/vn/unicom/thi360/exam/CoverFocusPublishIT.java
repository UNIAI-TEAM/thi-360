package vn.unicom.thi360.exam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import vn.unicom.thi360.commerce.entitlement.application.EntitlementGrantService;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRepository;
import vn.unicom.thi360.commerce.storefront.application.StorefrontProjector;
import vn.unicom.thi360.commerce.storefront.infrastructure.StorefrontProductRepository;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;
import vn.unicom.thi360.exam.spi.PublishedExamPort;
import vn.unicom.thi360.exam.spi.PublishedExamPort.PublishedVersion;
import vn.unicom.thi360.exam.spi.PublishedExamPort.ServingExam;
import vn.unicom.thi360.exam.spi.PublishedExamPort.ServingPath;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.ids.Ids;
import vn.unicom.thi360.shared.security.ClientIpResolver;
import vn.unicom.thi360.shared.storage.FocusPoint;
import vn.unicom.thi360.shared.storage.ObjectStorage;

/**
 * A1 AC-5 / SPEC-A AC-22, AC-23, AC-39: coverFocus flows through publish snapshot, storefront projection (ProductCard,
 * ProductDetail), MyExams (MyExamCard, MyExamBundleRef), exam duplication, unpublished draft isolation, centered->null
 * normalization, and legacy snapshots missing the coverFocus key.
 */
class CoverFocusPublishIT extends AbstractExamPublishIT {

    @Autowired ObjectStorage storage;
    @Autowired PublishedExamPort publishedExamPort;
    @Autowired StorefrontProjector projector;
    @Autowired StorefrontProductRepository storefrontRepository;
    @Autowired EntitlementGrantService grantService;
    @Autowired PromotionRepository promotionRepository;

    @Test
    void publishProjectionMyExamsDuplicateAndUnpublishedDraftIsolation() throws Exception {
        UUID examId = newExam("HSA", "[{\"id\":\"part\",\"options\":[{\"id\":\"choice\",\"sections\":[]}]}]");
        UUID cover = UUID.randomUUID();
        byte[] coverBytes = {1, 2, 3, 4};
        storage.put("exam-covers/" + cover, coverBytes, "image/jpeg");
        jdbc.update("INSERT INTO exam.exam_cover_asset (id, exam_id, object_key, content_type, size_bytes, width, height) "
                + "VALUES (?, ?, ?, 'image/jpeg', 4, 1280, 720)", cover, examId, "exam-covers/" + cover);

        // Save listing with coverFocus (0.200, 0.800)
        long rev = revision(examId);
        ObjectNode listingBody = mapper.createObjectNode()
                .put("summary", "Tom tat focus")
                .put("description", "Mo ta focus")
                .put("listPriceVnd", 150_000)
                .put("attemptsGranted", 3)
                .put("coverAssetId", cover.toString())
                .put("expectedRevision", rev);
        listingBody.putObject("coverFocus").put("x", 0.2).put("y", 0.8);
        mockMvc.perform(put("/api/v1/admin/exams/" + examId + "/listing").with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON).content(listingBody.toString()))
                .andExpect(status().isOk());

        // Publish v1 and project to storefront (within the test transaction)
        saveCheck(examId, Map.of("choice", "VALID"));
        publish(examId, "choice").andExpect(status().isOk());
        projectInTx(examId);

        // PublishedExamPort.Listing carries coverFocus
        var serving = publishedExamPort.findServing(examId).orElseThrow();
        assertThat(serving.version().listing().coverFocus()).isEqualTo(FocusPoint.of(0.2, 0.8));
        String examCode = serving.version().code();

        // Storefront ProductCard and ProductDetail carry coverFocus
        String ip = freshIp();
        JsonNode card = mapper.readTree(mockMvc.perform(get("/api/v1/public/storefront/products")
                        .param("q", examCode).header(ClientIpResolver.X_FORWARDED_FOR, ip))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("items").get(0);
        assertThat(card.path("coverFocus").path("x").decimalValue()).isEqualByComparingTo("0.200");
        assertThat(card.path("coverFocus").path("y").decimalValue()).isEqualByComparingTo("0.800");

        JsonNode detail = mapper.readTree(mockMvc.perform(get("/api/v1/public/storefront/products/" + examCode)
                        .header(ClientIpResolver.X_FORWARDED_FOR, ip))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(detail.path("coverFocus").path("x").decimalValue()).isEqualByComparingTo("0.200");
        assertThat(detail.path("coverFocus").path("y").decimalValue()).isEqualByComparingTo("0.800");

        // MyExamCard and nested MyExamBundleRef carry coverFocus
        var fixtures = new CommerceTestFixtures(jdbc, mapper, catalog, promotionRepository, testSecuritySupport);
        var learner = fixtures.createLearner();
        Instant now = Instant.now();
        UUID bundleId = Ids.newId();
        UUID bundleCover = Ids.newId();
        String bundleCode = "BD-FOC-" + CommerceTestFixtures.shortToken();
        UUID hsaId = kind("HSA");
        jdbc.update("""
                INSERT INTO commerce.bundle_cover_asset
                    (id, object_key, content_type, size_bytes, width, height, created_at)
                VALUES (?, ?, 'image/jpeg', 1024, 1280, 720, ?)
                """, bundleCover, "bundle-covers/" + bundleCover + ".jpg", Timestamp.from(now));
        jdbc.update("""
                INSERT INTO commerce.bundle
                    (id, code, code_normalized, name, cover_asset_id, cover_focus_x, cover_focus_y,
                     exam_kind_item_id, list_price_vnd, attempts_per_exam, benefit_ai_explanation,
                     benefit_strength_weakness, status, has_unpublished_changes, serving_version, revision,
                     created_at, updated_at)
                VALUES (?, ?, ?, 'Bo de Focus', ?, 0.350, 0.650, ?, 300000, 3, false, false, 'PUBLISHED',
                        false, 1, 1, ?, ?)
                """,
                bundleId, bundleCode, bundleCode.toLowerCase(), bundleCover, hsaId,
                Timestamp.from(now), Timestamp.from(now));
        jdbc.update("""
                INSERT INTO commerce.storefront_product
                    (id, exam_id, bundle_id, product_type, code, code_normalized, version_no, sale_state, name,
                     search_text, exam_item_id, kind_code, scope, subject_item_ids, part_codes, part_names,
                     build_mode, list_price_vnd, attempts_granted, cover_asset_id, cover_focus_x, cover_focus_y,
                     card, detail, projection_hash, published_at, updated_at)
                VALUES (?, NULL, ?, 'BUNDLE', ?, ?, 1, 'ON_SALE', 'Bo de Focus', 'bo de focus', ?, 'HSA', 'BUNDLE',
                        '{}'::uuid[], '{}'::text[], '{}'::text[], 'STANDARD', 300000, 3, ?, 0.350, 0.650,
                        '{}'::jsonb, '{}'::jsonb, 'hash-bf', ?, ?)
                """,
                Ids.newId(), bundleId, bundleCode, bundleCode.toLowerCase(), hsaId, bundleCover,
                Timestamp.from(now), Timestamp.from(now));

        UUID orderId = Ids.newId();
        String orderCode = "DHFOC" + CommerceTestFixtures.shortToken().substring(0, 6);
        UUID lineId = Ids.newId();
        jdbc.update("""
                INSERT INTO commerce.purchase_order
                    (id, code, user_id, buyer_username, buyer_full_name, discount_applied, amount_due_vnd,
                     payment_method, state, paid_at, fulfilled_at, created_at, updated_at, version)
                VALUES (?, ?, ?, ?, ?, 'NONE', 300000, 'VNPAY', 'FULFILLED', ?, ?, ?, ?, 0)
                """,
                orderId, orderCode, learner.id(), learner.username(), learner.fullName(),
                Timestamp.from(now), Timestamp.from(now), Timestamp.from(now), Timestamp.from(now));
        jdbc.update("""
                INSERT INTO commerce.purchase_order_line
                    (id, order_id, position, product_type, bundle_id, bundle_version_no, product_code, product_name,
                     option_codes, benefits, quantity, attempts_per_unit, created_at)
                VALUES (?, ?, 1, 'BUNDLE', ?, 1, ?, 'Bo de Focus', '{}'::text[], '{}'::jsonb, 1, 3, ?)
                """,
                lineId, orderId, bundleId, bundleCode, Timestamp.from(now));
        jdbc.update("""
                INSERT INTO commerce.purchase_order_item
                    (id, order_id, order_line_id, exam_id, exam_version_no, exam_code, exam_name, option_codes,
                     attempts_granted, benefits, position)
                VALUES (?, ?, ?, ?, 1, ?, 'E24 test', '{}'::text[], 3, '{}'::jsonb, 1)
                """,
                Ids.newId(), orderId, lineId, examId, examCode);
        fixtures.grantOrder(grantService, orderId, orderCode, learner.id(), examId, 3);

        JsonNode myExams = mapper.readTree(mockMvc.perform(get("/api/v1/me/exams").with(fixtures.asLearner(learner)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("items");
        assertThat(myExams).hasSize(1);
        JsonNode myCard = myExams.get(0);
        assertThat(myCard.path("coverFocus").path("x").decimalValue()).isEqualByComparingTo("0.200");
        assertThat(myCard.path("coverFocus").path("y").decimalValue()).isEqualByComparingTo("0.800");
        JsonNode bundleRef = myCard.path("bundles").get(0);
        assertThat(bundleRef.path("coverFocus").path("x").decimalValue()).isEqualByComparingTo("0.350");
        assertThat(bundleRef.path("coverFocus").path("y").decimalValue()).isEqualByComparingTo("0.650");

        // AC-22: Duplicate exam copies both cover asset and coverFocus
        JsonNode duplicated = mapper.readTree(mockMvc.perform(post("/api/v1/admin/exams/" + examId + "/duplicate")
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Ban sao focus\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        UUID copyId = UUID.fromString(duplicated.path("id").asText());
        JsonNode copyListing = mapper.readTree(mockMvc.perform(get("/api/v1/admin/exams/" + copyId + "/listing")
                        .with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(copyListing.path("coverFocus").path("x").decimalValue()).isEqualByComparingTo("0.200");
        assertThat(copyListing.path("coverFocus").path("y").decimalValue()).isEqualByComparingTo("0.800");

        // AC-23: Changing coverFocus on published exam does NOT change storefront until next publish
        entityManager.flush();
        entityManager.clear();
        long revAfterPub = revision(examId);
        ObjectNode draftChange = mapper.createObjectNode()
                .put("summary", "Tom tat focus")
                .put("description", "Mo ta focus")
                .put("listPriceVnd", 150_000)
                .put("attemptsGranted", 3)
                .put("coverAssetId", cover.toString())
                .put("expectedRevision", revAfterPub);
        draftChange.putObject("coverFocus").put("x", 0.9).put("y", 0.1);
        mockMvc.perform(put("/api/v1/admin/exams/" + examId + "/listing").with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON).content(draftChange.toString()))
                .andExpect(status().isOk());

        // Storefront still serves v1 (0.2, 0.8) even if projected before v2 publish
        projectInTx(examId);
        JsonNode detailStillV1 = mapper.readTree(mockMvc.perform(get("/api/v1/public/storefront/products/" + examCode)
                        .header(ClientIpResolver.X_FORWARDED_FOR, freshIp()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(detailStillV1.path("coverFocus").path("x").decimalValue()).isEqualByComparingTo("0.200");
        assertThat(detailStillV1.path("coverFocus").path("y").decimalValue()).isEqualByComparingTo("0.800");

        // Publish v2 -> storefront now serves (0.9, 0.1)
        saveCheck(examId, Map.of("choice", "VALID"));
        publish(examId, "choice").andExpect(status().isOk());
        projectInTx(examId);
        JsonNode detailV2 = mapper.readTree(mockMvc.perform(get("/api/v1/public/storefront/products/" + examCode)
                        .header(ClientIpResolver.X_FORWARDED_FOR, freshIp()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(detailV2.path("coverFocus").path("x").decimalValue()).isEqualByComparingTo("0.900");
        assertThat(detailV2.path("coverFocus").path("y").decimalValue()).isEqualByComparingTo("0.100");

        // Publish v3 with centered focus (0.5, 0.5) -> storefront exposes null (AC-39)
        entityManager.flush();
        entityManager.clear();
        ObjectNode centerChange = mapper.createObjectNode()
                .put("summary", "Tom tat focus")
                .put("description", "Mo ta focus")
                .put("listPriceVnd", 150_000)
                .put("attemptsGranted", 3)
                .put("coverAssetId", cover.toString())
                .put("expectedRevision", revision(examId));
        centerChange.putObject("coverFocus").put("x", 0.5).put("y", 0.5);
        mockMvc.perform(put("/api/v1/admin/exams/" + examId + "/listing").with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON).content(centerChange.toString()))
                .andExpect(status().isOk());
        saveCheck(examId, Map.of("choice", "VALID"));
        publish(examId, "choice").andExpect(status().isOk());
        projectInTx(examId);
        JsonNode detailV3 = mapper.readTree(mockMvc.perform(get("/api/v1/public/storefront/products/" + examCode)
                        .header(ClientIpResolver.X_FORWARDED_FOR, freshIp()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(detailV3.path("coverFocus").isNull()).isTrue();
    }

    @Test
    void legacySnapshotWithoutCoverFocusReadsAsNullAndCausesNoSpuriousChange() throws Exception {
        UUID examId = newExam("HSA", "[{\"id\":\"part\",\"options\":[{\"id\":\"choice\",\"sections\":[]}]}]");
        saveCheck(examId, Map.of("choice", "VALID"));
        publish(examId, "choice").andExpect(status().isOk());

        // Strip coverFocus from the frozen snapshot to simulate a pre-A1 published version.
        jdbc.update("UPDATE exam.exam_version SET config = jsonb_set(config, '{listing}', (config->'listing') - 'coverFocus') "
                + "WHERE exam_id = ?", examId);

        var serving = publishedExamPort.findServing(examId).orElseThrow();
        assertThat(serving.version().listing().coverFocus()).isNull();

        // Attempting to re-publish without any change must still report NOTHING_TO_PUBLISH (409).
        saveCheck(examId, Map.of("choice", "VALID"));
        publish(examId, "choice").andExpect(status().isConflict());
    }

    private void projectInTx(UUID examId) {
        entityManager.flush();
        ServingExam serving = publishedExamPort.findServing(examId).orElseThrow();
        Map<Integer, PublishedVersion> versions = new LinkedHashMap<>();
        versions.put(serving.version().versionNo(), serving.version());
        for (ServingPath path : serving.servingPaths()) {
            versions.computeIfAbsent(path.versionNo(),
                    v -> publishedExamPort.loadVersion(examId, v).orElseThrow());
        }
        var row = projector.build(serving, versions).orElseThrow();
        storefrontRepository.upsert(Ids.newId(), row, Instant.now());
    }

    private static String freshIp() {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        return "198.18." + r.nextInt(10, 240) + "." + r.nextInt(1, 254);
    }
}
