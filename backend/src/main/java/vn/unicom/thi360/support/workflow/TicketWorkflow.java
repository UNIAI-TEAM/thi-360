package vn.unicom.thi360.support.workflow;

import static vn.unicom.thi360.support.workflow.WorkflowBindings.uuid;
import static vn.unicom.thi360.support.workflow.WorkflowCommands.*;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import vn.unicom.thi360.audit.spi.*;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.identity.spi.OperationsAccess.QueueAction;
import vn.unicom.thi360.identity.spi.QueueCommandGuard;
import vn.unicom.thi360.shared.api.*;
import vn.unicom.thi360.shared.ids.Ids;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.support.intake.SupportCodeGenerator;
import vn.unicom.thi360.support.intake.spi.SupportCaseChanges;
import vn.unicom.thi360.support.workflow.spi.SupportWorkflowSource.Action;

import java.sql.Timestamp;
import java.sql.Types;
import java.time.Clock;
import java.util.*;

@Service
@Transactional
class TicketWorkflow {
    private final JdbcClient db;
    private final SupportCaseChanges cases;
    private final SupportCodeGenerator codes;
    private final OperationsAccess access;
    private final AuditRecorder audit;
    private final QueueCommandGuard authority;
    private final Clock clock;
    private final RefundCorrespondence refundClocks;

    TicketWorkflow(
            JdbcClient db,
            SupportCaseChanges cases,
            SupportCodeGenerator codes,
            OperationsAccess access,
            AuditRecorder audit,
            Clock clock,
            QueueCommandGuard authority,
            RefundCorrespondence refundClocks) {
        this.db = db;
        this.cases = cases;
        this.codes = codes;
        this.access = access;
        this.audit = audit;
        this.clock = clock;
        this.authority = authority;
        this.refundClocks = refundClocks;
    }

    private record Row(Recipient assignee, UUID incident, String state) {}

    private record Transition(Action action, String event, UUID incident, String reason) {}

