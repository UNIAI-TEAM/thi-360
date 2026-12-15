package vn.unicom.thi360.exam.realtime;

import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.realtime.spi.ResourceAccess;
import vn.unicom.thi360.shared.security.Realm;

@Component
public class ExamCheckKeyAccess implements ResourceAccess {

    public static final String KIND = "exam-check";

    private final JdbcTemplate jdbc;

    public ExamCheckKeyAccess(JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc must not be null");
    }

    @Override
    public String kind() {
        return KIND;
    }

    @Override
    public boolean canRead(UUID principalId, Realm realm, String sessionId, String id) {
        UUID jobId = parseUuid(id);
        if (jobId == null || principalId == null || sessionId == null || sessionId.isBlank()) {
            return false;
        }
        Boolean exists = jdbc.queryForObject(
                """
                SELECT EXISTS (
                    SELECT 1
                    FROM exam.exam_check_job j
                    JOIN exam.exam e ON e.id = j.exam_id
                    WHERE j.id = ? AND e.deleted_at IS NULL
                )
                """,
                Boolean.class,
                jobId);
        return Boolean.TRUE.equals(exists);
    }

    private static UUID parseUuid(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(raw.trim());
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }
}
