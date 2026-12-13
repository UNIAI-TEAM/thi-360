// REPORT-owned integration case; package grants access to the released-exam fixture.
package vn.unicom.thi360.attempt;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.*;
import org.springframework.http.MediaType;
import vn.unicom.thi360.attempt.api.*;
import vn.unicom.thi360.attempt.application.AttemptLifecycleService;
import vn.unicom.thi360.attempt.domain.AnswerValue;
import vn.unicom.thi360.attempt.domain.EndReason;
import vn.unicom.thi360.attempt.regrade.RegradeTestSupport;
import vn.unicom.thi360.commerce.metricfeed.spi.GrantUsageEvidence;
import vn.unicom.thi360.commerce.spi.EntitlementPort;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.identity.spi.OperationsAccess.*;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.questionbank.spi.QuestionType;
import vn.unicom.thi360.reporting.ledger.LedgerProjection.Channel;
import vn.unicom.thi360.reporting.query.*;
import vn.unicom.thi360.shared.api.ForbiddenException;
import vn.unicom.thi360.shared.outbox.OutboxRelay;
import vn.unicom.thi360.shared.security.Realm;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Import(ReportLearningReconciliationIT.Config.class)
class ReportLearningReconciliationIT extends AbstractAttemptDsIT {
    @TestConfiguration static class Config {
        @Bean @Primary OperationsAccess learningTestAccess() { return mock(OperationsAccess.class); }
    }

    @Autowired AppliedReports reports;
    @Autowired GrantUsageEvidence facts;
    @Autowired OperationsAccess access;
    @Autowired EntitlementPort entitlements;
    @Autowired AttemptLifecycleService lifecycle;
    @Autowired OutboxRelay relay;

