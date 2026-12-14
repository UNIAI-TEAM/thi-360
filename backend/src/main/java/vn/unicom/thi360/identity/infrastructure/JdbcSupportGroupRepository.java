package vn.unicom.thi360.identity.infrastructure;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.identity.application.supportgroup.SupportGroupRecord;
import vn.unicom.thi360.identity.application.supportgroup.SupportGroupStatus;
import vn.unicom.thi360.identity.spi.SupportGroupDirectory;
import vn.unicom.thi360.identity.spi.SupportGroupRef;

@Repository
public class JdbcSupportGroupRepository implements SupportGroupDirectory {

    private static final String SELECT_COLUMNS =
            "SELECT id, name_vi, name_en, status, intake, version, created_at, created_by, updated_at, updated_by "
                    + "FROM identity.support_group";

    private final JdbcClient db;

    public JdbcSupportGroupRepository(JdbcClient db) {
        this.db = db;
    }

    @Override
    @Transactional(readOnly = true)
    public UUID intakeGroupId() {
        return db.sql("SELECT id FROM identity.support_group WHERE intake = true")
                .query(UUID.class)
                .optional()
                .orElseThrow(() -> new IllegalStateException("No intake support group configured"));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<SupportGroupRef> find(UUID id) {
        if (id == null) {
            return Optional.empty();
        }
        return db.sql("SELECT id, name_vi, name_en, status, intake FROM identity.support_group WHERE id = ?")
                .param(id)
                .query(JdbcSupportGroupRepository::toRef)
                .optional();
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, SupportGroupRef> byIds(Collection<UUID> ids) {
        if (ids == null || ids.isEmpty()) {
            return Map.of();
        }
        var result = new LinkedHashMap<UUID, SupportGroupRef>();
        db.sql("SELECT id, name_vi, name_en, status, intake FROM identity.support_group WHERE id IN (:ids)")
                .param("ids", ids)
                .query(JdbcSupportGroupRepository::toRef)
                .list()
                .forEach(ref -> result.put(ref.id(), ref));
        return Collections.unmodifiableMap(result);
    }

    @Override
    @Transactional(readOnly = true)
    public List<SupportGroupRef> listActive() {
        return db.sql("""
                        SELECT id, name_vi, name_en, status, intake
                        FROM identity.support_group
                        WHERE status = 'ACTIVE'
                        ORDER BY intake DESC, name_vi_norm ASC, id ASC
                        """)
                .query(JdbcSupportGroupRepository::toRef)
                .list();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireActiveForNewWork(UUID groupId) {
    }

    public Optional<SupportGroupRecord> findRecord(UUID id) {
        if (id == null) {
            return Optional.empty();
        }
        return db.sql(SELECT_COLUMNS + " WHERE id = ?")
                .param(id)
                .query(JdbcSupportGroupRepository::toRecord)
                .optional();
    }

    private static SupportGroupRef toRef(ResultSet rs, int rowNum) throws SQLException {
        return new SupportGroupRef(
                rs.getObject("id", UUID.class),
                rs.getString("name_vi"),
                rs.getString("name_en"),
                SupportGroupStatus.ACTIVE.name().equals(rs.getString("status")),
                rs.getBoolean("intake"));
    }

    private static SupportGroupRecord toRecord(ResultSet rs, int rowNum) throws SQLException {
        return new SupportGroupRecord(
                rs.getObject("id", UUID.class),
                rs.getString("name_vi"),
                rs.getString("name_en"),
                SupportGroupStatus.valueOf(rs.getString("status")),
                rs.getBoolean("intake"),
                rs.getInt("version"),
                toInstant(rs.getTimestamp("created_at")),
                rs.getObject("created_by", UUID.class),
                toInstant(rs.getTimestamp("updated_at")),
                rs.getObject("updated_by", UUID.class));
    }

    private static Instant toInstant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }
}
