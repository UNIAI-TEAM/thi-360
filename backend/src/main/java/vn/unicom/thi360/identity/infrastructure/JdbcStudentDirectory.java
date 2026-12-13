package vn.unicom.thi360.identity.infrastructure;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import vn.unicom.thi360.identity.domain.RoleStatus;
import vn.unicom.thi360.identity.domain.UserStatus;
import vn.unicom.thi360.identity.spi.StudentDirectory;
import vn.unicom.thi360.identity.spi.StudentOption;
import vn.unicom.thi360.shared.security.Access;

@Repository
public class JdbcStudentDirectory implements StudentDirectory {

    private static final int BATCH_SIZE = 1000;
    private static final int MAX_SEARCH_LIMIT = 100;

    private static final String ACTIVE_STUDENT_PREDICATE = """
            u.status = :activeStatus
            AND u.deleted_at IS NULL
            AND NOT EXISTS (
                SELECT 1
                FROM identity.user_role ur
                JOIN identity.role r ON r.id = ur.role_id
                WHERE ur.user_id = u.id
                  AND r.status = :activeRoleStatus
                  AND r.access = :manageAccess
            )
            """;

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcStudentDirectory(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc);
    }

    @Override
    public long countActiveStudents() {
        Long count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM identity.user_account u WHERE " + ACTIVE_STUDENT_PREDICATE,
                activeStudentParams(),
                Long.class);
        return count == null ? 0L : count;
    }

    @Override
    public List<UUID> activeStudentIdsAfter(UUID after, int limit) {
        if (limit <= 0) {
            return List.of();
        }
        MapSqlParameterSource params = activeStudentParams().addValue("limit", limit);
        String sql;
        if (after == null) {
            sql = """
                    SELECT u.id
                    FROM identity.user_account u
                    WHERE %s
                    ORDER BY u.id ASC
                    LIMIT :limit
                    """.formatted(ACTIVE_STUDENT_PREDICATE);
        } else {
            params.addValue("after", after);
            sql = """
                    SELECT u.id
                    FROM identity.user_account u
                    WHERE %s
                      AND u.id > :after
                    ORDER BY u.id ASC
                    LIMIT :limit
                    """.formatted(ACTIVE_STUDENT_PREDICATE);
        }
        return jdbc.query(sql, params, (rs, rowNum) -> rs.getObject("id", UUID.class));
    }

    @Override
    public Set<UUID> retainActiveStudents(Collection<UUID> ids) {
        List<UUID> uniqueIds = distinctNonNull(ids);
        if (uniqueIds.isEmpty()) {
            return Set.of();
        }
        String sql = """
                SELECT u.id
                FROM identity.user_account u
                WHERE u.id IN (:ids)
                  AND %s
                """.formatted(ACTIVE_STUDENT_PREDICATE);
        Set<UUID> active = new LinkedHashSet<>();
        for (int start = 0; start < uniqueIds.size(); start += BATCH_SIZE) {
            List<UUID> chunk = uniqueIds.subList(start, Math.min(start + BATCH_SIZE, uniqueIds.size()));
            MapSqlParameterSource params = activeStudentParams().addValue("ids", chunk);
            active.addAll(jdbc.query(sql, params, (rs, rowNum) -> rs.getObject("id", UUID.class)));
        }
        return Set.copyOf(active);
    }

    @Override
    public List<StudentOption> searchActiveStudents(String query, int limit) {
        if (limit <= 0) {
            return List.of();
        }
        int safeLimit = Math.min(limit, MAX_SEARCH_LIMIT);
        MapSqlParameterSource params = activeStudentParams().addValue("limit", safeLimit);
        String filter = "";
        String trimmed = query == null ? "" : query.strip();
        if (!trimmed.isEmpty()) {
            params.addValue("pattern", "%" + escapeLike(trimmed) + "%");
            filter = " AND (u.full_name ILIKE :pattern ESCAPE '\\' OR COALESCE(u.email, '') ILIKE :pattern ESCAPE '\\')";
        }
        String sql = """
                SELECT u.id, u.full_name, u.email
                FROM identity.user_account u
                WHERE %s%s
                ORDER BY lower(u.full_name) ASC, u.id ASC
                LIMIT :limit
                """.formatted(ACTIVE_STUDENT_PREDICATE, filter);
        return jdbc.query(sql, params, (rs, rowNum) -> new StudentOption(
                rs.getObject("id", UUID.class),
                rs.getString("full_name"),
                rs.getString("email")));
    }

    @Override
    public Map<UUID, StudentOption> findStudents(Collection<UUID> ids) {
        List<UUID> uniqueIds = distinctNonNull(ids);
        if (uniqueIds.isEmpty()) {
            return Map.of();
        }
        String sql = """
                SELECT u.id, u.full_name, u.email
                FROM identity.user_account u
                WHERE u.id IN (:ids)
                """;
        Map<UUID, StudentOption> result = new LinkedHashMap<>();
        for (int start = 0; start < uniqueIds.size(); start += BATCH_SIZE) {
            List<UUID> chunk = uniqueIds.subList(start, Math.min(start + BATCH_SIZE, uniqueIds.size()));
            jdbc.query(sql, new MapSqlParameterSource("ids", chunk), rs -> {
                UUID id = rs.getObject("id", UUID.class);
                result.put(id, new StudentOption(id, rs.getString("full_name"), rs.getString("email")));
            });
        }
        return Map.copyOf(result);
    }

    private static MapSqlParameterSource activeStudentParams() {
        return new MapSqlParameterSource()
                .addValue("activeStatus", UserStatus.ACTIVE.code())
                .addValue("activeRoleStatus", RoleStatus.ACTIVE.code())
                .addValue("manageAccess", Access.MANAGE.code());
    }

    private static List<UUID> distinctNonNull(Collection<UUID> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        Set<UUID> seen = new LinkedHashSet<>();
        for (UUID id : ids) {
            if (id != null) {
                seen.add(id);
            }
        }
        return new ArrayList<>(seen);
    }

    private static String escapeLike(String value) {
        return value
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
    }
}