    @Test void commerceGrantsAggregateDirectlyAcrossOriginsUsageStatesOngoingPeriodExamFilterAndSavedSnapshots() throws Exception {
        var zone = ZoneId.of(ReportFilter.ZONE);
        var user = createStudent("report-grant");
        var owner = new Session(user, Realm.APP, "report-learning-fixture");
        when(access.currentSession()).thenReturn(owner);
        when(access.reportGroups(owner)).thenReturn(Set.of(MetricGroup.COMMERCE, MetricGroup.EXAM_LEARNING));
        when(access.scopeVersion(owner)).thenReturn(7L);

        // 1. Confirmed zero on an empty period (no manifest/authority needed).
        var emptyDay = LocalDate.of(2024, 1, 15);
        mutableClock.setAt(emptyDay.atTime(10, 0).atZone(zone).toInstant());
        var emptyFilter = new ReportFilter(MetricGroup.COMMERCE, emptyDay, emptyDay, ReportFilter.ZONE,
                null, null, null, null, null, null);
        var zero = reports.apply(emptyFilter);
        for (String key : List.of("issuedGrants", "purchaseGrants", "classGrants", "compensationGrants", "allowedAttempts", "usedAttempts")) {
            assertEquals(ReportSnapshotReader.Availability.CONFIRMED_ZERO, zero.totals().get(key).availability(), key);
            assertEquals(0L, zero.totals().get(key).value(), key);
        }
        assertNotNull(zero.watermarks().get("grants").asOf());

        // 2. Ongoing period (now < until): capture M1 with 1 PURCHASE grant (3 attempts), then add CLASS + COMPENSATION + USED + RESERVED + RELEASED.
        var periodStart = LocalDate.of(2026, 7, 1);
        var periodEnd = LocalDate.of(2026, 7, 31);
        var midMonth = LocalDate.of(2026, 7, 10).atTime(9, 0).atZone(zone).toInstant();
        mutableClock.setAt(midMonth);
        var purchaseGrant = grant(user, "DS-HSA-PART-MATH-MINI", 3, List.of());
        var actualPurchase = facts.grant(purchaseGrant.grantId()).orElseThrow();
        assertEquals(3, actualPurchase.allowedAttempts());
        var examA = actualPurchase.examId();

        var ongoingFilter = new ReportFilter(MetricGroup.COMMERCE, periodStart, periodEnd, ReportFilter.ZONE,
                null, null, null, null, null, null);
        var m1 = reports.apply(ongoingFilter);
        assertEquals(ReportSnapshotReader.Availability.DATA, m1.totals().get("issuedGrants").availability());
        assertEquals(1L, m1.totals().get("issuedGrants").value());
        assertEquals(1L, m1.totals().get("purchaseGrants").value());
        assertEquals(0L, m1.totals().get("classGrants").value());
        assertEquals(ReportSnapshotReader.Availability.CONFIRMED_ZERO, m1.totals().get("classGrants").availability());
        assertEquals(0L, m1.totals().get("compensationGrants").value());
        assertEquals(3L, m1.totals().get("allowedAttempts").value());
        assertEquals(0L, m1.totals().get("usedAttempts").value());
        assertEquals(ReportSnapshotReader.Availability.CONFIRMED_ZERO, m1.totals().get("usedAttempts").availability());
        assertFalse(m1.toString().contains(actualPurchase.grantId().toString()));

        // Start + submit one attempt on examA (USED), start another (RESERVED - must not count), and reserve+release a third (RELEASED - must not count).
        mutableClock.setAt(midMonth.plusSeconds(60));
        var usedAttempt = startAndAwaitOpen(user, UUID.randomUUID().toString(), purchaseGrant.entitlementId(), null).getId();
        var usedSession = claimSession(user, usedAttempt);
        assertEquals(200, performSubmit(user, usedAttempt, UUID.randomUUID().toString(), usedSession,
                new SubmitAttemptRequest(List.of())).getResponse().getStatus());

        mutableClock.setAt(midMonth.plusSeconds(120));
        var reservedAttempt = startAndAwaitOpen(user, UUID.randomUUID().toString(), purchaseGrant.entitlementId(), null).getId();
        assertTrue(facts.usedByAttempt(reservedAttempt).isEmpty());

        var releasedAttempt = UUID.randomUUID();
        entitlements.reserve(user, purchaseGrant.entitlementId(), releasedAttempt);
        entitlements.release(releasedAttempt);

        // Compensation grant (1 attempt on examA).
        mutableClock.setAt(midMonth.plusSeconds(180));
        var compensation = entitlements.compensate(usedAttempt, UUID.randomUUID(), "UNI-3193 fixture");

        // Class grant (2 attempts on a different examB) + one future-dated grant beyond current clock cut.
        var examB = UUID.randomUUID();
        var classEntitlement = UUID.randomUUID();
        var classId = UUID.randomUUID();
        var assignmentId = UUID.randomUUID();
        var classGrantId = UUID.randomUUID();
        jdbc.update("INSERT INTO commerce.entitlement(id,user_id,exam_id,source,source_ref,attempts_total) VALUES(?,?,?,'CLASS',?,2)",
                classEntitlement, user, examB, classId);
        jdbc.update("""
                INSERT INTO commerce.class_exam_assignment(id,class_id,exam_id,exam_version_no,exam_code,exam_name,attempts_granted,assigned_by)
                VALUES(?,?,?,1,'CLS-FX','Class fixture',2,?)
                """, assignmentId, classId, examB, UUID.randomUUID());
        jdbc.update("""
                INSERT INTO commerce.entitlement_grant(id,entitlement_id,exam_id,exam_version_no,kind,class_assignment_id,attempts,granted_at,granted_by)
                VALUES(?,?,?,1,'CLASS',?,2,?,'SYSTEM')
                """, classGrantId, classEntitlement, examB, assignmentId, Timestamp.from(midMonth.plusSeconds(180)));

        var futureAssignmentId = UUID.randomUUID();
        var futureGrantId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO commerce.class_exam_assignment(id,class_id,exam_id,exam_version_no,exam_code,exam_name,attempts_granted,assigned_by)
                VALUES(?,?,?,1,'CLS-FUT','Future fixture',5,?)
                """, futureAssignmentId, classId, examB, UUID.randomUUID());
        jdbc.update("""
                INSERT INTO commerce.entitlement_grant(id,entitlement_id,exam_id,exam_version_no,kind,class_assignment_id,attempts,granted_at,granted_by)
                VALUES(?,?,?,1,'CLASS',?,5,?,'SYSTEM')
                """, futureGrantId, classEntitlement, examB, futureAssignmentId, Timestamp.from(midMonth.plusSeconds(3600)));

        // Re-apply ongoing period: includes PURCHASE (3) + COMPENSATION (1) + CLASS (2) = 3 grants, 6 allowed attempts, 1 used attempt; excludes RESERVED, RELEASED, and future grant.
        var m2 = reports.apply(ongoingFilter);
        assertEquals(3L, m2.totals().get("issuedGrants").value());
        assertEquals(1L, m2.totals().get("purchaseGrants").value());
        assertEquals(1L, m2.totals().get("classGrants").value());
        assertEquals(1L, m2.totals().get("compensationGrants").value());
        assertEquals(6L, m2.totals().get("allowedAttempts").value());
        assertEquals(1L, m2.totals().get("usedAttempts").value());
        assertFalse(m2.toString().contains(compensation.grantId().toString()));
        assertFalse(m2.toString().contains(classGrantId.toString()));

        // Reopening M1 keeps its original saved snapshot numbers (does NOT recompute to M2).
        assertEquals(m1, reports.summary(m1.snapshotId()));
        assertEquals(1L, reports.summary(m1.snapshotId()).totals().get("issuedGrants").value());
        assertEquals(0L, reports.summary(m1.snapshotId()).totals().get("usedAttempts").value());
        assertEquals(m2, reports.summary(m2.snapshotId()));

        // 3. Filter by examId: examA sees PURCHASE + COMPENSATION (2 grants, 4 attempts, 1 used); examB sees CLASS (1 grant, 2 attempts, 0 used).
        var filterExamA = new ReportFilter(MetricGroup.COMMERCE, periodStart, periodEnd, ReportFilter.ZONE,
                null, null, null, null, null, new ReportFilter.Dimensions(examA, null, null, null, null));
        var byExamA = reports.apply(filterExamA);
        assertEquals(2L, byExamA.totals().get("issuedGrants").value());
        assertEquals(1L, byExamA.totals().get("purchaseGrants").value());
        assertEquals(0L, byExamA.totals().get("classGrants").value());
        assertEquals(1L, byExamA.totals().get("compensationGrants").value());
        assertEquals(4L, byExamA.totals().get("allowedAttempts").value());
        assertEquals(1L, byExamA.totals().get("usedAttempts").value());
        assertEquals(ReportSnapshotReader.Availability.NOT_APPLICABLE, byExamA.totals().get("net").availability());

        var filterExamB = new ReportFilter(MetricGroup.COMMERCE, periodStart, periodEnd, ReportFilter.ZONE,
                null, null, null, null, null, new ReportFilter.Dimensions(examB, null, null, null, null));
        var byExamB = reports.apply(filterExamB);
        assertEquals(1L, byExamB.totals().get("issuedGrants").value());
        assertEquals(0L, byExamB.totals().get("purchaseGrants").value());
        assertEquals(1L, byExamB.totals().get("classGrants").value());
        assertEquals(0L, byExamB.totals().get("compensationGrants").value());
        assertEquals(2L, byExamB.totals().get("allowedAttempts").value());
        assertEquals(0L, byExamB.totals().get("usedAttempts").value());

        // 4. Unsupported dimensions stay NOT_APPLICABLE without guessing.
        var withSellingDim = new ReportFilter(MetricGroup.COMMERCE, periodStart, periodEnd, ReportFilter.ZONE,
                Channel.WEB, null, null, null, null, null);
        var sellingRes = reports.apply(withSellingDim);
        assertEquals(ReportSnapshotReader.Availability.NOT_APPLICABLE, sellingRes.totals().get("issuedGrants").availability());
        assertEquals("UNSUPPORTED_SELLING_DIMENSION", sellingRes.totals().get("issuedGrants").reason());
        assertEquals(ReportSnapshotReader.Availability.NOT_APPLICABLE, sellingRes.totals().get("usedAttempts").availability());

        var withUnsupportedDim = new ReportFilter(MetricGroup.COMMERCE, periodStart, periodEnd, ReportFilter.ZONE,
                null, null, null, null, null, new ReportFilter.Dimensions(examA, null, "FULL", null, null));
        var unsupportedRes = reports.apply(withUnsupportedDim);
        assertEquals(ReportSnapshotReader.Availability.NOT_APPLICABLE, unsupportedRes.totals().get("issuedGrants").availability());
        assertEquals("UNSUPPORTED_DIMENSION", unsupportedRes.totals().get("issuedGrants").reason());
        assertEquals(ReportSnapshotReader.Availability.NOT_APPLICABLE, unsupportedRes.totals().get("usedAttempts").availability());

        // 5. Scope enforcement: EXAM_LEARNING-only cannot apply or reopen COMMERCE snapshot.
        when(access.reportGroups(owner)).thenReturn(Set.of(MetricGroup.EXAM_LEARNING));
        assertThrows(ForbiddenException.class, () -> reports.apply(ongoingFilter));
        assertThrows(ForbiddenException.class, () -> reports.summary(m1.snapshotId()));
    }

    @Test void originalOfficialZeroAndObservedSampleSurviveLaterRegradeWithoutPublishingD10() throws Exception {
        var zone = ZoneId.of(ReportFilter.ZONE);
        var learner = createStudent("report-score");
        var first = createManager("report-first");
        var second = createManager("report-second");
        var owner = new Session(first, Realm.APP, "report-score-fixture");
        when(access.currentSession()).thenReturn(owner);
        when(access.scopeVersion(owner)).thenReturn(8L);
        when(access.reportGroups(owner)).thenReturn(Set.of(MetricGroup.EXAM_LEARNING, MetricGroup.COMMERCE));

        var day = LocalDate.of(2026, 8, 12);
        mutableClock.setAt(day.atTime(9, 0).atZone(zone).toInstant());
        var grant = grant(learner, "DS-BCA-FULL-MINI", 2, List.of());
        UUID id = startAndAwaitOpen(learner, UUID.randomUUID().toString(), grant.entitlementId(), null).getId();
        var session = claimSession(learner, id);
        var parts = attemptPartRepository.findByAttemptIdOrderByOrdAsc(id);
        var essay = attemptItemRepository.findByAttemptIdOrderByPartIdAscOrdAsc(id).stream()
                .filter(i -> i.getQuestionType() == QuestionType.ESSAY).findFirst().orElseThrow();
        var response = new FinalAnswerChange(essay.getId(), 1L, new AnswerValue.Essay("<p>REPORT fixture</p>", null));
        for (var part : parts) {
            if (part.equals(parts.getLast())) {
                confirmChoiceAndAwaitOpen(learner, id, part.getId(), session, "CA2");
            }
            var changes = part.getId().equals(essay.getPartId()) ? List.of(response) : List.<FinalAnswerChange>of();
            var sent = part.equals(parts.getLast())
                    ? performSubmit(learner, id, UUID.randomUUID().toString(), session, new SubmitAttemptRequest(changes))
                    : performFinishPart(learner, id, part.getId(), session, new FinishPartRequest(changes));
            assertEquals(200, sent.getResponse().getStatus());
        }
        while (relay.relayBatch(500) > 0) { /* deliver committed fixture events */ }

        var examFilter = new ReportFilter(MetricGroup.EXAM_LEARNING, day, day, ReportFilter.ZONE,
                null, null, null, null, null, new ReportFilter.Dimensions(grant.examId(), null, null, null, null));

        // Before essay finalization: started=1, completed=1, awaitingGrade=1, scoreDistribution=CONFIRMED_ZERO.
        var pending = reports.apply(examFilter);
        assertEquals(1L, pending.totals().get("started").value());
        assertEquals(1L, pending.totals().get("completed").value());
        assertEquals(1L, pending.totals().get("awaitingGrade").value());
        assertEquals(0L, pending.totals().get("technicalFailure").value());
        assertEquals(ReportSnapshotReader.Availability.CONFIRMED_ZERO, pending.totals().get("scoreDistribution").availability());
        assertEquals(0L, pending.totals().get("knowledgeRate").observed().attempts());

        // First official decision: displayScore = 0.
        mutableClock.advance(Duration.ofMinutes(1));
        command(first, essay.getId(), "claim", null);
        command(first, essay.getId(), "finalize", new FinalizeEssayRequest(null, null, BigDecimal.ZERO, "First"));

        var m1 = reports.apply(examFilter);
        assertEquals(0L, m1.totals().get("awaitingGrade").value());
        assertEquals(ReportSnapshotReader.Availability.CONFIRMED_ZERO, m1.totals().get("awaitingGrade").availability());
        var score = m1.totals().get("scoreDistribution");
        assertEquals(ReportSnapshotReader.Availability.DATA, score.availability());
        assertEquals(1, score.distribution().size());
        assertEquals(0, score.distribution().getFirst().buckets().getFirst().display().signum());
        assertEquals(1L, score.distribution().getFirst().buckets().getFirst().attempts());
        var knowledge = m1.totals().get("knowledgeRate");
        assertEquals(ReportSnapshotReader.Availability.SOURCE_UNAVAILABLE, knowledge.availability());
        assertNull(knowledge.value());
        assertEquals("NO_PUBLISHED_RULE", knowledge.reason());
        assertTrue(knowledge.observed().questions() > 0);
        assertEquals(1L, knowledge.observed().attempts());

        // Commerce usedAttempts also reflects the terminal use directly on the same day.
        var money = reports.apply(new ReportFilter(MetricGroup.COMMERCE, day, day, ReportFilter.ZONE,
                null, null, null, null, null, new ReportFilter.Dimensions(grant.examId(), null, null, null, null)));
        assertEquals(1L, money.totals().get("usedAttempts").value());
        assertEquals(money, reports.summary(money.snapshotId()));

        // Reopen + second official decision (displayScore = 12.00): M2 reflects latest decision once; M1 stays at 0!
        RegradeTestSupport.approveStaffRegrade(
                mockMvc,
                objectMapper,
                jdbc,
                first,
                second,
                second,
                id,
                essay.getId(),
                "Fixture second decision",
                (uid, perm) -> asUser(uid, "grader", perm));
        mutableClock.advance(Duration.ofMinutes(1));
        var finalGrade = command(second, essay.getId(), "finalize", new FinalizeEssayRequest(null, null, new BigDecimal("12.00"), "Second"));

        var m2 = reports.apply(examFilter);
        assertEquals(1, m2.totals().get("scoreDistribution").distribution().size());
        assertEquals(1, m2.totals().get("scoreDistribution").distribution().getFirst().buckets().size());
        assertEquals(0, new BigDecimal(finalGrade.required("displayScore").asText()).compareTo(
                m2.totals().get("scoreDistribution").distribution().getFirst().buckets().getFirst().display()));
        assertEquals(1L, m2.totals().get("scoreDistribution").distribution().getFirst().buckets().getFirst().attempts());

        // Reopening M1 and pending snapshots keeps their exact original saved values.
        assertEquals(m1, reports.summary(m1.snapshotId()));
        assertEquals(pending, reports.summary(pending.snapshotId()));
        assertFalse(objectMapper.writeValueAsString(m1).contains(id.toString()));
    }

    @Test void examLearningMeasuresCoverAllSixMetricsFiltersPreviewExclusionOngoingPeriodAndScope() throws Exception {
        var zone = ZoneId.of(ReportFilter.ZONE);
        var learner = createStudent("report-learning-all");
        var owner = new Session(learner, Realm.APP, "report-learning-all-session");
        when(access.currentSession()).thenReturn(owner);
        when(access.scopeVersion(owner)).thenReturn(9L);
        when(access.reportGroups(owner)).thenReturn(Set.of(MetricGroup.EXAM_LEARNING));

        // 1. Confirmed zero on an empty period.
        var emptyDay = LocalDate.of(2024, 2, 10);
        mutableClock.setAt(emptyDay.atTime(10, 0).atZone(zone).toInstant());
        var zero = reports.apply(new ReportFilter(MetricGroup.EXAM_LEARNING, emptyDay, emptyDay, ReportFilter.ZONE,
                null, null, null, null, null, null));
        for (String key : List.of("started", "completed", "technicalFailure", "awaitingGrade")) {
            assertEquals(ReportSnapshotReader.Availability.CONFIRMED_ZERO, zero.totals().get(key).availability(), key);
            assertEquals(0L, zero.totals().get(key).value(), key);
        }
        assertEquals(ReportSnapshotReader.Availability.CONFIRMED_ZERO, zero.totals().get("scoreDistribution").availability());
        assertTrue(zero.totals().get("scoreDistribution").distribution().isEmpty());
        assertEquals(ReportSnapshotReader.Availability.SOURCE_UNAVAILABLE, zero.totals().get("knowledgeRate").availability());
        assertEquals("NO_PUBLISHED_RULE", zero.totals().get("knowledgeRate").reason());
        assertEquals(0L, zero.totals().get("knowledgeRate").observed().attempts());
        assertNotNull(zero.watermarks().get("attempts").asOf());

        // 2. Ongoing period (Sep 1 .. Sep 30, clock at Sep 10): run admin preview/trial first and verify 0 official counts!
        var periodStart = LocalDate.of(2026, 9, 1);
        var periodEnd = LocalDate.of(2026, 9, 30);
        var midMonth = LocalDate.of(2026, 9, 10).atTime(10, 0).atZone(zone).toInstant();
        mutableClock.setAt(midMonth);

        var partGrant = grant(learner, "DS-HSA-PART-MATH-MINI", 5, List.of());
        var partExamId = partGrant.examId();
        var partVersionId = jdbc.queryForObject(
                "SELECT id FROM exam.exam_version WHERE exam_id = ? AND state = 'SERVING' ORDER BY version_no DESC LIMIT 1",
                UUID.class, partExamId);

        // Admin preview / trial attempt MUST NOT count in any EXAM_LEARNING metric.
        JsonNode previewRes = json(mockMvc.perform(post("/api/v1/admin/exams/{id}/preview", partExamId)
                        .with(asUser(Permissions.EXAM_VIEW))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"target\":{\"kind\":\"EXAM\"},\"seed\":20261210}"))
                .andExpect(status().isOk()).andReturn());
        UUID previewId = UUID.fromString(previewRes.required("previewId").asText());
        mockMvc.perform(post("/api/v1/admin/exams/{id}/preview/{previewId}/trial", partExamId, previewId)
                .with(asUser(Permissions.EXAM_VIEW))).andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/admin/exams/{id}/preview/{previewId}/paper", partExamId, previewId)
                .with(asUser(Permissions.EXAM_VIEW))).andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/admin/exams/{id}/preview/{previewId}/grade", partExamId, previewId)
                .with(asUser(Permissions.EXAM_VIEW))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"answers\":{}}")).andExpect(status().isOk());

        var partExamFilter = new ReportFilter(MetricGroup.EXAM_LEARNING, periodStart, periodEnd, ReportFilter.ZONE,
                null, null, null, null, null, new ReportFilter.Dimensions(partExamId, null, null, null, null));
        var afterPreview = reports.apply(partExamFilter);
        assertEquals(0L, afterPreview.totals().get("started").value());
        assertEquals(0L, afterPreview.totals().get("completed").value());
        assertEquals(0L, afterPreview.totals().get("technicalFailure").value());
        assertEquals(ReportSnapshotReader.Availability.CONFIRMED_ZERO, afterPreview.totals().get("scoreDistribution").availability());

        // 3. Real attempts on partExamId (scope = PART):
        // (a) Attempt 1: opened + submitted + auto-graded (SCORED).
        mutableClock.setAt(midMonth.plusSeconds(60));
        var scoredId = startAndAwaitOpen(learner, UUID.randomUUID().toString(), partGrant.entitlementId(), null).getId();
        var scoredSession = claimSession(learner, scoredId);
        assertEquals(200, performSubmit(learner, scoredId, UUID.randomUUID().toString(), scoredSession,
                new SubmitAttemptRequest(List.of())).getResponse().getStatus());
        while (relay.relayBatch(500) > 0) { /* run auto grading */ }

        // (b) Attempt 2: opened + FAULT_CLOSED (counts in started & technicalFailure, NOT completed).
        mutableClock.setAt(midMonth.plusSeconds(120));
        var faultId = startAndAwaitOpen(learner, UUID.randomUUID().toString(), partGrant.entitlementId(), null).getId();
        lifecycle.closeAttempt(faultId, EndReason.FAULT_CLOSED, mutableClock.instant());

        // (c) Attempt 3: ABORTED with GENERATION_FAILED before open (counts in technicalFailure ONLY, NOT started/completed).
        var abortedId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO attempt.attempt(id,user_id,exam_id,exam_version_no,entitlement_id,grant_id,exam_name,
                  exam_kind_code,scope,timing,navigation_mode,seed,generation_token,state,abort_reason)
                SELECT ?,user_id,exam_id,exam_version_no,entitlement_id,grant_id,exam_name,exam_kind_code,scope,timing,
                  navigation_mode,seed,?,'ABORTED','GENERATION_FAILED' FROM attempt.attempt WHERE id=?
                """, abortedId, UUID.randomUUID(), faultId);
        jdbc.update("INSERT INTO attempt.attempt_event(id,attempt_id,type,at,data) VALUES(?,?,'GENERATION_FAILED',?,'{}'::jsonb)",
                UUID.randomUUID(), abortedId, Timestamp.from(mutableClock.instant()));

