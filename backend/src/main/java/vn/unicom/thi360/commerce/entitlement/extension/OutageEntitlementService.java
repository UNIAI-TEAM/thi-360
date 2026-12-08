package vn.unicom.thi360.commerce.entitlement.extension;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.commerce.classassignment.application.AssignmentStartWindowSource;
import vn.unicom.thi360.commerce.classassignment.application.AssignmentStartWindowSource.Window;
import vn.unicom.thi360.commerce.entitlement.application.EntitlementRowLocker;
import vn.unicom.thi360.support.workflow.spi.OutageEntitlementAdjustments;
import vn.unicom.thi360.commerce.spi.PlatformOutageSource;
import vn.unicom.thi360.shared.api.NotFoundException;

@Service
public class OutageEntitlementService implements OutageEntitlementAdjustments {
    private record Source(UUID id, String kind, UUID assignment, UUID classId, UUID exam, Instant granted, boolean revoked) {}
    private final JdbcTemplate db;
    private final EntitlementRowLocker locker;
    private final AssignmentStartWindowSource policies;
    private final OutageWindowHistory history;
    private final Optional<PlatformOutageSource> outages;
    private final Clock clock;

    public OutageEntitlementService(JdbcTemplate db, EntitlementRowLocker locker, AssignmentStartWindowSource policies,
            OutageWindowHistory history, Optional<PlatformOutageSource> outages, Clock clock) {
        this.db=db; this.locker=locker; this.policies=policies; this.history=history; this.outages=outages; this.clock=clock;
    }

