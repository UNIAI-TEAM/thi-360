package vn.unicom.thi360.audit.trace;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.springframework.data.domain.Sort;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import vn.unicom.thi360.audit.api.AuditEventResponse;
import vn.unicom.thi360.audit.spi.AuditActorType;
import vn.unicom.thi360.audit.spi.AuditOutcome;

@Repository
class DirectAuditStore {
    static final int BATCH = 256;
    private static final String SUMMARY =
            "id, occurred_at, actor_id, actor_username, actor_type, module, action, target_type, target_id, target_label, outcome, trace_id";
    private static final Map<String, String> SORT =
            Map.of("occurredAt", "occurred_at", "action", "action", "module", "module");
    private static final TypeReference<Map<String, Object>> JSON_MAP = new TypeReference<>() {};
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper json;

    DirectAuditStore(DataSource source, ObjectMapper json) {
        var streaming = new JdbcTemplate(source);
        streaming.setFetchSize(BATCH);
        jdbc = new NamedParameterJdbcTemplate(streaming);
        this.json = json;
    }

    record ScopeCount(String module, String action, String targetType, String targetId,
                      String key, long events) implements AuditSubject {}
    private record MatchQuery(String sql, MapSqlParameterSource params) {}

    // Ticket/incident visibility depends on the live target binding. For all other targets
    // scope only distinguishes null, the requested account, and a non-null unrelated ID.
    private static final String SCOPE_TARGET = """
            CASE WHEN target_type IN ('TICKET','INCIDENT') OR target_id=:scopeAccount THEN target_id
                 WHEN target_id IS NOT NULL THEN '' END""";
    private static final String SCOPE_COLUMNS = "module,action,target_type,scope_target";
    // The database generates and compares the same tuple on both sides. JSON quoting preserves
    // nulls, case and arbitrary punctuation without reserving a magic target value.
    private static final String SCOPE_KEY = "jsonb_build_array(" + SCOPE_COLUMNS + ")::text";

    Stream<ScopeCount> scopeCounts(DirectAuditReader.Filters f, boolean archive, DirectAuditReader.BoundTarget target) {
        var q = matching(f, archive, target);
        return jdbc.queryForStream("SELECT " + SCOPE_COLUMNS + ", " + SCOPE_KEY + ", count(*) FROM ("
                        + q.sql() + ") matched GROUP BY " + SCOPE_COLUMNS, q.params(),
                (r,n) -> new ScopeCount(r.getString(1),r.getString(2),r.getString(3),r.getString(4),
                        r.getString(5),r.getLong(6)));
    }

    List<AuditEventSummary> scopedPage(DirectAuditReader.Filters f, boolean archive, DirectAuditReader.BoundTarget target,
                                       Pageable page, List<String> keys, boolean exclude) {
        if (keys.isEmpty() && !exclude) return List.of();
        var q = matching(f, archive, target);
        String predicate = keys.isEmpty() ? "" : " WHERE " + SCOPE_KEY + (exclude ? " NOT IN" : " IN") + " (:keys)";
        return jdbc.query("SELECT " + SUMMARY + " FROM (" + q.sql() + ") matched" + predicate
                        + order(page.getSort()) + " LIMIT :size OFFSET :offset",
                q.params().addValue("keys",keys).addValue("size",page.getPageSize()).addValue("offset",page.getOffset()),
                DirectAuditStore::summary);
    }

    Stream<AuditEventSummary> candidates(DirectAuditReader.Filters f, boolean archive, Sort sort, DirectAuditReader.BoundTarget target) {
        var q = matching(f, archive, target);
        return jdbc.queryForStream(q.sql() + order(sort), q.params(), DirectAuditStore::summary);
    }

