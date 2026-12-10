package vn.unicom.thi360.support.workflow;

import static vn.unicom.thi360.support.workflow.TicketWorkflow.invalid;
import static vn.unicom.thi360.support.workflow.WorkflowBindings.*;

import com.fasterxml.jackson.annotation.JsonInclude;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.identity.spi.OperationsAccess.QueueAction;
import vn.unicom.thi360.identity.spi.Permission;
import vn.unicom.thi360.identity.spi.UserDirectory;
import vn.unicom.thi360.identity.spi.UserDirectory.ActorKey;
import vn.unicom.thi360.shared.api.ForbiddenException;
import vn.unicom.thi360.shared.api.NotFoundException;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.support.intake.SupportDisplay;
import vn.unicom.thi360.support.intake.SupportIntake.Category;
import vn.unicom.thi360.support.intake.SupportIntake.DeskCategory;
import vn.unicom.thi360.support.intake.SupportIntake.DeskChannel;
import vn.unicom.thi360.support.intake.SupportIntake.DeskDestinationKind;
import vn.unicom.thi360.support.intake.SupportIntake.State;
import vn.unicom.thi360.support.intake.spi.SupportReferenceSource;
import vn.unicom.thi360.support.workflow.WorkflowCommands.Recipient;
import vn.unicom.thi360.support.workflow.spi.SupportWorkflowSource.Action;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.*;

@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
class WorkflowQueries {
    record Filter(
            DeskCategory category,
            Instant from,
            Instant until,
            UUID accountId,
            UUID assigneeId,
            Realm assigneeRealm,
            boolean unassigned,
            State state,
            String code,
            String q,
            boolean oldestFirst) {}

    record Entry(
            UUID ticketId,
            @JsonInclude(JsonInclude.Include.NON_NULL) String code,
            DeskCategory category,
            DeskChannel channel,
            UUID queueId,
            UUID accountId,
            Recipient assignee,
            State state,
            Instant receivedAt,
            long version,
            long scopeVersion,
            UUID incidentId,
            @JsonInclude(JsonInclude.Include.NON_NULL) String summary,
            @JsonInclude(JsonInclude.Include.NON_NULL) String ownerName,
            @JsonInclude(JsonInclude.Include.NON_NULL) String ownerUsername,
            @JsonInclude(JsonInclude.Include.NON_NULL) String ownerEmailMasked,
            @JsonInclude(JsonInclude.Include.NON_NULL) String assigneeName,
            @JsonInclude(JsonInclude.Include.NON_NULL) String assigneeUsername,
            @JsonInclude(JsonInclude.Include.NON_NULL) DeskDestinationKind sourceKind,
            @JsonInclude(JsonInclude.Include.NON_NULL) String sourceLabel,
            @JsonInclude(JsonInclude.Include.NON_NULL) Instant lastActivityAt,
            @JsonInclude(JsonInclude.Include.NON_NULL) Instant responseDueAt) {}

    record StateCounts(long all, long newTickets, long inProgress, long resolved) {}

    record QueuePage(List<Entry> items, long total, String nextCursor, StateCounts stateCounts) {}

    record AssigneeOption(
            Realm realm,
            UUID id,
            String displayName,
            String username,
            @JsonInclude(JsonInclude.Include.NON_NULL) String emailMasked,
            boolean platformAdmin,
            @JsonInclude(JsonInclude.Include.NON_NULL) String avatarUrl) {}

    record QueueOption(UUID queueId, String code, boolean defaultIntake) {}

    record Page<T>(List<T> items, long total, String nextCursor) {}

    private record RawQueueRow(
            UUID ticketId,
            String code,
            DeskCategory category,
            DeskChannel channel,
            UUID queueId,
            UUID accountId,
            UUID sourceId,
            Recipient assignee,
            State state,
            Instant receivedAt,
            long version,
            long scopeVersion,
            UUID incidentId,
            Instant lastActivityAt,
            Instant sortTime) {}

    private static final String LAST_ACTIVITY = """
            greatest(t.received_at, t.closed_at,
                (SELECT max(m.received_at) FROM support.message m WHERE m.ticket_id=t.id),
                (SELECT max(w.occurred_at) FROM support.workflow_change w WHERE w.ticket_id=t.id))
            """;