        // (d) Attempt 4: IN_PROGRESS (counts in started ONLY).
        mutableClock.setAt(midMonth.plusSeconds(180));
        startAndAwaitOpen(learner, UUID.randomUUID().toString(), partGrant.entitlementId(), null);

        // (e) Real multi-subject FULL exam attempt (DS-BCA-FULL-MINI, submitted, awaiting essay grade).
        var learner2 = createStudent("report-learning-full");
        var fullGrant = grant(learner2, "DS-BCA-FULL-MINI", 2, List.of());
        var fullExamId = fullGrant.examId();
        var fullId = startAndAwaitOpen(learner2, UUID.randomUUID().toString(), fullGrant.entitlementId(), null).getId();
        var fullSession = claimSession(learner2, fullId);
        var fullParts = attemptPartRepository.findByAttemptIdOrderByOrdAsc(fullId);
        var fullEssay = attemptItemRepository.findByAttemptIdOrderByPartIdAscOrdAsc(fullId).stream()
                .filter(i -> i.getQuestionType() == QuestionType.ESSAY).findFirst().orElseThrow();
        var essayAns = new FinalAnswerChange(fullEssay.getId(), 1L, new AnswerValue.Essay("<p>Full essay</p>", null));
        for (var part : fullParts) {
            if (part.equals(fullParts.getLast())) {
                confirmChoiceAndAwaitOpen(learner2, fullId, part.getId(), fullSession, "CA2");
            }
            var changes = part.getId().equals(fullEssay.getPartId()) ? List.of(essayAns) : List.<FinalAnswerChange>of();
            var sent = part.equals(fullParts.getLast())
                    ? performSubmit(learner2, fullId, UUID.randomUUID().toString(), fullSession, new SubmitAttemptRequest(changes))
                    : performFinishPart(learner2, fullId, part.getId(), fullSession, new FinishPartRequest(changes));
            assertEquals(200, sent.getResponse().getStatus());
        }
        while (relay.relayBatch(500) > 0) { /* auto-grade non-essay items -> PENDING_REVIEW */ }

