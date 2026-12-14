package vn.unicom.thi360.identity.api;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.identity.application.supportgroup.SupportGroupStatus;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.identity.spi.OperationsAccess.MetricGroup;
import vn.unicom.thi360.identity.spi.Permission;
import vn.unicom.thi360.identity.spi.SupportGroupDirectory;
import vn.unicom.thi360.identity.spi.SupportGroupRef;
import vn.unicom.thi360.shared.api.FieldError;
import vn.unicom.thi360.shared.api.ForbiddenException;
import vn.unicom.thi360.shared.api.NotFoundException;
import vn.unicom.thi360.shared.api.ValidationException;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.shared.web.AppMessages;

@Component
@Transactional(readOnly = true)
class OpsScopeQuerySupport {

    private static final int ACTIVE_USER_STATUS = 2;
    private static final int MAX_CANDIDATES = 20;
    private static final int MAX_QUERY_LENGTH = 120;

    private static final Comparator<SupportGroupRef> GROUP_REF_ORDER = Comparator
            .comparing(SupportGroupRef::intake).reversed()
            .thenComparing(ref -> ref.nameVi() == null ? "" : ref.nameVi().toLowerCase(Locale.ROOT))
            .thenComparing(SupportGroupRef::id);

    private final JdbcClient db;
    private final OperationsAccess access;
    private final SupportGroupDirectory supportGroups;
    private final AppMessages messages;

    OpsScopeQuerySupport(
            JdbcClient db,
            OperationsAccess access,
            SupportGroupDirectory supportGroups,
            AppMessages messages) {
        this.db = db;
        this.access = access;
        this.supportGroups = supportGroups;
        this.messages = messages;
    }

    List<SupportGroupView> listSupportGroups() {
        var session = access.currentSession();
        access.requirePermission(session, Permission.SUPPORT_MANAGE);
        ManageAuthority authority = memberManageAuthority(session);
        return db.sql("""
                        SELECT g.id, g.name_vi, g.name_en, g.status, g.intake, g.version,
                               COUNT(u.id) AS active_member_count
                        FROM identity.support_group g
                        LEFT JOIN identity.ops_group_grant og
                               ON og.realm = 'APP'
                              AND og.kind = 'QUEUE'
                              AND og.group_key = g.id::text
                        LEFT JOIN identity.user_account u
                               ON u.id = og.principal_id
                              AND u.status = :activeStatus
                              AND u.deleted_at IS NULL
                        GROUP BY g.id
                        ORDER BY g.intake DESC, g.name_vi_norm ASC, g.id ASC
                        """)
                .param("activeStatus", ACTIVE_USER_STATUS)
                .query((rs, rowNum) -> toSupportGroupView(rs, authority))
                .list();
    }

    SupportGroupView getSupportGroup(UUID groupId) {
        var session = access.currentSession();
        access.requirePermission(session, Permission.SUPPORT_MANAGE);
        return findSupportGroupView(session, groupId);
    }

    SupportGroupView findSupportGroupView(OperationsAccess.Session session, UUID groupId) {
        ManageAuthority authority = memberManageAuthority(session);
        return db.sql("""
                        SELECT g.id, g.name_vi, g.name_en, g.status, g.intake, g.version,
                               COUNT(u.id) AS active_member_count
                        FROM identity.support_group g
                        LEFT JOIN identity.ops_group_grant og
                               ON og.realm = 'APP'
                              AND og.kind = 'QUEUE'
                              AND og.group_key = g.id::text
                        LEFT JOIN identity.user_account u
                               ON u.id = og.principal_id
                              AND u.status = :activeStatus
                              AND u.deleted_at IS NULL
                        WHERE g.id = :groupId
                        GROUP BY g.id
                        """)
                .param("activeStatus", ACTIVE_USER_STATUS)
                .param("groupId", groupId)
                .query((rs, rowNum) -> toSupportGroupView(rs, authority))
                .optional()
                .orElseThrow(() -> new NotFoundException("SUPPORT_GROUP_NOT_FOUND", messages.get("support.group.notFound")));
    }