    record Incident(
            UUID incidentId,
            String code,
            String title,
            Instant createdAt,
            @JsonInclude(JsonInclude.Include.NON_NULL) String queueCode,
            @JsonInclude(JsonInclude.Include.NON_NULL) Boolean defaultIntakeQueue,
            long linkedTicketCount,
            @JsonInclude(JsonInclude.Include.NON_NULL) String creatorName,
            @JsonInclude(JsonInclude.Include.NON_NULL) String creatorUsername,
            @JsonInclude(JsonInclude.Include.NON_NULL) Realm creatorRealm) {}

    private record RawIncidentRow(
            UUID id,
            String code,
            String title,
            Instant createdAt,
            UUID queueId,
            UUID createdBy,
            Realm creatorRealm,
            long linkedTicketCount) {}

    record IncidentTicketSummary(
            UUID ticketId,
            String code,
            @JsonInclude(JsonInclude.Include.NON_NULL) String summary,
            DeskCategory category,
            State state) {}

    record IncidentDetail(
            Incident incident,
            List<UUID> ticketIds,
            List<IncidentTicketSummary> tickets) {}

    record History(
            UUID transitionId,
            long version,
            long scopeVersion,
            Action action,
            Recipient actor,
            UUID queueId,
            UUID incidentId,
            @JsonInclude(JsonInclude.Include.NON_NULL) String incidentCode,
            @JsonInclude(JsonInclude.Include.NON_NULL) String incidentTitle,
            String reason,
            Instant occurredAt,
            String receiptChannel,
            String sourceReference,
            Instant originalReceipt,
            Instant technicalDueAt,
            String ruleVersion,
            Instant humanResponseAt,
            String responseReference) {}

    private final JdbcClient db;
    private final OperationsAccess access;
    private final UserDirectory users;
    private final Map<Category, SupportReferenceSource> referenceSources = new EnumMap<>(Category.class);
    private final Clock clock;
    private final Optional<UUID> initialQueue;

    WorkflowQueries(
            JdbcClient db,
            OperationsAccess access,
            UserDirectory users,
            List<SupportReferenceSource> referenceSources,
            Clock clock,
            @Value("${thi360.operations.intake.queue-id:}") Optional<UUID> initialQueue) {
        this.db = db;
        this.access = access;
        this.users = users;
        this.clock = clock;
        this.initialQueue = initialQueue;
        for (var source : referenceSources) {
            this.referenceSources.put(Category.valueOf(source.kind().name()), source);
        }
    }

