package vn.unicom.thi360.attempt.supportref;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import vn.unicom.thi360.attempt.application.AttemptAccessGate;
import vn.unicom.thi360.shared.api.NotFoundException;
import vn.unicom.thi360.support.intake.spi.SupportReferenceSource;

@RestController
class MyOfficialResultRevision {
    private final JdbcTemplate db;
    private final AttemptAccessGate access;
    private final SupportReferenceSource results;

    MyOfficialResultRevision(JdbcTemplate db, AttemptAccessGate access,
            @Qualifier("examResultReferenceSource") SupportReferenceSource results) {
        this.results = results;
        this.db = db;
        this.access = access;
    }

    record Score(UUID id, UUID attemptId, long revision, UUID previousId, String source, OffsetDateTime effectiveAt,
            BigDecimal rawScore, BigDecimal displayScore, BigDecimal rawMaximum, BigDecimal scaleMaximum) {}

    @GetMapping("/api/v1/me/attempts/result-revisions/{revisionId}")
    Score getOfficialResultRevision(@PathVariable UUID revisionId) {
        UUID owner = access.requireLearner();
        if (!results.visibleTo(owner, revisionId)) throw new NotFoundException("NOT_FOUND", null);
        return db.query("""
                SELECT r.id,r.attempt_id,r.revision_no,r.previous_id,r.source_kind,r.effective_at,
                       r.raw_score,r.display_score,r.raw_max,r.scale_max
                FROM attempt.official_grade_revision r JOIN attempt.attempt a ON a.id=r.attempt_id
                WHERE a.user_id=? AND r.id=?
                """,
                (rs, n) -> new Score(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getLong(3),
                        rs.getObject(4, UUID.class), rs.getString(5), rs.getObject(6, OffsetDateTime.class),
                        rs.getBigDecimal(7), rs.getBigDecimal(8), rs.getBigDecimal(9), rs.getBigDecimal(10)),
                owner, revisionId).stream().findFirst()
                .orElseThrow(() -> new NotFoundException("NOT_FOUND", null));
    }
}