    List<SupportGroupMemberView> listMembers(UUID groupId) {
        var session = access.currentSession();
        access.requirePermission(session, Permission.SUPPORT_MANAGE);
        requireGroupExists(groupId);
        return db.sql("""
                        SELECT u.id, u.full_name, u.username, u.email,
                               (u.status = :activeStatus AND u.deleted_at IS NULL) AS active
                        FROM identity.ops_group_grant g
                        JOIN identity.user_account u ON u.id = g.principal_id
                        WHERE g.realm = 'APP'
                          AND g.kind = 'QUEUE'
                          AND g.group_key = :groupKey
                        ORDER BY active DESC,
                                 LOWER(COALESCE(NULLIF(BTRIM(u.full_name), ''), u.username)) ASC,
                                 LOWER(u.username) ASC
                        """)
                .param("activeStatus", ACTIVE_USER_STATUS)
                .param("groupKey", groupId.toString())
                .query((rs, rowNum) -> {
                    String username = rs.getString("username");
                    return new SupportGroupMemberView(
                            rs.getObject("id", UUID.class),
                            displayName(rs.getString("full_name"), username),
                            safeUsername(username),
                            maskEmail(rs.getString("email")),
                            rs.getBoolean("active"));
                })
                .list();
    }

    List<MemberCandidate> searchMemberCandidates(UUID groupId, String rawQuery) {
        var session = access.currentSession();
        access.requirePermission(session, Permission.USER_ASSIGN);
        access.requirePermission(session, Permission.SUPPORT_VIEW);
        // Check APP actor's scope before group existence so unauthorized callers cannot probe group IDs.
        if (session.realm() == Realm.APP && !appOwnsQueue(session.principalId(), groupId)) {
            throw new ForbiddenException();
        }
        requireGroupExists(groupId);
        String needle = normalizeQuery(rawQuery);
        String pattern = needle == null ? null : toLikePattern(needle);

        StringBuilder sql = new StringBuilder("""
                SELECT u.id, u.full_name, u.username, u.email
                FROM identity.user_account u
                WHERE u.status = :activeStatus
                  AND u.deleted_at IS NULL
                  AND NOT EXISTS (
                      SELECT 1
                      FROM identity.ops_group_grant g
                      WHERE g.realm = 'APP'
                        AND g.kind = 'QUEUE'
                        AND g.group_key = :groupKey
                        AND g.principal_id = u.id
                  )
                """);
        if (session.realm() == Realm.APP) {
            sql.append(" AND u.id <> :actorId");
        }
        if (pattern != null) {
            sql.append("""
                      AND (u.username_normalized LIKE :pattern ESCAPE '\\'
                           OR (u.email_normalized IS NOT NULL AND u.email_normalized LIKE :pattern ESCAPE '\\')
                           OR LOWER(u.full_name) LIKE :pattern ESCAPE '\\')
                    """);
        }
        sql.append("""
                 ORDER BY LOWER(COALESCE(NULLIF(BTRIM(u.full_name), ''), u.username)) ASC,
                          LOWER(u.username) ASC
                 LIMIT :limit
                """);

        var spec = db.sql(sql.toString())
                .param("activeStatus", ACTIVE_USER_STATUS)
                .param("groupKey", groupId.toString())
                .param("limit", MAX_CANDIDATES);
        if (session.realm() == Realm.APP) {
            spec = spec.param("actorId", session.principalId());
        }
        if (pattern != null) {
            spec = spec.param("pattern", pattern);
        }
        return spec.query((rs, rowNum) -> {
                    String username = rs.getString("username");
                    return new MemberCandidate(
                            rs.getObject("id", UUID.class),
                            displayName(rs.getString("full_name"), username),
                            safeUsername(username),
                            maskEmail(rs.getString("email")));
                })
                .list();
    }

    OpsScopeView getUserOpsScope(UUID targetUserId, boolean requireUserView) {
        var session = access.currentSession();
        if (requireUserView) {
            access.requirePermission(session, Permission.USER_VIEW);
        }
        return readUserOpsScope(session, targetUserId);
    }

