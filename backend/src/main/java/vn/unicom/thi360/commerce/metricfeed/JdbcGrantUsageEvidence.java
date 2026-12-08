package vn.unicom.thi360.commerce.metricfeed;

import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import vn.unicom.thi360.commerce.metricfeed.spi.GrantUsageEvidence;

@Repository
class JdbcGrantUsageEvidence implements GrantUsageEvidence {
    private final JdbcClient db;

    JdbcGrantUsageEvidence(JdbcClient db) { this.db = db; }

    @Override
    public Optional<Grant> grant(UUID id) {
        return db.sql("""
                SELECT id, entitlement_id, exam_id, exam_version_no, kind, granted_at, attempts,
                       CASE kind WHEN 'PURCHASE' THEN order_id WHEN 'CLASS' THEN class_assignment_id
                            WHEN 'COMPENSATION' THEN compensation_attempt_id END AS origin_id
                FROM commerce.entitlement_grant WHERE id=:id
                """).param("id", id).query((row, n) -> new Grant(row.getObject("id", UUID.class),
                        row.getObject("entitlement_id", UUID.class), row.getObject("exam_id", UUID.class),
                        row.getInt("exam_version_no"), Origin.valueOf(row.getString("kind")),
                        row.getObject("origin_id", UUID.class), row.getTimestamp("granted_at").toInstant(),
                        row.getInt("attempts"))).optional();
    }

    @Override
    public Optional<Used> usedByAttempt(UUID id) {
        return db.sql("""
                SELECT id, grant_id, attempt_id, updated_at, version FROM commerce.entitlement_usage
                WHERE attempt_id=:id AND state='USED'
                """).param("id", id).query((row, n) -> new Used(row.getObject("id", UUID.class),
                        row.getObject("grant_id", UUID.class), row.getObject("attempt_id", UUID.class),
                        row.getTimestamp("updated_at").toInstant(), row.getLong("version"))).optional();
    }
}
