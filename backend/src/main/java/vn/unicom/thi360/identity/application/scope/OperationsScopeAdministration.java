package vn.unicom.thi360.identity.application.scope;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.audit.spi.AuditActorType;
import vn.unicom.thi360.audit.spi.AuditEvent;
import vn.unicom.thi360.audit.spi.AuditRecorder;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.identity.spi.OperationsAccess.MetricGroup;
import vn.unicom.thi360.identity.spi.Permission;
import vn.unicom.thi360.identity.spi.SupportGroupDirectory;
import vn.unicom.thi360.identity.spi.SupportGroupInactiveException;
import vn.unicom.thi360.identity.spi.SupportGroupRef;
import vn.unicom.thi360.shared.api.ConflictException;
import vn.unicom.thi360.shared.api.FieldError;
import vn.unicom.thi360.shared.api.ForbiddenException;
import vn.unicom.thi360.shared.api.ValidationException;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.shared.security.SessionStore;
import vn.unicom.thi360.shared.web.AppMessages;

@Service
@Transactional
public class OperationsScopeAdministration {

    public static final String CODE_TARGET_INACTIVE = "OPS_SCOPE_TARGET_INACTIVE";

    private static final int MAX_REASON_LENGTH = 500;
    private static final int ACTIVE_USER_STATUS = 2;
    private static final String LOCK_ACTOR_PERMISSIONS_SQL =
            """
            WITH active_roles AS (
                SELECT r.id, r.access
                FROM identity.user_role ur
                JOIN identity.role r ON r.id = ur.role_id
                WHERE ur.user_id = ?
                  AND r.status = 1
                ORDER BY r.id FOR SHARE OF r, ur
            ),
            has_manage AS (
                SELECT EXISTS (SELECT 1 FROM active_roles WHERE access = 1) AS is_manage
            ),
            role_codes AS (
                SELECT p.code
                FROM active_roles ar
                JOIN identity.role_permission rp ON rp.role_id = ar.id
                JOIN identity.permission p ON p.id = rp.permission_id
                WHERE p.code IN (?, ?, ?)
                ORDER BY rp.role_id, p.id FOR SHARE OF rp, p
            ),
            direct_codes AS (
                SELECT p.code
                FROM identity.user_permission up
                JOIN identity.permission p ON p.id = up.permission_id
                CROSS JOIN has_manage hm
                WHERE up.user_id = ?
                  AND hm.is_manage = true
                  AND p.code IN (?, ?, ?)
                ORDER BY p.id FOR SHARE OF up, p
            ),
            effective_codes AS (
                SELECT code FROM role_codes UNION SELECT code FROM direct_codes
            )
            SELECT (SELECT is_manage FROM has_manage) AS is_manage,
                   ec.code
            FROM (SELECT NULL::text AS code) dummy
            LEFT JOIN effective_codes ec ON true
            """;

    public enum ScopeChange { CHANGED, UNCHANGED }

    public record ActorRef(Realm realm, UUID principalId, String username, String sessionId) {
        public ActorRef {
            Objects.requireNonNull(realm, "realm must not be null");
            Objects.requireNonNull(principalId, "principalId must not be null");
            if (sessionId == null || sessionId.isBlank()) {
                throw new IllegalArgumentException("sessionId must not be blank");
            }
        }

        public static ActorRef from(OperationsAccess.Session session, String username) {
            Objects.requireNonNull(session, "session must not be null");
            return new ActorRef(session.realm(), session.principalId(), username, session.sessionId());
        }
    }

    public sealed interface ScopeKey permits QueueScope, MetricScope {}

    public record QueueScope(UUID groupId) implements ScopeKey {
        public QueueScope {
            Objects.requireNonNull(groupId, "groupId must not be null");
        }
    }

    public record MetricScope(MetricGroup group) implements ScopeKey {
        public MetricScope {
            Objects.requireNonNull(group, "group must not be null");
        }
    }

    private enum Operation { GRANT, REVOKE }

    private record ScopePolicy(
            String kind, String groupKey, Permission viewPermission, Permission managePermission) {
        static ScopePolicy of(ScopeKey key) {
            return switch (key) {
                case QueueScope queue -> new ScopePolicy(
                        "QUEUE", queue.groupId().toString(), Permission.SUPPORT_VIEW, Permission.SUPPORT_MANAGE);
                case MetricScope metric -> new ScopePolicy(
                        "METRIC", metric.group().name(), Permission.REPORT_VIEW, Permission.REPORT_MANAGE);
            };
        }
    }

    private record TargetAccount(String username, boolean active) {}

