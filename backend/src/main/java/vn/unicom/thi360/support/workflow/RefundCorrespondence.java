package vn.unicom.thi360.support.workflow;

import static vn.unicom.thi360.support.workflow.TicketWorkflow.invalid;
import static vn.unicom.thi360.support.workflow.WorkflowBindings.*;
import static vn.unicom.thi360.support.workflow.WorkflowCommands.*;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.shared.api.*;
import vn.unicom.thi360.support.realtime.SupportSignals;
import vn.unicom.thi360.support.workflow.spi.BusinessDeadlines;
import vn.unicom.thi360.support.workflow.spi.BusinessDeadlines.*;

import java.sql.*;
import java.time.*;
import java.util.*;

@Service
class RefundCorrespondence {
    private final JdbcClient db;
    private final ObjectMapper json;
    private final BusinessDeadlines deadlines;
    private final OperationsAccess access;
    private final Clock clock;
    private final SupportSignals signals;

    RefundCorrespondence(
            JdbcClient db,
            ObjectMapper json,
            BusinessDeadlines deadlines,
            OperationsAccess access,
            Clock clock,
            SupportSignals signals) {
        this.db = db;
        this.json = json;
        this.deadlines = deadlines;
        this.access = access;
        this.clock = clock;
        this.signals = signals;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void record(UUID ticket, UUID change, RefundClockStamp c, Instant now) {
        boolean email = c.kind() == RefundClockKind.EMAIL;
        boolean followup =
                c.kind() == RefundClockKind.HUMAN_RESPONSE
                        || c.kind() == RefundClockKind.SUPPLEMENT_REQUEST;
        if (c.effectiveAt().isAfter(now)
                || email != (c.emailFields() != null)
                || followup != (c.relatedEmail() != null)) throw invalid();
        if (followup) {
            var source =
                    db.sql(
                                    """
SELECT email_fields FROM support.refund_clock_evidence WHERE ticket_id=? AND change_id=? AND kind='EMAIL'
AND effective_at<=?
""")
                            .params(ticket, c.relatedEmail(), Timestamp.from(c.effectiveAt()))
                            .query(Integer.class)
                            .optional();
            if (source.isEmpty()
                    || (source.get() == 7) != (c.kind() == RefundClockKind.HUMAN_RESPONSE))
                throw invalid();
        }
        Integer fields =
                email
                        ? c.emailFields().stream()
                                .mapToInt(
                                        f ->
                                                switch (f) {
                                                    case ORDER_CODE -> 1;
                                                    case LOGIN_NAME -> 2;
                                                    case DESCRIPTION -> 4;
                                                })
                                .sum()
                        : null;
        Result result =
                Objects.equals(fields, 7)
                        ? deadlines.calculate(
                                Rule.VALID_EMAIL_3D_V1,
                                new Milestone(c.evidenceId(), c.effectiveAt()))
                        : null;
        var known = result instanceof Known k ? k : null;
        int created =
                db.sql(
                                """
INSERT INTO support.refund_clock_evidence(change_id,ticket_id,evidence_id,kind,effective_at,
    email_fields,related_email,due_at,rule_version,calendar_refs,missing_year)
VALUES(?,?,?,?,?,?,?,?,?,?::jsonb,?) ON CONFLICT DO NOTHING
""")
                        .params(
                                change,
                                ticket,
                                c.evidenceId(),
                                c.kind().name(),
                                Timestamp.from(c.effectiveAt()))
                        .param(6, fields, Types.SMALLINT)
                        .param(7, c.relatedEmail(), Types.OTHER)
                        .param(
                                8,
                                known == null ? null : known.dueAt().atOffset(ZoneOffset.UTC),
                                Types.TIMESTAMP_WITH_TIMEZONE)
                        .param(
                                9,
                                result == null ? null : Rule.VALID_EMAIL_3D_V1.name(),
                                Types.VARCHAR)
                        .param(10, known == null ? null : encode(known.calendars()), Types.VARCHAR)
                        .param(
                                11,
                                result instanceof MissingYear miss ? miss.year() : null,
                                Types.INTEGER)
                        .update();
        if (created != 1) throw new ConflictException("SUPPORT_INTENT_CONFLICT");
        signals.deskTickets();
    }

    enum Window {
        UNKNOWN,
        WITHIN_WINDOW,
        OUTSIDE_WINDOW
    }

    enum Response {
        UNKNOWN,
        PENDING,
        DUE_UNANSWERED,
        ON_TIME,
        LATE
    }

    record Evidence(UUID changeId, UUID evidenceId, Instant effectiveAt, Instant recordedAt) {}

    @io.swagger.v3.oas.annotations.media.Schema(name = "RefundCorrespondenceSummary")
    record Summary(
            Evidence incident,
            Evidence firstEmail,
            Evidence firstSupplementRequest,
            Evidence validEmail,
            Instant submissionClosesExclusive,
            Window window,
            Evidence humanResponse,
            Response response,
            Instant responseDueAt,
            String ruleVersion,
            Map<Integer, CalendarRef> calendars,
            Integer missingCalendarYear) {}

    private record Row(
            Evidence evidence,
            Instant due,
            String rule,
            Map<Integer, CalendarRef> calendars,
            Integer missingYear) {}

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Summary read(UUID ticket) {
        var groups = access.queues(access.currentSession(), OperationsAccess.QueueAction.MODIFY);
        if (groups.isEmpty()
                || db.sql("SELECT id FROM support.ticket WHERE id=:id AND queue_id IN (:groups)")
                        .param("id", ticket)
                        .param("groups", groups)
                        .query(UUID.class)
                        .optional()
                        .isEmpty()) throw new NotFoundException(null);
        Row incident = first(ticket, RefundClockKind.INCIDENT, false, null),
                email = first(ticket, RefundClockKind.EMAIL, false, null),
                supplement = first(ticket, RefundClockKind.SUPPLEMENT_REQUEST, false, null),
                valid = first(ticket, RefundClockKind.EMAIL, true, null);
        Row reply =
                valid == null
                        ? null
                        : first(
                                ticket,
                                RefundClockKind.HUMAN_RESPONSE,
                                false,
                                valid.evidence().changeId());
        Instant cutoff =
                incident == null
                        ? null
                        : incident.evidence()
                                .effectiveAt()
                                .atZone(SupportSlaCalendar.ZONE)
                                .toLocalDate()
                                .plusDays(8)
                                .atStartOfDay(SupportSlaCalendar.ZONE)
                                .toInstant();
        Window window = Window.UNKNOWN;
        if (valid != null
                && cutoff != null
                && !valid.evidence().effectiveAt().isBefore(incident.evidence().effectiveAt()))
            window =
                    valid.evidence().effectiveAt().isBefore(cutoff)
                            ? Window.WITHIN_WINDOW
                            : Window.OUTSIDE_WINDOW;
        var due = valid == null ? null : valid.due();
        Response response = Response.UNKNOWN;
        if (due != null) {
            if (reply == null)
                response =
                        clock.instant().isBefore(due) ? Response.PENDING : Response.DUE_UNANSWERED;
            else
                response =
                        reply.evidence().effectiveAt().isAfter(due)
                                ? Response.LATE
                                : Response.ON_TIME;
        }
        return new Summary(
                evidence(incident),
                evidence(email),
                evidence(supplement),
                evidence(valid),
                cutoff,
                window,
                evidence(reply),
                response,
                due,
                valid == null ? null : valid.rule(),
                valid == null ? Map.of() : valid.calendars(),
                valid == null ? null : valid.missingYear());
    }

    private static Evidence evidence(Row r) {
        return r == null ? null : r.evidence();
    }

    private Row first(UUID ticket, RefundClockKind kind, boolean complete, UUID related) {
        String sql =
                """
SELECT e.*,w.occurred_at AS recorded_at FROM support.refund_clock_evidence e
JOIN support.workflow_change w ON w.id=e.change_id WHERE e.ticket_id=:ticket AND e.kind=:kind
"""
                        + (complete ? " AND e.email_fields=7" : "")
                        + (related != null ? " AND e.related_email=:related" : "")
                        + " ORDER BY e.effective_at,w.ticket_version LIMIT 1";
        var q = db.sql(sql).param("ticket", ticket).param("kind", kind.name());
        if (related != null) q = q.param("related", related);
        return q.query(
                        (r, i) ->
                                new Row(
                                        new Evidence(
                                                uuid(r, "change_id"),
                                                uuid(r, "evidence_id"),
                                                time(r, "effective_at"),
                                                time(r, "recorded_at")),
                                        time(r, "due_at"),
                                        r.getString("rule_version"),
                                        decode(r.getString("calendar_refs")),
                                        r.getObject("missing_year", Integer.class)))
                .optional()
                .orElse(null);
    }

    private String encode(Map<Integer, CalendarRef> refs) {
        try {
            return json.writeValueAsString(refs);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private Map<Integer, CalendarRef> decode(String data) {
        if (data == null) return Map.of();
        try {
            return json.readValue(data, new TypeReference<>() {});
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