        // Check partExamId totals (started=3, completed=1, technicalFailure=2, awaitingGrade=0, scoreDistribution=1 attempt).
        var partSnap = reports.apply(partExamFilter);
        assertEquals(3L, partSnap.totals().get("started").value());
        assertEquals(1L, partSnap.totals().get("completed").value());
        assertEquals(2L, partSnap.totals().get("technicalFailure").value());
        assertEquals(0L, partSnap.totals().get("awaitingGrade").value());
        assertEquals(ReportSnapshotReader.Availability.DATA, partSnap.totals().get("scoreDistribution").availability());
        assertEquals(1L, partSnap.totals().get("scoreDistribution").distribution().getFirst().buckets().getFirst().attempts());
        assertEquals(1L, partSnap.totals().get("knowledgeRate").observed().attempts());

        // Filter by productVersionId + form="SECTION" (maps to scope='PART') -> exact same numbers for partExamId.
        var byVersionAndForm = reports.apply(new ReportFilter(MetricGroup.EXAM_LEARNING, periodStart, periodEnd, ReportFilter.ZONE,
                null, null, null, null, null, new ReportFilter.Dimensions(null, partVersionId, "SECTION", null, null)));
        assertEquals(3L, byVersionAndForm.totals().get("started").value());
        assertEquals(1L, byVersionAndForm.totals().get("completed").value());
        assertEquals(2L, byVersionAndForm.totals().get("technicalFailure").value());

