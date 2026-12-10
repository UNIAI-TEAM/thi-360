// REPORT-owned integration case; package grants access to the released-exam fixture.
package vn.unicom.thi360.attempt;

import java.security.*;
import java.time.*;
import java.math.BigDecimal;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.MediaType;
import vn.unicom.thi360.identity.spi.Permissions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import vn.unicom.thi360.attempt.api.*;
import vn.unicom.thi360.attempt.domain.AnswerValue;
import vn.unicom.thi360.attempt.spi.OfficialGradeSource;
import vn.unicom.thi360.questionbank.spi.QuestionType;
import vn.unicom.thi360.shared.outbox.OutboxRelay;
import java.util.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.*;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.identity.spi.OperationsAccess.*;
import vn.unicom.thi360.commerce.metricfeed.spi.GrantUsageEvidence;
import vn.unicom.thi360.reporting.metric.LearningCohortAuthority;
import vn.unicom.thi360.reporting.metric.LearningCohortSelector.*;
import vn.unicom.thi360.reporting.query.*;
import vn.unicom.thi360.shared.security.Realm;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@Import(ReportLearningReconciliationIT.Config.class)
class ReportLearningReconciliationIT extends AbstractAttemptDsIT {
    @TestConfiguration static class Config {
        @Bean @Primary OperationsAccess learningTestAccess() { return mock(OperationsAccess.class); }
        @Bean Issuer fixtureIssuer(ObjectMapper json) throws GeneralSecurityException { return new Issuer(json); }
    }
    // Sign only the synthetic user's fixed audience. The real METRIC reader corroborates every grant
    // via the real MONEY producer; this fixture is not evidence of a production cohort authority.
    static final class Issuer implements LearningCohortAuthority {
        final ObjectMapper json;
        final Map<Owner,KeyPair> keys;
        Session owner;
        List<Grant> current=List.of();
        Member decision; Use use;
        final Map<String,Envelope> history=new HashMap<>();
        Issuer(ObjectMapper json) throws GeneralSecurityException {
            this.json=json; var generator=KeyPairGenerator.getInstance("Ed25519");
            keys=Map.of(Owner.EXAM,generator.generateKeyPair(),Owner.MONEY,generator.generateKeyPair());
        }
        @Override public Optional<PublicKey> trustedKey(Owner domain,String id) {
            return "fixture".equals(id)?Optional.of(keys.get(domain).getPublic()):Optional.empty();
        }
        @Override public Optional<Envelope> authorized(Binding b,Owner domain,SourceRef original,SourceRef parent) {
            if (!b.owner().equals(owner)) return Optional.empty();
            if (decision==null || (b.filter().measure()!=Measure.SCORE_DISTRIBUTION
                    && b.filter().measure()!=Measure.KNOWLEDGE_RATE)) return Optional.empty();
            if (original!=null) return Optional.ofNullable(history.get(original.revision()));
            try {
                var rev=UUID.randomUUID().toString();
                var members=domain==Owner.EXAM ? List.of(decision) : List.<Member>of();
                var grants=domain==Owner.MONEY ? current : List.<Grant>of();
                var uses=domain==Owner.MONEY && use!=null ? List.of(use) : List.<Use>of();
                var manifest=new Manifest(1,domain,b,rev,parent,b.filter().from(),b.filter().until(),true,
                        domain==Owner.EXAM ? members.size() : grants.size(),members,grants,uses);
                var msg=json.writeValueAsBytes(manifest);
                var sig=Signature.getInstance("Ed25519"); sig.initSign(keys.get(domain).getPrivate());sig.update(msg);
                var envelope=new Envelope("fixture",msg,sig.sign());
                history.put(rev,envelope);
                return Optional.of(envelope);
            } catch(Exception e) {throw new IllegalStateException(e);}
        }
    }
    @Autowired AppliedReports reports;
    @Autowired Issuer issuer;
    @Autowired GrantUsageEvidence facts;
    @Autowired OperationsAccess access;
    @Autowired vn.unicom.thi360.commerce.spi.EntitlementPort entitlements;