    Applied apply(UUID id, Command command) {
        var session = access.currentSession();
        var current = cases.lock(id);
        var groups = access.queues(session, QueueAction.MODIFY);
        if (session.realm() != Realm.MASTER && !groups.contains(current.queueId()))
            throw new NotFoundException(null);
        var actor = new Recipient(session.realm(), session.principalId());
        var destination =
                switch (command) {
                    case Assign c ->
                            assigned(
                                    current.queueId(),
                                    c.recipient() == null ? actor : c.recipient());
                    case Transfer c ->
                            c.recipient() == null
                                    ? new QueueCommandGuard.Unassigned(c.destinationQueueId())
                                    : assigned(c.destinationQueueId(), c.recipient());
                    default -> new QueueCommandGuard.SourceOnly();
                };
        authority.requireModify(current.queueId(), destination);
        if (current.version() != command.expectedVersion())
            throw new ConflictException("VERSION_CONFLICT");
        if (current.resolved()) throw new ConflictException("SUPPORT_TICKET_RESOLVED");
        Row row =
                db.sql(
                                "SELECT assignee_id,assignee_realm,incident_id,state FROM"
                                        + " support.ticket WHERE id=?")
                        .param(id)
                        .query(
                                (r, i) ->
                                        new Row(
                                                uuid(r, "assignee_id") == null
                                                        ? null
                                                        : new Recipient(
                                                                Realm.valueOf(
                                                                        r.getString(
                                                                                "assignee_realm")),
                                                                uuid(r, "assignee_id")),
                                                uuid(r, "incident_id"),
                                                r.getString("state")))
                        .single();
        UUID change = Ids.newId();
        var next =
                switch (command) {
                    case Assign c -> {
                        var target = c.recipient() == null ? actor : c.recipient();
                        if ((c.recipient() == null && row.assignee() != null)
                                || target.equals(row.assignee()))
                            throw new ConflictException("SUPPORT_ALREADY_ASSIGNED");
                        cases.startOrTransfer(id, current.version(), current.queueId());
                        assign(id, target);
                        yield new Transition(
                                Action.ASSIGN, "TICKET_ASSIGNED", row.incident(), null);
                    }
                    case RefundClockStamp c -> {
                        advance(id);
                        yield new Transition(
                                Action.REFUND_CLOCK, "TICKET_CLOCK_ATTESTED", row.incident(), null);
                    }
                    case Transfer c -> {
                        if (current.queueId().equals(c.destinationQueueId())) throw invalid();
                        cases.startOrTransfer(id, current.version(), c.destinationQueueId());
                        assign(id, c.recipient());
                        yield new Transition(
                                Action.TRANSFER,
                                "TICKET_TRANSFERRED",
                                row.incident(),
                                c.reason().strip());
                    }
                    case Close c -> {
                        if (!"IN_PROGRESS".equals(row.state()))
                            throw new ConflictException("SUPPORT_NOT_IN_PROGRESS");
                        cases.resolve(
                                id,
                                current.version(),
                                actor.id(),
                                change.toString(),
                                c.publicResponse());
                        yield new Transition(
                                Action.CLOSE,
                                "TICKET_RESOLVED",
                                row.incident(),
                                c.conclusion().strip());
                    }
                    case Link c -> {
                        if (c.action() == LinkAction.LINK) {
                            requireIncident(c.incidentId(), groups, session);
                            if (row.incident() != null)
                                throw new ConflictException("SUPPORT_ALREADY_LINKED");
                        } else if (!c.incidentId().equals(row.incident()))
                            throw new NotFoundException(null);
                        db.sql(
                                        "UPDATE support.ticket SET incident_id=?,version=version+1"
                                                + " WHERE id=?")
                                .param(
                                        1,
                                        c.action() == LinkAction.LINK ? c.incidentId() : null,
                                        Types.OTHER)
                                .param(2, id)
                                .update();
                        yield new Transition(
                                c.action() == LinkAction.LINK ? Action.LINK : Action.UNLINK,
                                "TICKET_LINKED",
                                c.incidentId(),
                                c.reason().strip());
                    }
                    case Investigation c -> {
                        advance(id);
                        yield new Transition(
                                Action.INVESTIGATE,
                                "TICKET_INVESTIGATED",
                                row.incident(),
                                c.basis().strip());
                    }
                    case ChannelReceipt c -> {
                        if (c.receivedAt().isAfter(clock.instant())) throw invalid();
                        advance(id);
                        yield new Transition(
                                Action.CHANNEL_RECEIPT,
                                "TICKET_CHANNEL_RECORDED",
                                row.incident(),
                                null);
                    }
                    case TechnicalResponse c -> {
                        if (c.respondedAt().isAfter(clock.instant())) throw invalid();
                        advance(id);
                        yield new Transition(
                                Action.TECHNICAL_RESPONSE,
                                "TICKET_TECHNICAL_RESPONSE",
                                row.incident(),
                                null);
                    }
                };
        var now = Timestamp.from(clock.instant());
        Long incidentRevision =
                next.incident() == null
                        ? null
                        : db.sql(
                                        "UPDATE support.incident SET revision=revision+1 WHERE id=?"
                                                + " RETURNING revision")
                                .param(next.incident())
                                .query(Long.class)
                                .single();
        UUID queue =
                db.sql(
                                """
INSERT INTO support.workflow_change(id,ticket_id,ticket_version,scope_version,action,
    occurred_at,actor_id,actor_realm,queue_id,assignee_id,assignee_realm,incident_id,reason,incident_revision)
SELECT ?,id,version,scope_version,?,?,?, ?,queue_id,assignee_id,assignee_realm,?,?,?
FROM support.ticket WHERE id=? RETURNING queue_id
""")
                        .params(change, next.action().name(), now, actor.id(), actor.realm().name())
                        .param(6, next.incident(), Types.OTHER)
                        .param(7, next.reason(), Types.VARCHAR)
                        .param(8, incidentRevision, Types.BIGINT)
                        .param(9, id)
                        .query(UUID.class)
                        .single();
        if (command instanceof ChannelReceipt c
                && db.sql(
                                        """
INSERT INTO support.channel_receipt(id,ticket_id,channel,source_reference,received_at,due_at,rule_version)
VALUES (?,?,?,?,?,?,'TECHNICAL_24_WEEKDAY_V1') ON CONFLICT (ticket_id,channel,source_reference) DO NOTHING
""")
                                .params(
                                        change,
                                        id,
                                        c.channel().name(),
                                        c.sourceReference().strip(),
                                        Timestamp.from(c.receivedAt()),
                                        Timestamp.from(
                                                SupportSlaCalendar.technicalDue(c.receivedAt())))
                                .update()
                        != 1) throw new ConflictException("SUPPORT_INTENT_CONFLICT");
        if (command instanceof TechnicalResponse c
                && db.sql(
                                        """
UPDATE support.channel_receipt SET response_change_id=?,response_reference=?,responded_at=?
WHERE id=? AND ticket_id=? AND responded_at IS NULL AND received_at<=?
""")
                                .params(
                                        change,
                                        c.sourceReference().strip(),
                                        Timestamp.from(c.respondedAt()),
                                        c.receiptId(),
                                        id,
                                        Timestamp.from(c.respondedAt()))
                                .update()
                        != 1) throw new ConflictException("SUPPORT_INTENT_CONFLICT");
        if (command instanceof RefundClockStamp c)
            refundClocks.record(id, change, c, now.toInstant());
        recordEvent(
                next.event(),
                "TICKET",
                id,
                change,
                Map.of("ticketId", id, "teamId", queue, "sourceResultId", change));
        return new Applied(change, current.version() + 1);
    }