        // Filter by form="FULL" + status="PENDING_REVIEW" -> sees only the BCA full attempt awaiting essay grade.
        var byFullPending = reports.apply(new ReportFilter(MetricGroup.EXAM_LEARNING, periodStart, periodEnd, ReportFilter.ZONE,
                null, null, null, null, null, new ReportFilter.Dimensions(fullExamId, null, "FULL", null, "PENDING_REVIEW")));
        assertEquals(1L, byFullPending.totals().get("started").value());
        assertEquals(1L, byFullPending.totals().get("completed").value());
        assertEquals(1L, byFullPending.totals().get("awaitingGrade").value());
        assertEquals(0L, byFullPending.totals().get("technicalFailure").value());

        // Filter by subjectId:
        // (1) Multi-subject FULL exam has subject_id=NULL -> MUST NOT be counted when filtering by any subjectId!
        UUID mathSubjectId = jdbc.queryForObject(
                "SELECT id FROM catalog.catalog_item WHERE code = 'TOAN' LIMIT 1", UUID.class);
        var fullBySubject = reports.apply(new ReportFilter(MetricGroup.EXAM_LEARNING, periodStart, periodEnd, ReportFilter.ZONE,
                null, null, null, null, null, new ReportFilter.Dimensions(fullExamId, null, null, mathSubjectId, null)));
        assertEquals(0L, fullBySubject.totals().get("started").value());
        assertEquals(0L, fullBySubject.totals().get("completed").value());
        assertEquals(ReportSnapshotReader.Availability.CONFIRMED_ZERO, fullBySubject.totals().get("scoreDistribution").availability());

