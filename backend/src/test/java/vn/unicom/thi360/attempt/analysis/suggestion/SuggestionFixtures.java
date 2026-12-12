package vn.unicom.thi360.attempt.analysis.suggestion;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.attempt.analysis.AnalysisFixtures;
import vn.unicom.thi360.attempt.analysis.AnalysisFixtures.ItemSpec;
import vn.unicom.thi360.attempt.analysis.AnalysisFixtures.TopicQuotaSpec;
import vn.unicom.thi360.attempt.domain.AttemptState;
import vn.unicom.thi360.attempt.domain.ItemOutcome;
import vn.unicom.thi360.commerce.entitlement.application.EntitlementGrantService;
import vn.unicom.thi360.commerce.entitlement.application.GrantLine;
import vn.unicom.thi360.commerce.entitlement.application.GrantOrderCommand;
import vn.unicom.thi360.commerce.entitlement.application.GrantOrderResult;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;

final class SuggestionFixtures {

    record ClassGrant(UUID assignmentId, UUID classId, UUID entitlementId, UUID grantId) {}

    private final JdbcTemplate jdbc;
    private final EntitlementGrantService grantService;
    private final AnalysisFixtures analysis;
    private final List<UUID> createdOrders = new ArrayList<>();
    private final List<UUID> createdClassAssignments = new ArrayList<>();
    private final List<UUID> createdEntitlements = new ArrayList<>();
    private final List<UUID> createdExams = new ArrayList<>();

    SuggestionFixtures(JdbcTemplate jdbc, EntitlementGrantService grantService) {
        this.jdbc = jdbc;
        this.grantService = grantService;
        this.analysis = new AnalysisFixtures(jdbc);
    }

    AnalysisFixtures analysis() {
        return analysis;
    }

    GrantOrderResult.Line grantPurchase(
            UUID userId, UUID examId, int versionNo, int attempts, List<String> optionCodes) {
        UUID orderId = UUID.randomUUID();
        String orderCode = "ORD-" + orderId.toString().replace("-", "").substring(0, 12).toUpperCase(Locale.ROOT);
        CommerceTestFixtures.insertMinimalStubOrder(jdbc, orderId, userId, examId, orderCode);
        createdOrders.add(orderId);
        UUID orderLineId = CommerceTestFixtures.lineIdsOf(jdbc, orderId).getFirst();
        GrantOrderResult.Line line = grantService.grantForOrder(new GrantOrderCommand(
                orderId, orderCode, userId,
                List.of(new GrantLine(orderLineId, examId, versionNo, attempts, optionCodes, Map.of()))))
                .lines().getFirst();
        createdEntitlements.add(line.entitlementId());
        return line;
    }

    ClassGrant grantClass(
            UUID userId, UUID examId, int versionNo, int attempts, List<String> optionCodes, String assignmentStatus) {
        UUID classId = UUID.randomUUID();
        UUID assignmentId = UUID.randomUUID();
        UUID entitlementId = UUID.randomUUID();
        UUID grantId = UUID.randomUUID();
        boolean revoked = "REVOKED".equals(assignmentStatus);
        jdbc.update(
                """
                INSERT INTO commerce.class_exam_assignment (
                    id, class_id, exam_id, exam_version_no, exam_code, exam_name,
                    attempts_granted, option_codes, benefits, auto_grant_new_members,
                    status, assigned_by, assigned_at, revoked_by, revoked_at
                )
                VALUES (?, ?, ?, ?, 'CLS-EX', 'Class Exam', ?, ?, '{}'::jsonb, false, ?, ?, now(), ?, ?)
                """,
                assignmentId, classId, examId, versionNo, attempts,
                optionCodes.toArray(String[]::new),
                assignmentStatus, UUID.randomUUID(),
                revoked ? UUID.randomUUID() : null,
                revoked ? Timestamp.from(Instant.now()) : null);
        createdClassAssignments.add(assignmentId);

        jdbc.update(
                """
                INSERT INTO commerce.entitlement (
                    id, user_id, exam_id, source, source_ref, attempts_total, attempts_used,
                    attempts_reserved, attempts_revoked, created_at, updated_at, version
                )
                VALUES (?, ?, ?, 'CLASS', ?, ?, 0, 0, 0, now(), now(), 0)
                """,
                entitlementId, userId, examId, classId, attempts);
        createdEntitlements.add(entitlementId);

        jdbc.update(
                """
                INSERT INTO commerce.entitlement_grant (
                    id, entitlement_id, kind, exam_id, class_assignment_id, option_codes,
                    attempts, attempts_used, attempts_reserved, attempts_revoked,
                    benefits, exam_version_no, granted_at, granted_by, version
                )
                VALUES (?, ?, 'CLASS', ?, ?, ?, ?, 0, 0, 0, '{}'::jsonb, ?, now(), 'test-admin', 0)
                """,
                grantId, entitlementId, examId, assignmentId, optionCodes.toArray(String[]::new),
                attempts, versionNo);
        return new ClassGrant(assignmentId, classId, entitlementId, grantId);
    }

