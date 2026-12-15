package vn.unicom.thi360.support.workflow;

import static vn.unicom.thi360.support.workflow.WorkflowBindings.time;
import static vn.unicom.thi360.support.workflow.WorkflowBindings.uuid;
import static vn.unicom.thi360.support.workflow.WorkflowCommands.*;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.swagger.v3.oas.annotations.media.Schema;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Clock;
import java.time.Instant;
import java.util.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.audit.spi.AuditEvent;
import vn.unicom.thi360.audit.spi.AuditRecorder;
import vn.unicom.thi360.classroom.spi.ClassroomInfo;
import vn.unicom.thi360.classroom.spi.ClassroomLookupPort;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.identity.spi.OperationsAccess.QueueAction;
import vn.unicom.thi360.identity.spi.QueueCommandGuard;
import vn.unicom.thi360.shared.api.ConflictException;
import vn.unicom.thi360.shared.api.FieldError;
import vn.unicom.thi360.shared.api.NotFoundException;
import vn.unicom.thi360.shared.api.ValidationException;
import vn.unicom.thi360.shared.ids.Ids;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.support.intake.SupportCodeGenerator;
import vn.unicom.thi360.support.realtime.SupportSignals;
import vn.unicom.thi360.support.workflow.spi.OutageEntitlementAdjustments;
import vn.unicom.thi360.support.workflow.spi.OutageEntitlementGrantReader;

@Service
@Transactional
class IncidentWorkflow {

    @Schema(name = "IncidentBatchOutageReasonCount")
    record ReasonCount(String reason, int count) {}

    @Schema(name = "IncidentBatchOutageAssessmentResponse")
    record BatchOutageAssessmentResponse(
            UUID incidentId,
            long incidentRevision,
            int totalLinkedTickets,
            int ticketsEvaluated,
            int ticketsSkippedResolved,
            int ticketsSkippedNoOwner,
            int ticketsWithNoGrants,
            int totalGrantsEvaluated,
            int appliedCount,
            int alreadyAppliedCount,
            int unchangedCount,
            List<ReasonCount> unchangedReasons) {}

    private record LockedIncident(
            UUID id,
            UUID queueId,
            long revision,
            String title,
            IncidentStatus status,
            Instant lostAt,
            Instant restoredAt,
            Instant platformFaultConfirmedAt) {}

    private record LinkedTicketRow(
            UUID id,
            UUID queueId,
            UUID ownerId,
            String category,
            UUID sourceId,
            String state) {}

    private final JdbcClient db;
    private final SupportCodeGenerator codes;
    private final OperationsAccess access;
    private final QueueCommandGuard authority;
    private final AuditRecorder audit;
    private final ClassroomLookupPort classrooms;
    private final ObjectProvider<OutageEntitlementGrantReader> grantReader;
    private final TicketOutageAssessment ticketOutageAssessment;
    private final ObjectMapper json;
    private final Clock clock;
    private final SupportSignals signals;

    IncidentWorkflow(
            JdbcClient db,
            SupportCodeGenerator codes,
            OperationsAccess access,
            QueueCommandGuard authority,
            AuditRecorder audit,
            ClassroomLookupPort classrooms,
            ObjectProvider<OutageEntitlementGrantReader> grantReader,
            TicketOutageAssessment ticketOutageAssessment,
            ObjectMapper json,
            Clock clock,
            SupportSignals signals) {
        this.db = db;
        this.codes = codes;
        this.access = access;
        this.authority = authority;
        this.audit = audit;
        this.classrooms = classrooms;
        this.grantReader = grantReader;
        this.ticketOutageAssessment = ticketOutageAssessment;
        this.json = json;
        this.clock = clock;
        this.signals = signals;
    }

