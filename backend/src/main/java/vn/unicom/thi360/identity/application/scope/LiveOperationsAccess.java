package vn.unicom.thi360.identity.application.scope;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.identity.application.AuthzSnapshotService;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.identity.spi.Permission;
import vn.unicom.thi360.identity.spi.QueueCommandGuard;
import vn.unicom.thi360.identity.spi.SupportGroupDirectory;
import vn.unicom.thi360.identity.spi.SupportReportScope;
import vn.unicom.thi360.shared.api.ForbiddenException;
import vn.unicom.thi360.shared.api.UnauthenticatedException;
import vn.unicom.thi360.shared.security.CurrentUser;
import vn.unicom.thi360.shared.security.CurrentUserProvider;
import vn.unicom.thi360.shared.security.PermissionSet;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.shared.security.SessionStore;

@Service
@Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW, isolation = Isolation.REPEATABLE_READ)
public class LiveOperationsAccess implements OperationsAccess, QueueCommandGuard, SupportReportScope {

    private static final Set<Permission> QUEUE_MODIFY = Set.of(Permission.SUPPORT_VIEW, Permission.SUPPORT_MODIFY);

    private record Principal(Realm realm, UUID id) {}

    private final CurrentUserProvider current;
    private final SessionStore sessions;
    private final JdbcTemplate jdbc;
    private final AuthzSnapshotService authz;
    private final SupportGroupDirectory supportGroups;

    public LiveOperationsAccess(CurrentUserProvider current, SessionStore sessions, JdbcTemplate jdbc,
            AuthzSnapshotService authz, SupportGroupDirectory supportGroups) {
        this.current = current;
        this.sessions = sessions;
        this.jdbc = jdbc;
        this.authz = authz;
        this.supportGroups = supportGroups;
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
        return queueIds(session);
    }

    private Set<UUID> queueIds(Session session) {
        if (session.realm() == Realm.MASTER) {
            return Set.copyOf(jdbc.queryForList("SELECT id FROM identity.support_group", UUID.class));
        }
        return Set.copyOf(jdbc.queryForList("""
                SELECT group_key::uuid FROM identity.ops_group_grant
                WHERE realm = ? AND principal_id = ? AND kind = 'QUEUE'
                """, UUID.class, session.realm().name(), session.principalId()));
    }

    /** Boolean navigation hints; no queue identifiers, metric groups or subject counts leave the module. */
    public record Navigation(boolean desk, boolean reports, boolean journal) {}

