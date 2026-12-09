package vn.unicom.thi360.support.evidence;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.identity.spi.AccountDeletionState;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.shared.api.ForbiddenException;
import vn.unicom.thi360.shared.api.UnauthenticatedException;
import vn.unicom.thi360.shared.security.Access;
import vn.unicom.thi360.shared.security.CurrentUserProvider;
import vn.unicom.thi360.shared.security.PermissionCatalog;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.support.evidence.spi.CurrentFileDestinations;

@Service
class EvidenceDestinations implements CurrentFileDestinations {
    private final JdbcClient db;
    private final OperationsAccess access;
    private final CurrentUserProvider current;
    private final PermissionCatalog catalog;
    private final AccountDeletionState accounts;
    private final Clock clock;

    EvidenceDestinations(JdbcClient db, OperationsAccess access, CurrentUserProvider current,
            PermissionCatalog catalog, AccountDeletionState accounts, Clock clock) {
        this.db = db;
        this.access = access;
        this.current = current;
        this.catalog = catalog;
        this.accounts = accounts;
        this.clock = clock;
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED)
    public Set<Binding> resolve(OperationsAccess.Session caller, Surface surface, Set<UUID> fileIds) {
        if (caller == null || surface == null || fileIds == null || fileIds.isEmpty()
                || fileIds.size() > MAX_FILES || fileIds.stream().anyMatch(java.util.Objects::isNull)) return Set.of();
        try {
            if (!caller.equals(access.currentSession())) return Set.of();
            if (surface == Surface.LEARNER && caller.realm() != Realm.APP) return Set.of();
            if (surface == Surface.DESK) {
                var user = current.requireCurrentUser();
                var permission = catalog.findBit(Permissions.SUPPORT_VIEW);
                if (user.access() != Access.MANAGE || !(user.permissions().isAllGranted()
                        || (permission.isPresent() && user.permissions().hasBit(permission.getAsInt())))) return Set.of();
            }
            // As in EvidenceService.lock: wait for an in-flight FILE mutation, then take a fresh snapshot.
            var locked = db.sql("SELECT id FROM support.evidence WHERE id IN (:ids) ORDER BY id FOR SHARE")
                    .param("ids", fileIds).query(UUID.class).list();
            if (locked.isEmpty()) return Set.of();
            String query = """
                    SELECT t.id AS ticket, m.id AS message, e.id AS file, t.owner_id FROM support.evidence e
                    JOIN support.message_file mf ON mf.file_id=e.id AND mf.message_id=e.message_id
                    JOIN support.message m ON m.id=mf.message_id JOIN support.ticket t ON t.id=m.ticket_id
                    WHERE e.id IN (:ids) AND e.state='READY' AND NOT m.hidden AND m.body IS NOT NULL
                      AND support.evidence_due(m.received_at,t.closed_at,true)>:now
                      AND support.evidence_due(e.received_at,t.closed_at,true)>:now
                      AND NOT EXISTS (SELECT 1 FROM support.evidence_hold h WHERE h.file_id=e.id)
                      AND NOT EXISTS (SELECT 1 FROM support.evidence_erasure x WHERE x.file_id=e.id)
                    """;
            Set<UUID> queues = surface == Surface.DESK ? access.queues(caller, OperationsAccess.QueueAction.VIEW) : Set.of();
            if (surface == Surface.DESK && queues.isEmpty()) return Set.of();
            var scoped = surface == Surface.DESK
                    ? db.sql(query + " AND t.queue_id IN (:queues)").param("queues", queues)
                    : db.sql(query + " AND t.owner_id=:owner AND m.kind<>'NOTE'").param("owner", caller.principalId());
            record Row(UUID owner, Binding binding) {}
            var rows = scoped.param("ids", locked).param("now", Timestamp.from(clock.instant()))
                    .query((r, i) -> new Row(r.getObject("owner_id", UUID.class), new Binding(
                            r.getObject("ticket", UUID.class), r.getObject("message", UUID.class), r.getObject("file", UUID.class)))).list();
            var result = new HashSet<Binding>();
            for (var row : rows) {
                if (row.owner() == null || !accounts.lockAndIsDeleted(row.owner())) result.add(row.binding());
            }
            return caller.equals(access.currentSession()) ? Set.copyOf(result) : Set.of();
        } catch (ForbiddenException | UnauthenticatedException denied) {
            return Set.of();
        }
    }
}