    UUID createIncident(NewIncident command) {
        var session = access.currentSession();
        if (session.realm() != Realm.MASTER
                && !access.queues(session, QueueAction.MODIFY).contains(command.queueId())) {
            throw new NotFoundException(null);
        }
        authority.requireModify(command.queueId(), new QueueCommandGuard.NewIncident(command.queueId()));
        validateWindow(command.lostAt(), command.restoredAt());

        List<UUID> uniqueScopes = deduplicate(command.scopeIds());
        Map<UUID, ClassroomInfo> scopeInfos = validateNewScopes(uniqueScopes, Set.of());

        var id = Ids.newId();
        var code = codes.nextIncidentCode();
        var now = clock.instant();
        var title = command.title().strip();

        db.sql("""
                        INSERT INTO support.incident(
                            id, code, queue_id, created_by, creator_realm, created_at, title, lost_at, restored_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """)
                .param(1, id)
                .param(2, code)
                .param(3, command.queueId())
                .param(4, session.principalId())
                .param(5, session.realm().name())
                .param(6, Timestamp.from(now))
                .param(7, title)
                .param(8, command.lostAt() == null ? null : Timestamp.from(command.lostAt()), Types.TIMESTAMP)
                .param(9, command.restoredAt() == null ? null : Timestamp.from(command.restoredAt()), Types.TIMESTAMP)
                .update();

        for (UUID scopeId : uniqueScopes) {
            db.sql("""
                            INSERT INTO support.incident_scope(incident_id, scope_id, scope_type, added_at)
                            VALUES (?, ?, 'CLASS', ?)
                            """)
                    .params(id, scopeId, Timestamp.from(now))
                    .update();
        }

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("title", title);
        if (command.lostAt() != null) details.put("lostAt", command.lostAt().toString());
        if (command.restoredAt() != null) details.put("restoredAt", command.restoredAt().toString());
        if (!uniqueScopes.isEmpty()) {
            details.put("addedScopes", formatScopeSnapshots(uniqueScopes, scopeInfos));
        }

        recordChange(id, 0L, IncidentChangeAction.CREATED, now, session, details);
        recordEvent("INCIDENT_CREATED", id, id, Map.of());
        return id;
    }

    void updateIncident(UUID id, UpdateIncident command) {
        var session = access.currentSession();
        var locked = lockForModify(id, session);
        if (locked.revision() != command.expectedRevision()) {
            throw new ConflictException("SUPPORT_INCIDENT_REVISION_CONFLICT");
        }
        if (locked.status() == IncidentStatus.CLOSED) {
            throw new ConflictException("SUPPORT_INCIDENT_CLOSED");
        }
        validateWindow(command.lostAt(), command.restoredAt());

        String nextTitle = command.title().strip();
        List<UUID> existingScopes = db.sql("""
                        SELECT scope_id FROM support.incident_scope
                        WHERE incident_id = ?
                        ORDER BY added_at ASC, scope_id ASC
                        """)
                .param(id)
                .query(UUID.class)
                .list();
        Set<UUID> existingSet = new LinkedHashSet<>(existingScopes);
        List<UUID> nextScopes = deduplicate(command.scopeIds());
        Set<UUID> nextSet = new LinkedHashSet<>(nextScopes);

        if (locked.platformFaultConfirmedAt() != null
                && (command.lostAt() == null || command.restoredAt() == null || nextScopes.isEmpty())) {
            throw new ConflictException("SUPPORT_INCIDENT_CONFIRMED_REQUIRES_DETAILS");
        }

        Set<UUID> allScopeIds = new LinkedHashSet<>(existingScopes);
        allScopeIds.addAll(nextScopes);
        Map<UUID, ClassroomInfo> scopeInfos = validateNewScopes(nextScopes, existingSet);
        if (!existingSet.isEmpty()) {
            Map<UUID, ClassroomInfo> fullInfos = new LinkedHashMap<>(classrooms.findByIds(allScopeIds));
            fullInfos.putAll(scopeInfos);
            scopeInfos = fullInfos;
        }

        List<UUID> addedScopes = nextScopes.stream().filter(s -> !existingSet.contains(s)).toList();
        List<UUID> removedScopes = existingScopes.stream().filter(s -> !nextSet.contains(s)).toList();

        var now = clock.instant();
        long nextRevision = db.sql("""
                        UPDATE support.incident
                        SET title = ?,
                            lost_at = ?,
                            restored_at = ?,
                            revision = revision + 1
                        WHERE id = ?
                        RETURNING revision
                        """)
                .param(1, nextTitle)
                .param(2, command.lostAt() == null ? null : Timestamp.from(command.lostAt()), Types.TIMESTAMP)
                .param(3, command.restoredAt() == null ? null : Timestamp.from(command.restoredAt()), Types.TIMESTAMP)
                .param(4, id)
                .query(Long.class)
                .single();

        for (UUID removed : removedScopes) {
            db.sql("DELETE FROM support.incident_scope WHERE incident_id = ? AND scope_id = ?")
                    .params(id, removed)
                    .update();
        }
        for (UUID added : addedScopes) {
            db.sql("""
                            INSERT INTO support.incident_scope(incident_id, scope_id, scope_type, added_at)
                            VALUES (?, ?, 'CLASS', ?)
                            ON CONFLICT (incident_id, scope_id) DO NOTHING
                            """)
                    .params(id, added, Timestamp.from(now))
                    .update();
        }

        Map<String, Object> details = new LinkedHashMap<>();
        if (!Objects.equals(locked.title(), nextTitle)) {
            details.put("oldTitle", locked.title());
            details.put("newTitle", nextTitle);
        }
        if (!Objects.equals(locked.lostAt(), command.lostAt())
                || !Objects.equals(locked.restoredAt(), command.restoredAt())) {
            details.put("windowChanged", true);
            if (locked.lostAt() != null) details.put("oldLostAt", locked.lostAt().toString());
            if (command.lostAt() != null) details.put("newLostAt", command.lostAt().toString());
            if (locked.restoredAt() != null) details.put("oldRestoredAt", locked.restoredAt().toString());
            if (command.restoredAt() != null) details.put("newRestoredAt", command.restoredAt().toString());
        }
        if (!addedScopes.isEmpty()) {
            details.put("addedScopes", formatScopeSnapshots(addedScopes, scopeInfos));
        }
        if (!removedScopes.isEmpty()) {
            details.put("removedScopes", formatScopeSnapshots(removedScopes, scopeInfos));
        }

        UUID changeId = recordChange(id, nextRevision, IncidentChangeAction.UPDATED, now, session, details);
        recordEvent("INCIDENT_UPDATED", id, changeId, details);
    }