        // (2) Single-subject attempt (DS-HSA-SUBJECT-TOAN-MINI, scope = SUBJECT, subject_item_id = TOAN):
        var subjectStudent = createStudent("report-learning-subj");
        var subjGrant = grant(subjectStudent, "DS-HSA-SUBJECT-TOAN-MINI", 2, List.of());
        var subjAttemptId = startAndAwaitOpen(subjectStudent, UUID.randomUUID().toString(), subjGrant.entitlementId(), null).getId();
        var subjSession = claimSession(subjectStudent, subjAttemptId);
        assertEquals(200, performSubmit(subjectStudent, subjAttemptId, UUID.randomUUID().toString(), subjSession,
                new SubmitAttemptRequest(List.of())).getResponse().getStatus());
        while (relay.relayBatch(500) > 0) { /* auto-grade subject attempt */ }

        UUID actualSubjId = jdbc.queryForObject("SELECT subject_item_id FROM attempt.attempt WHERE id = ?", UUID.class, subjAttemptId);
        assertNotNull(actualSubjId);
        var bySubject = reports.apply(new ReportFilter(MetricGroup.EXAM_LEARNING, periodStart, periodEnd, ReportFilter.ZONE,
                null, null, null, null, null, new ReportFilter.Dimensions(subjGrant.examId(), null, "SUBJECT", actualSubjId, null)));
        assertEquals(1L, bySubject.totals().get("started").value());
        assertEquals(1L, bySubject.totals().get("completed").value());
        assertEquals(ReportSnapshotReader.Availability.DATA, bySubject.totals().get("scoreDistribution").availability());
        assertEquals(1L, bySubject.totals().get("knowledgeRate").observed().attempts());