    QueuePage queue(int filterVersion, Filter rawFilter, String token, int size) {
        String normalizedQ = rawFilter.q() == null || rawFilter.q().isBlank() ? null : rawFilter.q().strip();
        var f = new Filter(
                rawFilter.category(),
                rawFilter.from(),
                rawFilter.until(),
                rawFilter.accountId(),
                rawFilter.assigneeId(),
                rawFilter.assigneeRealm(),
                rawFilter.unassigned(),
                rawFilter.state(),
                rawFilter.code(),
                normalizedQ,
                rawFilter.oldestFirst());
        if (filterVersion != 1
                || size < 1
                || size > 100
                || (f.from() != null && f.until() != null && !f.from().isBefore(f.until()))
                || f.unassigned() && f.assigneeId() != null
                || (f.assigneeId() == null) != (f.assigneeRealm() == null)
                || f.code() != null && !f.code().matches("[A-Za-z0-9-]{1,36}")
                || f.q() != null && f.q().length() > 120) throw invalid();
        var session = access.currentSession();
        var groups = access.queues(session, QueueAction.VIEW);
        boolean allQueues = session.realm() == Realm.MASTER;
        String scope = session + "|" + (allQueues ? "*" : new TreeSet<>(groups)) + "|" + f;
        UUID cursor = token == null ? null : cursorId(token);
        if (!allQueues && groups.isEmpty()) {
            if (cursor != null) throw invalid();
            return new QueuePage(List.of(), 0, null, new StateCounts(0, 0, 0, 0));
        }
        var baseParams = new HashMap<String, Object>();
        var baseWhere = new StringBuilder(" WHERE 1=1");
        if (!allQueues) {
            baseParams.put("groups", groups);
            baseWhere.append(" AND t.queue_id IN (:groups)");
        }
        filter(
                baseWhere,
                baseParams,
                "t.category=:category",
                "category",
                f.category() == null ? null : f.category().name());
        filter(baseWhere, baseParams, "t.owner_id=:owner", "owner", f.accountId());
        filter(baseWhere, baseParams, "t.assignee_id=:assignee", "assignee", f.assigneeId());
        filter(
                baseWhere,
                baseParams,
                "t.assignee_realm=:realm",
                "realm",
                f.assigneeRealm() == null ? null : f.assigneeRealm().name());
        filter(
                baseWhere,
                baseParams,
                "t.received_at>=:start",
                "start",
                f.from() == null ? null : Timestamp.from(f.from()));
        filter(
                baseWhere,
                baseParams,
                "t.received_at<:end",
                "end",
                f.until() == null ? null : Timestamp.from(f.until()));
        if (f.code() != null) {
            baseParams.put("codeUpper", f.code().toUpperCase(Locale.ROOT) + "%");
            baseParams.put("codeLower", f.code().toLowerCase(Locale.ROOT) + "%");
            baseWhere.append(" AND (t.code LIKE :codeUpper OR t.id::text LIKE :codeLower)");
        }
        if (f.unassigned()) baseWhere.append(" AND t.assignee_id IS NULL");
        if (f.q() != null) {
            boolean shortCodePrefix = f.q().matches("[A-Za-z0-9]{2,16}");
            boolean hexPrefix = f.q().matches("[a-fA-F0-9-]{1,36}");
            Set<UUID> matchedOwners = users.findIdsMatchingQuery(f.q(), 500);
            List<String> predicates = new ArrayList<>();
            if (shortCodePrefix) {
                baseParams.put("qCode", f.q().toUpperCase(Locale.ROOT) + "%");
                predicates.add("t.code LIKE :qCode");
            }
            if (hexPrefix) {
                baseParams.put("qPrefix", f.q().toLowerCase(Locale.ROOT) + "%");
                predicates.add("t.id::text LIKE :qPrefix");
            }
            if (!matchedOwners.isEmpty()) {
                baseParams.put("qOwners", matchedOwners);
                predicates.add("t.owner_id IN (:qOwners)");
            }
            if (predicates.isEmpty()) {
                baseWhere.append(" AND FALSE");
            } else {
                baseWhere.append(" AND (").append(String.join(" OR ", predicates)).append(")");
            }
        }

        long newCount = 0;
        long inProgressCount = 0;
        long resolvedCount = 0;
        var stateRows = db.sql("SELECT t.state, count(*) AS cnt FROM support.ticket t" + baseWhere + " GROUP BY t.state")
                .params(baseParams)
                .query((r, i) -> Map.entry(State.valueOf(r.getString("state")), r.getLong("cnt")))
                .list();
        for (var row : stateRows) {
            switch (row.getKey()) {
                case NEW -> newCount = row.getValue();
                case IN_PROGRESS -> inProgressCount = row.getValue();
                case RESOLVED -> resolvedCount = row.getValue();
            }
        }
        long allCount = newCount + inProgressCount + resolvedCount;
        var stateCounts = new StateCounts(allCount, newCount, inProgressCount, resolvedCount);
        long total = f.state() == null
                ? allCount
                : switch (f.state()) {
                    case NEW -> newCount;
                    case IN_PROGRESS -> inProgressCount;
                    case RESOLVED -> resolvedCount;
                };

        var p = new HashMap<>(baseParams);
        var where = new StringBuilder(baseWhere);
        filter(where, p, "t.state=:state", "state", f.state() == null ? null : f.state().name());
        String order = f.oldestFirst() ? " ASC" : " DESC";
        String sortTime = f.oldestFirst() ? "t.received_at" : LAST_ACTIVITY;
        String source = " FROM support.ticket t" + where;
        String after = "";
        if (cursor != null) {
            p.put("cursor", cursor);
            var boundary =
                    db.sql("SELECT " + sortTime + source + " AND t.id=:cursor")
                            .params(p)
                            .query(Timestamp.class)
                            .optional()
                            .orElseThrow(TicketWorkflow::invalid);
            if (!encode(scope + "|" + boundary.toInstant(), cursor).equals(token)) throw invalid();
            p.put("boundary", boundary);
            after =
                    " WHERE (sort_time,id) "
                            + (f.oldestFirst() ? ">" : "<")
                            + " (:boundary,:cursor)";
        }
        p.put("limit", size + 1);
        var rows =
                db.sql(
                                "SELECT * FROM (SELECT t.*, "
                                        + LAST_ACTIVITY
                                        + " AS last_activity_at, "
                                        + sortTime
                                        + " AS sort_time"
                                        + source
                                        + ") ranked"
                                        + after
                                        + " ORDER BY sort_time"
                                        + order
                                        + ",id"
                                        + order
                                        + " LIMIT :limit")
                        .params(p)
                        .query(WorkflowQueries::queueRow)
                        .list();
        var last = rows.size() > size ? rows.get(size - 1) : null;
        var pageRows = rows.stream().limit(size).toList();
        var entries = enrichEntries(session, pageRows);
        return new QueuePage(
                entries,
                total,
                last == null ? null : encode(scope + "|" + last.sortTime(), last.ticketId()),
                stateCounts);
    }

