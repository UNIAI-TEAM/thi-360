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
            boolean issuance=b.filter().measure()==Measure.ISSUED_GRANTS;
            boolean usage=b.filter().measure()==Measure.USED_ATTEMPTS;
            if ((usage || issuance) && (domain!=Owner.MONEY || parent!=null)) return Optional.empty();
            if (!issuance && !usage && (decision==null || (b.filter().measure()!=Measure.SCORE_DISTRIBUTION
                    && b.filter().measure()!=Measure.KNOWLEDGE_RATE))) return Optional.empty();
            if (original!=null) return Optional.ofNullable(history.get(original.revision()));
            try {
                var rev=UUID.randomUUID().toString();
                var members=domain==Owner.EXAM ? List.of(decision) : List.<Member>of();
                var grants=domain==Owner.MONEY && (!usage || use!=null) ? current : List.<Grant>of();
                var uses=domain==Owner.MONEY && !issuance && use!=null ? List.of(use) : List.<Use>of();
                var manifest=new Manifest(1,domain,b,rev,parent,b.filter().from(),b.filter().until(),true,
                        domain==Owner.EXAM ? members.size() : usage ? uses.size() : grants.size(),members,grants,uses);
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

    @Test void realGrantReconcilesAtItsOwnDayAndRetainedM1CannotGainLateMembership() {
        var user=createStudent("report-grant");
        var owner=new Session(user,Realm.APP,"report-learning-fixture");
        issuer.owner=owner;issuer.current=List.of();issuer.decision=null;issuer.use=null;issuer.history.clear();
        when(access.currentSession()).thenReturn(owner);
        when(access.reportGroups(owner)).thenReturn(Set.of(MetricGroup.COMMERCE,MetricGroup.EXAM_LEARNING));
        when(access.scopeVersion(owner)).thenReturn(7L);
        var first=grant(user,"DS-HSA-PART-MATH-MINI",3,List.of());
        var actual=facts.grant(first.grantId()).orElseThrow();
        assertEquals(3,actual.allowedAttempts());
        var day=actual.grantedAt().atZone(ZoneId.of(ReportFilter.ZONE)).toLocalDate();
        mutableClock.setAt(day.plusDays(2).atStartOfDay(ZoneId.of(ReportFilter.ZONE)).toInstant());
        var f=new ReportFilter(MetricGroup.COMMERCE,day,day,ReportFilter.ZONE,null,null,null,null,null,null);
        var m1=reports.apply(f);
        assertEquals(ReportSnapshotReader.Availability.CONFIRMED_ZERO,m1.totals().get("issuedGrants").availability());
        // Late observation for the same historical period; the pinned empty cohort is unchanged.
        issuer.current=List.of(new LearningCohortAuthority.Grant(actual.grantId(),actual.examId(),actual.examVersion(),
                actual.origin(),actual.originId(),actual.grantedAt()));
        var m2=reports.apply(f);
        assertEquals(1L,m2.totals().get("issuedGrants").value().longValue());
        assertEquals(3L,m2.totals().get("allowedAttempts").value());
        assertEquals(0L,m2.totals().get("usedAttempts").value());
        assertEquals(0L,m1.totals().get("allowedAttempts").value());
        assertEquals(1L,java.util.stream.Stream.of("purchaseGrants","classGrants","compensationGrants")
                .mapToLong(k->m2.totals().get(k).value()).sum());
        assertEquals(m1,reports.summary(m1.snapshotId()));
        assertEquals(m2,reports.summary(m2.snapshotId()));
        assertFalse(m2.toString().contains(actual.grantId().toString()));
        var exam=new ReportFilter(MetricGroup.EXAM_LEARNING,day,day,ReportFilter.ZONE,null,null,null,null,null,null);
        assertEquals(ReportSnapshotReader.Availability.SOURCE_UNAVAILABLE,reports.apply(exam).totals().get("started").availability());
        issuer.history.clear();
        assertThrows(ReportSnapshotExpiredException.class,()->reports.summary(m1.snapshotId()));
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
