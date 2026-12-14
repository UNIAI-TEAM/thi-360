package vn.unicom.thi360.identity.application.scope;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Predicate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.audit.spi.AuditActorType;
import vn.unicom.thi360.audit.spi.AuditEvent;
import vn.unicom.thi360.audit.spi.AuditRecorder;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.identity.spi.OperationsAccess.MetricGroup;
import vn.unicom.thi360.identity.spi.Permission;
import vn.unicom.thi360.shared.api.ForbiddenException;
import vn.unicom.thi360.shared.security.CurrentUser;
import vn.unicom.thi360.shared.security.Realm;

@Service
@Transactional
public class OperationsScopeAdministration {

    public static final String CODE_TARGET_INACTIVE = "OPS_SCOPE_TARGET_INACTIVE";
    public static final String CODE_SUPPORT_GROUP_INACTIVE = "SUPPORT_GROUP_INACTIVE";

    public enum Change { GRANT, REVOKE }

    public enum ScopeChange { CHANGED, UNCHANGED }

    public record ActorRef(Realm realm, UUID principalId, String username, String sessionId) {
        public ActorRef {
            Objects.requireNonNull(realm, "realm must not be null");
            Objects.requireNonNull(principalId, "principalId must not be null");
            if (sessionId == null || sessionId.isBlank()) {
                throw new IllegalArgumentException("sessionId must not be blank");
            }
        }

        public static ActorRef from(CurrentUser user, String sessionId) {
            Objects.requireNonNull(user, "user must not be null");
            return new ActorRef(user.realm(), user.id(), user.username(), sessionId);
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

    private final OperationsAccess access;
    private final ScopeGrantAuthorities authorities;
    private final JdbcTemplate jdbc;
    private final AuditRecorder audit;

    public OperationsScopeAdministration(OperationsAccess access, ScopeGrantAuthorities authorities,
            JdbcTemplate jdbc, AuditRecorder audit) {
        this.access = access;
        this.authorities = authorities;
        this.jdbc = jdbc;
        this.audit = audit;
    }

    public ScopeChange grant(ActorRef actor, UUID targetUserId, ScopeKey key, String reason) {
        return applyLegacy(actor, targetUserId, key, Change.GRANT, reason);
    }

    public ScopeChange revoke(ActorRef actor, UUID targetUserId, ScopeKey key, String reason) {
        return applyLegacy(actor, targetUserId, key, Change.REVOKE, reason);
    }

    private ScopeChange applyLegacy(ActorRef actor, UUID targetUserId, ScopeKey key, Change change, String reason) {
        Objects.requireNonNull(actor);
        Objects.requireNonNull(targetUserId);
        Objects.requireNonNull(key);
        String kind;
        String groupKey;
        Predicate<ScopeGrantAuthorities.Authority> covers;
        switch (key) {
            case QueueScope queue -> {
                kind = "QUEUE";
                groupKey = queue.groupId().toString();
                covers = authority -> authority.queues().contains(queue.groupId());
            }
            case MetricScope metric -> {
                kind = "METRIC";
                groupKey = metric.group().name();
                covers = authority -> authority.metrics().contains(metric.group());
            }
        }
        if ((actor.realm() == Realm.APP && actor.principalId().equals(targetUserId))
                || authorities.scopeAdministrators().stream().noneMatch(authority ->
                        authority.realm() == actor.realm()
                                && authority.principalId().equals(actor.principalId())
                                && covers.test(authority))) {
            throw new ForbiddenException();
        }
        int rows = change == Change.GRANT
                ? jdbc.update(
                        "INSERT INTO identity.ops_group_grant (realm, principal_id, kind, group_key) VALUES ('APP',?,?,?) ON CONFLICT DO NOTHING",
                        targetUserId, kind, groupKey)
                : jdbc.update(
                        "DELETE FROM identity.ops_group_grant WHERE realm = 'APP' AND principal_id = ? AND kind = ? AND group_key = ?",
                        targetUserId, kind, groupKey);
        return rows > 0 ? ScopeChange.CHANGED : ScopeChange.UNCHANGED;
    }

    public void queue(Realm realm, UUID principalId, UUID queue, Change change, String reason) {
        update(realm, principalId, "QUEUE", queue.toString(), Permission.SUPPORT_VIEW, change, reason,
                authority -> authority.queues().contains(queue));
    }

    public void metric(Realm realm, UUID principalId, MetricGroup metric, Change change, String reason) {
        update(realm, principalId, "METRIC", metric.name(), Permission.REPORT_VIEW, change, reason,
                authority -> authority.metrics().contains(metric));
    }

    private void update(Realm realm, UUID principalId, String kind, String key, Permission permission,
            Change change, String reason, Predicate<ScopeGrantAuthorities.Authority> covers) {
        Objects.requireNonNull(change);
        Objects.requireNonNull(realm);
        Objects.requireNonNull(principalId);
        if (reason == null || reason.isBlank() || reason.length() > 500) {
            throw new IllegalArgumentException("A scope change requires a reason (1–500 characters)");
        }
        var actor = access.currentSession();
        if ((actor.realm() == realm && actor.principalId().equals(principalId))
                || authorities.scopeAdministrators().stream().noneMatch(authority ->
                    authority.realm() == actor.realm() && authority.principalId().equals(actor.principalId())
                            && covers.test(authority))) {
            throw new ForbiddenException();
        }
        access.requirePermission(actor, Permission.USER_ASSIGN);
        access.requirePermission(actor, permission);
        if (change == Change.GRANT) {
            String target = realm == Realm.MASTER
                    ? "SELECT id FROM identity.platform_admin WHERE id = ? FOR SHARE"
                    : "SELECT id FROM identity.user_account WHERE id = ? AND status = 2 AND deleted_at IS NULL FOR SHARE";
            if (jdbc.queryForList(target, UUID.class, principalId).isEmpty()) {
                throw new ForbiddenException();
            }
        }
        String sql = switch (change) {
            case GRANT -> """
                    INSERT INTO identity.ops_group_grant (realm, principal_id, kind, group_key)
                    VALUES (?,?,?,?) ON CONFLICT DO NOTHING
                    """;
            case REVOKE -> """
                    DELETE FROM identity.ops_group_grant WHERE realm = ? AND principal_id = ?
                    AND kind = ? AND group_key = ?
                    """;
        };
        if (jdbc.update(sql, realm.name(), principalId, kind, key) > 0) {
            audit.record(AuditEvent.builder("identity", "OPS_SCOPE_" + change.name())
                    .target("PRINCIPAL", principalId.toString(), null)
                    .after(Map.of("realm", realm.name(), "kind", kind, "group", key))
                    .reason(reason.strip())
                    .actor(actor.principalId(), null, null,
                            actor.realm() == Realm.MASTER ? AuditActorType.PLATFORM : AuditActorType.USER)
                    .build());
        }
    }
}
