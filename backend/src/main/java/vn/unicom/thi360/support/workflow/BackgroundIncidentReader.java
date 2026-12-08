package vn.unicom.thi360.support.workflow;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.identity.spi.OperationsAccess.Session;
import vn.unicom.thi360.identity.spi.SupportReportScope;
import vn.unicom.thi360.shared.api.ForbiddenException;
import vn.unicom.thi360.support.workflow.spi.BackgroundIncidentDisclosure;

import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Repository
class BackgroundIncidentReader implements BackgroundIncidentDisclosure {
    private final OperationsAccess access;
    private final SupportReportScope reports;
    private final JdbcClient db;

    BackgroundIncidentReader(OperationsAccess access, SupportReportScope reports, JdbcClient db) {
        this.access = access;
        this.reports = reports;
        this.db = db;
    }

    @Override
    @Transactional(
            readOnly = true,
            propagation = Propagation.REQUIRES_NEW,
            isolation = Isolation.REPEATABLE_READ)
    public Outcome evaluate(
            Session owner, long version, UUID epoch, Set<UUID> savedTeams, Set<UUID> ids) {
        var teams = Set.copyOf(savedTeams);
        var candidates = Set.copyOf(ids);
        if (owner == null
                || epoch == null
                || version < 0
                || teams.isEmpty()
                || candidates.size() > MAX_CANDIDATES)
            throw new IllegalArgumentException("Invalid saved incident selection");
        for (var team : teams) reports.requireAggregateQueue(owner, team);
        if (access.scopeVersion(owner) != version) throw new ForbiddenException();
        if (!db.sql("SELECT epoch FROM support.incident_membership_head WHERE singleton")
                .query(UUID.class)
                .optional()
                .filter(epoch::equals)
                .isPresent()) throw new SavedEpochUnavailable();
        var visible =
                db.sql(
                                "SELECT i.id FROM support.incident i WHERE i.id=ANY(:ids) AND "
                                        + TicketWorkflow.VISIBLE_INCIDENT
                                        + " ORDER BY i.id")
                        .params(TicketWorkflow.visibility(owner, teams))
                        .param("ids", new SqlArrayValue("uuid", candidates.toArray()))
                        .query(UUID.class)
                        .list();
        if (access.scopeVersion(owner) != version) throw new ForbiddenException();
        return outcome(visible);
    }

    private static Outcome outcome(List<UUID> sorted) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            var bytes = ByteBuffer.allocate(16);
            for (UUID id : sorted) {
                bytes.clear();
                bytes.putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits());
                digest.update(bytes.array());
            }
            return new Outcome(sorted.size(), HexFormat.of().formatHex(digest.digest()));
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }
}
