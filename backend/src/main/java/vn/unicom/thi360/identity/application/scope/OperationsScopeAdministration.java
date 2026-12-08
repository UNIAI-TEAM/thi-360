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
import vn.unicom.thi360.shared.security.Realm;

@Service
@Transactional
public class OperationsScopeAdministration {

    public enum Change { GRANT, REVOKE }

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
