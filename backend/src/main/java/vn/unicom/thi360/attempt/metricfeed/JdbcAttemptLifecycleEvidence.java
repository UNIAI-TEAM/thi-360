package vn.unicom.thi360.attempt.metricfeed;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import vn.unicom.thi360.attempt.metricfeed.spi.AttemptLifecycleEvidence;

@Repository
class JdbcAttemptLifecycleEvidence implements AttemptLifecycleEvidence {
    private final JdbcClient db;
    JdbcAttemptLifecycleEvidence(JdbcClient db) { this.db=db; }

    public Optional<Activity> observed(UUID id, Instant from, Instant until) {
        return db.sql("""
                SELECT a.id,a.grant_id,a.started_at,a.finished_at,a.end_reason,
                  EXISTS(SELECT 1 FROM attempt.attempt_event e WHERE e.attempt_id=a.id
                    AND e.part_id IS NULL AND e.type=a.end_reason AND e.type IN ('SUBMITTED','TIME_UP')
                    AND e.data->>'finishedAt' IS NOT NULL
                    AND (e.data->>'finishedAt')::timestamptz=a.finished_at) AS witnessed,
                  EXISTS(SELECT 1 FROM attempt.attempt_event e WHERE e.attempt_id=a.id AND e.type='GENERATION_FAILED'
                    AND e.at>=:lo AND e.at<:hi) AS generation_failed,
                  EXISTS(SELECT 1 FROM attempt.attempt_event e WHERE e.attempt_id=a.id AND e.type='SAVE_REJECTED'
                    AND e.at>=:lo AND e.at<:hi) AS save_failed,
                  EXISTS(SELECT 1 FROM attempt.attempt_event e WHERE e.attempt_id=a.id AND e.type='GRADING_FAILED'
                    AND e.at>=:lo AND e.at<:hi) AS grading_failed
                FROM attempt.attempt a WHERE a.id=:id
                """).param("id",id).param("lo",Timestamp.from(from)).param("hi",Timestamp.from(until)).query((r,i) -> {
            Timestamp open=r.getTimestamp("started_at"), finish=r.getTimestamp("finished_at");
            return new Activity(r.getObject("id",UUID.class),r.getObject("grant_id",UUID.class),
                    open==null?null:open.toInstant(),finish==null?null:finish.toInstant(),r.getString("end_reason"),
                    r.getBoolean("witnessed"),r.getBoolean("generation_failed"),r.getBoolean("save_failed"),r.getBoolean("grading_failed"));
        }).optional();
    }
}