    private List<Entry> enrichEntries(OperationsAccess.Session session, List<RawQueueRow> pageRows) {
        if (pageRows.isEmpty()) {
            return List.of();
        }
        List<UUID> ticketIds = pageRows.stream().map(RawQueueRow::ticketId).toList();
        List<UUID> openTicketIds = pageRows.stream()
                .filter(row -> row.state() != State.RESOLVED)
                .map(RawQueueRow::ticketId)
                .toList();
        Set<UUID> ownerIds = new LinkedHashSet<>();
        Set<ActorKey> assigneeKeys = new LinkedHashSet<>();
        for (var row : pageRows) {
            if (row.accountId() != null) {
                ownerIds.add(row.accountId());
            }
            if (row.assignee() != null) {
                assigneeKeys.add(new ActorKey(row.assignee().realm(), row.assignee().id()));
            }
        }
        Map<UUID, String> summaries = fetchSummaries(ticketIds, clock.instant());
        Map<UUID, Instant> deadlines = fetchOpenResponseDeadlines(openTicketIds);
        Map<UUID, UserDirectory.UserDetailSummary> owners =
                ownerIds.isEmpty() ? Map.of() : users.findDetailsByIds(ownerIds);
        Map<ActorKey, UserDirectory.UserSummary> assignees =
                assigneeKeys.isEmpty() ? Map.of() : users.findSummariesByActors(assigneeKeys);
        boolean canViewOrder = hasPermission(session, Permission.ORDER_VIEW);
        boolean canViewAttempt = hasPermission(session, Permission.ATTEMPT_VIEW);

        List<Entry> result = new ArrayList<>(pageRows.size());
        for (var row : pageRows) {
            var owner = row.accountId() == null ? null : owners.get(row.accountId());
            var assigneeSummary = row.assignee() == null
                    ? null
                    : assignees.get(new ActorKey(row.assignee().realm(), row.assignee().id()));
            DeskDestinationKind sourceKind = null;
            String sourceLabel = null;
            if (row.sourceId() != null && row.accountId() != null) {
                if (row.category() == DeskCategory.ORDER && canViewOrder) {
                    var refSource = referenceSources.get(Category.ORDER);
                    if (refSource != null) {
                        sourceLabel = refSource.deskLabel(row.accountId(), row.sourceId()).orElse(null);
                        if (sourceLabel != null) {
                            sourceKind = DeskDestinationKind.ORDER;
                        }
                    }
                } else if ((row.category() == DeskCategory.ATTEMPT || row.category() == DeskCategory.RESULT)
                        && canViewAttempt) {
                    var refSource = referenceSources.get(row.category().toLearnerCategory());
                    if (refSource != null) {
                        sourceLabel = refSource.deskLabel(row.accountId(), row.sourceId()).orElse(null);
                        if (sourceLabel != null) {
                            sourceKind = DeskDestinationKind.ATTEMPT;
                        }
                    }
                }
            }
            result.add(new Entry(
                    row.ticketId(),
                    row.code(),
                    row.category(),
                    row.channel(),
                    row.queueId(),
                    row.accountId(),
                    row.assignee(),
                    row.state(),
                    row.receivedAt(),
                    row.version(),
                    row.scopeVersion(),
                    row.incidentId(),
                    summaries.get(row.ticketId()),
                    SupportDisplay.displayName(owner),
                    owner == null ? null : SupportDisplay.safeUsername(owner.username()),
                    owner == null ? null : SupportDisplay.maskEmail(owner.email()),
                    SupportDisplay.displayName(assigneeSummary),
                    assigneeSummary == null ? null : SupportDisplay.safeUsername(assigneeSummary.username()),
                    sourceKind,
                    sourceLabel,
                    row.lastActivityAt(),
                    deadlines.get(row.ticketId())));
        }
        return result;
    }

    private boolean hasPermission(OperationsAccess.Session session, Permission permission) {
        try {
            access.requirePermission(session, permission);
            return true;
        } catch (ForbiddenException denied) {
            return false;
        }
    }