    private static QueueCommandGuard.Assigned assigned(UUID queue, Recipient recipient) {
        return new QueueCommandGuard.Assigned(queue, recipient.realm(), recipient.id());
    }

    private void advance(UUID ticket) {
        db.sql("UPDATE support.ticket SET version=version+1 WHERE id=?").param(ticket).update();
    }

    private void assign(UUID id, Recipient recipient) {
        db.sql("UPDATE support.ticket SET assignee_id=?,assignee_realm=? WHERE id=?")
                .param(1, recipient == null ? null : recipient.id(), Types.OTHER)
                .param(2, recipient == null ? null : recipient.realm().name(), Types.VARCHAR)
                .param(3, id)
                .update();
    }

    UUID createIncident(NewIncident command) {
        var session = access.currentSession();
        if (session.realm() != Realm.MASTER
                && !access.queues(session, QueueAction.MODIFY).contains(command.queueId()))
            throw new NotFoundException(null);
        authority.requireModify(command.queueId(), new QueueCommandGuard.SourceOnly());
        var id = Ids.newId();
        var code = codes.nextIncidentCode();
        db.sql(
                        "INSERT INTO"
                            + " support.incident(id,code,queue_id,created_by,creator_realm,created_at,title)"
                            + " VALUES (?,?,?,?,?,?,?)")
                .params(
                        id,
                        code,
                        command.queueId(),
                        session.principalId(),
                        session.realm().name(),
                        Timestamp.from(clock.instant()),
                        command.title().strip())
                .update();
        recordEvent("INCIDENT_CREATED", "INCIDENT", id, id, Map.of());
        return id;
    }

    static final String VISIBLE_INCIDENT =
            """
((i.queue_id IN (:groups) AND i.created_by=:viewer AND i.creator_realm=:realm AND
 NOT EXISTS (SELECT 1 FROM support.ticket any_ticket WHERE any_ticket.incident_id=i.id))
 OR EXISTS (SELECT 1 FROM support.ticket t
 WHERE t.incident_id=i.id AND t.queue_id IN (:groups)))
""";

    private void requireIncident(
            UUID incident, Set<UUID> groups, OperationsAccess.Session session) {
        if (session.realm() == Realm.MASTER) {
            if (db.sql("SELECT i.id FROM support.incident i WHERE i.id=:id")
                    .param("id", incident)
                    .query(UUID.class)
                    .optional()
                    .isEmpty()) throw new NotFoundException(null);
            return;
        }
        if (db.sql("SELECT i.id FROM support.incident i WHERE i.id=:id AND " + VISIBLE_INCIDENT)
                .param("id", incident)
                .params(visibility(session, groups))
                .query(UUID.class)
                .optional()
                .isEmpty()) throw new NotFoundException(null);
    }

    static Map<String, Object> visibility(OperationsAccess.Session session, Set<UUID> groups) {
        return Map.of(
                "groups", groups, "viewer", session.principalId(), "realm", session.realm().name());
    }

    private void recordEvent(
            String event, String type, UUID id, UUID change, Map<String, Object> facts) {
        audit.record(
                AuditEvent.builder("support", event)
                        .target(type, id.toString(), null)
                        .transition(change)
                        .after(facts)
                        .build());
    }

    static ValidationException invalid() {
        return new ValidationException(List.of());
    }
}
