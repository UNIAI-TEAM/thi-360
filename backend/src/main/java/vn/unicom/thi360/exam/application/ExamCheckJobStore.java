package vn.unicom.thi360.exam.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import vn.unicom.thi360.exam.realtime.ExamCheckKeyAccess;
import vn.unicom.thi360.realtime.spi.Audience;
import vn.unicom.thi360.realtime.spi.RealtimePublisher;
import vn.unicom.thi360.realtime.spi.ResourceRef;
import vn.unicom.thi360.realtime.spi.Signal;
import vn.unicom.thi360.realtime.spi.StaffPermissionCodes;
import vn.unicom.thi360.realtime.spi.Topic;
import vn.unicom.thi360.shared.api.ConflictException;
import vn.unicom.thi360.shared.api.NotFoundException;
import vn.unicom.thi360.shared.ids.Ids;

/** Short transactions for durable deep-check job lifecycle; never runs the solver. */
@Service
public class ExamCheckJobStore {
    static final Duration ABANDONED_AFTER = Duration.ofSeconds(150);
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final RealtimePublisher realtimePublisher;

    public ExamCheckJobStore(JdbcTemplate jdbc, Clock clock, RealtimePublisher realtimePublisher) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.realtimePublisher = Objects.requireNonNull(realtimePublisher, "realtimePublisher must not be null");
    }

    public record Start(UUID runId, boolean created, List<UUID> abandonedRunIds) {
        public Start { abandonedRunIds = List.copyOf(abandonedRunIds); }
    }
    public record Job(UUID runId, String state, String resultJson, String errorCode, boolean abandonedNow) { }

    /** Locking the exam serializes claim, abandonment, and creation across API instances. */
    @Transactional
    public Start startOrGet(UUID examId, UUID actorId, ExamCheckScope scope) {
        List<UUID> exam = jdbc.queryForList("SELECT id FROM exam.exam WHERE id = ? AND deleted_at IS NULL FOR UPDATE", UUID.class, examId);
        if (exam.isEmpty()) {
            throw new NotFoundException("Exam not found");
        }
        Instant now = clock.instant();
        List<UUID> abandoned = abandon(examId, null, now);
        var running = jdbc.query(
                "SELECT id, check_scope, target_id FROM exam.exam_check_job WHERE exam_id = ? AND state = 'RUNNING'",
                (rs, row) -> new RunningJob(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3)), examId);
        if (!running.isEmpty()) {
            RunningJob job = running.getFirst();
            if (!job.scope().equals(scope.kind().name()) || !java.util.Objects.equals(job.targetId(), scope.targetId())) {
                throw new ConflictException("CHECK_RUN_SCOPE_CONFLICT");
            }
            return new Start(job.id(), false, abandoned);
        }
        UUID id = Ids.newId();
        jdbc.update("INSERT INTO exam.exam_check_job (id, exam_id, state, started_by, started_at, check_scope, target_id) "
                + "VALUES (?, ?, 'RUNNING', ?, ?, ?, ?)", id, examId, actorId, Timestamp.from(now),
                scope.kind().name(), scope.targetId());
        emitExamCheck(id);
        return new Start(id, true, abandoned);
    }

    private record RunningJob(UUID id, String scope, String targetId) { }

    @Transactional
    public Job get(UUID examId, UUID runId) {
        boolean abandoned = !abandon(examId, runId, clock.instant()).isEmpty();
        List<Job> rows = jdbc.query("SELECT j.id, j.state, j.result::text, j.error_code FROM exam.exam_check_job j "
                        + "JOIN exam.exam e ON e.id = j.exam_id "
                        + "WHERE j.exam_id = ? AND j.id = ? AND e.deleted_at IS NULL",
                (rs, row) -> new Job(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4), abandoned),
                examId, runId);
        if (rows.isEmpty()) {
            throw new NotFoundException("Check run not found");
        }
        return rows.getFirst();
    }

    @Transactional
    public boolean complete(UUID runId, String resultJson) {
        int updated = jdbc.update("UPDATE exam.exam_check_job SET state = 'DONE', finished_at = ?, result = ?::jsonb "
                        + "WHERE id = ? AND state = 'RUNNING'",
                Timestamp.from(clock.instant()), resultJson, runId);
        if (updated == 1) {
            emitExamCheck(runId);
            return true;
        }
        return false;
    }

    @Transactional
    public boolean fail(UUID runId, String errorCode) {
        int updated = jdbc.update("UPDATE exam.exam_check_job SET state = 'FAILED', finished_at = ?, error_code = ? "
                        + "WHERE id = ? AND state = 'RUNNING'",
                Timestamp.from(clock.instant()), errorCode, runId);
        if (updated == 1) {
            emitExamCheck(runId);
            return true;
        }
        return false;
    }

    /** Ends every running check of the exam, whatever its age: its input belongs to a Step 1 setup that is gone. */
    @Transactional
    public void abandonRunning(UUID examId, Instant now) {
        List<UUID> abandoned = jdbc.queryForList("UPDATE exam.exam_check_job SET state = 'FAILED', finished_at = ?, "
                        + "error_code = 'CHECK_RUN_ABANDONED' WHERE exam_id = ? AND state = 'RUNNING' RETURNING id",
                UUID.class, Timestamp.from(now), examId);
        abandoned.forEach(this::emitExamCheck);
    }

    private List<UUID> abandon(UUID examId, UUID runId, Instant now) {
        String sql = "UPDATE exam.exam_check_job SET state = 'FAILED', finished_at = ?, "
                + "error_code = 'CHECK_RUN_ABANDONED' WHERE exam_id = ? AND state = 'RUNNING' AND started_at <= ?";
        List<UUID> abandoned = runId == null
                ? jdbc.queryForList(sql + " RETURNING id", UUID.class, Timestamp.from(now), examId,
                        Timestamp.from(now.minus(ABANDONED_AFTER)))
                : jdbc.queryForList(sql + " AND id = ? RETURNING id", UUID.class, Timestamp.from(now), examId,
                        Timestamp.from(now.minus(ABANDONED_AFTER)), runId);
        abandoned.forEach(this::emitExamCheck);
        return abandoned;
    }

    private void emitExamCheck(UUID jobId) {
        String key = jobId.toString();
        realtimePublisher.afterCommit(new Signal(
                Topic.ADMIN_EXAM_CHECK,
                key,
                new Audience.Staff(
                        Set.of(StaffPermissionCodes.EXAM_VIEW),
                        new ResourceRef(ExamCheckKeyAccess.KIND, key))));
    }
}