    private Map<UUID, String> fetchSummaries(List<UUID> ticketIds, Instant now) {
        if (ticketIds.isEmpty()) {
            return Map.of();
        }
        return db.sql("""
                SELECT t.id AS ticket_id,
                       COALESCE(
                           (SELECT left(btrim(regexp_replace(m.body, '[[:space:]]+', ' ', 'g')), 145)
                            FROM support.message m
                            WHERE m.ticket_id = t.id
                              AND m.kind = 'INITIAL'
                              AND NOT m.hidden
                              AND m.body IS NOT NULL
                              AND :now < (CASE WHEN t.closed_at < m.received_at + interval '90 days' THEN t.closed_at
                                               ELSE m.received_at END) + interval '90 days'
                            ORDER BY m.received_at ASC, m.id ASC
                            LIMIT 1),
                           (SELECT left(btrim(regexp_replace(qc.description, '[[:space:]]+', ' ', 'g')), 145)
                            FROM support.question_conflict qc
                            WHERE qc.ticket_id = t.id
                            LIMIT 1)
                       ) AS summary_raw
                FROM support.ticket t
                WHERE t.id IN (:ids)
                """)
                .param("ids", ticketIds)
                .param("now", Timestamp.from(now))
                .query(rs -> {
                    var out = new HashMap<UUID, String>();
                    while (rs.next()) {
                        String summary = SupportDisplay.truncateSummary(
                                rs.getString("summary_raw"), SupportDisplay.QUEUE_SUMMARY_MAX_CHARS);
                        if (summary != null) {
                            out.put(uuid(rs, "ticket_id"), summary);
                        }
                    }
                    return out;
                });
    }

    private Map<UUID, Instant> fetchOpenResponseDeadlines(List<UUID> openTicketIds) {
        if (openTicketIds.isEmpty()) {
            return Map.of();
        }
        return db.sql("""
                SELECT t.id AS ticket_id,
                       LEAST(
                           (SELECT MIN(r.due_at)
                            FROM support.channel_receipt r
                            WHERE r.ticket_id = t.id AND r.responded_at IS NULL),
                           (SELECT e.due_at
                            FROM support.refund_clock_evidence e
                            JOIN support.workflow_change w ON w.id = e.change_id
                            WHERE e.ticket_id = t.id
                              AND e.kind = 'EMAIL'
                              AND e.email_fields = 7
                              AND e.due_at IS NOT NULL
                              AND NOT EXISTS (
                                  SELECT 1 FROM support.refund_clock_evidence resp
                                  WHERE resp.ticket_id = t.id
                                    AND resp.kind = 'HUMAN_RESPONSE'
                                    AND resp.related_email = e.change_id
                              )
                            ORDER BY e.effective_at ASC, w.ticket_version ASC
                            LIMIT 1)
                       ) AS response_due_at
                FROM support.ticket t
                WHERE t.id IN (:ids) AND t.state <> 'RESOLVED'
                """)
                .param("ids", openTicketIds)
                .query(rs -> {
                    var out = new HashMap<UUID, Instant>();
                    while (rs.next()) {
                        Instant due = time(rs, "response_due_at");
                        if (due != null) {
                            out.put(uuid(rs, "ticket_id"), due);
                        }
                    }
                    return out;
                });
    }

    private static RawQueueRow queueRow(ResultSet r, int i) throws SQLException {
        UUID assignee = uuid(r, "assignee_id");
        return new RawQueueRow(
                uuid(r, "id"),
                r.getString("code"),
                DeskCategory.valueOf(r.getString("category")),
                DeskChannel.valueOf(r.getString("channel")),
                uuid(r, "queue_id"),
                uuid(r, "owner_id"),
                uuid(r, "source_id"),
                assignee == null ? null : new Recipient(Realm.valueOf(r.getString("assignee_realm")), assignee),
                State.valueOf(r.getString("state")),
                time(r, "received_at"),
                r.getLong("version"),
                r.getLong("scope_version"),
                uuid(r, "incident_id"),
                time(r, "last_activity_at"),
                time(r, "sort_time"));
    }

    private static void filter(
            StringBuilder sql, Map<String, Object> p, String predicate, String name, Object value) {
        if (value != null) {
            sql.append(" AND ").append(predicate);
            p.put(name, value);
        }
    }