        var byOtherSubject = reports.apply(new ReportFilter(MetricGroup.EXAM_LEARNING, periodStart, periodEnd, ReportFilter.ZONE,
                null, null, null, null, null, new ReportFilter.Dimensions(subjGrant.examId(), null, "SUBJECT", UUID.randomUUID(), null)));
        assertEquals(0L, byOtherSubject.totals().get("started").value());
        assertEquals(ReportSnapshotReader.Availability.CONFIRMED_ZERO, byOtherSubject.totals().get("scoreDistribution").availability());

        // Saved snapshot immutability: afterPreview (captured before any official attempt) still equals 0 on reopen!
        assertEquals(afterPreview, reports.summary(afterPreview.snapshotId()));
        assertEquals(partSnap, reports.summary(partSnap.snapshotId()));

        // Scope check: COMMERCE-only cannot apply or reopen EXAM_LEARNING snapshot.
        when(access.reportGroups(owner)).thenReturn(Set.of(MetricGroup.COMMERCE));
        assertThrows(ForbiddenException.class, () -> reports.apply(partExamFilter));
        assertThrows(ForbiddenException.class, () -> reports.summary(partSnap.snapshotId()));
    }

    private JsonNode command(UUID grader, UUID item, String action, Object body) throws Exception {
        var req = post("/api/v1/admin/grading/items/{id}/{action}", item, action)
                .with(asUser(grader, "grader", Permissions.GRADING_MODIFY));
        if (body != null) req.contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsBytes(body));
        return json(mockMvc.perform(req).andExpect(status().isOk()).andReturn());
    }
}
