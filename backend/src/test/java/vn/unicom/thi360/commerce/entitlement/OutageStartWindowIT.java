package vn.unicom.thi360.commerce.entitlement;

import static java.time.Duration.ofHours;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import vn.unicom.thi360.attempt.ClassWindowHttpFixture;
import vn.unicom.thi360.commerce.classassignment.application.AssignmentStartWindowSource;
import vn.unicom.thi360.commerce.classassignment.application.AssignmentStartWindowSource.PolicyEvidence;
import vn.unicom.thi360.commerce.classassignment.application.AssignmentStartWindowSource.Window;
import vn.unicom.thi360.commerce.spi.EntitlementPort;
import vn.unicom.thi360.support.workflow.spi.OutageEntitlementAdjustments;
import vn.unicom.thi360.support.workflow.spi.OutageEntitlementAdjustments.Status;
import vn.unicom.thi360.support.workflow.spi.OutageEntitlementGrantReader;
import vn.unicom.thi360.support.workflow.spi.OutageEntitlementGrantReader.DeadlineKind;
import vn.unicom.thi360.commerce.spi.PlatformOutageSource;

/** Only the limited assignment policy and platform outage are simulated. Cards, holds, attempts and adjustments are real. */
class OutageStartWindowIT extends ClassWindowHttpFixture {
    @MockitoSpyBean AssignmentStartWindowSource policies;
    @MockitoBean PlatformOutageSource outages;
    @Autowired OutageEntitlementAdjustments service;
    @Autowired OutageEntitlementGrantReader grantReader;
    @Autowired EntitlementPort port;
    final List<UUID> incidents = new ArrayList<>();

    record Case(UUID owner, Assignment a, UUID event, Instant lost, Instant restored, Instant deadline) {}
    Case fixture(int minutes) throws Exception {
        var owner = createStudent("outage-window");
        var a = assign(owner, 1);
        var active = jdbc.queryForObject("SELECT granted_at FROM commerce.entitlement_grant WHERE id=?",
                OffsetDateTime.class,a.grant()).toInstant();
        var lost = active.plusSeconds(3);
        var restored = lost.plusSeconds(minutes * 60L);
        var deadline = lost.plus(ofHours(48)).plusSeconds(120);
        var evidence = new PolicyEvidence(a.classId(), 3, UUID.randomUUID(), active);
        doReturn(new Window.Until(deadline,evidence)).when(policies).resolve(a.id(),a.classId(),a.exam());
        UUID event=UUID.randomUUID(); incidents.add(event);
        when(outages.find(event,a.classId())).thenReturn(Optional.of(new PlatformOutageSource.Restoration(
                event,a.classId(),UUID.randomUUID(),lost,restored,true)));
        mutableClock.setAt(restored);
        return new Case(owner,a,event,lost,restored,deadline);
    }

    @AfterEach void discardTestAdjustments() {
        for (var event : incidents) jdbc.update("DELETE FROM commerce.outage_window_adjustment WHERE incident_id=?", event);
    }

