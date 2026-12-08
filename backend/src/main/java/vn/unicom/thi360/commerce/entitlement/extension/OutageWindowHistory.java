package vn.unicom.thi360.commerce.entitlement.extension;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.commerce.classassignment.application.AssignmentStartWindowSource.Window;

@Component
public class OutageWindowHistory {
    private final JdbcTemplate db;
    public OutageWindowHistory(JdbcTemplate db) { this.db = db; }

    public Window effective(UUID grant, Window policy, Instant asOf) {
        if (!(policy instanceof Window.Until until) || until.evidence() == null) return policy;
        var proof = until.evidence();
        var adjusted = db.queryForObject("""
                SELECT max(new_exclusive) FROM commerce.outage_window_adjustment
                WHERE source_grant_id=? AND policy_revision=? AND policy_decision_id=? AND scope_id=?
                  AND original_exclusive=? AND applied_at<=?
                """, OffsetDateTime.class,grant,proof.revision(),proof.decisionId(),proof.scope(),
                Timestamp.from(until.exclusive()),Timestamp.from(asOf));
        return adjusted == null ? policy : new Window.Until(adjusted.toInstant(),proof);
    }
}
