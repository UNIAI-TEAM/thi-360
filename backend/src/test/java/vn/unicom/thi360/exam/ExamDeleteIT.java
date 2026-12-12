package vn.unicom.thi360.exam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import java.util.Locale;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.identity.spi.Permissions;

@Transactional
class ExamDeleteIT extends AbstractIntegrationTest {

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private EntityManager entityManager;

    private UUID createDraftViaApi(String code, String name) throws Exception {
        String body = "{\"kind\":\"VACT\",\"scope\":\"FULL\",\"name\":\"" + name + "\",\"code\":\"" + code + "\"}";
        String res = mockMvc.perform(post("/api/v1/admin/exams")
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return UUID.fromString(mapper.readTree(res).path("id").asText());
    }

    private UUID insertDraftRow(String code) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO exam.exam (id, code, code_normalized, name, scope, timing, status) "
                        + "VALUES (?, ?, ?, 'Draft for delete', 'FULL', 'SHARED', 'DRAFT')",
                id, code, code.toLowerCase(Locale.ROOT));
        jdbc.update(
                "INSERT INTO exam.exam_structure (exam_id, parts, structure_hash) VALUES (?, '{\"parts\":[]}'::jsonb, 'hash')",
                id);
        return id;
    }

    @Test
    void deletesEligibleDraftExamHidesFromAllEndpointsAuditsAndAllowsCodeReuse() throws Exception {
        String code = "VACT-F-DEL-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase(Locale.ROOT);
        UUID id = createDraftViaApi(code, "Bài thi nháp cần xóa");

        // Ghi nhận một lượt xem thử/preview trên sổ sử dụng câu hỏi -> KHÔNG được chặn xóa bài thi.
        var questionIds = jdbc.queryForList("SELECT id FROM questionbank.question LIMIT 1", UUID.class);
        if (!questionIds.isEmpty()) {
            jdbc.update(
                    "INSERT INTO questionbank.question_usage_ledger (question_id, version_no, kind, exam_id) "
                            + "VALUES (?, 1, 'PREVIEW', ?)",
                    questionIds.getFirst(), id);
        }

        // Danh sách phải trả deletable = true, deleteBlockReason = null.
        mockMvc.perform(get("/api/v1/admin/exams")
                        .param("q", code)
                        .with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(id.toString()))
                .andExpect(jsonPath("$.items[0].deletable").value(true))
                .andExpect(jsonPath("$.items[0].deleteBlockReason").doesNotExist());

        // Thực hiện xóa mềm.
        mockMvc.perform(delete("/api/v1/admin/exams/" + id)
                        .with(asUser(Permissions.EXAM_MODIFY)))
                .andExpect(status().isNoContent());

        entityManager.flush();
        entityManager.clear();

        // Bản ghi vẫn còn trong DB với deleted_at và deleted_by (xóa mềm).
        var deletedMeta = jdbc.queryForMap("SELECT deleted_at, deleted_by FROM exam.exam WHERE id = ?", id);
        assertThat(deletedMeta.get("deleted_at")).isNotNull();
        assertThat(deletedMeta.get("deleted_by")).isNotNull();

        // Audit EXAM.DELETE đã ghi trong cùng transaction.
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM shared.outbox_event WHERE topic='audit' "
                        + "AND payload->>'module'='EXAM' AND payload->>'action'='EXAM.DELETE' "
                        + "AND payload->>'targetId'=?",
                Long.class, id.toString())).isEqualTo(1L);

        // Ẩn khỏi danh sách và các endpoint chi tiết trả 404.
        mockMvc.perform(get("/api/v1/admin/exams")
                        .param("q", code)
                        .with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0));

        mockMvc.perform(get("/api/v1/admin/exams/" + id).with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/admin/exams/" + id + "/structure").with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/admin/exams/" + id + "/listing").with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/admin/exams/" + id + "/scoring").with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/admin/exams/" + id + "/check").with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isNotFound());
        mockMvc.perform(patch("/api/v1/admin/exams/" + id)
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedRevision\":0,\"name\":\"Rename\"}"))
                .andExpect(status().isNotFound());
        mockMvc.perform(delete("/api/v1/admin/exams/" + id).with(asUser(Permissions.EXAM_MODIFY)))
                .andExpect(status().isNotFound());

        // Mã bài thi được dùng lại ngay sau khi xóa mềm.
        UUID recreatedId = createDraftViaApi(code, "Bài thi tạo lại cùng mã");
        assertThat(recreatedId).isNotEqualTo(id);
        mockMvc.perform(get("/api/v1/admin/exams/" + recreatedId).with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(code));
    }

    @Test
    void blocksDeletionWithDedicated409CodeAndListBlockReasonForEachRule() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 6).toUpperCase(Locale.ROOT);

        // 1. Đã từng công bố (có exam_version)
        UUID publishedId = insertDraftRow("DEL-PUB-" + suffix);
        jdbc.update("UPDATE exam.exam SET status = 'PUBLISHED', serving_version = 1 WHERE id = ?", publishedId);
        jdbc.update(
                "INSERT INTO exam.exam_version (id, exam_id, version_no, config, parts, published_path_ids, serving_path_ids, check_run_id, state, status, published_at, published_by) "
                        + "VALUES (?, ?, 1, '{}'::jsonb, '{\"parts\":[]}'::jsonb, array['default'], array['default'], ?, 'SERVING', 'PUBLISHED', now(), ?)",
                UUID.randomUUID(), publishedId, UUID.randomUUID(), UUID.randomUUID());

        // 2. Đã có lượt thi học viên (attempt.attempt)
        UUID withAttemptId = insertDraftRow("DEL-ATT-" + suffix);
        jdbc.update(
                "INSERT INTO attempt.attempt (id, user_id, exam_id, exam_version_no, entitlement_id, grant_id, exam_name, exam_kind_code, scope, timing, navigation_mode, choices, seed, generation_token, state, regrading, version, created_at, updated_at) "
                        + "VALUES (?, ?, ?, 1, ?, ?, 'Draft', 'VACT', 'FULL', 'SHARED', 'SEQUENTIAL', '{}'::jsonb, 1, ?, 'IN_PROGRESS', false, 0, now(), now())",
                UUID.randomUUID(), UUID.randomUUID(), withAttemptId, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());

        // 3. Đã có đơn / mục đơn (commerce.purchase_order + purchase_order_item)
        UUID withOrderId = insertDraftRow("DEL-ORD-" + suffix);
        UUID orderId = UUID.randomUUID();
        UUID orderLineId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO commerce.purchase_order (id, code, user_id, buyer_username, buyer_full_name, discount_applied, amount_due_vnd, payment_method, state, expires_at, created_at, updated_at, version) "
                        + "VALUES (?, ?, ?, 'buyer', 'Buyer', 'NONE', 10000, 'VNPAY', 'PENDING_PAYMENT', now() + interval '1 hour', now(), now(), 0)",
                orderId, "ORD-" + suffix, UUID.randomUUID());
        jdbc.update(
                "INSERT INTO commerce.purchase_order_line (id, order_id, position, product_type, exam_id, exam_version_no, product_code, product_name, option_codes, benefits, quantity, attempts_per_unit, created_at) "
                        + "VALUES (?, ?, 1, 'EXAM', ?, 1, ?, 'Order Exam', '{}'::text[], '{}'::jsonb, 1, 1, now())",
                orderLineId, orderId, withOrderId, "DEL-ORD-" + suffix);
        jdbc.update(
                "INSERT INTO commerce.purchase_order_unit (id, line_id, order_id, ordinal, list_price_vnd, promotion_discount_vnd, voucher_discount_vnd, amount_due_vnd) "
                        + "VALUES (?, ?, ?, 1, 10000, 0, 0, 10000)",
                UUID.randomUUID(), orderLineId, orderId);
        jdbc.update(
                "INSERT INTO commerce.purchase_order_item (id, order_id, order_line_id, exam_id, exam_version_no, exam_code, exam_name, attempts_granted, position) "
                        + "VALUES (?, ?, ?, ?, 1, ?, 'Order Exam', 1, 1)",
                UUID.randomUUID(), orderId, orderLineId, withOrderId, "DEL-ORD-" + suffix);

        // 4. Đã giao cho lớp (commerce.class_exam_assignment)
        UUID withClassId = insertDraftRow("DEL-CLS-" + suffix);
        jdbc.update(
                "INSERT INTO commerce.class_exam_assignment (id, class_id, exam_id, exam_version_no, exam_code, exam_name, attempts_granted, status, assigned_by, assigned_at, updated_at, version) "
                        + "VALUES (?, ?, ?, 1, ?, 'Class Exam', 1, 'ACTIVE', ?, now(), now(), 0)",
                UUID.randomUUID(), UUID.randomUUID(), withClassId, "DEL-CLS-" + suffix, UUID.randomUUID());

        // 5. Đang nằm trong bộ đề (commerce.bundle + bundle_item)
        UUID withBundleId = insertDraftRow("DEL-BND-" + suffix);
        UUID bundleId = UUID.randomUUID();
        UUID anyKindId = jdbc.queryForObject(
                "SELECT id FROM catalog.catalog_item WHERE code_normalized = 'vact' LIMIT 1", UUID.class);
        jdbc.update(
                "INSERT INTO commerce.bundle (id, code, code_normalized, name, exam_kind_item_id, status, created_at, updated_at, revision) "
                        + "VALUES (?, ?, ?, 'Test Bundle', ?, 'DRAFT', now(), now(), 0)",
                bundleId, "BND-" + suffix, ("bnd-" + suffix), anyKindId);
        jdbc.update(
                "INSERT INTO commerce.bundle_item (id, bundle_id, exam_id, position) VALUES (?, ?, ?, 1)",
                UUID.randomUUID(), bundleId, withBundleId);

        assertBlocked(publishedId, "DEL-PUB-" + suffix, "EXAM_DELETE_PUBLISHED");
        assertBlocked(withAttemptId, "DEL-ATT-" + suffix, "EXAM_DELETE_HAS_ATTEMPTS");
        assertBlocked(withOrderId, "DEL-ORD-" + suffix, "EXAM_DELETE_HAS_ORDERS");
        assertBlocked(withClassId, "DEL-CLS-" + suffix, "EXAM_DELETE_ASSIGNED_TO_CLASS");
        assertBlocked(withBundleId, "DEL-BND-" + suffix, "EXAM_DELETE_IN_BUNDLE");

        // Kiểm tra thông điệp song ngữ en.
        mockMvc.perform(delete("/api/v1/admin/exams/" + publishedId)
                        .header("Accept-Language", "en")
                        .with(asUser(Permissions.EXAM_MODIFY)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EXAM_DELETE_PUBLISHED"))
                .andExpect(jsonPath("$.message").value("This exam has already been published and cannot be deleted; stop selling it instead"));
    }

    private void assertBlocked(UUID examId, String code, String expectedReason) throws Exception {
        mockMvc.perform(get("/api/v1/admin/exams")
                        .param("q", code)
                        .with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(examId.toString()))
                .andExpect(jsonPath("$.items[0].deletable").value(false))
                .andExpect(jsonPath("$.items[0].deleteBlockReason").value(expectedReason));

        String body = mockMvc.perform(delete("/api/v1/admin/exams/" + examId)
                        .header("Accept-Language", "vi")
                        .with(asUser(Permissions.EXAM_MODIFY)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(expectedReason))
                .andReturn().getResponse().getContentAsString();
        JsonNode json = mapper.readTree(body);
        assertThat(json.path("message").asText()).isNotBlank().isNotEqualTo(expectedReason);
    }

    @Test
    void enforcesExamModifyPermissionAndAllowsPlatformAdmin() throws Exception {
        UUID id = insertDraftRow("DEL-PERM-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase(Locale.ROOT));

        // Chưa đăng nhập -> 401
        mockMvc.perform(delete("/api/v1/admin/exams/" + id)
                        .header("Origin", "http://localhost:3001"))
                .andExpect(status().isUnauthorized());

        // Chỉ có EXAM.VIEW -> 403
        mockMvc.perform(delete("/api/v1/admin/exams/" + id)
                        .with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isForbidden());

        // Platform admin luôn vượt cổng quyền -> 204
        mockMvc.perform(delete("/api/v1/admin/exams/" + id)
                        .with(asPlatformAdmin()))
                .andExpect(status().isNoContent());

        assertThat(jdbc.queryForObject("SELECT deleted_at FROM exam.exam WHERE id = ?", Object.class, id))
                .isNotNull();
    }
}
