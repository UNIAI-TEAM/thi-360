package vn.unicom.thi360.reporting.metric;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.security.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.attempt.metricfeed.spi.AttemptLifecycleEvidence;
import vn.unicom.thi360.attempt.spi.OfficialGradeSource.Outcome;
import vn.unicom.thi360.commerce.metricfeed.spi.GrantUsageEvidence;
import vn.unicom.thi360.commerce.metricfeed.spi.GrantUsageEvidence.Origin;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.identity.spi.OperationsAccess.*;
import vn.unicom.thi360.reporting.metric.LearningCohortAuthority.*;
import vn.unicom.thi360.reporting.metric.LearningCohortSelector.*;
import vn.unicom.thi360.reporting.metric.MetricEventConsumer.Dataset;
import vn.unicom.thi360.shared.security.Realm;

class LearningCohortSelectorTest {
    final Instant t=Instant.parse("2026-12-01T00:00:00Z"), at=t.plusSeconds(24);
    final Session user=new Session(UUID.randomUUID(),Realm.APP,"original-session");
    final UUID grant=UUID.randomUUID(),attempt=UUID.randomUUID(),exam=UUID.randomUUID(),revision=UUID.randomUUID(),order=UUID.randomUUID();
    final Filter base=new Filter(Measure.STARTED,Dataset.OFFICIAL,t,t.plusSeconds(10),exam,null,"FULL",null,null);
    final ObjectMapper mapper=new ObjectMapper().findAndRegisterModules();
    final OperationsAccess access=mock(OperationsAccess.class); final GrantUsageEvidence money=mock(GrantUsageEvidence.class);
    final AttemptLifecycleEvidence lifecycle=mock(AttemptLifecycleEvidence.class); final OfficialGradeEvidence grades=mock(OfficialGradeEvidence.class);
    final Fixture docs=new Fixture();
    final LearningCohortSelector reader=new LearningCohortSelector(access,Optional.of(docs),lifecycle,money,grades,Clock.fixed(at,ZoneOffset.UTC),mapper);
    class Fixture implements LearningCohortAuthority {
        final Map<Owner,KeyPair> keys=new EnumMap<>(Owner.class);
        boolean oversize,completedUse,empty,partial,tamper,replace,unavailable,missingGrant,lateCoverage,duplicate,wrongParent;
        Fixture() { try {for(var o:Owner.values())keys.put(o,KeyPairGenerator.getInstance("Ed25519").generateKeyPair());}
            catch(GeneralSecurityException e){throw new AssertionError(e);} }
        public Optional<PublicKey> trustedKey(Owner o,String k){return Optional.of(keys.get(o).getPublic());}
        public Optional<Envelope> authorized(Binding b,Owner o,SourceRef original,SourceRef parent) {
            if(unavailable && original!=null)return Optional.empty();
            var measure=b.filter().measure();boolean grade=measure==Measure.SCORE_DISTRIBUTION||measure==Measure.KNOWLEDGE_RATE;
            var member=new Member(attempt,grant,t.plusSeconds(1),attempt,grade?Eligibility.ELIGIBLE_DECISION:measure==Measure.COMPLETED?Eligibility.VALID_SUBMISSION:Eligibility.OFFICIAL_ISSUED,grade?revision:null);
            var members=o==Owner.EXAM&&!empty?(oversize?Collections.nCopies(501,member):duplicate?List.of(member,member):List.of(member)):List.<Member>of();
            var grants=o==Owner.MONEY&&!empty&&!missingGrant?List.of(new Grant(grant,exam,1,Origin.PURCHASE,order,t)):List.<Grant>of();
            var uses=(grade||completedUse)&&o==Owner.MONEY&&!empty?List.of(new Use(attempt,attempt,grant,t,1)):List.<Use>of();
            var m=new Manifest(1,o,b,replace?"replacement":"original",wrongParent&&o==Owner.MONEY?null:parent,
                    lateCoverage?t.plusSeconds(1):t,b.filter().until(),!partial,o==Owner.EXAM?members.size():grants.size(),members,grants,uses);
            try {
                byte[] bytes=mapper.writeValueAsBytes(m);var sig=Signature.getInstance("Ed25519");
                sig.initSign(keys.get(o).getPrivate());sig.update(bytes);byte[] signed=sig.sign();if(tamper)signed[0]^=1;
                return Optional.of(new Envelope("dry-test-key",bytes,signed));
            } catch(Exception e){throw new AssertionError(e);}
        }
    }
    LearningCohortSelectorTest() {
        when(access.currentSession()).thenReturn(user);when(access.scopeVersion(user)).thenReturn(4L);
        when(access.reportGroups(user)).thenReturn(Set.of(MetricGroup.EXAM_LEARNING,MetricGroup.COMMERCE));
        when(money.grant(grant)).thenReturn(Optional.of(new GrantUsageEvidence.Grant(grant,UUID.randomUUID(),exam,1,Origin.PURCHASE,order,t,1)));
        when(money.usedByAttempt(attempt)).thenReturn(Optional.of(new GrantUsageEvidence.Used(attempt,grant,attempt,t,1)));
        when(lifecycle.observed(attempt,base.from(),base.until())).thenReturn(Optional.of(
                new AttemptLifecycleEvidence.Activity(attempt,grant,t.plusSeconds(1),null,null,false,false,false,false)));
    }
    Filter measure(Measure m){return new Filter(m,base.dataset(),base.from(),base.until(),exam,null,"FULL",null,null);}
    @Test void signedBoundedMembersAndOriginalGrantSurvivePrivateRoundTrip() throws Exception {
        var receipt=reader.pin(base).orElseThrow();
        var copy=mapper.readValue(mapper.writeValueAsBytes(receipt),Receipt.class);
        assertEquals(receipt,copy);assertEquals(1L,reader.read(base,copy).count());
        assertFalse(mapper.writeValueAsString(copy).contains(attempt.toString()));
        docs.replace=true;assertEquals(Reason.LOST_CUT,reader.read(base,copy).reason());
    }
    @Test void onlySignedCompleteEmptyCanReturnZero() {
        docs.empty=true;var receipt=reader.pin(base).orElseThrow();assertEquals(State.CONFIRMED_ZERO,reader.read(base,receipt).state());
        docs.partial=true;assertTrue(reader.pin(base).isEmpty());assertNull(reader.read(base,receipt).count());
        docs.partial=false;docs.lateCoverage=true;assertTrue(reader.pin(base).isEmpty());
        docs.lateCoverage=false;docs.tamper=true;assertTrue(reader.pin(base).isEmpty());
        var noSources=new LearningCohortSelector(access,Optional.empty(),lifecycle,money,grades,Clock.fixed(at,ZoneOffset.UTC),mapper);
        assertTrue(noSources.pin(base).isEmpty());assertEquals(Reason.SOURCE_UNAVAILABLE,noSources.read(base,receipt).reason());
    }
    @Test void ownerVersionGroupFilterAndLostCoverageAreRechecked() {
        var receipt=reader.pin(base).orElseThrow();
        var other=new Session(user.principalId(),Realm.APP,"other");
        when(access.currentSession()).thenReturn(other);assertEquals(Reason.DENIED,reader.read(base,receipt).reason());
        when(access.currentSession()).thenReturn(user);when(access.scopeVersion(user)).thenReturn(5L);
        assertEquals(Reason.DENIED,reader.read(base,receipt).reason());when(access.scopeVersion(user)).thenReturn(4L);
        var changed=new Filter(base.measure(),base.dataset(),base.from(),base.until(),exam,null,"SECTION",null,null);
        assertEquals(Reason.DENIED,reader.read(changed,receipt).reason());
        when(access.reportGroups(user)).thenReturn(Set.of(MetricGroup.COMMERCE));assertEquals(Reason.DENIED,reader.read(base,receipt).reason());
        when(access.reportGroups(user)).thenReturn(Set.of(MetricGroup.EXAM_LEARNING));docs.unavailable=true;
        assertEquals(Reason.LOST_CUT,reader.read(base,receipt).reason());
        verify(access,never()).authorizeExport(any(),any(),any());
    }
    @Test void duplicateMemberMissingGrantOrWrongParentWithholdsWholeResult() {
        docs.duplicate=true;assertTrue(reader.pin(base).isEmpty());docs.duplicate=false;
        docs.missingGrant=true;assertTrue(reader.pin(base).isEmpty());docs.missingGrant=false;
        docs.wrongParent=true;assertTrue(reader.pin(base).isEmpty());
    }
    @Test void commerceOwnsGrantCensusAndExamGroupAloneCannotReadIt() {
        var f=measure(Measure.ISSUED_GRANTS);var r=reader.pin(f).orElseThrow();assertNull(r.exam());
        assertEquals(1L,reader.read(f,r).count());
        when(access.reportGroups(user)).thenReturn(Set.of(MetricGroup.EXAM_LEARNING));assertEquals(Reason.DENIED,reader.read(f,r).reason());
    }
    @Test void frozenDecisionPreservesActualZeroAndNoRuleNeverYieldsRatio() {
        var scale=new OfficialGradeEvidence.Scale(exam,1,"A","FULL",null,null,Set.of(),"RAW",BigDecimal.TEN,BigDecimal.TEN);
        var question=new OfficialGradeEvidence.Question(1,Optional.of(Outcome.WRONG));
        var grade=new OfficialGradeEvidence.Grade(attempt,revision,1,t.plusSeconds(1),BigDecimal.ZERO,BigDecimal.ZERO,Optional.of(scale),Map.of(UUID.randomUUID(),question));
        when(grades.read(attempt,Optional.of(revision),at,Dataset.OFFICIAL)).thenReturn(Optional.of(grade));
        var f=measure(Measure.SCORE_DISTRIBUTION);var r=reader.pin(f).orElseThrow();assertEquals(List.of(new ScoreBucket(scale,BigDecimal.ZERO,1)),reader.read(f,r).distribution());
        var k=measure(Measure.KNOWLEDGE_RATE);var kr=reader.pin(k).orElseThrow();var reading=reader.read(k,kr);
        assertEquals(State.UNAVAILABLE,reading.state());assertEquals(Reason.NO_PUBLISHED_RULE,reading.reason());assertNull(reading.count());
        assertEquals(1,reading.observed().questions());assertEquals(1,reading.observed().attempts());
        when(grades.read(attempt,Optional.of(revision),at,Dataset.OFFICIAL)).thenReturn(Optional.empty());
        assertEquals(Reason.LOST_CUT,reader.read(k,kr).reason());assertNull(reader.read(k,kr).observed());
    }
    @Test void cutoffCannotClaimFutureCoverageAndOversizeCensusCannotBecomeAPrefix() {
        var future=new Filter(base.measure(),base.dataset(),base.from(),at.plusSeconds(1),exam,null,"FULL",null,null);
        assertTrue(reader.pin(future).isEmpty());
        docs.oversize=true;assertTrue(reader.pin(base).isEmpty());
    }
    @Test void validGrantAloneCannotReplaceMissingTerminalUseForACompletedAttempt() {
        var f=measure(Measure.COMPLETED);
        when(lifecycle.observed(attempt,f.from(),f.until())).thenReturn(Optional.of(
            new AttemptLifecycleEvidence.Activity(attempt,grant,t,t.plusSeconds(1),"TIME_UP",true,false,false,false)));
        assertTrue(reader.pin(f).isEmpty());
        docs.completedUse=true;
        var saved=reader.pin(f).orElseThrow();assertEquals(1L,reader.read(f,saved).count());
        when(money.usedByAttempt(attempt)).thenReturn(Optional.empty());
        assertEquals(Reason.LOST_CUT,reader.read(f,saved).reason());assertNull(reader.read(f,saved).count());
    }
}