    private static MatchQuery matching(DirectAuditReader.Filters f, boolean archive, DirectAuditReader.BoundTarget target) {
        var c = f.direct();
        var where = new ArrayList<String>();
        var params = new MapSqlParameterSource();
        addIgnoreCase(where, params, "target_type", c.targetType());
        if (target == null || !target.replacesTypedCode()) {
            add(where, params, "target_id", "=", c.targetId());
        }
        if (target != null) {
            where.add(target.kind() == DirectAuditReader.Kind.ORDER
                    ? "target_type IN ('ORDER','PURCHASE_ORDER')" : "target_type = 'PAYMENT'");
            add(where, params, "target_id", "=", target.id().toString());
        }
        add(where, params, "actor_id", "=", c.actorId());
        addIgnoreCase(where, params, "action", c.action());
        addIgnoreCase(where, params, "module", f.module());
        add(where, params, "trace_id", "=", f.correlationId());
        add(where, params, "actor_type", "=", f.actorType() == null ? null : f.actorType().code());
        add(where, params, "outcome", "=", f.outcome() == null ? null : f.outcome().code());
        if (c.from() != null) {
            add(where, params, "occurred_at", ">=", Timestamp.from(c.from()));
        }
        if (c.to() != null) {
            add(where, params, "occurred_at", "<=", Timestamp.from(c.to()));
        }
        String columns=SUMMARY;
        if (f.targetVersion()!=null) {
            boolean exam="exam".equalsIgnoreCase(c.targetType());
            columns += exam ? ", after->>'version' AS direct_version" : ", after->>'versionId' AS direct_version";
            where.add(exam ? "LOWER(module)='exam' AND action='EXAM.PUBLISH'" : "LOWER(module)='attempt' AND action='SCORE_CORRECTED'");
            where.add("direct_version=:version");
            params.addValue("version",f.targetVersion());
        }
        params.addValue("scopeAccount",f.relatedAccountId()==null ? null : f.relatedAccountId().toString());
        return new MatchQuery("SELECT candidates.*, " + SCOPE_TARGET + " AS scope_target FROM ("
                + select(columns, archive) + ") AS candidates"
                + (where.isEmpty() ? "" : " WHERE " + String.join(" AND ", where)), params);
    }

    private static String order(Sort sort) {
        var order = new ArrayList<String>();
        sort.forEach(o -> {
            String column = SORT.get(o.getProperty());
            if (column == null) throw new IllegalArgumentException("Unsupported audit sort field");
            order.add(column + (o.isAscending() ? " ASC" : " DESC"));
        });
        if (order.isEmpty()) order.add("occurred_at DESC");
        order.add("id DESC");
        return " ORDER BY " + String.join(", ", order);
    }

    private static void add(List<String> predicates, MapSqlParameterSource params, String column,
            String operator, Object value) {
        if (value == null || (value instanceof String s && s.isBlank())) {
            return;
        }
        String key = "p" + predicates.size();
        predicates.add(column + " " + operator + " :" + key);
        params.addValue(key, value instanceof String s ? s.trim() : value);
    }

    private static void addIgnoreCase(List<String> predicates, MapSqlParameterSource params, String column,
            String value) {
        if (value == null || value.isBlank()) {
            return;
        }
        String key = "p" + predicates.size();
        predicates.add("LOWER(" + column + ") = LOWER(:" + key + ")");
        params.addValue(key, value.trim());
    }

    Optional<AuditEventSummary> byId(UUID id) {
        return jdbc.query(select(SUMMARY, true) + " WHERE id = :id", Map.of("id", id), DirectAuditStore::summary)
                .stream().reduce((first, duplicate) -> { throw new IllegalStateException("Duplicate audit event ID"); });
    }

    enum PathSource {
        PURCHASE("commerce","GRANT_CREATED","GRANT","orderId"),
        CLASS("commerce","CLASS_GRANT_CREATED","GRANT","assignmentId"),
        ROOM("commerce","CLASS_EXAM_ASSIGNED","CLASS_EXAM_ASSIGNMENT","classId"),
        COMP("attempt","ATTEMPT_COMPENSATED","ATTEMPT","grantId"),
        REQUEST("commerce","REFUND_REQUESTED","REFUND","sourceResultId"),
        REJECT("commerce","REFUND_REJECTED","REFUND","sourceResultId"),
        CONFIRM("commerce","REFUND_CONFIRMED","REFUND","sourceResultId"),
        REVERSE("commerce","REFUND_REVERSED","REFUND","sourceResultId"),
        REVOKE("commerce","GRANT_REVOKED","GRANT","refundId");

        final String module, action, target, field;
        PathSource(String module,String action,String target,String field) {
            this.module=module; this.action=action; this.target=target; this.field=field;
        }
    }
    record PathRow(UUID event, UUID target, UUID linked, UUID room, UUID order, UUID payment,
                   UUID original, UUID corrected, UUID decision) {}