    void setPlatformFault(UUID id, SetPlatformFault command) {
        var session = access.currentSession();
        var locked = lockForModify(id, session);
        if (locked.revision() != command.expectedRevision()) {
            throw new ConflictException("SUPPORT_INCIDENT_REVISION_CONFLICT");
        }
        if (locked.status() == IncidentStatus.CLOSED) {
            throw new ConflictException("SUPPORT_INCIDENT_CLOSED");
        }

        var now = clock.instant();
        String note = normalizeOptionalText(command.note());
        boolean confirm = Boolean.TRUE.equals(command.confirmed());

        if (confirm) {
            if (locked.platformFaultConfirmedAt() != null) {
                throw new ConflictException("SUPPORT_INCIDENT_ALREADY_CONFIRMED");
            }
            int scopeCount = db.sql("SELECT count(*) FROM support.incident_scope WHERE incident_id = ?")
                    .param(id)
                    .query(Integer.class)
                    .single();
            if (locked.lostAt() == null
                    || locked.restoredAt() == null
                    || locked.lostAt().isAfter(locked.restoredAt())
                    || scopeCount < 1) {
                throw new ConflictException("SUPPORT_INCIDENT_INCOMPLETE_FOR_CONFIRMATION");
            }
            UUID evidenceId = Ids.newId();
            long nextRevision = db.sql("""
                            UPDATE support.incident
                            SET platform_fault_confirmed_at = ?,
                                platform_fault_confirmed_by = ?,
                                platform_fault_confirmed_realm = ?,
                                platform_fault_evidence_id = ?,
                                revision = revision + 1
                            WHERE id = ?
                            RETURNING revision
                            """)
                    .params(
                            Timestamp.from(now),
                            session.principalId(),
                            session.realm().name(),
                            evidenceId,
                            id)
                    .query(Long.class)
                    .single();
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("lostAt", locked.lostAt().toString());
            details.put("restoredAt", locked.restoredAt().toString());
            details.put("scopeCount", scopeCount);
            if (note != null) details.put("note", note);
            UUID changeId = recordChange(
                    id, nextRevision, IncidentChangeAction.PLATFORM_FAULT_CONFIRMED, now, session, details);
            recordEvent("INCIDENT_FAULT_CONFIRMED", id, changeId, details);
        } else {
            if (locked.platformFaultConfirmedAt() == null) {
                throw new ConflictException("SUPPORT_INCIDENT_NOT_CONFIRMED");
            }
            long nextRevision = db.sql("""
                            UPDATE support.incident
                            SET platform_fault_confirmed_at = NULL,
                                platform_fault_confirmed_by = NULL,
                                platform_fault_confirmed_realm = NULL,
                                platform_fault_evidence_id = NULL,
                                revision = revision + 1
                            WHERE id = ?
                            RETURNING revision
                            """)
                    .param(id)
                    .query(Long.class)
                    .single();
            Map<String, Object> details = new LinkedHashMap<>();
            if (note != null) details.put("note", note);
            UUID changeId = recordChange(
                    id, nextRevision, IncidentChangeAction.PLATFORM_FAULT_UNCONFIRMED, now, session, details);
            recordEvent("INCIDENT_FAULT_UNCONFIRMED", id, changeId, details);
        }
    }

