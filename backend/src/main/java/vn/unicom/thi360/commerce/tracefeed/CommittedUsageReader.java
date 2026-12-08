package vn.unicom.thi360.commerce.tracefeed;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import vn.unicom.thi360.commerce.spi.AdminOrderVisibility;
import vn.unicom.thi360.commerce.tracefeed.spi.CommittedUsageFeed;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.identity.spi.Permission;

/** Domain evidence for the grant actually debited. A reservation or release is not consumption. */
@Repository
public class CommittedUsageReader implements CommittedUsageFeed {
    private final JdbcClient db;
    private final OperationsAccess access;
    private final AdminOrderVisibility orders;

    public CommittedUsageReader(JdbcClient db, OperationsAccess access, AdminOrderVisibility orders) {
        this.db = db;
        this.access = access;
        this.orders = orders;
    }

    @Override
    public Optional<Usage> forAttempt(UUID attemptId) {
        require(Permission.ATTEMPT_VIEW);
        return db.sql("""
                SELECT id AS evidence_id, grant_id, attempt_id FROM commerce.entitlement_usage
                WHERE attempt_id = ? AND state = 'USED'
                """).param(attemptId).query(Usage.class).optional();
    }

    @Override
    public List<Usage> forGrant(UUID grantId, UUID afterEvidenceId, int size) {
        require(Permission.ATTEMPT_VIEW);
        if (size < 1 || size > 101) {
            throw new IllegalArgumentException("Invalid usage page size");
        }
        return db.sql("""
                SELECT id AS evidence_id, grant_id, attempt_id FROM commerce.entitlement_usage
                WHERE grant_id = :grant AND state = 'USED'
                """ + (afterEvidenceId == null ? "" : " AND id > :afterId")
                + " ORDER BY id LIMIT :size")
                .param("grant", grantId).param("afterId", afterEvidenceId).param("size", size).query(Usage.class).list();
    }

    @Override
    public Optional<GrantExam> grantedVersion(UUID grantId) {
        require(Permission.EXAM_VIEW);
        return db.sql("""
                SELECT id AS grant_id, exam_id, exam_version_no AS granted_version
                FROM commerce.entitlement_grant WHERE id = ?
                """).param(grantId).query(GrantExam.class).optional();
    }

    @Override
    public Optional<UUID> purchaseOrder(UUID grantId) {
        var session = require(Permission.ORDER_VIEW);
        return db.sql("SELECT order_id FROM commerce.entitlement_grant WHERE id = ? AND kind = 'PURCHASE'")
                .param(grantId).query(UUID.class).optional()
                .filter(id -> orders.visibleOrderIds(session, Set.of(id)).contains(id));
    }

    @Override
    public Optional<String> grantKind(UUID grantId) {
        require(Permission.ORDER_VIEW);
        return db.sql("SELECT kind FROM commerce.entitlement_grant WHERE id=?").param(grantId).query(String.class).optional();
    }

    @Override
    public Optional<UUID> classAssignment(UUID grantId) {
        require(Permission.CLASS_VIEW);
        return db.sql("SELECT class_assignment_id FROM commerce.entitlement_grant WHERE id = ? AND kind = 'CLASS'")
                .param(grantId).query(UUID.class).optional();
    }

    @Override
    public Optional<UUID> assignedClass(UUID assignment) {
        require(Permission.CLASS_VIEW);
        return db.sql("SELECT class_id FROM commerce.class_exam_assignment WHERE id=?")
                .param(assignment).query(UUID.class).optional();
    }

    @Override
    public Optional<UUID> compensatedAttempt(UUID grantId) {
        require(Permission.ATTEMPT_VIEW);
        return db.sql("""
                SELECT compensation_attempt_id FROM commerce.entitlement_grant WHERE id = ? AND kind = 'COMPENSATION'
                """).param(grantId).query(UUID.class).optional();
    }

    private OperationsAccess.Session require(Permission target) {
        var session = access.currentSession();
        access.requirePermission(session, Permission.AUDIT_VIEW);
        access.requirePermission(session, target);
        return session;
    }
}