    List<PathRow> paths(PathSource s, boolean byTarget, UUID id, UUID after, int limit) {
        String cols = "id,occurred_at,module,action,target_type,target_id,outcome,after";
        String key = byTarget ? "e.target_id" : "e.after->>'"+s.field+"'";
        // ATTEMPT_COMPENSATED is an ordinary writer event, without a transition claim.
        String transition = s == PathSource.COMP ? "" : " AND t.transition_key=e.action||':'||"
                + (s == PathSource.REVERSE ? "(e.after->>'sourceResultId')" :
                    s == PathSource.REVOKE ? "(e.after->>'refundId')" : "e.target_id");
        String sql = "SELECT e.id,e.target_id,e.after->>'"+s.field+"',e.after->>'classId',"
                + "e.after->>'orderId',e.after->>'paymentId',e.after->>'originalMoneyTransitionId',t.corrects_event_id,e.after->>'decisionId' "
                + "FROM ("+select(cols,true)+") e LEFT JOIN audit.operation_transition t ON t.event_id=e.id "
                + "AND t.occurred_at=e.occurred_at AND t.module=e.module AND t.target_type=e.target_type "
                + "AND CAST(t.target_id AS text)=e.target_id WHERE e.module=:module AND e.action=:action "
                + "AND e.target_type=:type AND e.outcome=:success AND "+key+"=:id"+transition
                + (after==null ? "" : " AND e.id>:after")+" ORDER BY e.id LIMIT :limit";
        return jdbc.query(sql,new MapSqlParameterSource().addValue("module",s.module).addValue("action",s.action)
                .addValue("type",s.target).addValue("success",AuditOutcome.SUCCESS.code()).addValue("id",id.toString())
                .addValue("after",after).addValue("limit",limit),(r,n)-> new PathRow(r.getObject(1,UUID.class),
                AuditEventScope.exactUuid(r.getString(2)),AuditEventScope.exactUuid(r.getString(3)),
                AuditEventScope.exactUuid(r.getString(4)),AuditEventScope.exactUuid(r.getString(5)),
                AuditEventScope.exactUuid(r.getString(6)),AuditEventScope.exactUuid(r.getString(7)),r.getObject(8,UUID.class),AuditEventScope.exactUuid(r.getString(9))));
    }

    record IssuanceKeys(UUID paymentId, UUID orderId) {}

    List<UUID> issuanceEventsForPayment(UUID payment, UUID after, int size) {
        return jdbc.query(select("id,module,action,target_type,outcome,after->>'sourcePaymentId' AS payment_key", true)
                + " WHERE module='commerce' AND action='GRANT_CREATED' AND target_type='GRANT'"
                + " AND outcome=:success AND payment_key=:payment" + (after == null ? "" : " AND id>:after")
                + " ORDER BY id LIMIT :size", new MapSqlParameterSource().addValue("payment", payment.toString())
                        .addValue("after", after).addValue("size", size).addValue("success", AuditOutcome.SUCCESS.code()),
                (rs, n) -> rs.getObject("id", UUID.class));
    }

    Optional<UUID> issuanceEvent(UUID grant) {
        return jdbc.query("SELECT event_id FROM audit.operation_transition WHERE module='commerce' AND target_type='GRANT'"
                + " AND target_id=:grant AND transition_key=:key", Map.of("grant",grant,"key","GRANT_CREATED:"+grant),
                (rs,n) -> rs.getObject("event_id",UUID.class)).stream().findFirst();
    }

    Optional<UUID> correctionPublication(AuditEventSummary result, UUID attempt) {
        return jdbc.query("SELECT target_id,transition_key FROM audit.operation_transition"
                + " WHERE event_id=:event AND occurred_at=:at AND module='attempt' AND target_type='RESULT' AND target_id=:attempt",
                Map.of("event", result.id(), "at", Timestamp.from(result.occurredAt()), "attempt", attempt),
                (rs, n) -> rs.getString("transition_key")).stream().findFirst()
                .filter(key -> key.startsWith("SCORE_CORRECTED:")).map(key -> AuditEventScope.exactUuid(key.substring(16)));
    }

    Optional<IssuanceKeys> recordedIssuance(UUID event, UUID grant, java.time.Instant occurredAt) {
        String fields = "id, occurred_at, module, action, target_type, target_id, outcome,"
                + " after->>'sourcePaymentId' AS payment_key, after->>'orderId' AS order_key";
        return jdbc.query(select(fields, true) + """
                 WHERE id=:event AND occurred_at=:at AND module='commerce' AND action='GRANT_CREATED'
                   AND target_type='GRANT' AND target_id=:grant AND outcome=:success
                   AND EXISTS (SELECT 1 FROM audit.operation_transition t
                     WHERE t.event_id=events.id AND t.occurred_at=events.occurred_at
                       AND t.module=events.module AND t.target_type=events.target_type
                       AND t.target_id=:grantUuid AND t.transition_key=:transition)
                """, Map.of("event", event, "at", Timestamp.from(occurredAt), "grant", grant.toString(),
                        "grantUuid", grant, "transition", "GRANT_CREATED:" + grant,
                        "success", AuditOutcome.SUCCESS.code()), (rs, n) -> new IssuanceKeys(
                                AuditEventScope.exactUuid(rs.getString("payment_key")),
                                AuditEventScope.exactUuid(rs.getString("order_key"))))
                .stream().reduce((a, b) -> { throw new IllegalStateException("Duplicate issuance event"); })
                .filter(keys -> keys.paymentId() != null && keys.orderId() != null);
    }

