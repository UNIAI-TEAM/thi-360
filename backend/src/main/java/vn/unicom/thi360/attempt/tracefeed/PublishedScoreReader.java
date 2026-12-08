package vn.unicom.thi360.attempt.tracefeed;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Arrays;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.attempt.tracefeed.spi.PublishedScoreFeed;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.identity.spi.Permission;

@Repository
@Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW)
public class PublishedScoreReader implements PublishedScoreFeed {
    private static final String FOR_ATTEMPT = """
            SELECT id, attempt_id, base_version, result_version, published_at
            FROM attempt.score_publication WHERE attempt_id = ?
            """;
    private final JdbcClient db;
    private final OperationsAccess access;
    private static final String OFFICIAL = """
            SELECT id,attempt_id,revision_no,attempt_version,previous_id,initial_issuance,
                   effective_at,raw_score,display_score,raw_max,scale_max
            FROM attempt.official_grade_revision WHERE attempt_id=?
            """;

    public PublishedScoreReader(JdbcClient db, OperationsAccess access) {
        this.db = db;
        this.access = access;
    }

    @Override
    public Optional<Revision> publication(UUID attemptId, UUID publicationId) {
        return read(FOR_ATTEMPT + " AND id = ?", attemptId, publicationId);
    }

    @Override
    public Optional<Revision> previous(UUID attemptId, long resultVersion) {
        return read(FOR_ATTEMPT + " AND result_version = ?", attemptId, resultVersion);
    }

    @Override
    public Optional<Revision> next(UUID attemptId, long baseVersion) {
        return read(FOR_ATTEMPT + " AND base_version = ?", attemptId, baseVersion);
    }

    private Optional<Revision> read(String sql, UUID attemptId, Object exactKey) {
        requireScore();
        return db.sql(sql).params(attemptId, exactKey).query((rs, n) ->
                new Revision(rs.getObject("id", UUID.class), rs.getObject("attempt_id", UUID.class),
                        rs.getLong("base_version"), rs.getLong("result_version"),
                        rs.getObject("published_at", OffsetDateTime.class).toInstant())).optional();
    }

    @Override
    public Optional<Official> officialAt(UUID attemptId, Instant inclusiveCutoff) {
        return official(" AND effective_at<=? ORDER BY effective_at DESC,revision_no DESC LIMIT 1",
                attemptId, Timestamp.from(inclusiveCutoff));
    }

    @Override
    public Optional<Official> officialRevision(UUID attemptId, UUID revisionId) {
        return official(" AND id=?", attemptId, revisionId);
    }

    private Optional<Official> official(String condition, UUID attemptId, Object key) {
        requireScore();
        return db.sql(OFFICIAL + condition).params(attemptId, key).query((rs, n) ->
                new Official(rs.getObject("id", UUID.class), rs.getObject("attempt_id", UUID.class),
                        rs.getLong("revision_no"), rs.getLong("attempt_version"), rs.getObject("previous_id", UUID.class),
                        rs.getBoolean("initial_issuance"), rs.getObject("effective_at", OffsetDateTime.class).toInstant(),
                        rs.getBigDecimal("raw_score"), rs.getBigDecimal("display_score"), rs.getBigDecimal("raw_max"),
                        rs.getBigDecimal("scale_max"))).optional();
    }

    @Override
    public List<IssuedLeaf> issuedLeaves(UUID attemptId, UUID revisionId, UUID afterItemId, int limit) {
        var session = requireScore();
        access.requirePermission(session, Permission.EXAM_VIEW);
        access.requirePermission(session, Permission.QUESTION_VIEW);
        access.requirePermission(session, Permission.CATALOG_VIEW);
        if (limit < 1 || limit > 101) throw new IllegalArgumentException("Invalid leaf page size");
        var sql = """
                SELECT i.item_id,i.question_id,i.question_version_no,i.part_id,i.issued_mapid_ids
                FROM attempt.official_grade_item i
                JOIN attempt.official_grade_revision r ON r.id=i.revision_id
                WHERE r.attempt_id=:attempt AND r.id=:revision
                """ + (afterItemId == null ? "" : " AND i.item_id>:after") + " ORDER BY i.item_id LIMIT :limit";
        return db.sql(sql).param("attempt", attemptId).param("revision", revisionId).param("after", afterItemId)
                .param("limit", limit).query((rs, n) -> {
                    var ids = rs.getArray("issued_mapid_ids");
                    try {
                        return new IssuedLeaf(rs.getObject("item_id", UUID.class), rs.getObject("question_id", UUID.class),
                                rs.getInt("question_version_no"), rs.getObject("part_id", UUID.class),
                                ids == null ? Optional.empty() : Optional.of(Arrays.asList((UUID[]) ids.getArray())));
                    } finally {
                        if (ids != null) ids.free();
                    }
                }).list();
    }

    private OperationsAccess.Session requireScore() {
        var session = access.currentSession();
        access.requirePermission(session, Permission.AUDIT_VIEW);
        access.requirePermission(session, Permission.ATTEMPT_VIEW);
        access.requirePermission(session, Permission.GRADING_VIEW);
        return session;
    }
}