    UUID insertCombinationExam(
            UUID kindItemId,
            String kindCode,
            String name,
            Map<String, List<String>> combinationsByCode,
            Map<String, List<TopicQuotaSpec>> poolQuotasBySubject) {
        UUID examId = UUID.randomUUID();
        String code = "CB-" + examId.toString().substring(0, 8);
        jdbc.update(
                """
                INSERT INTO exam.exam (
                    id, code, code_normalized, name, kind_item_id, scope, subject_item_id,
                    timing, duration_minutes, max_score, practice_scoring, status, serving_version, check_status
                )
                VALUES (?, ?, ?, ?, ?, 'FULL', NULL, 'PER_PART', 120, 100, 'RAW', 'PUBLISHED', 1, 'VALID')
                """,
                examId, code, code.toLowerCase(Locale.ROOT), name, kindItemId);
        createdExams.add(examId);

        List<String> pathIds = new ArrayList<>();
        StringBuilder combJson = new StringBuilder();
        int cIdx = 0;
        for (Map.Entry<String, List<String>> entry : combinationsByCode.entrySet()) {
            if (cIdx++ > 0) {
                combJson.append(',');
            }
            pathIds.add("p3:" + entry.getKey());
            StringBuilder subjectsJson = new StringBuilder();
            for (int pos = 0; pos < entry.getValue().size(); pos++) {
                if (pos > 0) {
                    subjectsJson.append(',');
                }
                String sCode = entry.getValue().get(pos);
                subjectsJson.append("""
                        {"code":"%s","name":"%s","position":%d}
                        """.formatted(escape(sCode), escape(sCode), pos + 1));
            }
            combJson.append("""
                    {"partId":"p3","code":"%s","name":"%s","versionNo":1,"subjects":[%s]}
                    """.formatted(escape(entry.getKey()), escape(entry.getKey()), subjectsJson));
        }

        String configJson = """
                {"code":"%s","name":"%s","kindItemId":"%s","kindCode":"%s","scope":"FULL","timing":"PER_PART","buildMode":"STANDARD","combinations":[%s]}
                """.formatted(code, escape(name), kindItemId, kindCode, combJson);

        StringBuilder poolJson = new StringBuilder();
        int pIdx = 0;
        for (Map.Entry<String, List<TopicQuotaSpec>> entry : poolQuotasBySubject.entrySet()) {
            if (pIdx++ > 0) {
                poolJson.append(',');
            }
            String quotasJson = buildQuotasJson(entry.getValue());
            poolJson.append("""
                    {"id":"pool-%d","subjectCode":"%s","questionCount":20,"blocks":[],"topicQuotas":[%s]}
                    """.formatted(pIdx, entry.getKey(), quotasJson));
        }
        String partsJson = """
                {"parts":[
                  {"id":"p1","order":1,"name":"Toán","durationMinutes":60,"questionCount":50,
                   "participation":{"mode":"ALL"},"sections":[{"id":"s1","subjectCode":"TOAN","questionCount":50,"blocks":[],"topicQuotas":[]}],"options":[]},
                  {"id":"p3","order":2,"name":"Tổ hợp","durationMinutes":60,"questionCount":50,
                   "participation":{"mode":"CHOICE"},"sections":[],"subjectPool":[%s],"options":[]}
                ]}
                """.formatted(poolJson);

        String[] pathArr = pathIds.toArray(String[]::new);
        jdbc.update(
                """
                INSERT INTO exam.exam_version (
                    id, exam_id, version_no, config, parts, published_path_ids, serving_path_ids,
                    check_run_id, state, status, published_at, published_by
                )
                VALUES (?, ?, 1, ?::jsonb, ?::jsonb, ?, ?, ?, 'SERVING', 'PUBLISHED', now(), ?)
                """,
                UUID.randomUUID(), examId, configJson, partsJson, pathArr, pathArr,
                UUID.randomUUID(), UUID.randomUUID());
        return examId;
    }