    record TicketPointers(UUID eventId, String action, UUID teamId, UUID changeId) {}

    List<TicketPointers> ticketPointers(UUID ticket, List<UUID> visibleIds, boolean archive) {
        if (visibleIds.isEmpty()) return List.of();
        String fields = "id, occurred_at, action, target_id, module, target_type,"
                + " after->>'ticketId' AS recorded_ticket, after->>'teamId' AS team,"
                + " after->>'sourceResultId' AS result";
        return jdbc.query("SELECT e.id,e.action,e.team,e.result FROM (" + select(fields, archive)
                + ") e JOIN audit.operation_transition t ON t.event_id=e.id AND t.occurred_at=e.occurred_at"
                + " AND t.target_id=:ticket AND t.module=e.module AND t.target_type=e.target_type"
                + " WHERE e.id IN (:ids) AND e.module='support' AND e.target_type='TICKET' AND e.target_id=:text"
                + " AND ((e.action='TICKET_RECEIVED' AND e.recorded_ticket=e.target_id)"
                + " OR (e.action IN ('TICKET_INVESTIGATED','TICKET_CHANNEL_RECORDED','TICKET_TECHNICAL_RESPONSE','TICKET_CLOCK_ATTESTED')"
                + " AND t.transition_key=e.action||':'||e.result))",
                Map.of("ids",visibleIds,"ticket",ticket,"text",ticket.toString()), (r,n) -> new TicketPointers(
                        r.getObject("id",UUID.class),r.getString("action"),AuditEventScope.exactUuid(r.getString("team")),
                        AuditEventScope.exactUuid(r.getString("result"))));
    }

    private static String select(String columns, boolean archive) {
        String hot = "SELECT " + columns + " FROM audit.audit_event";
        return archive ? "SELECT * FROM (" + hot + " UNION ALL SELECT " + columns
                + " FROM audit.audit_event_archive) AS events" : hot;
    }

    private static AuditEventSummary summary(ResultSet rs, int index) throws SQLException {
        return new AuditEventSummary(rs.getObject("id", UUID.class), rs.getObject("occurred_at", OffsetDateTime.class)
                .toInstant(), rs.getObject("actor_id", UUID.class), rs.getString("actor_username"),
                AuditActorType.fromCode(rs.getInt("actor_type")),
                rs.getString("module"), rs.getString("action"), rs.getString("target_type"), rs.getString("target_id"),
                rs.getString("target_label"),
                AuditOutcome.fromCode(rs.getInt("outcome")), rs.getString("trace_id"));
    }

    record PublishedFields(String username, List<String> roles, String label, Map<String, Object> before,
            Map<String, Object> after, String reason, String errorCode, String ip) {
        AuditEventResponse with(AuditEventSummary r) {
            String resolvedActor = r.actorType() == AuditActorType.SYSTEM ? null
                    : (r.actorUsername() != null ? r.actorUsername() : username);
            String resolvedLabel = r.targetLabel() != null ? r.targetLabel() : label;
            return new AuditEventResponse(r.id(), r.occurredAt(), r.actorId(), resolvedActor, roles, r.actorType(),
                    r.module(), r.action(), r.targetType(), r.targetId(), resolvedLabel, before, after, reason, r.outcome(),
                    errorCode, r.traceId(), ip);
        }
    }

    // Compatibility with the P10 list: fetch its historical payload only for the authorized page of legacy IDs.
    Map<UUID, PublishedFields> publishedFields(List<UUID> ids, boolean archive) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        String fields = "id, actor_username, actor_roles, target_label, before, after, reason, error_code, ip";
        return jdbc.query(select(fields, archive) + " WHERE id IN (:ids)", Map.of("ids", ids),
                (ResultSetExtractor<Map<UUID, PublishedFields>>) rs -> {
                    var result = new HashMap<UUID, PublishedFields>();
                    while (rs.next()) {
                        result.put(rs.getObject("id", UUID.class), new PublishedFields(rs.getString("actor_username"),
                                roles(rs.getArray("actor_roles")), rs.getString("target_label"), map(rs, "before"),
                                map(rs, "after"), rs.getString("reason"), rs.getString("error_code"), rs.getString("ip")));
                    }
                    return result;
                });
    }

    private Map<String, Object> map(ResultSet rs, String field) throws SQLException {
        String value = rs.getString(field);
        try {
            return value == null ? null : json.readValue(value, JSON_MAP);
        } catch (JsonProcessingException ex) {
            throw new SQLException("Invalid stored audit fields", ex);
        }
    }

    private static List<String> roles(Array array) throws SQLException {
        if (array == null) {
            return List.of();
        }
        try {
            return List.of((String[]) array.getArray());
        } finally {
            array.free();
        }
    }
}