    private record GroupNames(String nameVi, String nameEn) {}

    private final JdbcTemplate jdbc;
    private final SessionStore sessions;
    private final AuditRecorder audit;
    private final AppMessages messages;
    private final SupportGroupDirectory supportGroups;

    public OperationsScopeAdministration(
            JdbcTemplate jdbc,
            SessionStore sessions,
            AuditRecorder audit,
            AppMessages messages,
            SupportGroupDirectory supportGroups) {
        this.jdbc = Objects.requireNonNull(jdbc);
        this.sessions = Objects.requireNonNull(sessions);
        this.audit = Objects.requireNonNull(audit);
        this.messages = Objects.requireNonNull(messages);
        this.supportGroups = Objects.requireNonNull(supportGroups);
    }

    public ScopeChange grant(ActorRef actor, UUID targetUserId, ScopeKey key, String reason) {
        return apply(actor, targetUserId, key, Operation.GRANT, reason);
    }

    public ScopeChange revoke(ActorRef actor, UUID targetUserId, ScopeKey key, String reason) {
        return apply(actor, targetUserId, key, Operation.REVOKE, reason);
    }

    private ScopeChange apply(
            ActorRef actor, UUID targetUserId, ScopeKey key, Operation op, String rawReason) {
        Objects.requireNonNull(actor, "actor must not be null");
        Objects.requireNonNull(targetUserId, "targetUserId must not be null");
        Objects.requireNonNull(key, "key must not be null");

        String reason = normalizeReason(rawReason);

        if (actor.realm() == Realm.APP && actor.principalId().equals(targetUserId)) {
            throw new ForbiddenException();
        }

        ScopePolicy policy = ScopePolicy.of(key);

        String actorUsername = authorizeActorUnderLock(actor, policy);
        TargetAccount target = lockTargetAccount(targetUserId, op);
        GroupNames groupNames = lockAndResolveGroupNames(key, op);

        int rows = switch (op) {
            case GRANT -> jdbc.update("""
                    INSERT INTO identity.ops_group_grant (realm, principal_id, kind, group_key)
                    VALUES ('APP', ?, ?, ?)
                    ON CONFLICT DO NOTHING
                    """, targetUserId, policy.kind(), policy.groupKey());
            case REVOKE -> jdbc.update("""
                    DELETE FROM identity.ops_group_grant
                    WHERE realm = 'APP' AND principal_id = ? AND kind = ? AND group_key = ?
                    """, targetUserId, policy.kind(), policy.groupKey());
        };
        if (rows == 0) {
            return ScopeChange.UNCHANGED;
        }

        Map<String, Object> details = buildAuditDetails(policy.kind(), key, groupNames, reason);
        AuditEvent.Builder eventBuilder = AuditEvent.builder(
                        "identity", op == Operation.GRANT ? "OPS_SCOPE_GRANT" : "OPS_SCOPE_REVOKE")
                .target("USER", targetUserId.toString(), target != null ? target.username() : null)
                .after(details)
                .reason(reason)
                .actor(
                        actor.principalId(),
                        actorUsername,
                        null,
                        actor.realm() == Realm.MASTER ? AuditActorType.PLATFORM : AuditActorType.USER);
        if (op == Operation.REVOKE) {
            eventBuilder.before(buildAuditState(policy.kind(), key, groupNames));
        }
        audit.record(eventBuilder.build());
        return ScopeChange.CHANGED;
    }

    private String normalizeReason(String rawReason) {
        String trimmed = rawReason == null ? "" : rawReason.strip();
        if (trimmed.isEmpty()) {
            throw new ValidationException(List.of(
                    new FieldError("reason", "NOT_BLANK", messages.get("ops.scope.reason.required"))));
        }
        if (trimmed.length() > MAX_REASON_LENGTH) {
            throw new ValidationException(List.of(
                    new FieldError("reason", "SIZE", messages.get("ops.scope.reason.size"))));
        }
        return trimmed;
    }

