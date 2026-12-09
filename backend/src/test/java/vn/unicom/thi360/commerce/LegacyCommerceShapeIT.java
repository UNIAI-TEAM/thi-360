package vn.unicom.thi360.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.commerce.fulfillment.application.FulfillmentService;
import vn.unicom.thi360.commerce.spi.CompensationResult;
import vn.unicom.thi360.commerce.spi.EntitlementPort;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.security.TestSecurity;
import vn.unicom.thi360.support.LegacyShapeDatabase;

/**
 * AC-4 (spec AC-67, AC-68 backend, AC-75): verifies six legacy commerce shapes seeded BEFORE
 * migration and all five grant-creation paths after migration.
 */
class LegacyCommerceShapeIT extends AbstractIntegrationTest {

    private static final UUID STUDENT_ID = UUID.fromString("01960000-0002-7000-8000-000000000001");
    private static final UUID ADMIN_ID = UUID.fromString("01960000-0002-7000-8000-000000000002");
    private static final UUID EXAM_ID = UUID.fromString("01960000-0002-7000-8000-000000000010");
    private static final UUID BUNDLE_ID = UUID.fromString("01960000-0002-7000-8000-000000000011");
    private static final UUID CLASS_ID = UUID.fromString("01960000-0002-7000-8000-000000000012");

    private static final UUID PENDING_ORDER_ID = UUID.fromString("01960000-0002-7000-8000-000000000020");
    private static final UUID PENDING_ORDER_ITEM_ID = UUID.fromString("01960000-0002-7000-8000-000000000021");
    private static final String PENDING_ORDER_CODE = "R11-ORD-PENDING";

    private static final UUID FULFILLED_ORDER_ID = UUID.fromString("01960000-0002-7000-8000-000000000030");
    private static final String FULFILLED_ORDER_CODE = "R11-ORD-DONE";

    private static final UUID SOURCE_ENTITLEMENT_ID = UUID.fromString("01960000-0002-7000-8000-000000000040");
    private static final UUID SOURCE_GRANT_ID = UUID.fromString("01960000-0002-7000-8000-000000000041");
    private static final UUID FAULTED_ATTEMPT_ID = UUID.fromString("01960000-0002-7000-8000-000000000042");

    private static final String EXAM_CODE = "R11-LEGACY-EXAM";
    private static final String BUNDLE_CODE = "R11-LEGACY-BUNDLE";

    private static final String DB_URL = LegacyShapeDatabase.createAndSeed(
            POSTGRES, "r11_commerce_legacy", LegacyCommerceShapeIT::seedLegacyCommerceData);

    @DynamicPropertySource
    static void pointToLegacyDb(DynamicPropertyRegistry registry) {
        LegacyShapeDatabase.pointAt(registry, DB_URL);
    }

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private EntitlementPort entitlementPort;
    @Autowired private FulfillmentService fulfillmentService;