    List<AssigneeOption> assignees(UUID ticketId, String q, int size) {
        if (size < 1 || size > 100 || (q != null && q.length() > 120)) throw invalid();
        var session = access.currentSession();
        var groups = access.queues(session, QueueAction.MODIFY);
        boolean allQueues = session.realm() == Realm.MASTER;
        UUID queueId = findModifiableTicketQueue(ticketId, groups, allQueues);
        return access.eligibleAssignees(queueId, q, size).stream()
                .map(c -> new AssigneeOption(
                        c.realm(),
                        c.id(),
                        c.fullName() != null && !c.fullName().isBlank()
                                ? c.fullName().strip()
                                : SupportDisplay.safeUsername(c.username()),
                        SupportDisplay.safeUsername(c.username()),
                        SupportDisplay.maskEmail(c.email()),
                        c.platformAdmin(),
                        c.avatarUrl()))
                .toList();
    }

    List<QueueOption> transferQueues(UUID ticketId) {
        var session = access.currentSession();
        var groups = access.queues(session, QueueAction.MODIFY);
        boolean allQueues = session.realm() == Realm.MASTER;
        UUID currentQueue = findModifiableTicketQueue(ticketId, groups, allQueues);
        return groups.stream()
                .filter(q -> !q.equals(currentQueue))
                .map(q -> new QueueOption(
                        q,
                        SupportDisplay.queueShortCode(q),
                        initialQueue.map(q::equals).orElse(false)))
                .sorted(Comparator.comparing(QueueOption::defaultIntake).reversed()
                        .thenComparing(QueueOption::code))
                .toList();
    }

    private UUID findModifiableTicketQueue(UUID ticketId, Set<UUID> groups, boolean allQueues) {
        if (allQueues) {
            return db.sql("SELECT queue_id FROM support.ticket WHERE id=:id")
                    .param("id", ticketId)
                    .query(UUID.class)
                    .optional()
                    .orElseThrow(() -> new NotFoundException(null));
        }
        if (groups.isEmpty()) throw new NotFoundException(null);
        return db.sql("SELECT queue_id FROM support.ticket WHERE id=:id AND queue_id IN (:groups)")
                .param("id", ticketId)
                .param("groups", groups)
                .query(UUID.class)
                .optional()
                .orElseThrow(() -> new NotFoundException(null));
    }

    Page<Incident> incidents(String token, int size) {
        if (size < 1 || size > 100) throw invalid();
        var session = access.currentSession();
        var groups = access.queues(session, QueueAction.VIEW);
        boolean allQueues = session.realm() == Realm.MASTER;
        String scope = "incidents|" + session + "|" + (allQueues ? "*" : new TreeSet<>(groups));
        var cursor = decode(scope, token);
        if (!allQueues && groups.isEmpty()) return new Page<>(List.of(), 0, null);
        var where = allQueues
                ? " FROM support.incident i WHERE 1=1"
                : " FROM support.incident i WHERE " + TicketWorkflow.VISIBLE_INCIDENT;
        String ticketCountSql = allQueues
                ? "(SELECT count(*) FROM support.ticket t WHERE t.incident_id=i.id)"
                : "(SELECT count(*) FROM support.ticket t WHERE t.incident_id=i.id AND t.queue_id IN (:groups))";
        Map<String, Object> scopeParams = allQueues ? Map.of() : TicketWorkflow.visibility(session, groups);
        Timestamp boundary =
                cursor == null
                        ? null
                        : db.sql("SELECT i.created_at" + where + " AND i.id=:cursor")
                                .params(scopeParams)
                                .param("cursor", cursor)
                                .query(Timestamp.class)
                                .optional()
                                .orElseThrow(TicketWorkflow::invalid);
        long total =
                db.sql("SELECT count(*)" + where).params(scopeParams).query(Long.class).single();
        var q =
                db.sql(
                                "SELECT i.id,i.code,i.title,i.created_at,i.queue_id,i.created_by,i.creator_realm,"
                                        + ticketCountSql
                                        + " AS linked_ticket_count"
                                        + where
                                        + (cursor == null
                                                ? ""
                                                : " AND (i.created_at,i.id)<(:boundary,:cursor)")
                                        + " ORDER BY i.created_at DESC,i.id DESC LIMIT :n")
                        .params(scopeParams)
                        .param("n", size + 1);
        if (cursor != null) q = q.param("cursor", cursor).param("boundary", boundary);
        var rawRows =
                q.query(
                                (r, i) ->
                                        new RawIncidentRow(
                                                uuid(r, "id"),
                                                r.getString("code"),
                                                r.getString("title"),
                                                time(r, "created_at"),
                                                uuid(r, "queue_id"),
                                                uuid(r, "created_by"),
                                                Realm.valueOf(r.getString("creator_realm")),
                                                r.getLong("linked_ticket_count")))
                        .list();
        var pageRows = rawRows.stream().limit(size).toList();
        var creators = loadIncidentCreators(pageRows);
        var items = pageRows.stream()
                .map(row -> toIncident(row, row.linkedTicketCount(), creators))
                .toList();
        return new Page<>(
                items,
                total,
                rawRows.size() > size ? encode(scope, pageRows.get(size - 1).id()) : null);
    }

