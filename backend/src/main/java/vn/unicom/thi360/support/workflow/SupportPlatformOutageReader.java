package vn.unicom.thi360.support.workflow;

import static vn.unicom.thi360.support.workflow.WorkflowBindings.time;
import static vn.unicom.thi360.support.workflow.WorkflowBindings.uuid;

import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.support.workflow.spi.ConfirmedPlatformOutageReader;

@Service
@Transactional(readOnly = true)
class SupportPlatformOutageReader implements ConfirmedPlatformOutageReader {

    private final JdbcClient db;

    SupportPlatformOutageReader(JdbcClient db) {
        this.db = db;
    }

    @Override
    public Optional<ConfirmedRestoration> findConfirmedRestoration(
            UUID incidentId, UUID affectedScope) {
        if (incidentId == null || affectedScope == null) {
            return Optional.empty();
        }
        return db.sql("""
                        SELECT i.id,
                               s.scope_id,
                               i.platform_fault_evidence_id,
                               i.lost_at,
                               i.restored_at
                        FROM support.incident i
                        JOIN support.incident_scope s ON s.incident_id = i.id
                        WHERE i.id = :incidentId
                          AND s.scope_id = :scopeId
                          AND i.platform_fault_confirmed_at IS NOT NULL
                          AND i.platform_fault_evidence_id IS NOT NULL
                          AND i.lost_at IS NOT NULL
                          AND i.restored_at IS NOT NULL
                          AND i.lost_at <= i.restored_at
                        """)
                .param("incidentId", incidentId)
                .param("scopeId", affectedScope)
                .query((rs, n) -> new ConfirmedRestoration(
                        uuid(rs, "id"),
                        uuid(rs, "scope_id"),
                        uuid(rs, "platform_fault_evidence_id"),
                        time(rs, "lost_at"),
                        time(rs, "restored_at")))
                .optional();
    }
}
