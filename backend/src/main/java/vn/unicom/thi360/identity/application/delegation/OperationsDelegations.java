package vn.unicom.thi360.identity.application.delegation;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.audit.spi.AuditActorType;
import vn.unicom.thi360.audit.spi.AuditEvent;
import vn.unicom.thi360.audit.spi.AuditRecorder;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.identity.spi.OperationsAccess.Session;
import vn.unicom.thi360.identity.spi.OperationsDelegationReader;
import vn.unicom.thi360.identity.spi.Permission;
import vn.unicom.thi360.shared.api.ForbiddenException;
import vn.unicom.thi360.shared.security.Realm;

@Service
@Transactional
public class OperationsDelegations implements OperationsDelegationReader {
    public record Grant(UUID id, Principal owner, Scope scope, Instant validFrom, Instant validUntil, UUID basisId) {
        public Grant {
            Objects.requireNonNull(id);
            Objects.requireNonNull(owner);
            Objects.requireNonNull(scope);
            Objects.requireNonNull(basisId);
            validFrom = validFrom.truncatedTo(ChronoUnit.MICROS);
            validUntil = validUntil.truncatedTo(ChronoUnit.MICROS);
            if (!validUntil.isAfter(validFrom)) {
                throw new IllegalArgumentException("Invalid delegation window");
            }
        }
    }

    private static final String EXACT_SCOPE = """
            owner_realm = :ownerRealm AND owner_id = :ownerId AND action = :action
            AND case_id = :caseId AND source_id = :sourceId AND source_revision = :revision AND item_ids = :items
            AND maker_realm IS NOT DISTINCT FROM CAST(:makerRealm AS text)
            AND maker_id IS NOT DISTINCT FROM CAST(:makerId AS uuid)
            """;
    private final OperationsAccess access;
    private final DelegationAuthorities authorities;
    private final JdbcClient db;
    private final AuditRecorder audit;

    public OperationsDelegations(OperationsAccess access, DelegationAuthorities authorities, JdbcClient db,
            AuditRecorder audit) {
        this.access = access;
        this.authorities = authorities;
        this.db = db;
        this.audit = audit;
    }

    public void grant(Grant grant) {
        var actor = grantor();
        var owner = grant.owner();
        if (actor.equals(owner) || owner.equals(grant.scope().maker())) {
            throw new ForbiddenException();
        }
        String target = owner.realm() == Realm.MASTER
                ? "SELECT id FROM identity.platform_admin WHERE id = ? FOR SHARE"
                : "SELECT id FROM identity.user_account WHERE id = ? AND status = 2 AND deleted_at IS NULL FOR SHARE";
        if (db.sql(target).param(owner.id()).query(UUID.class).optional().isEmpty()) {
            throw new ForbiddenException();
        }
        var params = bindings(owner, grant.scope()).addValue("id", grant.id())
                .addValue("grantorRealm", actor.realm().name()).addValue("grantorId", actor.id())
                .addValue("validFrom", grant.validFrom().atOffset(ZoneOffset.UTC))
                .addValue("validUntil", grant.validUntil().atOffset(ZoneOffset.UTC)).addValue("basis", grant.basisId());
        int inserted = db.sql("""
                INSERT INTO identity.ops_delegation
                  (id, owner_realm, owner_id, action, case_id, source_id, source_revision, item_ids, maker_realm,
                   maker_id, valid_from, valid_until, grantor_realm, grantor_id, basis_id)
                VALUES (:id, :ownerRealm, :ownerId, :action, :caseId, :sourceId, :revision, :items, :makerRealm,
                        :makerId, :validFrom, :validUntil, :grantorRealm, :grantorId, :basis)
                ON CONFLICT (id) DO NOTHING
                """).paramSource(params).update();
        if (inserted == 1) {
            record("GRANTED", grant.id(), 1, actor, grant.basisId());
        } else if (!db.sql("""
                SELECT EXISTS (SELECT 1 FROM identity.ops_delegation WHERE id = :id AND revoked_at IS NULL
                  AND grantor_realm = :grantorRealm AND grantor_id = :grantorId AND basis_id = :basis
                  AND valid_from = :validFrom AND valid_until = :validUntil AND
                """ + EXACT_SCOPE + ")").paramSource(params).query(Boolean.class).single()) {
            throw new IllegalArgumentException("Delegation ID already used");
        }
    }