    OpsScopeView readUserOpsScope(OperationsAccess.Session session, UUID targetUserId) {
        TargetAccountState target = requireTargetUser(targetUserId);

        boolean isMaster = session.realm() == Realm.MASTER;
        boolean isSelf = session.realm() == Realm.APP && session.principalId().equals(targetUserId);
        boolean hasAssign = isMaster || (!isSelf && hasPermission(session, Permission.USER_ASSIGN));
        boolean hasSupportView = isMaster || (hasAssign && hasPermission(session, Permission.SUPPORT_VIEW));
        boolean hasReportView = isMaster || (hasAssign && hasPermission(session, Permission.REPORT_VIEW));

        Set<UUID> actorQueues = isMaster
                ? null
                : (hasSupportView ? loadAppQueueGrants(session.principalId()) : Set.of());
        List<MetricGroup> manageableMetrics = isMaster
                ? List.of(MetricGroup.values())
                : (hasReportView ? sortedMetrics(loadAppMetricGrants(session.principalId())) : List.of());

        List<OpsScopeView.UserSupportGroupItem> supportGroupItems = db.sql("""
                        SELECT sg.id, sg.name_vi, sg.name_en, sg.status, sg.intake
                        FROM identity.ops_group_grant g
                        JOIN identity.support_group sg ON sg.id = g.group_key::uuid
                        WHERE g.realm = 'APP'
                          AND g.principal_id = :targetId
                          AND g.kind = 'QUEUE'
                        ORDER BY sg.intake DESC, sg.name_vi_norm ASC, sg.id ASC
                        """)
                .param("targetId", targetUserId)
                .query((rs, rowNum) -> {
                    UUID id = rs.getObject("id", UUID.class);
                    boolean active = SupportGroupStatus.ACTIVE.name().equals(rs.getString("status"));
                    boolean canRevoke = hasSupportView && (isMaster || actorQueues.contains(id));
                    return new OpsScopeView.UserSupportGroupItem(
                            id,
                            rs.getString("name_vi"),
                            rs.getString("name_en"),
                            active,
                            rs.getBoolean("intake"),
                            canRevoke);
                })
                .list();

        List<MetricGroup> targetMetrics = sortedMetrics(loadAppMetricGrants(targetUserId));

        boolean canRevokeSupport = hasSupportView && (isMaster || !actorQueues.isEmpty());
        boolean canGrantSupport = target.active() && canRevokeSupport;
        boolean canRevokeMetric = hasReportView && !manageableMetrics.isEmpty();
        boolean canGrantMetric = target.active() && canRevokeMetric;

        return new OpsScopeView(
                targetUserId,
                target.active(),
                target.deleted(),
                supportGroupItems,
                targetMetrics,
                manageableMetrics,
                canGrantSupport,
                canRevokeSupport,
                canGrantMetric,
                canRevokeMetric);
    }

    List<SupportGroupOption> listGrantableGroups(UUID targetUserId, String rawQuery) {
        var session = access.currentSession();
        access.requirePermission(session, Permission.USER_ASSIGN);
        access.requirePermission(session, Permission.SUPPORT_VIEW);
        requireTargetUser(targetUserId);
        String needle = normalizeQuery(rawQuery);
        if (session.realm() == Realm.APP && session.principalId().equals(targetUserId)) {
            return List.of();
        }

        List<SupportGroupRef> candidates;
        if (session.realm() == Realm.MASTER) {
            candidates = supportGroups.listActive();
        } else {
            Set<UUID> actorQueues = loadAppQueueGrants(session.principalId());
            if (actorQueues.isEmpty()) {
                return List.of();
            }
            candidates = supportGroups.byIds(actorQueues).values().stream()
                    .filter(SupportGroupRef::active)
                    .toList();
        }

        Set<UUID> alreadyGranted = loadAppQueueGrants(targetUserId);
        return candidates.stream()
                .filter(ref -> !alreadyGranted.contains(ref.id()))
                .filter(ref -> needle == null || matchesGroupName(ref, needle))
                .sorted(GROUP_REF_ORDER)
                .map(ref -> new SupportGroupOption(ref.id(), ref.nameVi(), ref.nameEn(), ref.intake()))
                .toList();
    }

    private ManageAuthority memberManageAuthority(OperationsAccess.Session session) {
        if (session.realm() == Realm.MASTER) {
            return new ManageAuthority(true, Set.of());
        }
        if (hasPermission(session, Permission.USER_ASSIGN) && hasPermission(session, Permission.SUPPORT_VIEW)) {
            return new ManageAuthority(false, loadAppQueueGrants(session.principalId()));
        }
        return new ManageAuthority(false, Set.of());
    }

    private boolean hasPermission(OperationsAccess.Session session, Permission permission) {
        try {
            access.requirePermission(session, permission);
            return true;
        } catch (ForbiddenException denied) {
            return false;
        }
    }

    private void requireGroupExists(UUID groupId) {
        if (supportGroups.find(groupId).isEmpty()) {
            throw new NotFoundException("SUPPORT_GROUP_NOT_FOUND", messages.get("support.group.notFound"));
        }
    }

    private TargetAccountState requireTargetUser(UUID userId) {
        return db.sql("SELECT status, deleted_at FROM identity.user_account WHERE id = :id")
                .param("id", userId)
                .query((rs, rowNum) -> {
                    boolean deleted = rs.getTimestamp("deleted_at") != null;
                    boolean active = rs.getInt("status") == ACTIVE_USER_STATUS && !deleted;
                    return new TargetAccountState(active, deleted);
                })
                .optional()
                .orElseThrow(() -> new NotFoundException("USER_NOT_FOUND", messages.get("support.group.api.userNotFound")));
    }

