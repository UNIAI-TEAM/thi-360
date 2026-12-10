package vn.unicom.thi360.attempt.infrastructure;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.attempt.spi.OfficialGradeSource;
import vn.unicom.thi360.exam.spi.PublishedExamPort;

@Repository
@Transactional(readOnly = true)
public class OfficialGradeSourceReader implements OfficialGradeSource {
    private final JdbcTemplate db;
    private final PublishedExamPort publishedExams;

    public OfficialGradeSourceReader(JdbcTemplate db) {
        this(db, null);
    }

    @Autowired
    public OfficialGradeSourceReader(JdbcTemplate db, PublishedExamPort publishedExams) {
        this.db = db;
        this.publishedExams = publishedExams;
    }

    @Override
    public Optional<Revision> revision(UUID revisionId) {
        return read("SELECT * FROM attempt.official_grade_revision WHERE id = ?", revisionId).stream().findFirst();
    }

    @Override
    public List<Revision> latestOfficialInPeriod(PeriodFilter filter) {
        Objects.requireNonNull(filter, "filter");
        UUID examId = filter.examId();
        Integer versionNo = null;
        if (filter.productVersionId() != null) {
            if (publishedExams == null) {
                return List.of();
            }
            var key = publishedExams.findVersionKeyById(filter.productVersionId()).orElse(null);
            if (key == null || (examId != null && !examId.equals(key.examId()))) {
                return List.of();
            }
            examId = key.examId();
            versionNo = key.versionNo();
        }
        String scope = mapFormToScope(filter.form());
        var sql = new StringBuilder("""
                SELECT * FROM (
                    SELECT DISTINCT ON (r.attempt_id) r.*
                    FROM attempt.official_grade_revision r
                    JOIN attempt.attempt a ON a.id = r.attempt_id
                    WHERE r.effective_at <= ?
                """);
        var params = new ArrayList<Object>();
        params.add(Timestamp.from(filter.asOf()));
        if (examId != null) {
            sql.append(" AND r.exam_id = ?");
            params.add(examId);
        }
        if (versionNo != null) {
            sql.append(" AND r.exam_version_no = ?");
            params.add(versionNo);
        }
        if (scope != null) {
            sql.append(" AND r.scope = ?");
            params.add(scope);
        }
        if (filter.subjectId() != null) {
            sql.append(" AND r.subject_id = ?");
            params.add(filter.subjectId());
        }
        if (filter.status() != null) {
            sql.append(" AND a.state = ?");
            params.add(filter.status());
        }
        sql.append("""
                    ORDER BY r.attempt_id, r.effective_at DESC, r.revision_no DESC
                ) latest
                WHERE latest.effective_at >= ? AND latest.effective_at < ?
                """);
        params.add(Timestamp.from(filter.from()));
        params.add(Timestamp.from(filter.until()));
        return read(sql.toString(), params.toArray());
    }

    private static String mapFormToScope(String form) {
        if (form == null) {
            return null;
        }
        return switch (form) {
            case "FULL" -> "FULL";
            case "SECTION" -> "PART";
            case "SUBJECT" -> "SUBJECT";
            case "TOPIC" -> "TOPIC";
            default -> form;
        };
    }

    private List<Revision> read(String selection, Object... params) {
        String sql = "WITH selected AS (" + selection + """
                ) SELECT r.*, i.item_id, i.question_id, i.question_version_no, i.part_id, i.part_code AS item_part,
                         i.section_id, i.block_id, i.subject_id AS item_subject, i.outcome, i.earned_points,
                         i.points_max, i.issued_mapid_ids,
                         row_number() OVER (PARTITION BY r.id ORDER BY i.item_id DESC) = 1 AS last_item
                  FROM selected r LEFT JOIN attempt.official_grade_item i ON i.revision_id = r.id
                  ORDER BY r.attempt_id, i.item_id
                """;
        return db.query(sql, rs -> {
            List<Revision> rows = new ArrayList<>();
            List<Item> items = new ArrayList<>();
            while (rs.next()) {
                if (rs.getObject("item_id") != null) items.add(item(rs));
                if (rs.getBoolean("last_item")) {
                    rows.add(header(rs, items));
                    items.clear();
                }
            }
            return List.copyOf(rows);
        }, params);
    }

    private static Revision header(ResultSet rs, List<Item> items) throws SQLException {
        return new Revision(rs.getObject("id", UUID.class), rs.getObject("attempt_id", UUID.class), rs.getLong("revision_no"), rs.getLong("attempt_version"),
                rs.getObject("previous_id", UUID.class), rs.getBoolean("initial_issuance"),
                Kind.valueOf(rs.getString("source_kind")), rs.getObject("correction_publication_id", UUID.class),
                rs.getObject("effective_at", OffsetDateTime.class).toInstant(), rs.getObject("exam_id", UUID.class),
                rs.getInt("exam_version_no"), rs.getString("exam_kind_code"), rs.getString("scope"), rs.getString("part_code"),
                rs.getObject("subject_id", UUID.class), rs.getObject("grant_id", UUID.class), rs.getString("scoring_method"),
                rs.getBigDecimal("raw_score"), rs.getBigDecimal("display_score"), rs.getBigDecimal("raw_max"),
                rs.getBigDecimal("scale_max"), rs.getString("end_reason"), rs.getString("fault_flag"), items);
    }

    private static Item item(ResultSet rs) throws SQLException {
        Array ids = rs.getArray("issued_mapid_ids");
        Knowledge knowledge;
        if (ids == null) knowledge = new Knowledge.Unobserved();
        else {
            try { knowledge = new Knowledge.Observed(List.of((UUID[]) ids.getArray())); }
            finally { ids.free(); }
        }
        String outcome = rs.getString("outcome");
        return new Item(rs.getObject("item_id", UUID.class), rs.getObject("question_id", UUID.class),
                rs.getInt("question_version_no"), rs.getObject("part_id", UUID.class), rs.getString("item_part"),
                rs.getString("section_id"), rs.getString("block_id"), rs.getObject("item_subject", UUID.class),
                outcome == null ? null : Outcome.valueOf(outcome), rs.getBigDecimal("earned_points"),
                rs.getBigDecimal("points_max"), knowledge);
    }
}