    public Navigation navigation() {
        var session = currentSession();
        var granted = permissions(session);
        boolean platform = session.realm() == Realm.MASTER;
        return new Navigation(granted.hasCode(Permission.SUPPORT_VIEW.code()) && (platform || !queueIds(session).isEmpty()),
                granted.hasCode(Permission.REPORT_VIEW.code()) && !metrics(session).isEmpty(),
                granted.hasCode(Permission.AUDIT_VIEW.code()));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireModify(UUID actorQueueId, Destination destination) {
        CurrentUser user = current.requireCurrentUser();
        Principal actor = new Principal(user.realm(), user.id());
        Map<Principal, Set<UUID>> scopes = new TreeMap<>(Comparator.comparing(Principal::realm)
                .thenComparing(Principal::id));
        addQueue(scopes, actor, actorQueueId);
        UUID newWorkQueueId = switch (destination) {
            case SourceOnly ignored -> null;
            case NewIncident target -> {
                addQueue(scopes, actor, target.queueId());
                yield target.queueId();
            }
            case Unassigned target -> {
                addQueue(scopes, actor, target.queueId());
                yield target.queueId().equals(actorQueueId) ? null : target.queueId();
            }
            case Assigned target -> {
                addQueue(scopes, new Principal(target.recipientRealm(), target.recipientId()), target.queueId());
                yield target.queueId().equals(actorQueueId) ? null : target.queueId();
            }
            case null -> throw new ForbiddenException();
        };
        scopes.forEach((principal, queues) -> {
            if (!activePrincipal(principal.realm(), principal.id(), true)
                    || !queues.stream().allMatch(q -> hasQueue(principal.realm(), principal.id(), q, true))) {
                throw new ForbiddenException();
            }
            if (principal.realm() == Realm.APP) {
                PermissionSet locked = authz.lockQueuePermissions(principal.id());
                if (!QUEUE_MODIFY.stream().allMatch(p -> locked.hasCode(p.code()))) {
                    throw new ForbiddenException();
                }
            }
        });
        // Redis cannot participate in the PostgreSQL row locks; check the actor after any lock wait.
        String sid = current.getCurrentSessionId().orElseThrow(UnauthenticatedException::new);
        if (!sessions.existsForUser(sid, actor.id(), actor.realm())) {
            throw new ForbiddenException();
        }
        if (newWorkQueueId != null) {
            supportGroups.requireActiveForNewWork(newWorkQueueId);
            if (!sessions.existsForUser(sid, actor.id(), actor.realm())) {
                throw new ForbiddenException();
            }
        }
    }

    private static void addQueue(Map<Principal, Set<UUID>> scopes, Principal principal, UUID queue) {
        if (principal.realm() == null || principal.id() == null || queue == null) {
            throw new ForbiddenException();
        }
        scopes.computeIfAbsent(principal, ignored -> new TreeSet<>()).add(queue);
    }

    private boolean hasQueue(Realm realm, UUID id, UUID queue, boolean lock) {
        if (realm == Realm.MASTER) {
            return true;
        }
        return exists("""
                SELECT 1 FROM identity.ops_group_grant
                WHERE realm = ? AND principal_id = ? AND kind = 'QUEUE' AND group_key = ?
                """, lock, realm.name(), id, queue.toString());
    }

    @Override
    public Set<MetricGroup> reportGroups(Session session) {
        requirePermission(session, Permission.REPORT_VIEW);
        return metrics(session);
    }

    @Override
    public Set<UUID> currentAggregateQueueIds() {
        return aggregateQueueIds(currentSession());
    }

    @Override
    public void requireAggregateQueue(Session owner, UUID selectedQueueId) {
        if (selectedQueueId == null || !aggregateQueueIds(owner).contains(selectedQueueId)) {
            throw new ForbiddenException();
        }
    }

    private Set<UUID> aggregateQueueIds(Session owner) {
        if (owner == null || !reportGroups(owner).contains(MetricGroup.SUPPORT)) {
            throw new ForbiddenException();
        }
        return queueIds(owner);
    }

    @Override
    public ExportGrant authorizeExport(Session session, Set<MetricGroup> groups, ReportDetail detail) {
        ExportGrant grant = new ExportGrant(session, groups, detail, version(session));
        Set<Permission> required = EnumSet.of(Permission.REPORT_VIEW, Permission.REPORT_EXPORT);
        Set<MetricGroup> allowed = switch (detail) {
            case TOTALS -> grant.groups();
            case ORDER_DETAILS -> {
                required.add(Permission.ORDER_VIEW);
                yield Set.of(MetricGroup.COMMERCE);
            }
            case TICKET_DETAILS -> {
                required.add(Permission.SUPPORT_VIEW);
                yield Set.of(MetricGroup.SUPPORT);
            }
        };
        if (!grant.groups().equals(allowed)) {
            throw new ForbiddenException();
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

    @Override
    public List<QueueAssigneeCandidate> eligibleAssignees(UUID queueId, String query, int limit) {
        if (queueId == null || limit <= 0) {
            return List.of();
        }
        int capped = Math.clamp(limit, 1, 100);
        String trimmed = query == null || query.isBlank() ? null : query.strip().toLowerCase(Locale.ROOT);
        String pattern = trimmed == null
                ? null
                : "%" + trimmed.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";

        List<QueueAssigneeCandidate> results = new ArrayList<>();
        // APP staff: active user account with QUEUE grant on queueId + live SUPPORT.VIEW & SUPPORT.MODIFY permissions.
        String appSql = """
                SELECT u.id, u.full_name, u.username, u.email, a.asset_id
                FROM identity.ops_group_grant g
                JOIN identity.user_account u ON u.id = g.principal_id
                LEFT JOIN identity.user_avatar a ON a.user_id = u.id
                WHERE g.realm = 'APP'
                  AND g.kind = 'QUEUE'
                  AND g.group_key = ?
                  AND u.status = 2
                  AND u.deleted_at IS NULL
                """
                + (pattern == null
                        ? ""
                        : """
                          AND (u.username_normalized LIKE ? ESCAPE '\\'
                               OR (u.email_normalized IS NOT NULL AND u.email_normalized LIKE ? ESCAPE '\\')
                               OR LOWER(u.full_name) LIKE ? ESCAPE '\\')
                          """)
                + " ORDER BY LOWER(u.full_name) ASC, LOWER(u.username) ASC LIMIT ?";
        Object[] appArgs = pattern == null
                ? new Object[] {queueId.toString(), capped * 2}
                : new Object[] {queueId.toString(), pattern, pattern, pattern, capped * 2};
        var appCandidates = jdbc.query(
                appSql,
                (rs, i) -> {
                    UUID assetId = rs.getObject("asset_id", UUID.class);
                    return new QueueAssigneeCandidate(
                            Realm.APP,
                            rs.getObject("id", UUID.class),
                            rs.getString("full_name"),
                            rs.getString("username"),
                            rs.getString("email"),
                            false,
                            assetId == null ? null : "/api/v1/avatars/" + assetId);
                },
                appArgs);
        for (var candidate : appCandidates) {
            if (results.size() >= capped) {
                break;
            }
            PermissionSet perms = authz.currentManagePermissions(candidate.id());
            if (QUEUE_MODIFY.stream().allMatch(p -> perms.hasCode(p.code()))) {
                results.add(candidate);
            }
        }

        // MASTER platform admins bypass all queue scopes and are always eligible assignees.
        if (results.size() < capped) {
            int remaining = capped - results.size();
            String masterSql = """
                    SELECT p.id, p.username, p.full_name, a.asset_id
                    FROM identity.platform_admin p
                    LEFT JOIN identity.user_avatar a ON a.user_id = p.id
                    """
                    + (pattern == null
                            ? ""
                            : " WHERE LOWER(p.username) LIKE ? ESCAPE '\\'"
                                    + " OR (p.full_name IS NOT NULL AND LOWER(p.full_name) LIKE ? ESCAPE '\\')")
                    + " ORDER BY LOWER(COALESCE(NULLIF(BTRIM(p.full_name), ''), p.username)) ASC,"
                    + " LOWER(p.username) ASC LIMIT ?";
            Object[] masterArgs = pattern == null
                    ? new Object[] {remaining}
                    : new Object[] {pattern, pattern, remaining};
            var masters = jdbc.query(
                    masterSql,
                    (rs, i) -> {
                        String username = rs.getString("username");
                        String fullName = rs.getString("full_name");
                        UUID assetId = rs.getObject("asset_id", UUID.class);
                        return new QueueAssigneeCandidate(
                                Realm.MASTER,
                                rs.getObject("id", UUID.class),
                                (fullName != null && !fullName.isBlank()) ? fullName : username,
                                username,
                                null,
                                true,
                                assetId == null ? null : "/api/v1/avatars/" + assetId);
                    },
                    masterArgs);
            results.addAll(masters);
        }
        return List.copyOf(results);
    }

    private Set<MetricGroup> metrics(Session session) {
        if (session.realm() == Realm.MASTER) {
            return EnumSet.allOf(MetricGroup.class);
        }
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
        return activePrincipal(realm, principalId, false);
    }

    private boolean activePrincipal(Realm realm, UUID principalId, boolean lock) {
        String active = realm == Realm.MASTER ? "SELECT 1 FROM identity.platform_admin WHERE id = ?"
                : "SELECT 1 FROM identity.user_account WHERE id = ? AND status = 2 AND deleted_at IS NULL";
        return exists(active, lock, principalId);
    }

    private boolean exists(String query, boolean lock, Object... args) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (" + query + (lock ? " FOR SHARE)" : ")"),
                Boolean.class, args));
    }
}