    private boolean appOwnsQueue(UUID userId, UUID groupId) {
        return Boolean.TRUE.equals(db.sql("""
                        SELECT EXISTS (
                            SELECT 1 FROM identity.ops_group_grant
                            WHERE realm = 'APP' AND principal_id = :userId AND kind = 'QUEUE' AND group_key = :groupKey
                        )
                        """)
                .param("userId", userId)
                .param("groupKey", groupId.toString())
                .query(Boolean.class)
                .single());
    }

    private Set<UUID> loadAppQueueGrants(UUID userId) {
        return Set.copyOf(db.sql("""
                        SELECT group_key::uuid
                        FROM identity.ops_group_grant
                        WHERE realm = 'APP' AND principal_id = :userId AND kind = 'QUEUE'
                        """)
                .param("userId", userId)
                .query(UUID.class)
                .list());
    }

    private Set<MetricGroup> loadAppMetricGrants(UUID userId) {
        List<MetricGroup> list = db.sql("""
                        SELECT group_key
                        FROM identity.ops_group_grant
                        WHERE realm = 'APP' AND principal_id = :userId AND kind = 'METRIC'
                        """)
                .param("userId", userId)
                .query((rs, rowNum) -> MetricGroup.valueOf(rs.getString(1)))
                .list();
        return list.isEmpty() ? Set.of() : EnumSet.copyOf(list);
    }

    private static List<MetricGroup> sortedMetrics(Set<MetricGroup> groups) {
        if (groups.isEmpty()) {
            return List.of();
        }
        List<MetricGroup> ordered = new ArrayList<>(groups.size());
        for (MetricGroup metric : MetricGroup.values()) {
            if (groups.contains(metric)) {
                ordered.add(metric);
            }
        }
        return List.copyOf(ordered);
    }

    private String normalizeQuery(String rawQuery) {
        if (rawQuery == null) {
            return null;
        }
        String trimmed = rawQuery.strip();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.length() > MAX_QUERY_LENGTH) {
            throw new ValidationException(List.of(
                    new FieldError("q", "SIZE", messages.get("support.group.api.query.tooLong"))));
        }
        return trimmed.toLowerCase(Locale.ROOT);
    }

    private static String toLikePattern(String normalized) {
        return "%" + normalized.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
    }

    private static boolean matchesGroupName(SupportGroupRef ref, String lowerNeedle) {
        return (ref.nameVi() != null && ref.nameVi().toLowerCase(Locale.ROOT).contains(lowerNeedle))
                || (ref.nameEn() != null && ref.nameEn().toLowerCase(Locale.ROOT).contains(lowerNeedle));
    }

    private static SupportGroupView toSupportGroupView(ResultSet rs, ManageAuthority authority) throws SQLException {
        UUID id = rs.getObject("id", UUID.class);
        return new SupportGroupView(
                id,
                rs.getString("name_vi"),
                rs.getString("name_en"),
                SupportGroupStatus.valueOf(rs.getString("status")),
                rs.getBoolean("intake"),
                rs.getLong("active_member_count"),
                rs.getInt("version"),
                authority.canManage(id));
    }

    static String maskEmail(String email) {
        if (email == null || email.isBlank()) {
            return null;
        }
        String trimmed = email.strip();
        int at = trimmed.indexOf('@');
        if (at <= 0 || at == trimmed.length() - 1) {
            return null;
        }
        String local = trimmed.substring(0, at);
        String domain = trimmed.substring(at + 1);
        if (local.length() <= 1) {
            return "*@" + domain;
        }
        if (local.length() == 2) {
            return local.charAt(0) + "*@" + domain;
        }
        int keep = local.length() <= 4 ? 1 : 2;
        return local.substring(0, keep) + "***@" + domain;
    }

    static String safeUsername(String username) {
        if (username == null || username.isBlank()) {
            return null;
        }
        String trimmed = username.strip();
        return trimmed.contains("@") ? maskEmail(trimmed) : trimmed;
    }

    static String displayName(String fullName, String username) {
        if (fullName != null && !fullName.isBlank()) {
            return fullName.strip();
        }
        return safeUsername(username);
    }

    private record ManageAuthority(boolean all, Set<UUID> ownedQueues) {
        boolean canManage(UUID groupId) {
            return all || ownedQueues.contains(groupId);
        }
    }

    private record TargetAccountState(boolean active, boolean deleted) {}
}
