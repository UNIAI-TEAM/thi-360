package vn.unicom.thi360.attempt;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.attempt.spi.OfficialGradeSource;
import vn.unicom.thi360.attempt.spi.OfficialGradeSource.Revision;

/** Test read: the official decision in force at a cutoff, loaded back through the SPI by its identity. */
public final class OfficialGradeAt {
    private OfficialGradeAt() {}

    public static Optional<Revision> at(JdbcTemplate jdbc, OfficialGradeSource source, UUID attempt, Instant cutoff) {
        return jdbc.query("""
                SELECT id FROM attempt.official_grade_revision WHERE attempt_id = ? AND effective_at <= ?
                ORDER BY effective_at DESC, revision_no DESC LIMIT 1
                """, (rs, n) -> rs.getObject(1, UUID.class), attempt, Timestamp.from(cutoff))
                .stream().findFirst().flatMap(source::revision);
    }
}