    void publishNewServingVersion(
            UUID examId,
            UUID kindItemId,
            String kindCode,
            String scope,
            String name,
            Map<String, List<TopicQuotaSpec>> quotasBySubjectCode) {
        jdbc.update("UPDATE exam.exam_version SET state = 'RETIRED' WHERE exam_id = ? AND version_no = 1", examId);
        jdbc.update("UPDATE exam.exam SET serving_version = 2 WHERE id = ?", examId);

        String code = jdbc.queryForObject("SELECT code FROM exam.exam WHERE id = ?", String.class, examId);
        String configJson = """
                {"code":"%s","name":"%s","kindItemId":"%s","kindCode":"%s","scope":"%s","timing":"PER_PART","buildMode":"STANDARD"}
                """.formatted(escape(code), escape(name), kindItemId, kindCode, scope);

        StringBuilder sectionsJson = new StringBuilder();
        int idx = 0;
        for (Map.Entry<String, List<TopicQuotaSpec>> entry : quotasBySubjectCode.entrySet()) {
            if (idx++ > 0) {
                sectionsJson.append(',');
            }
            sectionsJson.append("""
                    {"id":"sec-%d","subjectCode":"%s","questionCount":50,"blocks":[],"topicQuotas":[%s]}
                    """.formatted(idx, entry.getKey(), buildQuotasJson(entry.getValue())));
        }
        String partsJson = """
                {"parts":[{"id":"p1","order":1,"name":"Phần 1","durationMinutes":60,"questionCount":50,
                "participation":{"mode":"ALL"},"sections":[%s],"options":[]}]}
                """.formatted(sectionsJson);

        jdbc.update(
                """
                INSERT INTO exam.exam_version (
                    id, exam_id, version_no, config, parts, published_path_ids, serving_path_ids,
                    check_run_id, state, status, published_at, published_by
                )
                VALUES (?, ?, 2, ?::jsonb, ?::jsonb, ARRAY['default']::text[], ARRAY['default']::text[],
                        ?, 'SERVING', 'PUBLISHED', now(), ?)
                """,
                UUID.randomUUID(), examId, configJson, partsJson, UUID.randomUUID(), UUID.randomUUID());
    }

