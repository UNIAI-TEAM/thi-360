package vn.unicom.thi360.commerce.classassignment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.spi.EntitlementPort;
import vn.unicom.thi360.commerce.storefront.FakePublishedExamPort;
import vn.unicom.thi360.exam.spi.PublishedExamPort.Listing;
import vn.unicom.thi360.exam.spi.PublishedExamPort.Part;
import vn.unicom.thi360.exam.spi.PublishedExamPort.PartPath;
import vn.unicom.thi360.exam.spi.PublishedExamPort.PublishedVersion;
import vn.unicom.thi360.exam.spi.PublishedExamPort.Section;
import vn.unicom.thi360.exam.spi.PublishedExamPort.ServingExam;
import vn.unicom.thi360.exam.spi.PublishedExamPort.ServingPath;
import vn.unicom.thi360.exam.spi.PublishedExamPort.ServingPathPart;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.ids.Ids;
import vn.unicom.thi360.shared.security.TestSecurity.SimulatedPrincipal;

@Import(ClassExamAssignmentIT.FakeExamPortConfig.class)
class ClassExamAssignmentIT extends AbstractIntegrationTest {

    @TestConfiguration
    static class FakeExamPortConfig {
        @Bean
        @Primary
        FakePublishedExamPort fakePublishedExamPort() {
            return new FakePublishedExamPort();
        }
    }

    @Autowired private FakePublishedExamPort examPort;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private CatalogLookup catalog;
    @Autowired private EntitlementPort entitlementPort;

    private final List<UUID> createdClassIds = new ArrayList<>();
    private final List<UUID> createdUserIds = new ArrayList<>();
    private final List<UUID> createdExamIds = new ArrayList<>();
    private final List<UUID> createdBundleIds = new ArrayList<>();

    @AfterEach
    void cleanup() {
        for (UUID classId : createdClassIds) {
            jdbc.update(
                    """
                    DELETE FROM commerce.entitlement_usage
                    WHERE grant_id IN (
                        SELECT id FROM commerce.entitlement_grant
                        WHERE class_assignment_id IN (
                            SELECT id FROM commerce.class_exam_assignment WHERE class_id = ?
                        )
                    )
                    """,
                    classId);
            jdbc.update(
                    """
                    DELETE FROM commerce.entitlement_grant
                    WHERE class_assignment_id IN (
                        SELECT id FROM commerce.class_exam_assignment WHERE class_id = ?
                    )
                    """,
                    classId);
            jdbc.update(
                    "DELETE FROM commerce.entitlement WHERE source = 'CLASS' AND source_ref = ?",
                    classId);
            jdbc.update("DELETE FROM commerce.class_exam_assignment WHERE class_id = ?", classId);
            jdbc.update(
                    "DELETE FROM classroom.class_member_history WHERE class_id = ? OR related_class_id = ?",
                    classId,
                    classId);
            jdbc.update("DELETE FROM classroom.class_member WHERE class_id = ?", classId);
            jdbc.update("DELETE FROM classroom.class_room WHERE id = ?", classId);
        }
        createdClassIds.clear();

        for (UUID userId : createdUserIds) {
            jdbc.update(
                    """
                    DELETE FROM commerce.entitlement_usage
                    WHERE grant_id IN (
                        SELECT id FROM commerce.entitlement_grant
                        WHERE entitlement_id IN (SELECT id FROM commerce.entitlement WHERE user_id = ?)
                    )
                    """,
                    userId);
            jdbc.update(
                    """
                    DELETE FROM commerce.entitlement_grant
                    WHERE entitlement_id IN (SELECT id FROM commerce.entitlement WHERE user_id = ?)
                    """,
                    userId);
            jdbc.update("DELETE FROM commerce.entitlement WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM classroom.class_member_history WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM classroom.class_member WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM identity.user_account WHERE id = ?", userId);
        }
        createdUserIds.clear();

        for (UUID bundleId : createdBundleIds) {
            jdbc.update("DELETE FROM commerce.storefront_product WHERE bundle_id = ?", bundleId);
            jdbc.update("DELETE FROM commerce.bundle_version WHERE bundle_id = ?", bundleId);
            jdbc.update("DELETE FROM commerce.bundle_item WHERE bundle_id = ?", bundleId);
            jdbc.update("DELETE FROM commerce.bundle WHERE id = ?", bundleId);
        }
        createdBundleIds.clear();

        for (UUID examId : createdExamIds) {
            examPort.withdraw(examId);
            jdbc.update("DELETE FROM commerce.storefront_product WHERE exam_id = ?", examId);
        }
        createdExamIds.clear();
    }