    @Test void commerceGrantsAggregateDirectlyAcrossOriginsUsageStatesOngoingPeriodExamFilterAndSavedSnapshots() throws Exception {
        var zone = ZoneId.of(ReportFilter.ZONE);
        var user = createStudent("report-grant");
        var owner = new Session(user, Realm.APP, "report-learning-fixture");
        issuer.owner = owner; issuer.current = List.of(); issuer.decision = null; issuer.use = null; issuer.history.clear();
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
                """, classGrantId, classEntitlement, examB, assignmentId, java.sql.Timestamp.from(midMonth.plusSeconds(180)));

        var futureAssignmentId = UUID.randomUUID();
        var futureGrantId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO commerce.class_exam_assignment(id,class_id,exam_id,exam_version_no,exam_code,exam_name,attempts_granted,assigned_by)
                VALUES(?,?,?,1,'CLS-FUT','Future fixture',5,?)
                """, futureAssignmentId, classId, examB, UUID.randomUUID());
        jdbc.update("""
                INSERT INTO commerce.entitlement_grant(id,entitlement_id,exam_id,exam_version_no,kind,class_assignment_id,attempts,granted_at,granted_by)
                VALUES(?,?,?,1,'CLASS',?,5,?,'SYSTEM')
                """, futureGrantId, classEntitlement, examB, futureAssignmentId, java.sql.Timestamp.from(midMonth.plusSeconds(3600)));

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
                vn.unicom.thi360.reporting.ledger.LedgerProjection.Channel.WEB, null, null, null, null, null);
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

        // 5. EXAM_LEARNING path remains intact (still unavailable without cohort decision).
        var examLearning = new ReportFilter(MetricGroup.EXAM_LEARNING, periodStart, periodStart, ReportFilter.ZONE,
                null, null, null, null, null, null);
        assertEquals(ReportSnapshotReader.Availability.SOURCE_UNAVAILABLE,
                reports.apply(examLearning).totals().get("started").availability());

        // 6. Scope enforcement: EXAM_LEARNING-only cannot apply or reopen COMMERCE snapshot.
        when(access.reportGroups(owner)).thenReturn(Set.of(MetricGroup.EXAM_LEARNING));
        assertThrows(vn.unicom.thi360.shared.api.ForbiddenException.class, () -> reports.apply(ongoingFilter));
        assertThrows(vn.unicom.thi360.shared.api.ForbiddenException.class, () -> reports.summary(m1.snapshotId()));
    }

    @Autowired OfficialGradeSource gradeSource;
    @Autowired OutboxRelay relay;

    @Test void originalOfficialZeroAndObservedSampleSurviveLaterRegradeWithoutPublishingD10() throws Exception {
        var learner=createStudent("report-score");var first=createManager("report-first");var second=createManager("report-second");
        var owner=new Session(first,Realm.APP,"report-score-fixture");
        issuer.owner=owner;issuer.history.clear();
        when(access.currentSession()).thenReturn(owner);when(access.scopeVersion(owner)).thenReturn(8L);
        when(access.reportGroups(owner)).thenReturn(Set.of(MetricGroup.EXAM_LEARNING));
        var grant=grant(learner,"DS-BCA-FULL-MINI",2,List.of());
        UUID id=startAndAwaitOpen(learner,UUID.randomUUID().toString(),grant.entitlementId(),null).getId();
        var session=claimSession(learner,id);var parts=attemptPartRepository.findByAttemptIdOrderByOrdAsc(id);
        var essay=attemptItemRepository.findByAttemptIdOrderByPartIdAscOrdAsc(id).stream().filter(i->i.getQuestionType()==QuestionType.ESSAY).findFirst().orElseThrow();
        var response=new FinalAnswerChange(essay.getId(),1L,new AnswerValue.Essay("<p>REPORT fixture</p>",null));
        for (var part:parts) {
            if (part.equals(parts.getLast())) {
                confirmChoiceAndAwaitOpen(learner, id, part.getId(), session, "CA2");
            }
            var changes=part.getId().equals(essay.getPartId())? List.of(response):List.<FinalAnswerChange>of();
            var sent=part.equals(parts.getLast())?performSubmit(learner,id,UUID.randomUUID().toString(),session,new SubmitAttemptRequest(changes)):
                    performFinishPart(learner,id,part.getId(),session,new FinishPartRequest(changes));
            assertEquals(200,sent.getResponse().getStatus());
        }
        while(relay.relayBatch(500)>0) { /* deliver committed fixture events */ }
        command(first,essay.getId(),"claim",null);
        command(first,essay.getId(),"finalize",new FinalizeEssayRequest(null,null,BigDecimal.ZERO,"First"));
        var g=facts.grant(grant.grantId()).orElseThrow();var u=facts.usedByAttempt(id).orElseThrow();
        issuer.current=List.of(new LearningCohortAuthority.Grant(g.grantId(),g.examId(),g.examVersion(),g.origin(),g.originId(),g.grantedAt()));
        issuer.use=new LearningCohortAuthority.Use(id,u.usageId(),u.grantId(),u.usedAt(),u.version());
        var m1=applyClosedDecisionPeriod(id,g.grantId());
        when(access.reportGroups(owner)).thenReturn(Set.of(MetricGroup.EXAM_LEARNING,MetricGroup.COMMERCE));
        var usageDay=u.usedAt().atZone(ZoneId.of(ReportFilter.ZONE)).toLocalDate();
        var money=reports.apply(new ReportFilter(MetricGroup.COMMERCE,usageDay,usageDay,ReportFilter.ZONE,
                null,null,null,null,null,null));
        assertEquals(1L,money.totals().get("usedAttempts").value());
        assertEquals(money,reports.summary(money.snapshotId()));
        var score=m1.totals().get("scoreDistribution");
        assertEquals(1,score.distribution().size());assertEquals(0,score.distribution().getFirst().buckets().getFirst().display().signum());
        assertEquals(1,score.distribution().getFirst().buckets().getFirst().attempts());
        var knowledge=m1.totals().get("knowledgeRate");
        assertEquals(ReportSnapshotReader.Availability.SOURCE_UNAVAILABLE,knowledge.availability());
        assertNull(knowledge.value());assertEquals("NO_PUBLISHED_RULE",knowledge.reason());
        assertTrue(knowledge.observed().questions()>0);assertEquals(1,knowledge.observed().attempts());
        command(second,essay.getId(),"reopen",new ReopenEssayRequest("Fixture second decision"));
        mutableClock.advance(Duration.ofMinutes(1));
        var finalGrade=command(second,essay.getId(),"finalize",new FinalizeEssayRequest(null,null,new BigDecimal("12.00"),"Second"));
        var m2=applyClosedDecisionPeriod(id,g.grantId());
        assertEquals(0,new BigDecimal(finalGrade.required("displayScore").asText()).compareTo(
                m2.totals().get("scoreDistribution").distribution().getFirst().buckets().getFirst().display()));
        assertEquals(m1,reports.summary(m1.snapshotId()));
        assertFalse(objectMapper.writeValueAsString(m1).contains(id.toString()));
    }

    private ReportSnapshotReader.Summary applyClosedDecisionPeriod(UUID attempt,UUID grant) {
        var revision=OfficialGradeAt.at(jdbc,gradeSource,attempt,mutableClock.instant()).orElseThrow();
        issuer.decision=new LearningCohortAuthority.Member(attempt,grant,revision.effectiveAt(),revision.id(),
                LearningCohortAuthority.Eligibility.ELIGIBLE_DECISION,revision.id());
        var day=revision.effectiveAt().atZone(ZoneId.of(ReportFilter.ZONE)).toLocalDate();
        mutableClock.setAt(day.plusDays(1).atStartOfDay(ZoneId.of(ReportFilter.ZONE)).toInstant());
        return reports.apply(new ReportFilter(MetricGroup.EXAM_LEARNING,day,day,ReportFilter.ZONE,null,null,null,null,null,null));
    }
    private JsonNode command(UUID grader, UUID item, String action, Object body) throws Exception {
        var req = post("/api/v1/admin/grading/items/{id}/{action}",item,action)
                .with(asUser(grader,"grader",Permissions.GRADING_MODIFY));
        if (body != null) req.contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsBytes(body));
        return json(mockMvc.perform(req).andExpect(status().isOk()).andReturn());
    }
}
