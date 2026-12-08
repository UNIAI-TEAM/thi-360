package vn.unicom.thi360.attempt.metricfeed;

import java.util.ArrayList;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import vn.unicom.thi360.attempt.metricfeed.spi.IssuedAttemptEvidence;

@Repository
class JdbcIssuedAttemptEvidence implements IssuedAttemptEvidence {
    private final JdbcClient db;

    JdbcIssuedAttemptEvidence(JdbcClient db) { this.db = db; }

    @Override
    public Optional<Issued> issued(UUID id) {
        // Read the parent even when it has no issued items yet. No answer or grading columns.
        return db.sql("""
                SELECT a.id,a.grant_id,a.exam_id,a.exam_version_no,i.id AS item_id,i.question_id,i.question_version_no,
                       p.id AS part_id,p.part_code,i.section_id,i.block_id,i.issued_mapid_ids
                FROM attempt.attempt a LEFT JOIN attempt.attempt_item i ON i.attempt_id=a.id
                LEFT JOIN attempt.attempt_part p ON p.id=i.part_id AND p.attempt_id=a.id
                WHERE a.id=:id ORDER BY i.id
                """).param("id", id).query((ResultSetExtractor<Optional<Issued>>) rows -> {
                    if (!rows.next()) return Optional.empty();
                    UUID attempt = rows.getObject("id", UUID.class), grant = rows.getObject("grant_id", UUID.class),
                            exam = rows.getObject("exam_id", UUID.class);
                    int version = rows.getInt("exam_version_no");
                    var items = new ArrayList<Item>();
                    do {
                        UUID item = rows.getObject("item_id", UUID.class);
                        if (item != null) {
                            UUID part = rows.getObject("part_id", UUID.class);
                            Optional<Placement> placement = part == null ? Optional.empty() : Optional.of(
                                    new Placement(part, rows.getString("part_code"), rows.getString("section_id"),
                                            rows.getString("block_id")));
                            var array = rows.getArray("issued_mapid_ids");
                            Optional<java.util.Set<UUID>> mapids = Optional.empty();
                            if (array != null) {
                                try { mapids = Optional.of(java.util.Set.copyOf(java.util.Arrays.asList((UUID[]) array.getArray()))); }
                                finally { array.free(); }
                            }
                            items.add(new Item(item, rows.getObject("question_id", UUID.class),
                                    rows.getInt("question_version_no"), placement, mapids));
                        }
                    } while (rows.next());
                    return Optional.of(new Issued(attempt, grant, exam, version, items));
                });
    }
}
