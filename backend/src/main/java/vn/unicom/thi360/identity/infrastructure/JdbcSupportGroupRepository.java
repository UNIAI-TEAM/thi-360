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
import vn.unicom.thi360.identity.spi.SupportGroupInactiveException;
import vn.unicom.thi360.identity.spi.SupportGroupRef;

@Repository
public class JdbcSupportGroupRepository implements SupportGroupDirectory {

    private static final String INTAKE_MUTEX_KEY = "support_group_intake";
    private static final String SELECT_COLUMNS =
            "SELECT id, name_vi, name_en, status, intake, version, created_at, created_by, updated_at, updated_by "
                    + "FROM identity.support_group";

    public record NameConflict(boolean nameViTaken, boolean nameEnTaken) {
        public boolean hasConflict() {
            return nameViTaken || nameEnTaken;
        }
    }

    private final JdbcClient db;

    public JdbcSupportGroupRepository(JdbcClient db) {
        this.db = db;
    }

    @Override
    @Transactional(readOnly = true)
    public UUID intakeGroupId() {
        return selectActiveIntakeGroupId();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID lockIntakeGroupForWrite() {
        db.sql("SELECT pg_advisory_xact_lock_shared(hashtextextended(?, 0))")
                .param(INTAKE_MUTEX_KEY)
                .query()
                .singleRow();
        // Separate statement so READ COMMITTED takes a fresh snapshot after acquiring the lock.
        return selectActiveIntakeGroupId();
    }

    private UUID selectActiveIntakeGroupId() {
        return db.sql("SELECT id FROM identity.support_group WHERE intake = true AND status = 'ACTIVE'")
                .query(UUID.class)
                .optional()
                .orElseThrow(() -> new IllegalStateException("No active intake support group configured"));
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
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<SupportGroupRef> findForShare(UUID id) {
        if (id == null) {
            return Optional.empty();
        }
        return db.sql("SELECT id, name_vi, name_en, status, intake FROM identity.support_group WHERE id = ? FOR SHARE")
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
        if (groupId == null) {
            throw new SupportGroupInactiveException();
        }
        Optional<String> status = db.sql("SELECT status FROM identity.support_group WHERE id = ? FOR SHARE")
                .param(groupId)
                .query(String.class)
                .optional();
        if (status.isEmpty() || !SupportGroupStatus.ACTIVE.name().equals(status.get())) {
            throw new SupportGroupInactiveException();
        }
    }

    public void lockIntakeMutex() {
        db.sql("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))")
                .param(INTAKE_MUTEX_KEY)
                .query()
                .singleRow();
    }

    public Optional<SupportGroupRecord> lockByIdForUpdate(UUID id) {
        if (id == null) {
            return Optional.empty();
        }
        return db.sql(SELECT_COLUMNS + " WHERE id = ? FOR UPDATE")
                .param(id)
                .query(JdbcSupportGroupRepository::toRecord)
                .optional();
    }

    public Optional<SupportGroupRecord> lockCurrentIntakeForUpdate() {
        return db.sql(SELECT_COLUMNS + " WHERE intake = true FOR UPDATE")
                .query(JdbcSupportGroupRepository::toRecord)
                .optional();
    }

    public NameConflict findConflictingNames(UUID excludeId, String nameViNorm, String nameEnNorm) {
        String sql = excludeId == null
                ? """
                  SELECT
                      EXISTS(SELECT 1 FROM identity.support_group WHERE name_vi_norm = ?) AS vi_taken,
                      EXISTS(SELECT 1 FROM identity.support_group WHERE name_en_norm = ?) AS en_taken
                  """
                : """
                  SELECT
                      EXISTS(SELECT 1 FROM identity.support_group WHERE id <> ? AND name_vi_norm = ?) AS vi_taken,
                      EXISTS(SELECT 1 FROM identity.support_group WHERE id <> ? AND name_en_norm = ?) AS en_taken
                  """;
        var spec = db.sql(sql);
        if (excludeId == null) {
            spec = spec.params(nameViNorm, nameEnNorm);
        } else {
            spec = spec.params(excludeId, nameViNorm, excludeId, nameEnNorm);
        }
        return spec.query((rs, rowNum) -> new NameConflict(rs.getBoolean("vi_taken"), rs.getBoolean("en_taken")))
                .single();
    }

    public SupportGroupRecord insert(SupportGroupRecord group, String nameViNorm, String nameEnNorm) {
        return db.sql("""
                        INSERT INTO identity.support_group (
                            id, name_vi, name_en, name_vi_norm, name_en_norm,
                            status, intake, version, created_at, created_by, updated_at, updated_by
                        )
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        RETURNING id, name_vi, name_en, status, intake, version,
                                  created_at, created_by, updated_at, updated_by
                        """)
                .params(
                        group.id(),
                        group.nameVi(),
                        group.nameEn(),
                        nameViNorm,
                        nameEnNorm,
                        group.status().name(),
                        group.intake(),
                        group.version(),
                        Timestamp.from(group.createdAt()),
                        group.createdBy(),
                        Timestamp.from(group.updatedAt()),
                        group.updatedBy())
                .query(JdbcSupportGroupRepository::toRecord)
                .single();
    }

    public SupportGroupRecord updateNames(
            UUID id,
            String nameVi,
            String nameEn,
            String nameViNorm,
            String nameEnNorm,
            Instant updatedAt,
            UUID updatedBy) {
        return db.sql("""
                        UPDATE identity.support_group
                        SET name_vi = ?,
                            name_en = ?,
                            name_vi_norm = ?,
                            name_en_norm = ?,
                            version = version + 1,
                            updated_at = ?,
                            updated_by = ?
                        WHERE id = ?
                        RETURNING id, name_vi, name_en, status, intake, version,
                                  created_at, created_by, updated_at, updated_by
                        """)
                .params(nameVi, nameEn, nameViNorm, nameEnNorm, Timestamp.from(updatedAt), updatedBy, id)
                .query(JdbcSupportGroupRepository::toRecord)
                .single();
    }

    public SupportGroupRecord updateStatus(UUID id, SupportGroupStatus status, Instant updatedAt, UUID updatedBy) {
        return db.sql("""
                        UPDATE identity.support_group
                        SET status = ?,
                            version = version + 1,
                            updated_at = ?,
                            updated_by = ?
                        WHERE id = ?
                        RETURNING id, name_vi, name_en, status, intake, version,
                                  created_at, created_by, updated_at, updated_by
                        """)
                .params(status.name(), Timestamp.from(updatedAt), updatedBy, id)
                .query(JdbcSupportGroupRepository::toRecord)
                .single();
    }

    public SupportGroupRecord updateIntake(UUID id, boolean intake, Instant updatedAt, UUID updatedBy) {
        return db.sql("""
                        UPDATE identity.support_group
                        SET intake = ?,
                            version = version + 1,
                            updated_at = ?,
                            updated_by = ?
                        WHERE id = ?
                        RETURNING id, name_vi, name_en, status, intake, version,
                                  created_at, created_by, updated_at, updated_by
                        """)
                .params(intake, Timestamp.from(updatedAt), updatedBy, id)
                .query(JdbcSupportGroupRepository::toRecord)
                .single();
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
