package vn.unicom.thi360.support.workflow;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.identity.spi.OperationsAccess.QueueAction;
import vn.unicom.thi360.identity.spi.OperationsAccess.Session;
import vn.unicom.thi360.shared.api.ForbiddenException;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.support.workflow.spi.TicketDetailDisclosure;

@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, propagation = Propagation.REQUIRES_NEW)
class TicketDetailDisclosureReader implements TicketDetailDisclosure {
    private final JdbcClient db;
    private final OperationsAccess access;
    TicketDetailDisclosureReader(JdbcClient db, OperationsAccess access) {
        this.db = db;
        this.access = access;
    }

    @Override public Receipt capture(Session owner, long authorityVersion, Set<UUID> selectedTeams, Set<UUID> exactTicketIds) {
        var teams = Set.copyOf(selectedTeams);
        var ids = Set.copyOf(exactTicketIds);
        boolean master = owner != null && owner.realm() == Realm.MASTER;
        if (owner == null || authorityVersion < 0 || (!master && teams.isEmpty()) || teams.size() > MAX_TEAMS || ids.size() > MAX_TICKETS)
            throw new IllegalArgumentException("Invalid ticket detail selection");
        if (access.scopeVersion(owner) != authorityVersion || (!master && !access.queues(owner, QueueAction.VIEW).containsAll(teams)))
            throw new ForbiddenException();
        Map<UUID, Row> rows = new HashMap<>();
        if (!ids.isEmpty()) {
            boolean allQueues = master && teams.isEmpty();
            db.sql("""
                    SELECT id,queue_id,scope_version FROM support.ticket
                    WHERE id=ANY(:ids) AND (:allQueues OR queue_id=ANY(:teams))
                    """)
                    .param("ids", new SqlArrayValue("uuid", ids.toArray()))
                    .param("allQueues", allQueues)
                    .param("teams", new SqlArrayValue("uuid", teams.toArray()))
                    .query(rs -> {
                        while (rs.next()) rows.put(rs.getObject(1, UUID.class),
                                new Row(rs.getObject(2, UUID.class), rs.getLong(3)));
                        return rows.size();
                    });
        }
        if (!rows.keySet().equals(ids) || access.scopeVersion(owner) != authorityVersion)
            throw new ForbiddenException();
        return new Receipt(owner, authorityVersion, teams, rows);
    }

    @Override public void requireCurrent(Receipt saved, Set<UUID> originalTicketIds) {
        var ids = Set.copyOf(originalTicketIds);
        if (!saved.rows().keySet().equals(ids) ||
                !saved.equals(capture(saved.owner(), saved.authorityVersion(), saved.teams(), ids)))
            throw new ForbiddenException();
    }
}