    void updateStatus(UUID id, UpdateIncidentStatus command) {
        var session = access.currentSession();
        var locked = lockForModify(id, session);
        if (locked.revision() != command.expectedRevision()) {
            throw new ConflictException("SUPPORT_INCIDENT_REVISION_CONFLICT");
        }
        if (locked.status() == command.status()) {
            throw new ConflictException("SUPPORT_INCIDENT_STATUS_UNCHANGED");
        }

        var now = clock.instant();
        String note = normalizeOptionalText(command.note());
        Map<String, Object> details = new LinkedHashMap<>();
        if (note != null) details.put("note", note);

        if (command.status() == IncidentStatus.CLOSED) {
            long nextRevision = db.sql("""
                            UPDATE support.incident
                            SET status = 'CLOSED',
                                closed_at = ?,
                                closed_by = ?,
                                closed_by_realm = ?,
                                revision = revision + 1
                            WHERE id = ?
                            RETURNING revision
                            """)
                    .params(Timestamp.from(now), session.principalId(), session.realm().name(), id)
                    .query(Long.class)
                    .single();
            UUID changeId = recordChange(id, nextRevision, IncidentChangeAction.CLOSED, now, session, details);
            recordEvent("INCIDENT_CLOSED", id, changeId, details);
        } else {
            long nextRevision = db.sql("""
                            UPDATE support.incident
                            SET status = 'OPEN',
                                closed_at = NULL,
                                closed_by = NULL,
                                closed_by_realm = NULL,
                                revision = revision + 1
                            WHERE id = ?
                            RETURNING revision
                            """)
                    .param(id)
                    .query(Long.class)
                    .single();
            UUID changeId = recordChange(id, nextRevision, IncidentChangeAction.REOPENED, now, session, details);
            recordEvent("INCIDENT_REOPENED", id, changeId, details);
        }
    }