    public void revoke(UUID delegationId, UUID basisId) {
        var actor = grantor();
        Objects.requireNonNull(basisId);
        int changed = db.sql("""
                UPDATE identity.ops_delegation SET version = version + 1, revoked_at = clock_timestamp(),
                    revoker_realm = ?, revoker_id = ?, revocation_basis_id = ?
                WHERE id = ? AND revoked_at IS NULL
                """).params(actor.realm().name(), actor.id(), basisId, delegationId).update();
        if (changed == 1) {
            record("REVOKED", delegationId, 2, actor, basisId);
        }
    }

    @Override
    public Receipt requireCurrent(Scope currentScope) {
        return find(access.currentSession(), currentScope, null);
    }

    @Override
    public void recheck(Receipt receipt, Scope currentScope) {
        find(receipt.owner(), currentScope, receipt);
    }

    private Receipt find(Session session, Scope scope, Receipt expected) {
        var owner = new Principal(session.realm(), session.principalId());
        if (owner.equals(scope.maker())) {
            throw new ForbiddenException();
        }
        switch (scope.action()) {
            case VERIFY_REFUND_CREDIT -> access.requirePermission(session, Permission.ORDER_REFUND);
            case APPROVE_SCORE_CORRECTION -> access.requirePermission(session, Permission.GRADING_MODIFY);
            case MANAGE_EVIDENCE_HOLD -> {
                access.requirePermission(session, Permission.SUPPORT_VIEW);
                access.requirePermission(session, Permission.SUPPORT_MODIFY);
            }
            case READ_HELD_EVIDENCE -> access.requirePermission(session, Permission.SUPPORT_VIEW);
        }
        var params = bindings(owner, scope);
        String pin = "";
        if (expected != null) {
            pin = " AND id = :id AND version = :version ";
            params.addValue("id", expected.delegationId()).addValue("version", expected.version());
        }
        return db.sql("SELECT id, version FROM identity.ops_delegation WHERE " + EXACT_SCOPE + pin + """
                 AND revoked_at IS NULL AND valid_from <= statement_timestamp() AND valid_until > statement_timestamp()
                 ORDER BY granted_at DESC, id LIMIT 1 FOR SHARE
                """).paramSource(params)
                .query((rs, row) -> new Receipt(rs.getObject(1, UUID.class), rs.getLong(2), session))
                .optional().orElseThrow(ForbiddenException::new);
    }

    private Principal grantor() {
        var session = access.currentSession();
        var actor = new Principal(session.realm(), session.principalId());
        if (!authorities.grantors().contains(actor)) {
            throw new ForbiddenException();
        }
        access.requirePermission(session, Permission.USER_ASSIGN);
        return actor;
    }

    private MapSqlParameterSource bindings(Principal owner, Scope scope) {
        var maker = scope.maker();
        return new MapSqlParameterSource("ownerRealm", owner.realm().name()).addValue("ownerId", owner.id())
                .addValue("action", scope.action().name()).addValue("caseId", scope.caseId())
                .addValue("sourceId", scope.sourceId()).addValue("revision", scope.revision())
                .addValue("items", new SqlArrayValue("uuid", scope.itemIds().stream().sorted().toArray()))
                .addValue("makerRealm", maker == null ? null : maker.realm().name())
                .addValue("makerId", maker == null ? null : maker.id());
    }

    private void record(String transition, UUID id, long version, Principal actor, UUID basisId) {
        audit.record(AuditEvent.builder("identity", "OPS_DELEGATION_" + transition)
                .target("OPS_DELEGATION", id.toString(), null)
                .actor(actor.id(), null, null, actor.realm() == Realm.MASTER ? AuditActorType.PLATFORM : AuditActorType.USER)
                .after(Map.of("version", version, "basisId", basisId.toString())).build());
    }
}
