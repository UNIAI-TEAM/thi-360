package vn.unicom.thi360.identity.application;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.identity.spi.GraderCandidate;
import vn.unicom.thi360.identity.spi.GraderDirectory;
import vn.unicom.thi360.identity.spi.MaskIdentity;
import vn.unicom.thi360.identity.spi.Permissions;

@Service
@Transactional(readOnly = true)
public class GraderDirectoryService implements GraderDirectory {

    private static final String ELIGIBLE_APP_PREDICATE = """
            u.status = 2
            AND u.deleted_at IS NULL
            AND EXISTS (
                SELECT 1
                FROM identity.user_role ur_m
                JOIN identity.role r_m ON r_m.id = ur_m.role_id
                WHERE ur_m.user_id = u.id
                  AND r_m.status = 1
                  AND r_m.access = 1
            )
            AND (
                EXISTS (
                    SELECT 1
                    FROM identity.user_role ur
                    JOIN identity.role r ON r.id = ur.role_id
                    JOIN identity.role_permission rp ON rp.role_id = r.id
                    JOIN identity.permission p ON p.id = rp.permission_id
                    WHERE ur.user_id = u.id
                      AND r.status = 1
                      AND p.code = ?
                )
                OR EXISTS (
                    SELECT 1
                    FROM identity.user_permission up
                    JOIN identity.permission p ON p.id = up.permission_id
                    WHERE up.user_id = u.id
                      AND p.code = ?
                )
            )
            """;

    private static final String SEARCH_UNFILTERED_SQL = """
            SELECT id, full_name, email FROM (
                SELECT u.id,
                       u.full_name,
                       u.email,
                       COALESCE(u.email_normalized, LOWER(u.username)) AS sort_key
                FROM identity.user_account u
                WHERE
            """ + ELIGIBLE_APP_PREDICATE + """
                UNION ALL
                SELECT p.id,
                       COALESCE(NULLIF(BTRIM(p.full_name), ''), p.username) AS full_name,
                       NULL::text AS email,
                       LOWER(p.username) AS sort_key
                FROM identity.platform_admin p
            ) candidates
            ORDER BY LOWER(full_name) ASC, sort_key ASC, id ASC
            LIMIT ?
            """;

    private static final String SEARCH_FILTERED_SQL = """
            SELECT id, full_name, email FROM (
                SELECT u.id,
                       u.full_name,
                       u.email,
                       COALESCE(u.email_normalized, LOWER(u.username)) AS sort_key
                FROM identity.user_account u
                WHERE
            """ + ELIGIBLE_APP_PREDICATE + """
                  AND (LOWER(u.full_name) LIKE ? ESCAPE '\\'
                       OR (u.email_normalized IS NOT NULL AND u.email_normalized LIKE ? ESCAPE '\\'))
                UNION ALL
                SELECT p.id,
                       COALESCE(NULLIF(BTRIM(p.full_name), ''), p.username) AS full_name,
                       NULL::text AS email,
                       LOWER(p.username) AS sort_key
                FROM identity.platform_admin p
                WHERE LOWER(p.username) LIKE ? ESCAPE '\\'
                   OR (p.full_name IS NOT NULL AND LOWER(p.full_name) LIKE ? ESCAPE '\\')
            ) candidates
            ORDER BY LOWER(full_name) ASC, sort_key ASC, id ASC
            LIMIT ?
            """;

    private static final String IS_ELIGIBLE_SQL = """
            SELECT EXISTS (
                SELECT 1
                FROM identity.user_account u
                WHERE u.id = ?
                  AND
            """ + ELIGIBLE_APP_PREDICATE + """
            ) OR EXISTS (
                SELECT 1
                FROM identity.platform_admin p
                WHERE p.id = ?
            )
            """;

    private static final String MASK_USER_SQL =
            "SELECT full_name, email, username FROM identity.user_account WHERE id = ?";

    private static final String MASK_ADMIN_SQL =
            "SELECT full_name, username FROM identity.platform_admin WHERE id = ?";

    private final JdbcTemplate jdbcTemplate;

    public GraderDirectoryService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate must not be null");
    }

    @Override
    public List<GraderCandidate> search(String query, int limit) {
        if (limit <= 0) {
            return List.of();
        }
        int capped = Math.clamp(limit, 1, 100);
        String trimmed = query == null || query.isBlank() ? null : query.strip().toLowerCase(Locale.ROOT);
        String pattern = trimmed == null
                ? null
                : "%" + trimmed.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";

        String sql = pattern == null ? SEARCH_UNFILTERED_SQL : SEARCH_FILTERED_SQL;
        Object[] args = pattern == null
                ? new Object[] {Permissions.GRADING_MODIFY, Permissions.GRADING_MODIFY, capped}
                : new Object[] {
                        Permissions.GRADING_MODIFY,
                        Permissions.GRADING_MODIFY,
                        pattern,
                        pattern,
                        pattern,
                        pattern,
                        capped
                };

        List<GraderCandidate> results = jdbcTemplate.query(
                sql,
                (rs, rowNum) -> new GraderCandidate(
                        rs.getObject("id", UUID.class),
                        rs.getString("full_name"),
                        rs.getString("email")),
                args);
        return List.copyOf(results);
    }

    @Override
    public boolean isEligible(UUID userId) {
        if (userId == null) {
            return false;
        }
        Boolean eligible = jdbcTemplate.queryForObject(
                IS_ELIGIBLE_SQL,
                Boolean.class,
                userId,
                Permissions.GRADING_MODIFY,
                Permissions.GRADING_MODIFY,
                userId);
        return Boolean.TRUE.equals(eligible);
    }

    @Override
    public Optional<MaskIdentity> maskIdentity(UUID userId) {
        if (userId == null) {
            return Optional.empty();
        }
        List<MaskIdentity> accounts = jdbcTemplate.query(
                MASK_USER_SQL,
                (rs, rowNum) -> new MaskIdentity(
                        rs.getString("full_name"),
                        rs.getString("email"),
                        rs.getString("username")),
                userId);
        if (!accounts.isEmpty()) {
            return Optional.of(accounts.getFirst());
        }
        List<MaskIdentity> admins = jdbcTemplate.query(
                MASK_ADMIN_SQL,
                (rs, rowNum) -> new MaskIdentity(
                        rs.getString("full_name"),
                        null,
                        rs.getString("username")),
                userId);
        return admins.isEmpty() ? Optional.empty() : Optional.of(admins.getFirst());
    }
}