    BatchOutageAssessmentResponse batchAssessOutage(UUID id, BatchAssessIncidentOutage command)
            throws JsonProcessingException {
        var session = access.currentSession();
        boolean allQueues = session.realm() == Realm.MASTER;
        var modifyQueues = access.queues(session, QueueAction.MODIFY);
        var locked = lockForModify(id, session, modifyQueues, allQueues);
        if (locked.revision() != command.expectedRevision()) {
            throw new ConflictException("SUPPORT_INCIDENT_REVISION_CONFLICT");
        }
        if (locked.status() == IncidentStatus.CLOSED) {
            throw new ConflictException("SUPPORT_INCIDENT_CLOSED");
        }

        var ticketsQuery = allQueues
                ? db.sql("""
                        SELECT id, queue_id, owner_id, category, source_id, state
                        FROM support.ticket
                        WHERE incident_id = :id
                        ORDER BY id ASC
                        """)
                        .param("id", id)
                : db.sql("""
                        SELECT id, queue_id, owner_id, category, source_id, state
                        FROM support.ticket
                        WHERE incident_id = :id AND queue_id IN (:groups)
                        ORDER BY id ASC
                        """)
                        .param("id", id)
                        .param("groups", modifyQueues);

        List<LinkedTicketRow> linkedTickets = ticketsQuery
                .query((rs, n) -> new LinkedTicketRow(
                        uuid(rs, "id"),
                        uuid(rs, "queue_id"),
                        uuid(rs, "owner_id"),
                        rs.getString("category"),
                        uuid(rs, "source_id"),
                        rs.getString("state")))
                .list();

        OutageEntitlementGrantReader reader = grantReader.getIfAvailable();

        int ticketsEvaluated = 0;
        int ticketsSkippedResolved = 0;
        int ticketsSkippedNoOwner = 0;
        int ticketsWithNoGrants = 0;
        int totalGrantsEvaluated = 0;
        int appliedCount = 0;
        int alreadyAppliedCount = 0;
        int unchangedCount = 0;
        Map<String, Integer> unchangedReasonCounts = new LinkedHashMap<>();

        for (LinkedTicketRow ticket : linkedTickets) {
            if (ticket.ownerId() == null) {
                ticketsSkippedNoOwner++;
                continue;
            }
            if ("RESOLVED".equals(ticket.state())) {
                ticketsSkippedResolved++;
                continue;
            }
            var snapshot = reader == null
                    ? new OutageEntitlementGrantReader.Snapshot(List.of(), null)
                    : reader.listForTicket(ticket.ownerId(), id, ticket.category(), ticket.sourceId());
            if (snapshot.grants().isEmpty()) {
                ticketsWithNoGrants++;
                continue;
            }
            ticketsEvaluated++;
            for (var grant : snapshot.grants()) {
                var receipt = ticketOutageAssessment.assessGrantForLinkedTicket(
                        ticket.id(), id, grant.grantId());
                totalGrantsEvaluated++;
                var decision = receipt.decision();
                if (decision.status() == OutageEntitlementAdjustments.Status.APPLIED) {
                    appliedCount++;
                } else if (decision.status() == OutageEntitlementAdjustments.Status.ALREADY_APPLIED) {
                    alreadyAppliedCount++;
                } else {
                    unchangedCount++;
                    String reasonKey = decision.reason() == null ? "UNKNOWN" : decision.reason();
                    unchangedReasonCounts.merge(reasonKey, 1, Integer::sum);
                }
            }
        }

        List<ReasonCount> reasonList = unchangedReasonCounts.entrySet().stream()
                .map(e -> new ReasonCount(e.getKey(), e.getValue()))
                .toList();

        var now = clock.instant();
        long finalRevision = db.sql("UPDATE support.incident SET revision = revision + 1 WHERE id = ? RETURNING revision")
                .param(id)
                .query(Long.class)
                .single();

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("totalLinkedTickets", linkedTickets.size());
        details.put("ticketsEvaluated", ticketsEvaluated);
        details.put("ticketsSkippedResolved", ticketsSkippedResolved);
        details.put("ticketsSkippedNoOwner", ticketsSkippedNoOwner);
        details.put("ticketsWithNoGrants", ticketsWithNoGrants);
        details.put("totalGrantsEvaluated", totalGrantsEvaluated);
        details.put("appliedCount", appliedCount);
        details.put("alreadyAppliedCount", alreadyAppliedCount);
        details.put("unchangedCount", unchangedCount);
        if (!unchangedReasonCounts.isEmpty()) {
            details.put("unchangedReasons", unchangedReasonCounts);
        }

        UUID changeId = recordChange(id, finalRevision, IncidentChangeAction.BATCH_ASSESSED, now, session, details);
        recordEvent("INCIDENT_BATCH_ASSESSED", id, changeId, details);

        return new BatchOutageAssessmentResponse(
                id,
                finalRevision,
                linkedTickets.size(),
                ticketsEvaluated,
                ticketsSkippedResolved,
                ticketsSkippedNoOwner,
                ticketsWithNoGrants,
                totalGrantsEvaluated,
                appliedCount,
                alreadyAppliedCount,
                unchangedCount,
                reasonList);
    }

    private LockedIncident lockForModify(UUID id, OperationsAccess.Session session) {
        boolean allQueues = session.realm() == Realm.MASTER;
        Set<UUID> groups = access.queues(session, QueueAction.MODIFY);
        return lockForModify(id, session, groups, allQueues);
    }

