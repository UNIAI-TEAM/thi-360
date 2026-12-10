package vn.unicom.thi360.attempt.metricfeed;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.attempt.metricfeed.spi.AttemptLifecycleEvidence;
import vn.unicom.thi360.exam.spi.PublishedExamPort;

@Repository
class JdbcAttemptLifecycleEvidence implements AttemptLifecycleEvidence {
    private final JdbcClient db;
    private final PublishedExamPort publishedExams;
    private final Clock clock;

    JdbcAttemptLifecycleEvidence(JdbcClient db, PublishedExamPort publishedExams, Clock clock) {
        this.db = db;
        this.publishedExams = publishedExams;
        this.clock = clock;
    }

    @Override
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
                """).param("id", id).param("lo", Timestamp.from(from)).param("hi", Timestamp.from(until)).query((r, i) -> {
            Timestamp open = r.getTimestamp("started_at"), finish = r.getTimestamp("finished_at");
            return new Activity(r.getObject("id", UUID.class), r.getObject("grant_id", UUID.class),
                    open == null ? null : open.toInstant(), finish == null ? null : finish.toInstant(), r.getString("end_reason"),
                    r.getBoolean("witnessed"), r.getBoolean("generation_failed"), r.getBoolean("save_failed"), r.getBoolean("grading_failed"));
        }).optional();
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PeriodSummary summarizePeriod(PeriodFilter filter) {
        Objects.requireNonNull(filter, "filter");
        Instant asOf = clock.instant();
        UUID examId = filter.examId();
        Integer versionNo = null;
        if (filter.productVersionId() != null) {
            var key = publishedExams.findVersionKeyById(filter.productVersionId()).orElse(null);
            if (key == null || (examId != null && !examId.equals(key.examId()))) {
                return new PeriodSummary(0L, List.of(), 0L, asOf);
            }
            examId = key.examId();
            versionNo = key.versionNo();
        }

        var dimSql = new StringBuilder();
        var dimParams = new LinkedHashMap<String, Object>();
        if (examId != null) {
            dimSql.append("\n  AND a.exam_id = :examId");
            dimParams.put("examId", examId);
        }
        if (versionNo != null) {
            dimSql.append("\n  AND a.exam_version_no = :versionNo");
            dimParams.put("versionNo", versionNo);
        }
        String scope = mapFormToScope(filter.form());
        if (scope != null) {
            dimSql.append("\n  AND a.scope = :scope");
            dimParams.put("scope", scope);
        }
        if (filter.subjectId() != null) {
            dimSql.append("\n  AND a.subject_item_id = :subjectId");
            dimParams.put("subjectId", filter.subjectId());
        }
        if (filter.status() != null) {
            dimSql.append("\n  AND a.state = :status");
            dimParams.put("status", filter.status());
        }

        Timestamp from = Timestamp.from(filter.from());
        Timestamp until = Timestamp.from(filter.until());
        Timestamp cut = Timestamp.from(asOf);

        String startedSql = """
                SELECT COUNT(*)
                FROM attempt.attempt a
                WHERE a.started_at IS NOT NULL
                  AND a.started_at >= :from
                  AND a.started_at < :until
                  AND a.started_at <= :asOf
                """ + dimSql;
        long started = bind(db.sql(startedSql), from, until, cut, dimParams).query(Long.class).single();

        String closedSql = """
                SELECT a.id,
                       (a.state IN ('GRADING', 'PENDING_REVIEW')) AS awaiting_grade
                FROM attempt.attempt a
                WHERE a.started_at IS NOT NULL
                  AND a.end_reason IN ('SUBMITTED', 'TIME_UP')
                  AND a.finished_at >= :from
                  AND a.finished_at < :until
                  AND a.finished_at <= :asOf
                  AND EXISTS (
                      SELECT 1 FROM attempt.attempt_event e
                      WHERE e.attempt_id = a.id
                        AND e.part_id IS NULL
                        AND e.type = a.end_reason
                        AND e.data->>'finishedAt' IS NOT NULL
                        AND (e.data->>'finishedAt')::timestamptz = a.finished_at
                  )
                """ + dimSql;
        List<ClosedAttempt> closed = bind(db.sql(closedSql), from, until, cut, dimParams)
                .query((r, i) -> new ClosedAttempt(r.getObject("id", UUID.class), r.getBoolean("awaiting_grade")))
                .list();

        String failureSql = """
                SELECT COUNT(*)
                FROM attempt.attempt a
                WHERE (
                    (a.end_reason = 'FAULT_CLOSED'
                     AND a.finished_at >= :from
                     AND a.finished_at < :until
                     AND a.finished_at <= :asOf)
                    OR EXISTS (
                        SELECT 1 FROM attempt.attempt_event e
                        WHERE e.attempt_id = a.id
                          AND e.type IN ('GENERATION_FAILED', 'SAVE_REJECTED', 'GRADING_FAILED')
                          AND e.at >= :from
                          AND e.at < :until
                          AND e.at <= :asOf
                    )
                )
                """ + dimSql;
        long failures = bind(db.sql(failureSql), from, until, cut, dimParams).query(Long.class).single();

        return new PeriodSummary(started, closed, failures, asOf);
    }

    private static JdbcClient.StatementSpec bind(JdbcClient.StatementSpec spec, Timestamp from, Timestamp until,
            Timestamp asOf, Map<String, Object> dims) {
        var bound = spec.param("from", from).param("until", until).param("asOf", asOf);
        for (var e : dims.entrySet()) {
            bound = bound.param(e.getKey(), e.getValue());
        }
        return bound;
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
}