    private static void seedLegacyCommerceData(JdbcTemplate jdbc) {
        LegacyShapeDatabase.insertStudent(jdbc, STUDENT_ID, "r11.student", "R11 Student");
        LegacyShapeDatabase.insertStudent(jdbc, ADMIN_ID, "r11.admin", "R11 Admin");

        UUID hsaKindId = jdbc.queryForObject(
                "SELECT id FROM catalog.catalog_item WHERE code_normalized = 'hsa' LIMIT 1", UUID.class);

        // 1. Legacy exam + exam_listing (with benefit_practice=true, result_view='SCORE') + exam_version snapshot
        jdbc.update(
                """
                INSERT INTO exam.exam
                    (id, code, code_normalized, name, description, kind_item_id, scope, timing,
                     duration_minutes, max_score, practice_scoring, status, serving_version,
                     check_status, question_count)
                VALUES (?, ?, ?, 'R11 Legacy Exam', 'Mô tả đề cũ', ?, 'FULL', 'SHARED',
                        60, 100, 'RAW', 'PUBLISHED', 1, 'VALID', 10)
                """,
                EXAM_ID, EXAM_CODE, EXAM_CODE.toLowerCase(java.util.Locale.ROOT), hsaKindId);

        jdbc.update(
                """
                INSERT INTO exam.exam_listing
                    (exam_id, summary, list_price_vnd, attempts_granted,
                     benefit_ai_explanation, benefit_strength_weakness, benefit_practice,
                     benefit_note, result_view)
                VALUES (?, 'Tóm tắt cũ', 0, 2, true, false, true, 'Ghi chú bài lẻ', 'SCORE')
                """,
                EXAM_ID);

        String legacyExamConfig = """
                {
                  "code": "%s",
                  "name": "R11 Legacy Exam",
                  "kindCode": "HSA",
                  "scope": "FULL",
                  "timing": "SHARED",
                  "durationMinutes": 60,
                  "maxScore": 100,
                  "practiceScoring": "RAW",
                  "listing": {
                    "summary": "Tóm tắt cũ",
                    "listPriceVnd": 0,
                    "attemptsGranted": 2,
                    "benefitAiExplanation": true,
                    "benefitStrengthWeakness": false,
                    "benefitPractice": true,
                    "benefitNote": "Ghi chú bài lẻ",
                    "resultView": "SCORE",
                    "description": "Mô tả đề cũ"
                  }
                }
                """.formatted(EXAM_CODE);
        jdbc.update(
                """
                INSERT INTO exam.exam_version
                    (id, exam_id, version_no, config, parts, published_path_ids, serving_path_ids,
                     check_run_id, state, status, published_at, published_by)
                VALUES (?, ?, 1, ?::jsonb, '{"parts":[]}'::jsonb, ARRAY['default'], ARRAY['default'],
                        gen_random_uuid(), 'SERVING', 'PUBLISHED', now(), ?)
                """,
                UUID.randomUUID(), EXAM_ID, legacyExamConfig, ADMIN_ID);

        // 2. Legacy storefront projection (EXAM) with practice=true and resultView='SCORE'
        String examDetailJson = """
                {
                  "summary": "Tóm tắt cũ",
                  "description": "Mô tả đề cũ",
                  "parts": [],
                  "choices": [],
                  "scoring": {"practiceScoring": "RAW"},
                  "benefits": {
                    "aiExplanation": true,
                    "strengthWeakness": false,
                    "practice": true,
                    "note": "Ghi chú bài lẻ"
                  },
                  "resultView": "SCORE",
                  "buildMode": "STANDARD",
                  "items": []
                }
                """;
        jdbc.update(
                """
                INSERT INTO commerce.storefront_product
                    (id, exam_id, code, code_normalized, version_no, sale_state, name, search_text,
                     exam_item_id, kind_code, scope, product_type, build_mode, list_price_vnd,
                     attempts_granted, card, detail, projection_hash, published_at, updated_at)
                VALUES (?, ?, ?, ?, 1, 'ON_SALE', 'R11 Legacy Exam', 'r11 legacy exam',
                        ?, 'HSA', 'FULL', 'EXAM', 'STANDARD', 0,
                        2, '{}'::jsonb, ?::jsonb, 'legacy-exam-hash', now(), now())
                """,
                UUID.randomUUID(), EXAM_ID, EXAM_CODE, EXAM_CODE.toLowerCase(java.util.Locale.ROOT),
                hsaKindId, examDetailJson);

        // 3. Legacy bundle + bundle_item + bundle_version + storefront projection (BUNDLE)
        jdbc.update(
                """
                INSERT INTO commerce.bundle
                    (id, code, code_normalized, name, summary, description, exam_kind_item_id,
                     list_price_vnd, attempts_per_exam, benefit_ai_explanation, benefit_strength_weakness,
                     benefit_practice, benefit_note, result_view, status, serving_version,
                     created_at, updated_at)
                VALUES (?, ?, ?, 'R11 Legacy Bundle', 'Tóm tắt combo', 'Mô tả combo', ?,
                        0, 3, true, true, true, 'Ghi chú combo', 'SCORE', 'PUBLISHED', 1,
                        now(), now())
                """,
                BUNDLE_ID, BUNDLE_CODE, BUNDLE_CODE.toLowerCase(java.util.Locale.ROOT), hsaKindId);

        jdbc.update(
                "INSERT INTO commerce.bundle_item (id, bundle_id, exam_id, position) VALUES (?, ?, ?, 1)",
                UUID.randomUUID(), BUNDLE_ID, EXAM_ID);

        String bundleSnapshotJson = """
                {
                  "bundleId": "%s",
                  "code": "%s",
                  "name": "R11 Legacy Bundle",
                  "summary": "Tóm tắt combo",
                  "description": "Mô tả combo",
                  "examKindItemId": "%s",
                  "listPriceVnd": 0,
                  "attemptsPerExam": 3,
                  "benefits": {
                    "aiExplanation": true,
                    "strengthWeakness": true,
                    "practice": true,
                    "note": "Ghi chú combo"
                  },
                  "resultView": "SCORE",
                  "items": [
                    {
                      "examId": "%s",
                      "examVersionNo": 1,
                      "code": "%s",
                      "name": "R11 Legacy Exam",
                      "position": 1
                    }
                  ]
                }
                """.formatted(BUNDLE_ID, BUNDLE_CODE, hsaKindId, EXAM_ID, EXAM_CODE);
        jdbc.update(
                """
                INSERT INTO commerce.bundle_version (id, bundle_id, version_no, snapshot, published_at, published_by)
                VALUES (?, ?, 1, ?::jsonb, now(), ?)
                """,
                UUID.randomUUID(), BUNDLE_ID, bundleSnapshotJson, ADMIN_ID);

        String bundleDetailJson = """
                {
                  "summary": "Tóm tắt combo",
                  "description": "Mô tả combo",
                  "parts": [],
                  "choices": [],
                  "benefits": {
                    "aiExplanation": true,
                    "strengthWeakness": true,
                    "practice": true,
                    "note": "Ghi chú combo"
                  },
                  "resultView": "SCORE",
                  "buildMode": "STANDARD",
                  "items": [
                    {
                      "examId": "%s",
                      "code": "%s",
                      "name": "R11 Legacy Exam",
                      "attemptsGranted": 3,
                      "benefits": {
                        "aiExplanation": true,
                        "strengthWeakness": true,
                        "practice": true,
                        "note": "Ghi chú combo"
                      },
                      "resultView": "SCORE",
                      "versionNo": 1
                    }
                  ]
                }
                """.formatted(EXAM_ID, EXAM_CODE);
        jdbc.update(
                """
                INSERT INTO commerce.storefront_product
                    (id, bundle_id, code, code_normalized, version_no, sale_state, name, search_text,
                     exam_item_id, kind_code, scope, product_type, build_mode, list_price_vnd,
                     attempts_granted, card, detail, projection_hash, published_at, updated_at)
                VALUES (?, ?, ?, ?, 1, 'ON_SALE', 'R11 Legacy Bundle', 'r11 legacy bundle',
                        ?, 'HSA', 'BUNDLE', 'BUNDLE', 'STANDARD', 0,
                        3, '{}'::jsonb, ?::jsonb, 'legacy-bundle-hash', now(), now())
                """,
                UUID.randomUUID(), BUNDLE_ID, BUNDLE_CODE, BUNDLE_CODE.toLowerCase(java.util.Locale.ROOT),
                hsaKindId, bundleDetailJson);

        // 4. Legacy PAID (unfulfilled) order with practice=true, result_view='SCORE', note='Ghi chú đơn treo'
        String pendingBenefits = """
                {"aiExplanation":true,"strengthWeakness":false,"practice":true,"resultView":"SCORE","note":"Ghi chú đơn treo"}
                """;
        jdbc.update(
                """
                INSERT INTO commerce.purchase_order
                    (id, code, user_id, buyer_username, buyer_full_name, product_type, exam_id, exam_version_no,
                     product_code, product_name, list_price_vnd, promotion_discount_vnd, voucher_discount_vnd,
                     discount_applied, amount_due_vnd, attempts_granted, benefits, result_view,
                     payment_method, state, paid_at, created_at, updated_at, version)
                VALUES (?, ?, ?, 'r11.student', 'R11 Student', 'EXAM', ?, 1,
                        ?, 'R11 Legacy Exam', 100000, 0, 0,
                        'NONE', 100000, 2, ?::jsonb, 'SCORE',
                        'VNPAY', 'PAID', now(), now(), now(), 0)
                """,
                PENDING_ORDER_ID, PENDING_ORDER_CODE, STUDENT_ID, EXAM_ID, EXAM_CODE, pendingBenefits);
        jdbc.update(
                """
                INSERT INTO commerce.purchase_order_item
                    (id, order_id, exam_id, exam_version_no, exam_code, exam_name,
                     attempts_granted, benefits, result_view, position)
                VALUES (?, ?, ?, 1, ?, 'R11 Legacy Exam', 2, ?::jsonb, 'SCORE', 1)
                """,
                PENDING_ORDER_ITEM_ID, PENDING_ORDER_ID, EXAM_ID, EXAM_CODE, pendingBenefits);
        jdbc.update(
                """
                INSERT INTO commerce.payment
                    (id, order_id, attempt_seq, txn_ref, vnp_create_date, vnp_expire_date,
                     amount_vnd, state, is_duplicate, vnp_transaction_no, created_at, updated_at, version)
                VALUES (?, ?, 1, ?, '20261208100000', '20261208101500',
                        100000, 'SUCCEEDED', false, 'VNP-LEGACY-01', now(), now(), 0)
                """,
                UUID.randomUUID(), PENDING_ORDER_ID, PENDING_ORDER_CODE + "01");

        // 5. Legacy FULFILLED order with practice=true, result_view='SCORE', note='Ghi chú đơn xong'
        String fulfilledBenefits = """
                {"aiExplanation":true,"strengthWeakness":true,"practice":true,"note":"Ghi chú đơn xong"}
                """;
        jdbc.update(
                """
                INSERT INTO commerce.purchase_order
                    (id, code, user_id, buyer_username, buyer_full_name, product_type, exam_id, exam_version_no,
                     product_code, product_name, list_price_vnd, promotion_discount_vnd, voucher_discount_vnd,
                     discount_applied, amount_due_vnd, attempts_granted, benefits, result_view,
                     payment_method, state, paid_at, fulfilled_at, created_at, updated_at, version)
                VALUES (?, ?, ?, 'r11.student', 'R11 Student', 'EXAM', ?, 1,
                        ?, 'R11 Legacy Exam', 100000, 0, 0,
                        'NONE', 100000, 2, ?::jsonb, 'SCORE',
                        'VNPAY', 'FULFILLED', now(), now(), now(), now(), 0)
                """,
                FULFILLED_ORDER_ID, FULFILLED_ORDER_CODE, STUDENT_ID, EXAM_ID, EXAM_CODE, fulfilledBenefits);
        jdbc.update(
                """
                INSERT INTO commerce.purchase_order_item
                    (id, order_id, exam_id, exam_version_no, exam_code, exam_name,
                     attempts_granted, benefits, result_view, position)
                VALUES (?, ?, ?, 1, ?, 'R11 Legacy Exam', 2, ?::jsonb, 'SCORE', 1)
                """,
                UUID.randomUUID(), FULFILLED_ORDER_ID, EXAM_ID, EXAM_CODE, fulfilledBenefits);

        // 6. Legacy entitlement_grant with practice=true, resultView='SCORE', note='Ghi chú bù lượt'
        String grantBenefits = """
                {"aiExplanation":true,"strengthWeakness":false,"practice":true,"resultView":"SCORE","note":"Ghi chú bù lượt"}
                """;
        jdbc.update(
                """
                INSERT INTO commerce.entitlement (id, user_id, exam_id, source, attempts_total, attempts_used)
                VALUES (?, ?, ?, 'PURCHASE', 2, 1)
                """,
                SOURCE_ENTITLEMENT_ID, STUDENT_ID, EXAM_ID);
        jdbc.update(
                """
                INSERT INTO commerce.entitlement_grant
                    (id, entitlement_id, kind, order_id, order_code, exam_id, attempts, attempts_used,
                     benefits, result_view, exam_version_no, granted_at, granted_by)
                VALUES (?, ?, 'PURCHASE', ?, ?, ?, 2, 1,
                        ?::jsonb, 'SCORE', 1, now(), 'legacy-seed')
                """,
                SOURCE_GRANT_ID, SOURCE_ENTITLEMENT_ID, FULFILLED_ORDER_ID, FULFILLED_ORDER_CODE,
                EXAM_ID, grantBenefits);
        jdbc.update(
                """
                INSERT INTO commerce.entitlement_usage (id, grant_id, attempt_id, state)
                VALUES (?, ?, ?, 'USED')
                """,
                UUID.randomUUID(), SOURCE_GRANT_ID, FAULTED_ATTEMPT_ID);

        // 7. Classroom with student member for class assignment test
        jdbc.update(
                """
                INSERT INTO classroom.class_room
                    (id, code, code_normalized, name, status, created_by, created_at, updated_at, version)
                VALUES (?, 'R11-CLS-01', 'r11-cls-01', 'R11 Legacy Class', 1, ?, now(), now(), 0)
                """,
                CLASS_ID, ADMIN_ID);
        jdbc.update(
                """
                INSERT INTO classroom.class_member (class_id, user_id, joined_at, added_by)
                VALUES (?, ?, now(), ?)
                """,
                CLASS_ID, STUDENT_ID, ADMIN_ID);
    }