    private LockedIncident lockForModify(
            UUID id, OperationsAccess.Session session, Set<UUID> groups, boolean allQueues) {
        if (!allQueues && groups.isEmpty()) {
            throw new NotFoundException(null);
        }
        var query = allQueues
                ? db.sql("""
                        SELECT i.id, i.queue_id, i.revision, i.title, i.status,
                               i.lost_at, i.restored_at, i.platform_fault_confirmed_at
                        FROM support.incident i
                        WHERE i.id = :id
                        FOR UPDATE
                        """)
                        .param("id", id)
                : db.sql("""
                        SELECT i.id, i.queue_id, i.revision, i.title, i.status,
                               i.lost_at, i.restored_at, i.platform_fault_confirmed_at
                        FROM support.incident i
                        WHERE i.id = :id AND """ + TicketWorkflow.VISIBLE_INCIDENT + """
                         FOR UPDATE
                        """)
                        .param("id", id)
                        .params(TicketWorkflow.visibility(session, groups));

        LockedIncident locked = query.query((rs, n) -> new LockedIncident(
                        uuid(rs, "id"),
                        uuid(rs, "queue_id"),
                        rs.getLong("revision"),
                        rs.getString("title"),
                        IncidentStatus.valueOf(rs.getString("status")),
                        time(rs, "lost_at"),
                        time(rs, "restored_at"),
                        time(rs, "platform_fault_confirmed_at")))
                .optional()
                .orElseThrow(() -> new NotFoundException(null));

        UUID authQueue = locked.queueId();
        if (!allQueues && !groups.contains(authQueue)) {
            authQueue = db.sql("""
                            SELECT queue_id FROM support.ticket
                            WHERE incident_id = :id AND queue_id IN (:groups)
                            ORDER BY id ASC
                            LIMIT 1
                            """)
                    .param("id", id)
                    .param("groups", groups)
                    .query(UUID.class)
                    .optional()
                    .orElseThrow(() -> new NotFoundException(null));
        }
        authority.requireModify(authQueue, new QueueCommandGuard.SourceOnly());
        return locked;
    }

    private void validateWindow(Instant lostAt, Instant restoredAt) {
        if (lostAt != null && restoredAt != null && lostAt.isAfter(restoredAt)) {
            throw new ValidationException(List.of(
                    new FieldError("restoredAt", "INCIDENT_WINDOW_INVALID", "restoredAt must not be before lostAt")));
        }
    }

    private static List<UUID> deduplicate(List<UUID> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        return List.copyOf(new LinkedHashSet<>(raw));
    }

    private Map<UUID, ClassroomInfo> validateNewScopes(List<UUID> requestedScopes, Set<UUID> existingScopes) {
        if (requestedScopes.isEmpty()) {
            return Map.of();
        }
        List<UUID> newlyAdded = requestedScopes.stream()
                .filter(id -> !existingScopes.contains(id))
                .toList();
        if (newlyAdded.isEmpty()) {
            return Map.of();
        }
        Map<UUID, ClassroomInfo> found = classrooms.findByIds(newlyAdded);
        for (UUID scopeId : newlyAdded) {
            ClassroomInfo info = found.get(scopeId);
            if (info == null || info.deleted()) {
                throw new ValidationException(List.of(
                        new FieldError("scopeIds", "INCIDENT_SCOPE_NOT_FOUND", "Scope class does not exist")));
            }
        }
        return found;
    }

    private static List<Map<String, String>> formatScopeSnapshots(
            List<UUID> scopeIds, Map<UUID, ClassroomInfo> infos) {
        List<Map<String, String>> out = new ArrayList<>(scopeIds.size());
        for (UUID scopeId : scopeIds) {
            ClassroomInfo info = infos.get(scopeId);
            Map<String, String> item = new LinkedHashMap<>();
            if (info != null) {
                if (info.code() != null && !info.code().isBlank()) item.put("code", info.code());
                if (info.name() != null && !info.name().isBlank()) item.put("name", info.name());
            }
            out.add(item);
        }
        return out;
    }

    private UUID recordChange(
            UUID incidentId,
            long revision,
            IncidentChangeAction action,
            Instant occurredAt,
            OperationsAccess.Session session,
            Map<String, Object> details) {
        UUID changeId = Ids.newId();
        String detailsJson;
        try {
            detailsJson = json.writeValueAsString(details == null ? Map.of() : details);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize incident change details", ex);
        }
        if (db.sql("""
                        INSERT INTO support.incident_change(
                            id, incident_id, incident_revision, action, occurred_at, actor_id, actor_realm, details)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?::jsonb)
                        """)
                .params(
                        changeId,
                        incidentId,
                        revision,
                        action.name(),
                        Timestamp.from(occurredAt),
                        session.principalId(),
                        session.realm().name(),
                        detailsJson)
                .update() > 0) {
            signals.deskTickets();
        }
        return changeId;
    }

    private void recordEvent(String event, UUID incidentId, UUID changeId, Map<String, Object> facts) {
        audit.record(AuditEvent.builder("support", event)
                .target("INCIDENT", incidentId.toString(), null)
                .transition(changeId)
                .after(facts)
                .build());
    }

    private static String normalizeOptionalText(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.strip();
    }
}