    @Override
    @Transactional
    public Result adjust(UUID owner, UUID grant, UUID incident) {
        UUID ent = db.query("""
                SELECT e.id FROM commerce.entitlement e JOIN commerce.entitlement_grant g ON g.entitlement_id=e.id
                WHERE e.user_id=? AND g.id=?
                """,(r,n)->r.getObject(1,UUID.class),owner,grant).stream().findFirst()
                .orElseThrow(()->new NotFoundException("NOT_FOUND",null));
        // Reserve, revoke, compensate and this command all serialize on the same entitlement.
        locker.lockById(ent);
        Source source = db.query("""
                WITH RECURSIVE chain(id,kind,compensation_attempt_id) AS (
                    SELECT id,kind,compensation_attempt_id FROM commerce.entitlement_grant WHERE id=? AND entitlement_id=?
                    UNION
                    SELECT g.id,g.kind,g.compensation_attempt_id FROM chain c JOIN commerce.entitlement_usage u
                      ON c.kind='COMPENSATION' AND u.attempt_id=c.compensation_attempt_id AND u.state IN ('USED','RESERVED')
                    JOIN commerce.entitlement_grant g ON g.id=u.grant_id AND g.entitlement_id=?)
                SELECT g.id,g.kind,g.class_assignment_id,e.source_ref,e.exam_id,g.granted_at,g.revoked_at IS NOT NULL AS revoked
                FROM chain c JOIN commerce.entitlement_grant g ON g.id=c.id JOIN commerce.entitlement e ON e.id=g.entitlement_id
                WHERE c.kind<>'COMPENSATION' AND e.user_id=? FOR UPDATE OF g
                """,(r,n)->new Source(r.getObject(1,UUID.class),r.getString(2),r.getObject(3,UUID.class),
                        r.getObject(4,UUID.class),r.getObject(5,UUID.class),r.getObject(6,OffsetDateTime.class).toInstant(),
                        r.getBoolean(7)),grant,ent,ent,owner).stream().findFirst().orElse(null);
        if(source==null) return unchanged("INSUFFICIENT_EVIDENCE");
        var prior = db.query("""
                SELECT previous_exclusive,new_exclusive,scope_id,lost_at,restored_at FROM commerce.outage_window_adjustment
                WHERE incident_id=? AND source_grant_id=?
                """,(r,n)->new Result(Status.ALREADY_APPLIED,"PLATFORM_OUTAGE",
                        r.getObject(1,OffsetDateTime.class).toInstant(),r.getObject(2,OffsetDateTime.class).toInstant(),
                        source.id(),r.getObject(3,UUID.class),r.getObject(4,OffsetDateTime.class).toInstant(),
                        r.getObject(5,OffsetDateTime.class).toInstant()),
                incident,source.id()).stream().findFirst();
        if(prior.isPresent()) return prior.get();
        if(source.revoked()) return unchanged("REVOKED");
        if(source.kind().equals("PURCHASE")) return unchanged("UNBOUNDED");
        var window = policies.resolve(source.assignment(),source.classId(),source.exam());
        if(window instanceof Window.Unbounded) return unchanged("UNBOUNDED");
        if(!(window instanceof Window.Until until) || until.evidence()==null) return unchanged("INSUFFICIENT_EVIDENCE");
        var policy=until.evidence();
        var fact=outages.flatMap(s->s.find(incident,policy.scope())).orElse(null);
        if(fact==null || fact.evidenceId()==null || fact.lostAt()==null || !incident.equals(fact.incidentId()))
            return unchanged("INSUFFICIENT_EVIDENCE");
        Instant now = clock.instant();
        var current = (Window.Until)history.effective(source.id(),until,now);
        var atLoss = (Window.Until)history.effective(source.id(),until,fact.lostAt());
        int unused = db.queryForObject("""
                WITH RECURSIVE family(id) AS (
                    SELECT id FROM commerce.entitlement_grant WHERE id=?
                    UNION
                    SELECT g.id FROM family f JOIN commerce.entitlement_usage u ON u.grant_id=f.id AND u.state IN ('USED','RESERVED')
                    JOIN commerce.entitlement_grant g ON g.compensation_attempt_id=u.attempt_id AND g.entitlement_id=?
                       AND g.kind='COMPENSATION' AND g.revoked_at IS NULL)
                SELECT coalesce(sum(g.attempts-g.attempts_used-g.attempts_reserved-g.attempts_revoked),0)
                FROM family JOIN commerce.entitlement_grant g USING(id)
                """,Integer.class,source.id(),ent);
        var effectiveFrom = source.granted().isAfter(policy.effectiveFrom()) ? source.granted() : policy.effectiveFrom();
        var decision=OutageExtensionPolicy.assess(new OutageExtensionPolicy.Interruption(incident,fact.scope(),
                fact.lostAt(),fact.restoredAt(),fact.confirmedPlatformFault()),new OutageExtensionPolicy.Limited(
                source.id(),policy.revision(),policy.scope(),effectiveFrom,atLoss.exclusive(),current.exclusive(),false,unused),now);
        if(decision instanceof OutageExtensionPolicy.Unchanged skip)
            return new Result(Status.UNCHANGED,skip.reason().name(),current.exclusive(),current.exclusive(),
                    source.id(),policy.scope(),fact.lostAt(),fact.restoredAt());
        var a = (OutageExtensionPolicy.Adjustment)decision;
        db.update("""
                INSERT INTO commerce.outage_window_adjustment(incident_id,source_grant_id,scope_id,assignment_id,policy_revision,
                  policy_decision_id,outage_evidence_id,reason,lost_at,restored_at,original_exclusive,previous_exclusive,new_exclusive,applied_at)
                VALUES(?,?,?,?,?,?,?,'PLATFORM_OUTAGE',?,?,?,?,?,?)
                """,incident,source.id(),policy.scope(),source.assignment(),policy.revision(),policy.decisionId(),fact.evidenceId(),
                Timestamp.from(a.lostAt()),Timestamp.from(a.restoredAt()),Timestamp.from(until.exclusive()),
                Timestamp.from(a.previousExclusive()),Timestamp.from(a.newExclusive()),Timestamp.from(now));
        return new Result(Status.APPLIED,"PLATFORM_OUTAGE",a.previousExclusive(),a.newExclusive(),
                source.id(),policy.scope(),a.lostAt(),a.restoredAt());
    }

    private static Result unchanged(String reason) { return new Result(Status.UNCHANGED,reason,null,null,null,null,null,null); }
}