    private RequestPostProcessor asStudentPrincipal() {
        return testSecuritySupport.apply(new TestSecurity.SimulatedPrincipal(
                STUDENT_ID, "r11.student", "STUDENT", false, List.of()));
    }

    @Test
    void compensateFromLegacyPracticeGrantStripsPracticeAndPreservesNote() throws Exception {
        CompensationResult result = entitlementPort.compensate(FAULTED_ATTEMPT_ID, ADMIN_ID, "r11 compensation");

        String newBenefitsRaw = jdbc.queryForObject(
                "SELECT benefits::text FROM commerce.entitlement_grant WHERE id = ?",
                String.class, result.grantId());
        JsonNode newBenefits = objectMapper.readTree(newBenefitsRaw);
        assertThat(newBenefits.path("aiExplanation").asBoolean()).isTrue();
        assertThat(newBenefits.path("strengthWeakness").asBoolean()).isFalse();
        assertThat(newBenefits.path("note").asText()).isEqualTo("Ghi chú bù lượt");
        assertThat(newBenefits.has("practice")).isFalse();
        assertThat(newBenefits.has("resultView")).isFalse();

        // Source grant JSON must stay untouched
        String sourceRaw = jdbc.queryForObject(
                "SELECT benefits::text FROM commerce.entitlement_grant WHERE id = ?",
                String.class, SOURCE_GRANT_ID);
        assertThat(objectMapper.readTree(sourceRaw).path("practice").asBoolean()).isTrue();
    }