    @Test
    void permissionAndIdempotencyAndValidationRulesAreEnforced() throws Exception {
        String sfx = suffix();
        UUID classId = createClass("CLS-PERM-" + sfx, "Lớp kiểm quyền");
        UUID publishedExamId = serveExam("EX-PERM-" + sfx, "Đề kiểm quyền", "PUBLISHED", true);
        UUID discontinuedExamId = serveExam("EX-DISC-" + sfx, "Đề đã ngừng", "DISCONTINUED", true);

        // Missing CLASS.VIEW -> 403
        mockMvc.perform(get("/api/v1/admin/classes/{classId}/exam-assignments", classId)
                        .with(asUser(Permissions.USER_VIEW)))
                .andExpect(status().isForbidden());

        // CLASS.VIEW can list assignments, but cannot assign or list assignable exams
        mockMvc.perform(get("/api/v1/admin/classes/{classId}/exam-assignments", classId)
                        .with(asUser(Permissions.CLASS_VIEW)))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/admin/classes/{classId}/assignable-exams", classId)
                        .with(asUser(Permissions.CLASS_VIEW)))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/v1/admin/classes/{classId}/assignable-bundles", classId)
                        .with(asUser(Permissions.CLASS_VIEW)))
                .andExpect(status().isForbidden());

        // Neither examIds nor bundleIds provided -> 400 CLASS_EXAM_TARGETS_REQUIRED
        mockMvc.perform(post("/api/v1/admin/classes/{classId}/exam-assignments", classId)
                        .with(asUser(Permissions.CLASS_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "examIds": [],
                                  "bundleIds": [],
                                  "attemptsGranted": 2,
                                  "resultView": "FULL_SOLUTION"
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("CLASS_EXAM_TARGETS_REQUIRED"));

        // Missing Idempotency-Key -> 400 IDEMPOTENCY_KEY_REQUIRED
        mockMvc.perform(post("/api/v1/admin/classes/{classId}/exam-assignments", classId)
                        .with(asUser(Permissions.CLASS_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "examIds": ["%s"],
                                  "attemptsGranted": 2,
                                  "resultView": "FULL_SOLUTION"
                                }
                                """.formatted(publishedExamId)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REQUIRED"));

        // Invalid resultView -> 400 CLASS_EXAM_RESULT_VIEW_INVALID
        mockMvc.perform(post("/api/v1/admin/classes/{classId}/exam-assignments", classId)
                        .with(asUser(Permissions.CLASS_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "examIds": ["%s"],
                                  "attemptsGranted": 2,
                                  "resultView": "INVALID_VIEW"
                                }
                                """.formatted(publishedExamId)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("CLASS_EXAM_RESULT_VIEW_INVALID"));

        // Discontinued exam -> 409 EXAM_NOT_PUBLISHED
        mockMvc.perform(post("/api/v1/admin/classes/{classId}/exam-assignments", classId)
                        .with(asUser(Permissions.CLASS_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "examIds": ["%s"],
                                  "attemptsGranted": 2,
                                  "resultView": "SCORE"
                                }
                                """.formatted(discontinuedExamId)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EXAM_NOT_PUBLISHED"));

        // Idempotent replay with same key & body returns same assignment without duplicating
        UUID adminId = Ids.newId();
        String idemKey = UUID.randomUUID().toString();
        String payload = """
                {
                  "examIds": ["%s"],
                  "attemptsGranted": 2,
                  "resultView": "FULL_SOLUTION",
                  "note": "Đợt luyện tập 1"
                }
                """.formatted(publishedExamId);

        MvcResult first = mockMvc.perform(post("/api/v1/admin/classes/{classId}/exam-assignments", classId)
                        .with(asUser(adminId, "admin." + sfx, Permissions.CLASS_MODIFY))
                        .header("Idempotency-Key", idemKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andReturn();
        String firstAssignmentId = mapper.readTree(first.getResponse().getContentAsString())
                .path("assignments")
                .get(0)
                .path("id")
                .asText();

        MvcResult replay = mockMvc.perform(post("/api/v1/admin/classes/{classId}/exam-assignments", classId)
                        .with(asUser(adminId, "admin." + sfx, Permissions.CLASS_MODIFY))
                        .header("Idempotency-Key", idemKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andReturn();
        String replayAssignmentId = mapper.readTree(replay.getResponse().getContentAsString())
                .path("assignments")
                .get(0)
                .path("id")
                .asText();
        assertThat(replayAssignmentId).isEqualTo(firstAssignmentId);

        // Same Idempotency-Key with different body -> 409 IDEMPOTENCY_KEY_REUSED
        mockMvc.perform(post("/api/v1/admin/classes/{classId}/exam-assignments", classId)
                        .with(asUser(adminId, "admin." + sfx, Permissions.CLASS_MODIFY))
                        .header("Idempotency-Key", idemKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "examIds": ["%s"],
                                  "attemptsGranted": 5,
                                  "resultView": "SCORE"
                                }
                                """.formatted(publishedExamId)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
    }

    @Test
    void assignAutoGrantTransferAndRevokePreserveUsedAttemptsUnderC15() throws Exception {
        String sfx = suffix();
        UUID sourceClassId = createClass("CLS-SRC-" + sfx, "Lớp HSA Mùa Xuân");
        UUID targetClassId = createClass("CLS-TGT-" + sfx, "Lớp HSA Chuyên Sâu");

        UUID student1 = createStudent("st1." + sfx);
        UUID student2 = createStudent("st2." + sfx);
        UUID student3 = createStudent("st3." + sfx);

        // Enroll student1 initially in sourceClass
        addMembers(sourceClassId, List.of(student1));

        // Publish an exam WITHOUT commercial storefront listing (listing == null) for sourceClass,
        // and an exam WITH listing for targetClass
        UUID nonStorefrontExamId = serveExam("EX-CLS-" + sfx, "Đề kiểm tra nội bộ lớp", "PUBLISHED", false);
        UUID targetExamId = serveExam("EX-TGT-" + sfx, "Đề chuyên sâu lớp đích", "PUBLISHED", true);

        // Assign targetExam to targetClass (autoGrantNewMembers = true)
        assignExams(targetClassId, List.of(targetExamId), 2, "SCORE_AND_ANSWERS", true, "Bài lớp đích");

        // Assign nonStorefrontExam to sourceClass (3 attempts, FULL_SOLUTION, autoGrantNewMembers = true)
        JsonNode assignRes = assignExams(
                sourceClassId, List.of(nonStorefrontExamId), 3, "FULL_SOLUTION", true, "Bài kiểm tra tuần 1");
        assertThat(assignRes.path("totalGrantsCreated").asInt()).isEqualTo(1);
        UUID assignmentId = UUID.fromString(assignRes.path("assignments").get(0).path("id").asText());

        // Student1 sees the CLASS card in /api/v1/me/exams with className & no commercial buy buttons,
        // and /api/v1/me/exam-entitlements/{id}/prepare reports grantSource.source = CLASS
        JsonNode s1Cards = myExams(student1);
        assertThat(s1Cards).hasSize(1);
        JsonNode s1Card = s1Cards.get(0);
        UUID s1EntitlementId = UUID.fromString(s1Card.path("entitlementId").asText());
        assertThat(s1Card.path("entitlementSource").asText()).isEqualTo("CLASS");
        assertThat(s1Card.path("classId").asText()).isEqualTo(sourceClassId.toString());
        assertThat(s1Card.path("className").asText()).isEqualTo("Lớp HSA Mùa Xuân");
        assertThat(s1Card.path("attemptsLeft").asInt()).isEqualTo(3);
        assertThat(s1Card.path("attemptsTotal").asInt()).isEqualTo(3);
        assertThat(s1Card.path("actions")).extracting(JsonNode::asText).containsExactly("START");

        mockMvc.perform(get("/api/v1/me/entitlements/{id}/prepare", s1EntitlementId)
                        .with(learner(student1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.attemptsLeft").value(3))
                .andExpect(jsonPath("$.grantSource.source").value("CLASS"));

        // Add student2 while autoGrantNewMembers = true -> automatically receives 3 attempts
        addMembers(sourceClassId, List.of(student2));
        JsonNode s2Cards = myExams(student2);
        assertThat(s2Cards).hasSize(1);
        assertThat(s2Cards.get(0).path("attemptsLeft").asInt()).isEqualTo(3);

        // Turn off autoGrantNewMembers via PATCH -> student3 added afterwards does NOT get granted
        mockMvc.perform(patch(
                                "/api/v1/admin/classes/{classId}/exam-assignments/{assignmentId}",
                                sourceClassId,
                                assignmentId)
                        .with(asUser(Permissions.CLASS_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"autoGrantNewMembers\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.autoGrantNewMembers").value(false));

        addMembers(sourceClassId, List.of(student3));
        assertThat(myExams(student3)).isEmpty();

        // Student1 uses 1 attempt (reserve + confirmUse -> C15 must preserve this used attempt!)
        UUID attemptId = Ids.newId();
        entitlementPort.reserve(student1, s1EntitlementId, attemptId);
        entitlementPort.confirmUse(attemptId);

        // Transfer student2 from sourceClass -> targetClass:
        // unused attempts in sourceClass are revoked (empty 0/0 card omitted) AND targetClass exam is auto-granted!
        mockMvc.perform(post(
                                "/api/v1/admin/classes/{classId}/members/{userId}/transfer",
                                sourceClassId,
                                student2)
                        .with(asUser(Permissions.CLASS_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "targetClassId": "%s",
                                  "reason": "Chuyển sang lớp chuyên sâu"
                                }
                                """.formatted(targetClassId)))
                .andExpect(status().isOk());

        JsonNode s2AfterTransfer = myExams(student2);
        assertThat(s2AfterTransfer).hasSize(1);
        assertThat(s2AfterTransfer.get(0).path("classId").asText()).isEqualTo(targetClassId.toString());
        assertThat(s2AfterTransfer.get(0).path("className").asText()).isEqualTo("Lớp HSA Chuyên Sâu");
        assertThat(s2AfterTransfer.get(0).path("attemptsLeft").asInt()).isEqualTo(2);

        // Revoke assignment on sourceClass: student1 had 2 unused + 1 used -> 2 revoked, 1 used preserved!
        MvcResult revokeRes = mockMvc.perform(post(
                                "/api/v1/admin/classes/{classId}/exam-assignments/{assignmentId}/revoke",
                                sourceClassId,
                                assignmentId)
                        .with(asUser(Permissions.CLASS_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Kết thúc đợt kiểm tra tuần 1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.attemptsRevoked").value(2))
                .andExpect(jsonPath("$.assignment.status").value("REVOKED"))
                .andExpect(jsonPath("$.assignment.totalAttemptsUsed").value(1))
                .andExpect(jsonPath("$.assignment.totalAttemptsLeft").value(0))
                .andExpect(jsonPath("$.assignment.totalAttemptsRevoked").value(5))
                .andReturn();
        assertThat(revokeRes.getResponse().getStatus()).isEqualTo(200);

        // Student1 still sees their card (because they used 1 attempt -> netTotal = 1, hasHistory = true) with 0 left
        JsonNode s1AfterRevoke = myExams(student1);
        assertThat(s1AfterRevoke).hasSize(1);
        assertThat(s1AfterRevoke.get(0).path("attemptsLeft").asInt()).isZero();
        assertThat(s1AfterRevoke.get(0).path("attemptsTotal").asInt()).isEqualTo(1);
        assertThat(s1AfterRevoke.get(0).path("state").asText()).isEqualTo("EXHAUSTED");

        // Verify audit events were recorded in shared.outbox_event
        Integer assignedAudits = jdbc.queryForObject(
                "SELECT COUNT(*) FROM shared.outbox_event WHERE topic = 'audit' AND payload ->> 'action' = 'CLASS_EXAM_ASSIGNED' AND payload ->> 'targetId' = ?",
                Integer.class,
                assignmentId.toString());
        Integer updatedAudits = jdbc.queryForObject(
                "SELECT COUNT(*) FROM shared.outbox_event WHERE topic = 'audit' AND payload ->> 'action' = 'CLASS_EXAM_ASSIGNMENT_UPDATED' AND payload ->> 'targetId' = ?",
                Integer.class,
                assignmentId.toString());
        Integer revokedAudits = jdbc.queryForObject(
                "SELECT COUNT(*) FROM shared.outbox_event WHERE topic = 'audit' AND payload ->> 'action' = 'CLASS_EXAM_ASSIGNMENT_REVOKED' AND payload ->> 'targetId' = ?",
                Integer.class,
                assignmentId.toString());
        assertThat(assignedAudits).isEqualTo(1);
        assertThat(updatedAudits).isEqualTo(1);
        assertThat(revokedAudits).isEqualTo(1);
    }

    @Test
    void listAndAssignPublishedBundlesGrantsEveryMemberExamAndDeduplicatesOverlap() throws Exception {
        String sfx = suffix();
        UUID classId = createClass("CLS-BDL-" + sfx, "Lớp bộ đề HSA");
        UUID student1 = createStudent("bdl1." + sfx);
        UUID student2 = createStudent("bdl2." + sfx);
        addMembers(classId, List.of(student1));

        UUID exam1 = serveExam("EX-B1-" + sfx, "Đề Toán bộ đề", "PUBLISHED", true);
        UUID exam2 = serveExam("EX-B2-" + sfx, "Đề Văn bộ đề", "PUBLISHED", true);
        UUID exam3 = serveExam("EX-B3-" + sfx, "Đề lẻ bổ sung", "PUBLISHED", true);
        UUID examWillDiscontinue = serveExam("EX-B4-" + sfx, "Đề sắp ngừng", "PUBLISHED", true);

        UUID publishedBundleId = createAndPublishBundle(
                "BDL-PUB-" + sfx, "Bộ đề HSA tổng hợp", List.of(exam1, exam2));
        UUID draftBundleId = createBundleDraft(
                "BDL-DRF-" + sfx, "Bộ đề nháp", List.of(exam1, exam3));
        UUID unavailableBundleId = createAndPublishBundle(
                "BDL-UNA-" + sfx, "Bộ đề có đề ngừng", List.of(exam1, examWillDiscontinue));

        // Discontinue one component exam of unavailableBundleId after publish
        discontinueServedExam(examWillDiscontinue, "EX-B4-" + sfx, "Đề sắp ngừng");

        // Assignable bundles lists ONLY publishedBundleId (draft and unavailable are omitted)
        MvcResult bundlesRes = mockMvc.perform(get("/api/v1/admin/classes/{classId}/assignable-bundles", classId)
                        .with(asUser(Permissions.CLASS_MODIFY)))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode bundlesJson = mapper.readTree(bundlesRes.getResponse().getContentAsString());
        List<String> returnedBundleIds = new ArrayList<>();
        JsonNode publishedNode = null;
        for (JsonNode node : bundlesJson) {
            String id = node.path("bundleId").asText();
            returnedBundleIds.add(id);
            if (publishedBundleId.toString().equals(id)) {
                publishedNode = node;
            }
        }
        assertThat(returnedBundleIds)
                .contains(publishedBundleId.toString())
                .doesNotContain(draftBundleId.toString(), unavailableBundleId.toString());
        assertThat(publishedNode).isNotNull();
        assertThat(publishedNode.path("examCount").asInt()).isEqualTo(2);
        assertThat(publishedNode.path("activeInClass").asBoolean()).isFalse();
        assertThat(publishedNode.path("defaultResultView").asText()).isEqualTo("FULL_SOLUTION");
        assertThat(publishedNode.path("exams")).hasSize(2);

        // Assigning draft bundle -> 409 CLASS_BUNDLE_NOT_PUBLISHED
        mockMvc.perform(post("/api/v1/admin/classes/{classId}/exam-assignments", classId)
                        .with(asUser(Permissions.CLASS_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "bundleIds": ["%s"],
                                  "attemptsGranted": 2,
                                  "resultView": "FULL_SOLUTION"
                                }
                                """.formatted(draftBundleId)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CLASS_BUNDLE_NOT_PUBLISHED"));

        // Assigning bundle with discontinued member exam -> 409 CLASS_BUNDLE_UNAVAILABLE
        mockMvc.perform(post("/api/v1/admin/classes/{classId}/exam-assignments", classId)
                        .with(asUser(Permissions.CLASS_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "bundleIds": ["%s"],
                                  "attemptsGranted": 2,
                                  "resultView": "FULL_SOLUTION"
                                }
                                """.formatted(unavailableBundleId)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CLASS_BUNDLE_UNAVAILABLE"));

        // Assign publishedBundle (exam1, exam2) + overlapping exam1 + standalone exam3 in one request
        MvcResult assignRes = mockMvc.perform(post("/api/v1/admin/classes/{classId}/exam-assignments", classId)
                        .with(asUser(Permissions.CLASS_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "bundleIds": ["%s"],
                                  "examIds": ["%s", "%s"],
                                  "attemptsGranted": 2,
                                  "resultView": "FULL_SOLUTION",
                                  "autoGrantNewMembers": true,
                                  "note": "Giao bộ đề tuần 1"
                                }
                                """.formatted(publishedBundleId, exam1, exam3)))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode assignJson = mapper.readTree(assignRes.getResponse().getContentAsString());
        assertThat(assignJson.path("assignments")).hasSize(3);
        assertThat(assignJson.path("totalGrantsCreated").asInt()).isEqualTo(3);

        UUID exam1AssignmentId = null;
        for (JsonNode item : assignJson.path("assignments")) {
            UUID exId = UUID.fromString(item.path("examId").asText());
            if (exId.equals(exam1)) {
                exam1AssignmentId = UUID.fromString(item.path("id").asText());
                assertThat(item.path("bundleId").asText()).isEqualTo(publishedBundleId.toString());
                assertThat(item.path("bundleCode").asText()).isEqualTo("BDL-PUB-" + sfx);
                assertThat(item.path("bundleName").asText()).isEqualTo("Bộ đề HSA tổng hợp");
            } else if (exId.equals(exam2)) {
                assertThat(item.path("bundleId").asText()).isEqualTo(publishedBundleId.toString());
                assertThat(item.path("bundleCode").asText()).isEqualTo("BDL-PUB-" + sfx);
            } else if (exId.equals(exam3)) {
                assertThat(item.path("bundleId").isNull()).isTrue();
                assertThat(item.path("bundleCode").isNull()).isTrue();
            }
        }
        assertThat(exam1AssignmentId).isNotNull();

        // Student1 receives CLASS entitlements for all 3 exams
        JsonNode s1Cards = myExams(student1);
        assertThat(s1Cards).hasSize(3);
        assertThat(s1Cards).allSatisfy(card -> {
            assertThat(card.path("entitlementSource").asText()).isEqualTo("CLASS");
            assertThat(card.path("attemptsLeft").asInt()).isEqualTo(2);
        });

        // Adding student2 automatically grants all 3 exams
        addMembers(classId, List.of(student2));
        JsonNode s2Cards = myExams(student2);
        assertThat(s2Cards).hasSize(3);

        // Assignable bundles now marks publishedBundleId as activeInClass = true
        JsonNode bundlesAfterAssign = mapper.readTree(mockMvc.perform(
                        get("/api/v1/admin/classes/{classId}/assignable-bundles", classId)
                                .with(asUser(Permissions.CLASS_MODIFY)))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString());
        JsonNode activeBundle = null;
        for (JsonNode node : bundlesAfterAssign) {
            if (publishedBundleId.toString().equals(node.path("bundleId").asText())) {
                activeBundle = node;
            }
        }
        assertThat(activeBundle).isNotNull();
        assertThat(activeBundle.path("activeInClass").asBoolean()).isTrue();

        // Revoking one member exam flips bundle activeInClass back to false, removes unused exam1 from student1,
        // and prevents newly added members from receiving the revoked exam while still granting active ones
        mockMvc.perform(post(
                                "/api/v1/admin/classes/{classId}/exam-assignments/{assignmentId}/revoke",
                                classId,
                                exam1AssignmentId)
                        .with(asUser(Permissions.CLASS_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Thu hồi 1 bài trong bộ\"}"))
                .andExpect(status().isOk());

        assertThat(myExams(student1)).hasSize(2);
        UUID student3 = createStudent("bdl3." + sfx);
        addMembers(classId, List.of(student3));
        assertThat(myExams(student3)).hasSize(2);

        JsonNode bundlesAfterRevoke = mapper.readTree(mockMvc.perform(
                        get("/api/v1/admin/classes/{classId}/assignable-bundles", classId)
                                .with(asUser(Permissions.CLASS_MODIFY)))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString());
        JsonNode partiallyActiveBundle = null;
        for (JsonNode node : bundlesAfterRevoke) {
            if (publishedBundleId.toString().equals(node.path("bundleId").asText())) {
                partiallyActiveBundle = node;
            }
        }
        assertThat(partiallyActiveBundle).isNotNull();
        assertThat(partiallyActiveBundle.path("activeInClass").asBoolean()).isFalse();

        // Assigning two overlapping published bundles in one request deduplicates shared member exams
        UUID secondBundleId = createAndPublishBundle(
                "BDL-PUB2-" + sfx, "Bộ đề HSA mở rộng", List.of(exam2, exam3));
        UUID class2Id = createClass("CLS-BDL2-" + sfx, "Lớp bộ đề trùng bài");
        UUID student4 = createStudent("bdl4." + sfx);
        addMembers(class2Id, List.of(student4));

        MvcResult overlapRes = mockMvc.perform(post("/api/v1/admin/classes/{classId}/exam-assignments", class2Id)
                        .with(asUser(Permissions.CLASS_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "bundleIds": ["%s", "%s"],
                                  "attemptsGranted": 1,
                                  "resultView": "SCORE_AND_ANSWERS"
                                }
                                """.formatted(publishedBundleId, secondBundleId)))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode overlapJson = mapper.readTree(overlapRes.getResponse().getContentAsString());
        assertThat(overlapJson.path("assignments")).hasSize(3);
        assertThat(overlapJson.path("totalGrantsCreated").asInt()).isEqualTo(3);
        assertThat(myExams(student4)).hasSize(3);
    }

    @Test
    void bundleAssignmentGroupSupportsMultipleDeliveriesAtomicUpdateAndAtomicRevoke() throws Exception {
        String sfx = suffix();
        UUID classId = createClass("CLS-GRP-" + sfx, "Lớp nhóm bộ đề");
        UUID student1 = createStudent("grp1." + sfx);
        UUID student2 = createStudent("grp2." + sfx);
        addMembers(classId, List.of(student1));

        UUID exam1 = serveExam("EX-G1-" + sfx, "Đề Toán nhóm", "PUBLISHED", true);
        UUID exam2 = serveExam("EX-G2-" + sfx, "Đề Văn nhóm", "PUBLISHED", true);
        UUID bundleId = createAndPublishBundle("BDL-GRP-" + sfx, "Bộ đề nhóm HSA", List.of(exam1, exam2));

        // Delivery #1 of bundleId (2 attempts per exam)
        JsonNode delivery1 = mapper.readTree(mockMvc.perform(
                        post("/api/v1/admin/classes/{classId}/exam-assignments", classId)
                                .with(asUser(Permissions.CLASS_MODIFY))
                                .header("Idempotency-Key", UUID.randomUUID().toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("""
                                        {
                                          "bundleIds": ["%s"],
                                          "attemptsGranted": 2,
                                          "resultView": "FULL_SOLUTION",
                                          "autoGrantNewMembers": true,
                                          "note": "Đợt bộ đề 1"
                                        }
                                        """.formatted(bundleId)))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString());

        assertThat(delivery1.path("assignments")).hasSize(2);
        String group1 = delivery1.path("assignments").get(0).path("bundleAssignmentId").asText();
        assertThat(group1).isNotBlank();
        assertThat(delivery1.path("assignments").get(1).path("bundleAssignmentId").asText()).isEqualTo(group1);

        // Delivery #2 of the SAME bundleId (1 attempt per exam) must get a distinct bundleAssignmentId
        JsonNode delivery2 = mapper.readTree(mockMvc.perform(
                        post("/api/v1/admin/classes/{classId}/exam-assignments", classId)
                                .with(asUser(Permissions.CLASS_MODIFY))
                                .header("Idempotency-Key", UUID.randomUUID().toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("""
                                        {
                                          "bundleIds": ["%s"],
                                          "attemptsGranted": 1,
                                          "resultView": "SCORE_AND_ANSWERS",
                                          "autoGrantNewMembers": true,
                                          "note": "Đợt bộ đề 2"
                                        }
                                        """.formatted(bundleId)))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString());

        assertThat(delivery2.path("assignments")).hasSize(2);
        String group2 = delivery2.path("assignments").get(0).path("bundleAssignmentId").asText();
        assertThat(group2).isNotBlank().isNotEqualTo(group1);
        assertThat(delivery2.path("assignments").get(1).path("bundleAssignmentId").asText()).isEqualTo(group2);

        // Missing CLASS.MODIFY -> 403 on bundle-level update & revoke
        mockMvc.perform(patch(
                                "/api/v1/admin/classes/{classId}/bundle-assignments/{bundleAssignmentId}",
                                classId,
                                group1)
                        .with(asUser(Permissions.CLASS_VIEW))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"autoGrantNewMembers\":false}"))
                .andExpect(status().isForbidden());

        mockMvc.perform(post(
                                "/api/v1/admin/classes/{classId}/bundle-assignments/{bundleAssignmentId}/revoke",
                                classId,
                                group1)
                        .with(asUser(Permissions.CLASS_VIEW))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"No permission\"}"))
                .andExpect(status().isForbidden());

        // Unknown bundleAssignmentId -> 404
        mockMvc.perform(post(
                                "/api/v1/admin/classes/{classId}/bundle-assignments/{bundleAssignmentId}/revoke",
                                classId,
                                UUID.randomUUID())
                        .with(asUser(Permissions.CLASS_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("CLASS_EXAM_ASSIGNMENT_NOT_FOUND"));

        // Toggle autoGrantNewMembers = false on group1 -> applies to both exams in group1, leaves group2 true
        JsonNode updatedGroup1 = mapper.readTree(mockMvc.perform(
                        patch(
                                "/api/v1/admin/classes/{classId}/bundle-assignments/{bundleAssignmentId}",
                                classId,
                                group1)
                                .with(asUser(Permissions.CLASS_MODIFY))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"autoGrantNewMembers\":false}"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString());
        assertThat(updatedGroup1).hasSize(2);
        assertThat(updatedGroup1).allSatisfy(node -> {
            assertThat(node.path("bundleAssignmentId").asText()).isEqualTo(group1);
            assertThat(node.path("autoGrantNewMembers").asBoolean()).isFalse();
        });

        // Student2 joins -> receives ONLY group2 (1 attempt per exam, not 3)
        addMembers(classId, List.of(student2));
        JsonNode s2Cards = myExams(student2);
        assertThat(s2Cards).hasSize(2);
        assertThat(s2Cards).allSatisfy(card -> assertThat(card.path("attemptsLeft").asInt()).isEqualTo(1));

        // Student1 uses 1 attempt on exam1 (consuming from FIFO grant of group1)
        JsonNode s1CardsBefore = myExams(student1);
        UUID s1Exam1EntId = null;
        for (JsonNode card : s1CardsBefore) {
            if (exam1.toString().equals(card.path("examId").asText())) {
                s1Exam1EntId = UUID.fromString(card.path("entitlementId").asText());
            }
        }
        assertThat(s1Exam1EntId).isNotNull();
        UUID attemptId = Ids.newId();
        entitlementPort.reserve(student1, s1Exam1EntId, attemptId);
        entitlementPort.confirmUse(attemptId);

        // Revoke entire group1 atomically:
        // student1 had 2 attempts on exam1 (1 used, 1 unused) + 2 attempts on exam2 (0 used, 2 unused) -> 3 revoked total
        JsonNode revokeRes = mapper.readTree(mockMvc.perform(
                        post(
                                "/api/v1/admin/classes/{classId}/bundle-assignments/{bundleAssignmentId}/revoke",
                                classId,
                                group1)
                                .with(asUser(Permissions.CLASS_MODIFY))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"reason\":\"Thu hồi cả đợt bộ đề 1\"}"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString());
        assertThat(revokeRes.path("attemptsRevoked").asInt()).isEqualTo(3);
        assertThat(revokeRes.path("assignments")).hasSize(2);
        assertThat(revokeRes.path("assignments")).allSatisfy(node -> {
            assertThat(node.path("status").asText()).isEqualTo("REVOKED");
            assertThat(node.path("bundleAssignmentId").asText()).isEqualTo(group1);
            assertThat(node.path("revokeReason").asText()).isEqualTo("Thu hồi cả đợt bộ đề 1");
            assertThat(node.path("totalAttemptsLeft").asInt()).isZero();
        });

        // Idempotent replay of bundle revoke returns 200 with 0 newly revoked attempts
        mockMvc.perform(post(
                                "/api/v1/admin/classes/{classId}/bundle-assignments/{bundleAssignmentId}/revoke",
                                classId,
                                group1)
                        .with(asUser(Permissions.CLASS_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.attemptsRevoked").value(0));

        // Updating fully revoked bundle delivery -> 409 CLASS_EXAM_ASSIGNMENT_REVOKED
        mockMvc.perform(patch(
                                "/api/v1/admin/classes/{classId}/bundle-assignments/{bundleAssignmentId}",
                                classId,
                                group1)
                        .with(asUser(Permissions.CLASS_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"autoGrantNewMembers\":true}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CLASS_EXAM_ASSIGNMENT_REVOKED"));

        // Group2 remains completely ACTIVE; student1 still has 1 unused attempt per exam from group2
        JsonNode allAssignments = mapper.readTree(mockMvc.perform(
                        get("/api/v1/admin/classes/{classId}/exam-assignments", classId)
                                .with(asUser(Permissions.CLASS_VIEW)))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString());
        assertThat(allAssignments).hasSize(4);
        long activeGroup2 = 0;
        long revokedGroup1 = 0;
        for (JsonNode item : allAssignments) {
            if (group2.equals(item.path("bundleAssignmentId").asText()) && "ACTIVE".equals(item.path("status").asText())) {
                activeGroup2++;
            }
            if (group1.equals(item.path("bundleAssignmentId").asText()) && "REVOKED".equals(item.path("status").asText())) {
                revokedGroup1++;
            }
        }
        assertThat(activeGroup2).isEqualTo(2);
        assertThat(revokedGroup1).isEqualTo(2);

        JsonNode s1CardsAfter = myExams(student1);
        assertThat(s1CardsAfter).hasSize(2);
        assertThat(s1CardsAfter).allSatisfy(card -> assertThat(card.path("attemptsLeft").asInt()).isEqualTo(1));
    }

    private UUID createBundleDraft(String code, String name, List<UUID> examIds) throws Exception {
        UUID kindItemId = catalog.listGroupItems("EXAM").stream()
                .filter(i -> "HSA".equalsIgnoreCase(i.code()))
                .findFirst()
                .orElseThrow()
                .id();
        String idsJson = String.join(",", examIds.stream().map(id -> "\"" + id + "\"").toList());
        MvcResult created = mockMvc.perform(post("/api/v1/admin/bundles")
                        .with(asUser(Permissions.EXAM_VIEW, Permissions.EXAM_MODIFY, Permissions.EXAM_PUBLISH))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "code": "%s",
                                  "name": "%s",
                                  "summary": "Tóm tắt %s",
                                  "description": "Mô tả chi tiết %s",
                                  "examKindItemId": "%s",
                                  "listPriceVnd": 150000,
                                  "attemptsPerExam": 3,
                                  "benefitAiExplanation": true,
                                  "benefitStrengthWeakness": false,
                                  "benefitPractice": false,
                                  "resultView": "FULL_SOLUTION",
                                  "examIds": [%s]
                                }
                                """.formatted(code, name, name, name, kindItemId, idsJson)))
                .andExpect(status().isCreated())
                .andReturn();
        UUID bundleId = UUID.fromString(mapper.readTree(created.getResponse().getContentAsString()).path("id").asText());
        createdBundleIds.add(bundleId);
        return bundleId;
    }

    private UUID createAndPublishBundle(String code, String name, List<UUID> examIds) throws Exception {
        UUID bundleId = createBundleDraft(code, name, examIds);
        mockMvc.perform(post("/api/v1/admin/bundles/{id}/publish", bundleId)
                        .with(asUser(Permissions.EXAM_VIEW, Permissions.EXAM_MODIFY, Permissions.EXAM_PUBLISH))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedRevision\":0}"))
                .andExpect(status().isOk());
        return bundleId;
    }

    private void discontinueServedExam(UUID examId, String code, String name) {
        UUID kindItemId = catalog.listGroupItems("EXAM").stream()
                .filter(i -> "HSA".equalsIgnoreCase(i.code()))
                .findFirst()
                .orElseThrow()
                .id();
        PublishedVersion version = new PublishedVersion(
                examId,
                1,
                "PUBLISHED",
                "DISCONTINUED",
                Instant.now(),
                code,
                name,
                kindItemId,
                "HSA",
                "PART",
                "P1",
                null,
                "STANDARD",
                "PER_PART",
                45,
                BigDecimal.valueOf(50),
                null,
                null,
                null,
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                null);
        examPort.serve(new ServingExam(examId, "DISCONTINUED", version, List.of()));
    }

    private UUID createClass(String code, String name) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/admin/classes")
                        .with(asUser(Permissions.CLASS_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"%s\",\"name\":\"%s\"}".formatted(code, name)))
                .andExpect(status().isCreated())
                .andReturn();
        UUID id = UUID.fromString(mapper.readTree(result.getResponse().getContentAsString()).path("id").asText());
        createdClassIds.add(id);
        return id;
    }

    private void addMembers(UUID classId, List<UUID> userIds) throws Exception {
        String idsJson = String.join(",", userIds.stream().map(id -> "\"" + id + "\"").toList());
        mockMvc.perform(post("/api/v1/admin/classes/{id}/members", classId)
                        .with(asUser(Permissions.CLASS_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userIds\":[%s]}".formatted(idsJson)))
                .andExpect(status().isOk());
    }

    private JsonNode assignExams(
            UUID classId,
            List<UUID> examIds,
            int attemptsGranted,
            String resultView,
            boolean autoGrant,
            String note)
            throws Exception {
        String idsJson = String.join(",", examIds.stream().map(id -> "\"" + id + "\"").toList());
        MvcResult res = mockMvc.perform(post("/api/v1/admin/classes/{classId}/exam-assignments", classId)
                        .with(asUser(Permissions.CLASS_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "examIds": [%s],
                                  "attemptsGranted": %d,
                                  "resultView": "%s",
                                  "autoGrantNewMembers": %s,
                                  "note": "%s"
                                }
                                """.formatted(idsJson, attemptsGranted, resultView, autoGrant, note)))
                .andExpect(status().isCreated())
                .andReturn();
        return mapper.readTree(res.getResponse().getContentAsString());
    }

    private JsonNode myExams(UUID userId) throws Exception {
        MvcResult res = mockMvc.perform(get("/api/v1/me/exams").with(learner(userId)))
                .andExpect(status().isOk())
                .andReturn();
        return mapper.readTree(res.getResponse().getContentAsString()).path("items");
    }

    private UUID createStudent(String username) {
        UUID userId = Ids.newId();
        Long seq = jdbc.queryForObject("SELECT nextval('identity.user_code_seq')", Long.class);
        Timestamp now = Timestamp.from(Instant.now());
        jdbc.update(
                """
                INSERT INTO identity.user_account
                    (id, code, username, username_normalized, full_name, email, email_normalized,
                     source, status, must_change_password, created_at, created_by, updated_at, updated_by, version)
                VALUES (?, ?, ?, ?, ?, ?, ?, 1, 2, false, ?, ?, ?, ?, 0)
                """,
                userId,
                String.format("U%06d", seq),
                username,
                username.toLowerCase(),
                "Học viên " + username,
                username + "@test.local",
                username.toLowerCase() + "@test.local",
                now,
                userId,
                now,
                userId);
        createdUserIds.add(userId);
        return userId;
    }

    private RequestPostProcessor learner(UUID userId) {
        return testSecuritySupport.apply(
                new SimulatedPrincipal(userId, "learner." + userId, "STUDENT", false, List.of()));
    }

    private UUID serveExam(String code, String name, String status, boolean withListing) {
        UUID examId = Ids.newId();
        UUID kindItemId = catalog.listGroupItems("EXAM").stream()
                .filter(i -> "HSA".equalsIgnoreCase(i.code()))
                .findFirst()
                .orElseThrow()
                .id();
        Listing listing = withListing
                ? new Listing(
                        "Tóm tắt " + name,
                        null,
                        null,
                        50_000L,
                        2,
                        true,
                        true,
                        false,
                        null,
                        "SCORE_AND_ANSWERS",
                        "Mô tả",
                        null)
                : null;
        Part part = new Part(
                "part-1",
                1,
                "Định lượng",
                45,
                30,
                30,
                30,
                "ALL",
                null,
                BigDecimal.valueOf(50),
                List.of(),
                List.of(new Section("sec-1", "TOAN", 30, "FORBIDDEN")),
                List.of(),
                List.of(),
                List.of(new PartPath("path-1", 30, BigDecimal.valueOf(50), 45)),
                List.of());
        PublishedVersion version = new PublishedVersion(
                examId,
                1,
                "PUBLISHED",
                status,
                Instant.now(),
                code,
                name,
                kindItemId,
                "HSA",
                "PART",
                "P1",
                null,
                "STANDARD",
                "PER_PART",
                45,
                BigDecimal.valueOf(50),
                null,
                null,
                listing,
                List.of(part),
                List.of(),
                List.of(),
                List.of("path-1"),
                List.of("path-1"),
                "Làm bài nghiêm túc.");
        ServingPath servingPath = new ServingPath(
                "path-1",
                1,
                List.of(),
                30,
                BigDecimal.valueOf(50),
                45,
                List.of(new ServingPathPart("part-1", "Định lượng", 30, BigDecimal.valueOf(50), 45)),
                List.of());
        examPort.serve(new ServingExam(examId, status, version, List.of(servingPath)));
        createdExamIds.add(examId);
        return examId;
    }

    private static String suffix() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 6);
    }
}
