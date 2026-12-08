package vn.unicom.thi360.attempt.tracefeed;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import vn.unicom.thi360.attempt.tracefeed.spi.IssuedAttemptFeed;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.identity.spi.Permission;

/** Issued exam and question version numbers are sourced only from the recorded attempt. */
@Repository
public class IssuedAttemptReader implements IssuedAttemptFeed {
    private final JdbcClient db;
    private final OperationsAccess access;

    public IssuedAttemptReader(JdbcClient db, OperationsAccess access) {
        this.db = db;
        this.access = access;
    }

    @Override
    public Optional<UUID> adjustment(UUID originalAttempt, UUID compensationGrant) {
        var session=access.currentSession();
        access.requirePermission(session, Permission.AUDIT_VIEW);
        access.requirePermission(session, Permission.ATTEMPT_VIEW);
        return db.sql("""
                SELECT id FROM attempt.attempt_event WHERE attempt_id=? AND type='COMPENSATED'
                  AND data->>'grantId'=?
                """).params(originalAttempt,compensationGrant.toString()).query(UUID.class).optional();
    }

    @Override
    public List<Part> parts(UUID attemptId, boolean optionalOnly, UUID afterId, int limit) {
        require(false);
        if (limit < 1 || limit > 101) throw new IllegalArgumentException("Invalid part page size");
        return db.sql("""
                SELECT p.id,p.state,(p.choice_confirmed_at IS NOT NULL) AS confirmed
                FROM attempt.attempt_part p JOIN attempt.attempt a ON a.id=p.attempt_id
                WHERE p.attempt_id=:attempt AND a.attempt_no IS NOT NULL
                """ + (optionalOnly ? " AND (p.choice_deadline_at IS NOT NULL OR p.state='AWAITING_CHOICE')" :
                        " AND p.state IN ('OPEN','CLOSED') AND (p.choice_deadline_at IS NULL OR p.choice_confirmed_at IS NOT NULL)")
                + (afterId == null ? "" : " AND p.id>:after") + " ORDER BY p.id LIMIT :limit")
                .param("attempt", attemptId).param("after", afterId).param("limit", limit).query(Part.class).list();
    }

    @Override
    public Optional<IssuedExam> exam(UUID attemptId) {
        require(false);
        return db.sql("""
                SELECT id AS attempt_id, grant_id, exam_id, exam_version_no FROM attempt.attempt
                WHERE id = ? AND attempt_no IS NOT NULL
                """).param(attemptId).query(IssuedExam.class).optional();
    }

    @Override
    public List<IssuedItem> items(UUID attemptId, UUID partId, UUID afterItemId, int size) {
        require(true);
        if (size < 1 || size > 101) {
            throw new IllegalArgumentException("Invalid item page size");
        }
        return db.sql("""
                SELECT i.id AS item_id, i.question_id, i.question_version_no, p.part_code, i.section_id, i.block_id,
                       CASE WHEN p.choice_confirmed_at IS NOT NULL THEN p.choice->>'optionCode' END AS confirmed_option_code
                FROM attempt.attempt_item i
                JOIN attempt.attempt_part p ON p.id = i.part_id AND p.attempt_id = i.attempt_id
                JOIN attempt.attempt a ON a.id = i.attempt_id
                WHERE i.attempt_id = :attempt AND i.part_id = :part AND i.in_scope
                  AND a.attempt_no IS NOT NULL AND p.state IN ('OPEN', 'CLOSED')
                  AND (p.choice_deadline_at IS NULL OR p.choice_confirmed_at IS NOT NULL)
                  AND (i.parent_item_id IS NULL OR EXISTS (
                    SELECT 1 FROM attempt.attempt_item parent WHERE parent.id = i.parent_item_id
                      AND parent.attempt_id = i.attempt_id AND parent.part_id = i.part_id AND parent.in_scope))
                """ + (afterItemId == null ? "" : " AND i.id > :afterId") + " ORDER BY i.id LIMIT :size")
                .param("attempt", attemptId).param("part", partId).param("afterId", afterItemId).param("size", size)
                .query(IssuedItem.class).list();
    }

    private void require(boolean questions) {
        var session = access.currentSession();
        access.requirePermission(session, Permission.AUDIT_VIEW);
        access.requirePermission(session, Permission.ATTEMPT_VIEW);
        access.requirePermission(session, Permission.EXAM_VIEW);
        if (questions) {
            access.requirePermission(session, Permission.QUESTION_VIEW);
        }
    }

    @Override
    public Optional<IssuedKnowledge> knowledge(UUID attempt, UUID item, UUID question, long version, UUID after, int size) {
        require(true);
        access.requirePermission(access.currentSession(), Permission.CATALOG_VIEW);
        if (size < 1 || size > 101) throw new IllegalArgumentException("Invalid knowledge page size");
        return db.sql("""
                SELECT i.issued_mapid_ids IS NOT NULL AS observed, ARRAY(
                  SELECT DISTINCT m FROM unnest(i.issued_mapid_ids) m
                  WHERE (CAST(:after AS uuid) IS NULL OR m>:after) ORDER BY m LIMIT :size) AS ids
                FROM attempt.attempt_item i JOIN attempt.attempt_part p ON p.id=i.part_id AND p.attempt_id=i.attempt_id
                WHERE i.id=:item AND i.attempt_id=:attempt AND i.question_id=:question AND i.question_version_no=:version
                  AND i.in_scope AND i.question_type<>'QUESTION_SET' AND p.state IN ('OPEN','CLOSED')
                  AND (p.choice_deadline_at IS NULL OR p.choice_confirmed_at IS NOT NULL)
                  AND (i.parent_item_id IS NULL OR EXISTS (SELECT 1 FROM attempt.attempt_item parent
                    WHERE parent.id=i.parent_item_id AND parent.attempt_id=i.attempt_id AND parent.in_scope))
                """).param("item",item).param("attempt",attempt).param("question",question).param("version",version)
                .param("after",after).param("size",size).query((rs,n) -> {
                    var ids=rs.getArray("ids");
                    try { return new IssuedKnowledge(rs.getBoolean("observed"), List.of((UUID[])ids.getArray())); }
                    finally { ids.free(); }
                }).optional();
    }
}