    @Test
    void legacyOrdersOpenCleanlyAndAllOtherGrantPathsStripLegacyKeysAndPreserveNotes() throws Exception {
        // Admin and student order detail on legacy fulfilled order
        MvcResult studentOrderRes = mockMvc.perform(get("/api/v1/me/orders/{code}", FULFILLED_ORDER_CODE)
                        .with(asStudentPrincipal()))
                .andReturn();
        assertThat(studentOrderRes.getResponse().getStatus()).isEqualTo(200);
        JsonNode studentOrder = objectMapper.readTree(studentOrderRes.getResponse().getContentAsString());
        assertThat(studentOrder.has("resultView")).isFalse();
        assertThat(studentOrder.path("benefits").has("practice")).isFalse();
        assertThat(studentOrder.path("benefits").path("note").asText()).isEqualTo("Ghi chú đơn xong");

        MvcResult adminOrderRes = mockMvc.perform(get("/api/v1/admin/orders/{code}", FULFILLED_ORDER_CODE)
                        .with(asPlatformAdmin()))
                .andReturn();
        assertThat(adminOrderRes.getResponse().getStatus()).isEqualTo(200);
        JsonNode adminOrder = objectMapper.readTree(adminOrderRes.getResponse().getContentAsString());
        assertThat(adminOrder.has("resultView")).isFalse();
        assertThat(adminOrder.path("benefits").has("practice")).isFalse();
        assertThat(adminOrder.path("benefits").path("note").asText()).isEqualTo("Ghi chú đơn xong");

        // Path 2: Fulfill pending order created before migration
        assertThat(fulfillmentService.fulfill(PENDING_ORDER_ID)).isTrue();
        String pendingGrantBenefitsRaw = jdbc.queryForObject(
                "SELECT benefits::text FROM commerce.entitlement_grant WHERE order_id = ?",
                String.class, PENDING_ORDER_ID);
        JsonNode pendingGrantBenefits = objectMapper.readTree(pendingGrantBenefitsRaw);
        assertThat(pendingGrantBenefits.path("aiExplanation").asBoolean()).isTrue();
        assertThat(pendingGrantBenefits.path("strengthWeakness").asBoolean()).isFalse();
        assertThat(pendingGrantBenefits.path("note").asText()).isEqualTo("Ghi chú đơn treo");
        assertThat(pendingGrantBenefits.has("practice")).isFalse();
        assertThat(pendingGrantBenefits.has("resultView")).isFalse();
        // Source order item JSON stays untouched
        String sourceItemRaw = jdbc.queryForObject(
                "SELECT benefits::text FROM commerce.purchase_order_item WHERE id = ?",
                String.class, PENDING_ORDER_ITEM_ID);
        assertThat(objectMapper.readTree(sourceItemRaw).path("practice").asBoolean()).isTrue();

        // Path 3: Purchase single exam from legacy snapshot (0 VND auto-fulfills)
        MvcResult examOrderRes = mockMvc.perform(post("/api/v1/me/orders")
                        .with(asStudentPrincipal())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "code", EXAM_CODE,
                                "expectedAccountId", STUDENT_ID,
                                "expectedVersionNo", 1,
                                "expectedAmountDue", 0))))
                .andReturn();
        assertThat(examOrderRes.getResponse().getStatus()).isEqualTo(201);
        JsonNode examOrderJson = objectMapper.readTree(examOrderRes.getResponse().getContentAsString()).path("order");
        assertThat(examOrderJson.has("resultView")).isFalse();
        assertThat(examOrderJson.path("benefits").has("practice")).isFalse();
        String examOrderCode = examOrderJson.path("code").asText();
        JsonNode examGrantBenefits = objectMapper.readTree(jdbc.queryForObject(
                "SELECT benefits::text FROM commerce.entitlement_grant WHERE order_code = ?",
                String.class, examOrderCode));
        assertThat(examGrantBenefits.path("aiExplanation").asBoolean()).isTrue();
        assertThat(examGrantBenefits.path("strengthWeakness").asBoolean()).isFalse();
        assertThat(examGrantBenefits.path("note").asText()).isEqualTo("Ghi chú bài lẻ");
        assertThat(examGrantBenefits.has("practice")).isFalse();
        assertThat(examGrantBenefits.has("resultView")).isFalse();

        // Path 4: Purchase bundle from legacy snapshot (0 VND auto-fulfills)
        MvcResult bundleOrderRes = mockMvc.perform(post("/api/v1/me/orders")
                        .with(asStudentPrincipal())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "code", BUNDLE_CODE,
                                "expectedAccountId", STUDENT_ID,
                                "expectedVersionNo", 1,
                                "expectedAmountDue", 0))))
                .andReturn();
        assertThat(bundleOrderRes.getResponse().getStatus()).isEqualTo(201);
        JsonNode bundleOrderJson = objectMapper.readTree(bundleOrderRes.getResponse().getContentAsString()).path("order");
        assertThat(bundleOrderJson.has("resultView")).isFalse();
        assertThat(bundleOrderJson.path("benefits").has("practice")).isFalse();
        String bundleOrderCode = bundleOrderJson.path("code").asText();
        JsonNode bundleGrantBenefits = objectMapper.readTree(jdbc.queryForObject(
                "SELECT benefits::text FROM commerce.entitlement_grant WHERE order_code = ?",
                String.class, bundleOrderCode));
        assertThat(bundleGrantBenefits.path("aiExplanation").asBoolean()).isTrue();
        assertThat(bundleGrantBenefits.path("strengthWeakness").asBoolean()).isTrue();
        assertThat(bundleGrantBenefits.path("note").asText()).isEqualTo("Ghi chú combo");
        assertThat(bundleGrantBenefits.has("practice")).isFalse();
        assertThat(bundleGrantBenefits.has("resultView")).isFalse();

        // Path 5: Class exam assignment from legacy snapshot
        MvcResult classAssignRes = mockMvc.perform(post("/api/v1/admin/classes/{classId}/exam-assignments", CLASS_ID)
                        .with(asUser(ADMIN_ID, "r11.admin", Permissions.CLASS_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "examIds", List.of(EXAM_ID),
                                "attemptsGranted", 2,
                                "autoGrantNewMembers", true))))
                .andReturn();
        assertThat(classAssignRes.getResponse().getStatus()).isEqualTo(201);
        JsonNode classGrantBenefits = objectMapper.readTree(jdbc.queryForObject(
                "SELECT benefits::text FROM commerce.entitlement_grant WHERE kind = 'CLASS' AND exam_id = ?",
                String.class, EXAM_ID));
        assertThat(classGrantBenefits.path("aiExplanation").asBoolean()).isTrue();
        assertThat(classGrantBenefits.path("strengthWeakness").asBoolean()).isFalse();
        assertThat(classGrantBenefits.path("note").asText()).isEqualTo("Ghi chú bài lẻ");
        assertThat(classGrantBenefits.has("practice")).isFalse();
        assertThat(classGrantBenefits.has("resultView")).isFalse();
    }
}