    IncidentDetail incident(UUID id) {
        var session = access.currentSession();
        var groups = access.queues(session, QueueAction.VIEW);
        boolean allQueues = session.realm() == Realm.MASTER;
        if (!allQueues && groups.isEmpty()) throw new NotFoundException(null);
        var incidentQuery = allQueues
                ? db.sql("SELECT id,code,title,created_at,queue_id,created_by,creator_realm FROM support.incident i WHERE i.id=:id")
                        .param("id", id)
                : db.sql(
                                "SELECT id,code,title,created_at,queue_id,created_by,creator_realm FROM support.incident i WHERE i.id=:id"
                                        + " AND "
                                        + TicketWorkflow.VISIBLE_INCIDENT)
                        .param("id", id)
                        .params(TicketWorkflow.visibility(session, groups));
        var raw = incidentQuery
                .query(
                        (r, i) ->
                                new RawIncidentRow(
                                        uuid(r, "id"),
                                        r.getString("code"),
                                        r.getString("title"),
                                        time(r, "created_at"),
                                        uuid(r, "queue_id"),
                                        uuid(r, "created_by"),
                                        Realm.valueOf(r.getString("creator_realm")),
                                        0L))
                .optional()
                .orElseThrow(() -> new NotFoundException(null));
        var ticketQuery = allQueues
                ? db.sql(
                                "SELECT id,code,category,state FROM support.ticket WHERE incident_id=:id"
                                        + " ORDER BY received_at DESC,id DESC")
                        .param("id", id)
                : db.sql(
                                "SELECT id,code,category,state FROM support.ticket WHERE incident_id=:id AND queue_id"
                                        + " IN (:groups) ORDER BY received_at DESC,id DESC")
                        .param("id", id)
                        .param("groups", groups);
        record RawIncidentTicket(UUID id, String code, DeskCategory category, State state) {}
        var rawTickets = ticketQuery
                .query((r, i) -> new RawIncidentTicket(
                        uuid(r, "id"),
                        r.getString("code"),
                        DeskCategory.valueOf(r.getString("category")),
                        State.valueOf(r.getString("state"))))
                .list();
        var ticketIds = rawTickets.stream().map(RawIncidentTicket::id).toList();
        var summaries = fetchSummaries(ticketIds, clock.instant());
        var ticketSummaries = rawTickets.stream()
                .map(t -> new IncidentTicketSummary(
                        t.id(),
                        t.code(),
                        summaries.get(t.id()),
                        t.category(),
                        t.state()))
                .toList();
        var creators = loadIncidentCreators(List.of(raw));
        var row = toIncident(raw, rawTickets.size(), creators);
        return new IncidentDetail(row, ticketIds, ticketSummaries);
    }

    private Map<ActorKey, UserDirectory.UserSummary> loadIncidentCreators(List<RawIncidentRow> rows) {
        if (rows.isEmpty()) {
            return Map.of();
        }
        Set<ActorKey> keys = new LinkedHashSet<>();
        for (var row : rows) {
            if (row.createdBy() != null && row.creatorRealm() != null) {
                keys.add(new ActorKey(row.creatorRealm(), row.createdBy()));
            }
        }
        return keys.isEmpty() ? Map.of() : users.findSummariesByActors(keys);
    }

    private Incident toIncident(
            RawIncidentRow row,
            long linkedTicketCount,
            Map<ActorKey, UserDirectory.UserSummary> creators) {
        var creator = row.createdBy() == null || row.creatorRealm() == null
                ? null
                : creators.get(new ActorKey(row.creatorRealm(), row.createdBy()));
        return new Incident(
                row.id(),
                row.code(),
                row.title(),
                row.createdAt(),
                SupportDisplay.queueShortCode(row.queueId()),
                initialQueue.map(row.queueId()::equals).orElse(false),
                linkedTicketCount,
                SupportDisplay.displayName(creator),
                creator == null ? null : SupportDisplay.safeUsername(creator.username()),
                row.creatorRealm());
    }