    private String authorizeActorUnderLock(ActorRef actor, ScopePolicy policy) {
        String resolvedUsername;
        if (actor.realm() == Realm.MASTER) {
            List<String> rows = jdbc.queryForList(
                    "SELECT username FROM identity.platform_admin WHERE id = ? FOR SHARE",
                    String.class,
                    actor.principalId());
            if (rows.isEmpty()) {
                throw new ForbiddenException();
            }
            resolvedUsername = rows.getFirst();
        } else {
            List<String> rows = jdbc.queryForList("""
                    SELECT username FROM identity.user_account
                    WHERE id = ? AND status = ? AND deleted_at IS NULL
                    FOR SHARE
                    """, String.class, actor.principalId(), ACTIVE_USER_STATUS);
            if (rows.isEmpty()) {
                throw new ForbiddenException();
            }
            resolvedUsername = rows.getFirst();
            Set<String> granted = lockActorManagePermissions(
                    actor.principalId(), Permission.USER_ASSIGN, policy.viewPermission(), policy.managePermission());
            if (!granted.contains(Permission.USER_ASSIGN.code())
                    || !granted.contains(policy.viewPermission().code())) {
                throw new ForbiddenException();
            }
            if (!granted.contains(policy.managePermission().code())) {
                List<Integer> ownedScope = jdbc.queryForList("""
                        SELECT 1 FROM identity.ops_group_grant
                        WHERE realm = 'APP' AND principal_id = ? AND kind = ? AND group_key = ?
                        FOR SHARE
                        """, Integer.class, actor.principalId(), policy.kind(), policy.groupKey());
                if (ownedScope.isEmpty()) {
                    throw new ForbiddenException();
                }
            }
        }
        // Redis cannot join PostgreSQL row locks; verify live session after any lock wait.
        if (!sessions.existsForUser(actor.sessionId(), actor.principalId(), actor.realm())) {
            throw new ForbiddenException();
        }
        return (resolvedUsername != null && !resolvedUsername.isBlank()) ? resolvedUsername : actor.username();
    }

    private Set<String> lockActorManagePermissions(
            UUID userId, Permission first, Permission second, Permission third) {
        boolean[] isManage = {false};
        Set<String> granted = new HashSet<>(3);
        jdbc.query(
                LOCK_ACTOR_PERMISSIONS_SQL,
                rs -> {
                    if (rs.getBoolean("is_manage")) {
                        isManage[0] = true;
                    }
                    String code = rs.getString("code");
                    if (code != null) {
                        granted.add(code);
                    }
                },
                userId,
                first.code(),
                second.code(),
                third.code(),
                userId,
                first.code(),
                second.code(),
                third.code());
        return isManage[0] ? granted : Set.of();
    }

    private TargetAccount lockTargetAccount(UUID targetUserId, Operation op) {
        List<TargetAccount> rows = jdbc.query("""
                SELECT username, status, deleted_at
                FROM identity.user_account
                WHERE id = ?
                FOR SHARE
                """, (rs, i) -> new TargetAccount(
                rs.getString("username"),
                rs.getInt("status") == ACTIVE_USER_STATUS && rs.getTimestamp("deleted_at") == null),
                targetUserId);
        TargetAccount target = rows.isEmpty() ? null : rows.getFirst();
        if (op == Operation.GRANT && (target == null || !target.active())) {
            throw new ConflictException(CODE_TARGET_INACTIVE);
        }
        return target;
    }

    private GroupNames lockAndResolveGroupNames(ScopeKey key, Operation op) {
        return switch (key) {
            case QueueScope queue -> {
                Optional<SupportGroupRef> group = supportGroups.findForShare(queue.groupId());
                if (op == Operation.GRANT && group.filter(SupportGroupRef::active).isEmpty()) {
                    throw new SupportGroupInactiveException();
                }
                yield group
                        .map(ref -> new GroupNames(ref.nameVi(), ref.nameEn()))
                        .orElseGet(() -> new GroupNames(null, null));
            }
            case MetricScope metric -> metricNames(metric.group());
        };
    }

    private static GroupNames metricNames(MetricGroup group) {
        return switch (group) {
            case COMMERCE -> new GroupNames("Giao dịch và cấp lượt", "Sales and grants");
            case EXAM_LEARNING -> new GroupNames("Hoạt động thi", "Exam activity");
            case AI -> new GroupNames("Tác vụ AI", "AI tasks");
            case SUPPORT -> new GroupNames("Hỗ trợ", "Support");
        };
    }

    private static Map<String, Object> buildAuditState(String kind, ScopeKey key, GroupNames names) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("kind", kind);
        switch (key) {
            case QueueScope queue -> map.put("groupId", queue.groupId().toString());
            case MetricScope metric -> map.put("metricGroup", metric.group().name());
        }
        if (names.nameVi() != null) {
            map.put("groupNameVi", names.nameVi());
        }
        if (names.nameEn() != null) {
            map.put("groupNameEn", names.nameEn());
        }
        return map;
    }

    private static Map<String, Object> buildAuditDetails(
            String kind, ScopeKey key, GroupNames names, String reason) {
        Map<String, Object> map = buildAuditState(kind, key, names);
        map.put("reason", reason);
        return map;
    }
}
