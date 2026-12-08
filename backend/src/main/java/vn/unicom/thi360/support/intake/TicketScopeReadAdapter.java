package vn.unicom.thi360.support.intake;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Repository;
import vn.unicom.thi360.support.spi.TicketScopeLookup;

@Repository
class TicketScopeReadAdapter implements TicketScopeLookup {
    private final JdbcClient db;

    TicketScopeReadAdapter(JdbcClient db) {
        this.db = db;
    }

    @Override
    public Map<UUID, TicketBinding> lookup(Set<UUID> ticketIds) {
        if (ticketIds.isEmpty()) return Map.of();
        return db.sql("SELECT id, queue_id, owner_id FROM support.ticket WHERE id = ANY (?)")
                .param(new SqlArrayValue("uuid", ticketIds.toArray()))
                .query(rs -> {
                    var bindings = new HashMap<UUID, TicketBinding>();
                    while (rs.next()) {
                        bindings.put(rs.getObject("id", UUID.class), new TicketBinding(
                                rs.getObject("queue_id", UUID.class), rs.getObject("owner_id", UUID.class)));
                    }
                    return Map.copyOf(bindings);
                });
    }
}