    void seedNeedsWorkTopic(
            UUID student, UUID examId, String kindCode, UUID subjectId, UUID topicLeafId, Instant now) {
        List<ItemSpec> a1 = new ArrayList<>();
        for (int i = 0; i < 13; i++) {
            a1.add(ItemSpec.simple(
                    UUID.randomUUID(), subjectId, i < 4 ? ItemOutcome.CORRECT : ItemOutcome.WRONG,
                    now.minusSeconds(7200), List.of(topicLeafId)));
        }
        List<ItemSpec> a2 = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            a2.add(ItemSpec.simple(
                    UUID.randomUUID(), subjectId, i < 3 ? ItemOutcome.CORRECT : ItemOutcome.WRONG,
                    now.minusSeconds(3600), List.of(topicLeafId)));
        }
        analysis.insertAttempt(student, examId, 1, "Seed Exam", kindCode, "SUBJECT", subjectId,
                AttemptState.SCORED, null, now.minusSeconds(7200), null, null, a1);
        analysis.insertAttempt(student, examId, 1, "Seed Exam", kindCode, "SUBJECT", subjectId,
                AttemptState.SCORED, null, now.minusSeconds(3600), null, null, a2);
    }

    void seedNeedsWorkSubjectOnly(
            UUID student, UUID examId, String kindCode, UUID subjectId,
            UUID leaf1, UUID leaf2, UUID leaf3, Instant now) {
        UUID[] leaves = {leaf1, leaf2, leaf3};
        for (int attemptIdx = 0; attemptIdx < 3; attemptIdx++) {
            Instant t = now.minusSeconds((3L - attemptIdx) * 3600);
            List<ItemSpec> items = new ArrayList<>();
            for (int i = 0; i < 15; i++) {
                ItemOutcome outcome = i < 3 ? ItemOutcome.CORRECT : ItemOutcome.WRONG;
                items.add(ItemSpec.simple(UUID.randomUUID(), subjectId, outcome, t, List.of(leaves[i % 3])));
            }
            analysis.insertAttempt(student, examId, 1, "Seed Subj Exam", kindCode, "SUBJECT", subjectId,
                    AttemptState.SCORED, null, t, null, null, items);
        }
    }

    void exhaustGrant(UUID entitlementId, UUID grantId) {
        jdbc.update(
                "UPDATE commerce.entitlement_grant SET attempts_used = attempts - attempts_reserved - attempts_revoked WHERE id = ?",
                grantId);
        syncEntitlementCounters(entitlementId);
    }

    void revokeGrant(UUID entitlementId, UUID grantId) {
        jdbc.update(
                "UPDATE commerce.entitlement_grant SET attempts_revoked = attempts - attempts_used - attempts_reserved, revoked_at = now() WHERE id = ?",
                grantId);
        syncEntitlementCounters(entitlementId);
    }

    void refundGrant(UUID entitlementId, UUID grantId) {
        UUID orderId = jdbc.queryForObject(
                "SELECT order_id FROM commerce.entitlement_grant WHERE id = ?", UUID.class, grantId);
        if (orderId != null) {
            jdbc.update("UPDATE commerce.purchase_order SET state = 'REFUNDED' WHERE id = ?", orderId);
        }
        revokeGrant(entitlementId, grantId);
    }

    private void syncEntitlementCounters(UUID entitlementId) {
        jdbc.update(
                """
                UPDATE commerce.entitlement e
                SET attempts_total = s.t, attempts_used = s.u, attempts_reserved = s.r, attempts_revoked = s.v
                FROM (
                    SELECT COALESCE(SUM(attempts), 0) AS t,
                           COALESCE(SUM(attempts_used), 0) AS u,
                           COALESCE(SUM(attempts_reserved), 0) AS r,
                           COALESCE(SUM(attempts_revoked), 0) AS v
                    FROM commerce.entitlement_grant
                    WHERE entitlement_id = ?
                ) s
                WHERE e.id = ?
                """,
                entitlementId, entitlementId);
    }

    void cleanup() {
        for (UUID entitlementId : createdEntitlements) {
            jdbc.update(
                    "DELETE FROM commerce.entitlement_usage WHERE grant_id IN (SELECT id FROM commerce.entitlement_grant WHERE entitlement_id = ?)",
                    entitlementId);
            jdbc.update("DELETE FROM commerce.entitlement_grant WHERE entitlement_id = ?", entitlementId);
            jdbc.update("DELETE FROM commerce.entitlement WHERE id = ?", entitlementId);
        }
        createdEntitlements.clear();
        for (UUID assignmentId : createdClassAssignments) {
            jdbc.update("DELETE FROM commerce.class_exam_assignment WHERE id = ?", assignmentId);
        }
        createdClassAssignments.clear();
        for (UUID orderId : createdOrders) {
            CommerceTestFixtures.deleteStubOrder(jdbc, orderId);
        }
        createdOrders.clear();
        for (UUID examId : createdExams) {
            jdbc.update("DELETE FROM exam.exam_version WHERE exam_id = ?", examId);
            jdbc.update("DELETE FROM exam.exam WHERE id = ?", examId);
        }
        createdExams.clear();
        analysis.cleanup();
    }

    private static String buildQuotasJson(List<TopicQuotaSpec> quotas) {
        return quotas.stream()
                .map(q -> {
                    String enforcementPart = q.enforcement() == null
                            ? ""
                            : ",\"enforcement\":\"" + escape(q.enforcement()) + "\"";
                    return """
                            {"id":"%s","name":"%s","nodeIds":[%s],"count":5,"basis":"QUESTION"%s}
                            """.formatted(
                            UUID.randomUUID(),
                            escape(q.name()),
                            q.nodeIds().stream().map(u -> "\"" + u + "\"").collect(Collectors.joining(",")),
                            enforcementPart);
                })
                .collect(Collectors.joining(","));
    }

    private static String escape(String s) {
        return s == null ? "" : s.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