    Page<History> history(UUID ticket, String token, int size) {
        if (size < 1 || size > 100) throw invalid();
        var session = access.currentSession();
        var groups = access.queues(session, QueueAction.MODIFY);
        boolean allQueues = session.realm() == Realm.MASTER;
        boolean exists = allQueues
                ? db.sql("SELECT id FROM support.ticket WHERE id=:id")
                        .param("id", ticket)
                        .query(UUID.class)
                        .optional()
                        .isPresent()
                : (!groups.isEmpty()
                        && db.sql("SELECT id FROM support.ticket WHERE id=:id AND queue_id IN (:groups)")
                                .param("id", ticket)
                                .param("groups", groups)
                                .query(UUID.class)
                                .optional()
                                .isPresent());
        if (!exists) throw new NotFoundException(null);
        String scope = "history|" + ticket + "|" + session + "|" + (allQueues ? "*" : new TreeSet<>(groups));
        var cursor = decode(scope, token);
        long total =
                db.sql("SELECT count(*) FROM support.workflow_change WHERE ticket_id=?")
                        .param(ticket)
                        .query(Long.class)
                        .single();
        String incidentJoin =
                allQueues
                        ? "LEFT JOIN support.incident i ON i.id=w.incident_id"
                        : "LEFT JOIN support.incident i ON i.id=w.incident_id AND "
                                + TicketWorkflow.VISIBLE_INCIDENT;
        var q =
                db.sql(
                                """
SELECT w.*,i.id AS visible_incident,i.code AS visible_incident_code,i.title AS visible_incident_title,
       r.channel,r.source_reference,r.received_at,r.due_at,r.rule_version,
       r.responded_at,r.response_reference FROM support.workflow_change w
LEFT JOIN support.channel_receipt r ON r.id=w.id OR r.response_change_id=w.id
"""
                                        + incidentJoin
                                        + " WHERE w.ticket_id=:ticket"
                                        + (cursor == null
                                                ? ""
                                                : " AND w.ticket_version<(SELECT ticket_version"
                                                        + " FROM support.workflow_change WHERE"
                                                        + " id=:cursor AND ticket_id=:ticket)")
                                        + " ORDER BY w.ticket_version DESC LIMIT :n")
                        .param("ticket", ticket)
                        .param("n", size + 1);
        if (!allQueues) q = q.params(TicketWorkflow.visibility(session, groups));
        if (cursor != null) q = q.param("cursor", cursor);
        var rows =
                q.query(
                                (r, i) -> {
                                    Instant receipt = time(r, "received_at");
                                    return new History(
                                            uuid(r, "id"),
                                            r.getLong("ticket_version"),
                                            r.getLong("scope_version"),
                                            Action.valueOf(r.getString("action")),
                                            new Recipient(
                                                    Realm.valueOf(r.getString("actor_realm")),
                                                    uuid(r, "actor_id")),
                                            uuid(r, "queue_id"),
                                            uuid(r, "visible_incident"),
                                            r.getString("visible_incident_code"),
                                            r.getString("visible_incident_title"),
                                            r.getString("reason"),
                                            time(r, "occurred_at"),
                                            r.getString("channel"),
                                            r.getString("source_reference"),
                                            receipt,
                                            time(r, "due_at"),
                                            r.getString("rule_version"),
                                            time(r, "responded_at"),
                                            r.getString("response_reference"));
                                })
                        .list();
        return new Page<>(
                rows.stream().limit(size).toList(),
                total,
                rows.size() > size ? encode(scope, rows.get(size - 1).transitionId()) : null);
    }

    private static String encode(String scope, UUID id) {
        UUID tag = UUID.nameUUIDFromBytes((scope + "|" + id).getBytes(StandardCharsets.UTF_8));
        return Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(
                        ByteBuffer.allocate(32)
                                .putLong(id.getMostSignificantBits())
                                .putLong(id.getLeastSignificantBits())
                                .putLong(tag.getMostSignificantBits())
                                .putLong(tag.getLeastSignificantBits())
                                .array());
    }

    private static UUID decode(String scope, String token) {
        if (token == null) return null;
        var id = cursorId(token);
        if (!encode(scope, id).equals(token)) throw invalid();
        return id;
    }

    private static UUID cursorId(String token) {
        try {
            var raw = Base64.getUrlDecoder().decode(token);
            if (raw.length != 32) throw invalid();
            var buf = ByteBuffer.wrap(raw);
            return new UUID(buf.getLong(), buf.getLong());
        } catch (IllegalArgumentException ex) {
            throw invalid();
        }
    }
}