    @ParameterizedTest
    @ValueSource(longs = {-1, 0, 1})
    void belowThresholdUsesTheOriginalDeadline(long secondsFromDeadline) throws Exception {
        var c=fixture(48*60-1);
        var old=prepare(c.owner(),c.a().entitlement());
        assertThat(service.adjust(c.owner(),c.a().grant(),c.event()).reason()).isEqualTo("BELOW_THRESHOLD");
        mutableClock.setAt(c.deadline().plusSeconds(secondsFromDeadline));
        boolean open = secondsFromDeadline < 0;
        assertThat(card(c.owner(),c.a().entitlement()).required("attemptsLeft").asInt()).isEqualTo(open ? 1 : 0);
        assertThat(prepare(c.owner(),c.a().entitlement()).required("attemptsLeft").asInt()).isEqualTo(open ? 1 : 0);
        assertThat(start(c.owner(),c.a().entitlement(),old).getResponse().getStatus()).isEqualTo(open ? 202 : 409);
        assertThat(dbCount(c.owner())).isEqualTo(open ? 1 : 0);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM commerce.entitlement_usage WHERE grant_id=?",
                Integer.class,c.a().grant())).isEqualTo(open ? 1 : 0);
    }

    @ParameterizedTest
    @ValueSource(longs = {-1, 0, 1, 172799, 172800, 172801})
    void exactly48hChangesCardAndPreparationAndCanOnlyBeSpentInsideTheExtendedWindow(long offset) throws Exception {
            var c=fixture(48*60);
            UUID user=c.owner(), ent=c.a().entitlement(), grant=c.a().grant();
            mutableClock.setAt(c.deadline().minusSeconds(2));
            var old=prepare(user,ent);
            var applied=service.adjust(user,grant,c.event());
            assertThat(applied.status()).isEqualTo(Status.APPLIED);
            Instant end=c.deadline().plus(ofHours(48));
            assertThat(applied.effectiveDeadline()).isEqualTo(end);
            assertThat(service.adjust(user,grant,c.event()).status()).isEqualTo(Status.ALREADY_APPLIED);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM commerce.outage_window_adjustment WHERE incident_id=?",
                    Integer.class,c.event())).isOne();
            var stale=start(user,ent,old);
            assertThat(stale.getResponse().getStatus()).isEqualTo(409);
            assertThat(json(stale).required("code").asText()).isEqualTo("PREPARATION_STALE");
            mutableClock.setAt(c.deadline().plusSeconds(offset));
            int remaining=offset < ofHours(48).toSeconds() ? 1 : 0;
            assertThat(card(user,ent).required("attemptsLeft").asInt()).isEqualTo(remaining);
            var next=prepare(user,ent);
            assertThat(next.required("attemptsLeft").asInt()).isEqualTo(remaining);
            assertThat(dbCount(user)).isZero();
            assertThat(countEntitlementUsageForGrant(grant,"RESERVED")).isZero();
            if(remaining==0) {
                assertThat(start(user,ent,old).getResponse().getStatus()).isEqualTo(409);
                assertThat(dbCount(user)).isZero();
            } else {
                var command=start(user,ent,next);
                assertThat(command.getResponse().getStatus()).isEqualTo(202);
                assertThat(jdbc.queryForObject("SELECT grant_id FROM attempt.attempt WHERE id=?",UUID.class,
                        UUID.fromString(json(command).required("attemptId").asText()))).isEqualTo(grant);
            }
            assertThat(jdbc.queryForObject("SELECT count(*) FROM commerce.entitlement_usage WHERE grant_id=?",
                    Integer.class,grant)).isEqualTo(remaining);
    }

    @Test void compensatingAnExhaustedClassGrantDoesNotDoubleItsExtension() throws Exception {
        var c=fixture(48*60);
        var a=c.a();
        var used=UUID.randomUUID();
        port.reserve(c.owner(),a.entitlement(),used); port.confirmUse(used);
        var compensation=port.compensate(used,UUID.randomUUID(),"confirmed generation failure");
        assertThat(service.adjust(c.owner(),compensation.grantId(),c.event()).status()).isEqualTo(Status.APPLIED);
        assertThat(service.adjust(c.owner(),a.grant(),c.event()).status()).isEqualTo(Status.ALREADY_APPLIED);
        mutableClock.setAt(c.deadline());
        var proof=prepare(c.owner(),a.entitlement());
        var opened=start(c.owner(),a.entitlement(),proof);
        assertThat(opened.getResponse().getStatus()).isEqualTo(202);
        assertThat(jdbc.queryForObject("SELECT grant_id FROM attempt.attempt WHERE id=?",UUID.class,
                UUID.fromString(json(opened).required("attemptId").asText()))).isEqualTo(compensation.grantId());
    }

    @Test void grantReaderListsEffectiveDeadlinesSuggestsSourceAttemptAndReflectsAppliedExtension() throws Exception {
        var c = fixture(48 * 60);
        var a = c.a();
        var usedAttempt = UUID.randomUUID();
        port.reserve(c.owner(), a.entitlement(), usedAttempt);
        port.release(usedAttempt);

        var before = grantReader.listForTicket(c.owner(), c.event(), "ATTEMPT", usedAttempt);
        assertThat(before.window()).isNotNull();
        assertThat(before.window().lostAt()).isEqualTo(c.lost());
        assertThat(before.window().restoredAt()).isEqualTo(c.restored());
        assertThat(before.grants()).hasSize(1);
        var option = before.grants().getFirst();
        assertThat(option.grantId()).isEqualTo(a.grant());
        assertThat(option.examCode()).isNotBlank();
        assertThat(option.examName()).isNotBlank();
        assertThat(option.deadlineKind()).isEqualTo(DeadlineKind.LIMITED);
        assertThat(option.currentDeadline()).isEqualTo(c.deadline());
        assertThat(option.suggested()).isTrue();
        assertThat(option.alreadyApplied()).isFalse();

        assertThat(service.adjust(c.owner(), a.grant(), c.event()).status()).isEqualTo(Status.APPLIED);

        var after = grantReader.listForTicket(c.owner(), c.event(), "ATTEMPT", usedAttempt);
        var updated = after.grants().getFirst();
        assertThat(updated.alreadyApplied()).isTrue();
        assertThat(updated.currentDeadline()).isEqualTo(c.deadline().plus(ofHours(48)));
    }
}
