package vn.unicom.thi360.identity.application.scope;

import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.identity.application.AuthzSnapshotService;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.identity.spi.Permission;
import vn.unicom.thi360.identity.spi.QueueRecipientEligibility;
import vn.unicom.thi360.shared.api.ForbiddenException;
import vn.unicom.thi360.shared.api.UnauthenticatedException;
import vn.unicom.thi360.shared.security.CurrentUser;
import vn.unicom.thi360.shared.security.CurrentUserProvider;
import vn.unicom.thi360.shared.security.PermissionSet;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.shared.security.SessionStore;

@Service
@Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW, isolation = Isolation.REPEATABLE_READ)
public class LiveOperationsAccess implements OperationsAccess, QueueRecipientEligibility {

    private static final Set<Permission> QUEUE_MODIFY = Set.of(Permission.SUPPORT_VIEW, Permission.SUPPORT_MODIFY);

    private final CurrentUserProvider current;
    private final SessionStore sessions;
    private final JdbcTemplate jdbc;
    private final AuthzSnapshotService authz;

    public LiveOperationsAccess(CurrentUserProvider current, SessionStore sessions, JdbcTemplate jdbc,
            AuthzSnapshotService authz) {
        this.current = current;
        this.sessions = sessions;
        this.jdbc = jdbc;
        this.authz = authz;
    }

    @Override
    public Session currentSession() {
        CurrentUser user = current.requireCurrentUser();
        Session session = new Session(user.id(), user.realm(),
                current.getCurrentSessionId().orElseThrow(UnauthenticatedException::new));
        requireLive(session);
        return session;
    }

    @Override
    public void requirePermission(Session session, Permission permission) {
        if (!permissions(session).hasCode(permission.code())) {
            throw new ForbiddenException();
        }
    }

    @Override
    public long scopeVersion(Session session) {
        requireLive(session);
        return version(session);
    }

    @Override
    public Set<UUID> queues(Session session, QueueAction action) {
        var needed = switch (action) {
            case VIEW -> Set.of(Permission.SUPPORT_VIEW);
            case MODIFY -> QUEUE_MODIFY;
        };
        if (!hasAll(session, needed)) {
            throw new ForbiddenException();
        }
        return Set.copyOf(jdbc.queryForList("""
                SELECT group_key::uuid FROM identity.ops_group_grant
                WHERE realm = ? AND principal_id = ? AND kind = 'QUEUE'
                """, UUID.class, session.realm().name(), session.principalId()));
    }

    @Override
    public boolean isEligible(UUID destinationQueueId, Realm recipientRealm, UUID recipientId) {
        if (destinationQueueId == null || recipientRealm == null || recipientId == null
                || !activePrincipal(recipientRealm, recipientId)) {
            return false;
        }
        PermissionSet live = principalPermissions(recipientRealm, recipientId);
        return QUEUE_MODIFY.stream().allMatch(p -> live.hasCode(p.code()))
                && Boolean.TRUE.equals(jdbc.queryForObject("""
                        SELECT EXISTS (SELECT 1 FROM identity.ops_group_grant
                            WHERE realm = ? AND principal_id = ? AND kind = 'QUEUE' AND group_key = ?)
                        """, Boolean.class, recipientRealm.name(), recipientId, destinationQueueId.toString()));
    }

    @Override
    public Set<MetricGroup> reportGroups(Session session) {
        requirePermission(session, Permission.REPORT_VIEW);
        return metrics(session);
    }

    @Override
    public ExportGrant authorizeExport(Session session, Set<MetricGroup> groups, ReportDetail detail) {
        ExportGrant grant = new ExportGrant(session, groups, detail, version(session));
        Set<Permission> required = EnumSet.of(Permission.REPORT_VIEW, Permission.REPORT_EXPORT);
        if (detail == ReportDetail.ORDER_DETAILS) {
            required.add(Permission.ORDER_VIEW);
            if (!grant.groups().equals(Set.of(MetricGroup.COMMERCE))) {
                throw new ForbiddenException();
            }
        }
        if (!hasAll(session, required) || !metrics(session).containsAll(grant.groups())) {
            throw new ForbiddenException();
        }
        return grant;
    }

    @Override
    public void recheckExport(ExportGrant grant) {
        if (!authorizeExport(grant.owner(), grant.groups(), grant.detail()).equals(grant)) {
            throw new ForbiddenException();
        }
    }

    @Override
    public void requireDownload(ExportGrant grant) {
        Session caller = currentSession();
        if (!caller.principalId().equals(grant.owner().principalId()) || caller.realm() != grant.owner().realm()) {
            throw new ForbiddenException();
        }
        recheckExport(grant);
    }

    private Set<MetricGroup> metrics(Session session) {
        return Set.copyOf(jdbc.query("""
                SELECT group_key FROM identity.ops_group_grant
                WHERE realm = ? AND principal_id = ? AND kind = 'METRIC'
                """, (rs, i) -> MetricGroup.valueOf(rs.getString(1)), session.realm().name(), session.principalId()));
    }

    private long version(Session session) {
        return jdbc.queryForObject("""
                SELECT COALESCE((SELECT version FROM identity.ops_scope_version
                                 WHERE realm = ? AND principal_id = ?), 0)
                """, Long.class, session.realm().name(), session.principalId());
    }

    private boolean hasAll(Session session, Set<Permission> required) {
        PermissionSet live = permissions(session);
        return required.stream().allMatch(p -> live.hasCode(p.code()));
    }

    private PermissionSet permissions(Session session) {
        requireLive(session);
        return principalPermissions(session.realm(), session.principalId());
    }

    private PermissionSet principalPermissions(Realm realm, UUID principalId) {
        return realm == Realm.MASTER ? PermissionSet.all() : authz.currentManagePermissions(principalId);
    }

    private void requireLive(Session session) {
        if (!sessions.existsForUser(session.sessionId(), session.principalId(), session.realm())
                || !activePrincipal(session.realm(), session.principalId())) {
            throw new ForbiddenException();
        }
    }

    private boolean activePrincipal(Realm realm, UUID principalId) {
        String active = realm == Realm.MASTER
                ? "SELECT EXISTS (SELECT 1 FROM identity.platform_admin WHERE id = ?)"
                : "SELECT EXISTS (SELECT 1 FROM identity.user_account WHERE id = ? AND status = 2 AND deleted_at IS NULL)";
        return Boolean.TRUE.equals(jdbc.queryForObject(active, Boolean.class, principalId));
    }
}
