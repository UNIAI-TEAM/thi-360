package vn.unicom.thi360.commerce.entitlement.application;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.commerce.spi.IssuedAttemptAccess;
import vn.unicom.thi360.identity.spi.ClassMembershipPort;

@Component
final class IssuedAttemptAccessQuery implements IssuedAttemptAccess {
    private final JdbcTemplate db;
    private final ClassMembershipPort memberships;

    IssuedAttemptAccessQuery(JdbcTemplate db, ClassMembershipPort memberships) {
        this.db = db;
        this.memberships = memberships;
    }

    private record Row(UUID attempt, String source, UUID classId, Usage usage) {}

    @Override public Map<UUID, Usage> visibleUsage(UUID owner, Collection<UUID> attemptIds) {
        if (attemptIds.isEmpty()) return Map.of();
        var rows = db.query("""
                SELECT u.attempt_id,e.source,e.source_ref,e.id,g.id,e.exam_id,g.result_view
                FROM commerce.entitlement_usage u
                JOIN commerce.entitlement_grant g ON g.id=u.grant_id
                JOIN commerce.entitlement e ON e.id=g.entitlement_id AND e.exam_id=g.exam_id
                WHERE e.user_id=? AND u.attempt_id=ANY(?) AND u.state IN ('RESERVED','USED')
                """, ps -> {
                    ps.setObject(1, owner);
                    ps.setArray(2, ps.getConnection().createArrayOf("uuid", attemptIds.toArray()));
                }, (rs, n) -> new Row(rs.getObject(1, UUID.class), rs.getString(2), rs.getObject(3, UUID.class),
                        new Usage(rs.getObject(4, UUID.class), rs.getObject(5, UUID.class),
                                rs.getObject(6, UUID.class), rs.getString(7))));
        Set<UUID> activeClasses = rows.stream().anyMatch(row -> "CLASS".equals(row.source()))
                ? memberships.getUserClasses(owner).currentClasses().stream()
                        .filter(c -> "ACTIVE".equals(c.classStatus())).map(ClassMembershipPort.CurrentClass::classId)
                        .collect(Collectors.toSet()) : Set.of();
        var result = new HashMap<UUID, Usage>();
        for (var row : rows) {
            if ("PURCHASE".equals(row.source()) || ("CLASS".equals(row.source()) && row.classId() != null
                    && activeClasses.contains(row.classId()))) {
                result.put(row.attempt(), row.usage());
            }
        }
        return result;
    }
}
