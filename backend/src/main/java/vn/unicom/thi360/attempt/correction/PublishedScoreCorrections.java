package vn.unicom.thi360.attempt.correction;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.attempt.application.AttemptGradingService;
import vn.unicom.thi360.attempt.application.AttemptSignals;
import vn.unicom.thi360.attempt.domain.Attempt;
import vn.unicom.thi360.attempt.domain.AttemptState;
import vn.unicom.thi360.attempt.infrastructure.AttemptRepository;
import vn.unicom.thi360.audit.spi.AuditEvent;
import vn.unicom.thi360.audit.spi.AuditRecorder;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.identity.spi.OperationsAccess.Session;
import vn.unicom.thi360.identity.spi.Permission;
import vn.unicom.thi360.shared.api.ConflictException;
import vn.unicom.thi360.shared.api.ForbiddenException;
import vn.unicom.thi360.shared.api.NotFoundException;
import vn.unicom.thi360.shared.ids.Ids;
import vn.unicom.thi360.shared.security.Realm;

@Service
public class PublishedScoreCorrections {
    enum State { DRAFT, IN_REVIEW, APPROVED, REJECTED }
    public enum Decision { APPROVE, REJECT }
    public record Target(UUID attemptId, long baseVersion, BigDecimal beforeScore, BigDecimal previewScore,
                         UUID publicationId, Long resultVersion) {}
    public record View(UUID id, UUID questionId, int issuedVersion, int ruleVersion, UUID evidenceId,
                       UUID makerId, String state, long version, List<Target> targets) {}
    private record Principal(Realm realm, UUID id) {}
    private record Case(UUID id, UUID question, int issued, int rule, UUID evidence, Principal maker,
                        State state, long version, String ruleDigest, Session reviewer) {}

    private final JdbcTemplate db;
    private final AttemptRepository attempts;
    private final AttemptGradingService grading;
    private final OperationsAccess access;
    private final AuditRecorder audit;
    private final ObjectMapper json;
    private final Clock clock;
    private final TransactionTemplate tx;
    private final AttemptSignals attemptSignals;

    public PublishedScoreCorrections(JdbcTemplate db, AttemptRepository attempts, AttemptGradingService grading,
            OperationsAccess access, AuditRecorder audit, ObjectMapper json, Clock clock,
            PlatformTransactionManager manager, AttemptSignals attemptSignals) {
        this.db = db;
        this.attempts = attempts;
        this.grading = grading;
        this.access = access;
        this.audit = audit;
        this.json = json;
        this.clock = clock;
        this.tx = new TransactionTemplate(manager);
        this.tx.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.attemptSignals = attemptSignals;
    }

    @Transactional
    public View create(UUID question, int issued, int rule, UUID evidence) {
        Session actor = operator();
        if (issued <= 0 || rule <= issued) throw conflict("CORRECTION_RULE_MISMATCH");
        UUID id = Ids.newId();
        db.update("""
                INSERT INTO attempt.score_correction
                    (id, question_id, issued_question_version, rule_version, evidence_id, maker_id, maker_realm, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, id, question, issued, rule, evidence, actor.principalId(), actor.realm().name(), Timestamp.from(clock.instant()));
        recordCase("SCORE_CORRECTION_CREATED", id, 0);
        return view(find(id, false));
    }

    @Transactional(readOnly = true)
    public View get(UUID id) {
        Session actor = access.currentSession();
        try {
            access.requirePermission(actor, Permission.GRADING_MODIFY);
        } catch (ForbiddenException ignored) {
            access.requirePermission(actor, Permission.GRADING_MANAGE);
        }
        return view(find(id, false));
    }

    @Transactional
    public View preview(UUID id, long expectedVersion) {
        Session actor = operator();
        Case entry = find(id, true);
        require(entry, expectedVersion, State.DRAFT);
        if (!entry.maker().equals(principal(actor))) {
            throw new ForbiddenException();
        }
        List<UUID> ids = affected(entry);
        if (ids.isEmpty()) throw conflict("CORRECTION_EMPTY_SCOPE");
        List<AttemptGradingService.CorrectionProjection> proposals = new ArrayList<>(ids.size());
        List<Attempt> lockedAttempts = new ArrayList<>(ids.size());
        String pinnedRule = null;
        for (UUID attemptId : ids) {
            Attempt attempt = locked(attemptId);
            var proposal = grading.projectCorrection(attempt, entry.question(), entry.issued(), entry.rule());
            if (pinnedRule != null && !pinnedRule.equals(proposal.ruleDigest())) throw conflict("CORRECTION_RULE_MISMATCH");
            pinnedRule = proposal.ruleDigest();
            lockedAttempts.add(attempt);
            proposals.add(proposal);
        }
        access.requirePermission(actor, Permission.GRADING_MODIFY);
        for (int i = 0; i < lockedAttempts.size(); i++) {
            Attempt attempt = lockedAttempts.get(i);
            var proposal = proposals.get(i);
            db.update("""
                    INSERT INTO attempt.score_correction_target
                      (correction_id, attempt_id, base_version, before_score, preview_score)
                    VALUES (?, ?, ?, ?, ?)
                    """, id, attempt.getId(), attempt.getVersion(), attempt.getDisplayScore(), proposal.score().displayScore());
        }
        db.update("UPDATE attempt.score_correction SET state = 'IN_REVIEW', version = version + 1, rule_digest = ? WHERE id = ?", pinnedRule, id);
        recordCase("SCORE_CORRECTION_PREVIEWED", id, expectedVersion + 1);
        return view(find(id, false));
    }

    @Transactional
    public View decide(UUID id, long expectedVersion, Set<UUID> expectedAttempts, Decision decision) {
        Session reviewer = reviewerOperator();
        Case entry = find(id, true);
        require(entry, expectedVersion, State.IN_REVIEW);
        if (entry.maker().equals(principal(reviewer))) {
            throw new ForbiddenException();
        }
        List<Target> rows = targets(id);
        Set<UUID> pinned = ids(rows);
        if (pinned.isEmpty() || !pinned.equals(expectedAttempts)) throw conflict("CORRECTION_SCOPE_CHANGED");
        if (decision == Decision.APPROVE) {
            if (!pinned.equals(Set.copyOf(affected(entry)))) throw conflict("CORRECTION_SCOPE_CHANGED");
            for (Target row : rows) confirmedProjection(entry, locked(row.attemptId()), row);
        }
        access.requirePermission(reviewer, Permission.GRADING_MANAGE);
        db.update("""
                UPDATE attempt.score_correction SET state = ?, version = version + 1, decided_at = ?,
                    reviewer_id = ?, reviewer_realm = ?, reviewer_session = ?
                WHERE id = ?
                """, decision == Decision.APPROVE ? "APPROVED" : "REJECTED", Timestamp.from(clock.instant()),
                reviewer.principalId(), reviewer.realm().name(), reviewer.sessionId(), id);
        recordCase(decision == Decision.APPROVE ? "SCORE_CORRECTION_APPROVED" : "SCORE_CORRECTION_REJECTED", id, expectedVersion + 1);
        return view(find(id, false));
    }

    private void recordCase(String action, UUID id, long revision) {
        audit.record(AuditEvent.builder("attempt", action).target("SCORE_CORRECTION", id.toString(), null)
                .transition(revision).build());
    }

    public View publish(UUID id, long expectedVersion) {
        List<Target> work = tx.execute(status -> {
            Session actor = operator();
            Case entry = find(id, true);
            require(entry, expectedVersion, State.APPROVED);
            var rows = targets(id);
            access.requirePermission(actor, Permission.GRADING_MODIFY);
            recheckReviewer(entry);
            return rows;
        });
        for (Target target : work) {
            tx.executeWithoutResult(status -> publishOne(id, expectedVersion, target.attemptId()));
        }
        return tx.execute(status -> get(id));
    }

    private void publishOne(UUID id, long version, UUID attemptId) {
        Session actor = operator();
        Case entry = find(id, true);
        require(entry, version, State.APPROVED);
        var targets = targets(id);
        recheckReviewer(entry);
        Target target = targets.stream().filter(t -> t.attemptId().equals(attemptId)).findFirst().orElseThrow();
        if (target.publicationId() != null) return;
        Attempt attempt = locked(attemptId);
        var proposal = confirmedProjection(entry, attempt, target);
        String before = snapshot(attempt);
        var now = clock.instant();
        access.requirePermission(actor, Permission.GRADING_MODIFY);
        recheckReviewer(entry);
        grading.publishCorrection(attempt, proposal, now);
        long resultVersion = attempt.getVersion();
        if (resultVersion == target.baseVersion()) {
            resultVersion = db.queryForObject("UPDATE attempt.attempt SET version = version + 1 WHERE id = ? AND version = ? RETURNING version",
                    Long.class, attemptId, target.baseVersion());
        }
        UUID publication = Ids.newId();
        db.update("""
                INSERT INTO attempt.score_publication
                  (id, correction_id, attempt_id, base_version, result_version, before_result, after_result,
                   publisher_id, publisher_realm, published_at)
                VALUES (?, ?, ?, ?, ?, ?::jsonb, ?::jsonb, ?, ?, ?)
                """, publication, id, attemptId, target.baseVersion(), resultVersion, before, snapshot(attempt),
                actor.principalId(), actor.realm().name(), Timestamp.from(now));
        attempts.captureOfficialGrade(attemptId, publication, "CORRECTION", false, publication);
        attemptSignals.attemptChanged(attempt.getId(), attempt.getUserId());
        audit.record(AuditEvent.builder("attempt", "SCORE_CORRECTED").target("RESULT", attemptId.toString(), null)
                .transition(publication).reason("SOURCE_CORRECTION").after(Map.of("attemptId", attemptId.toString(),
                        "versionId", publication.toString(), "grantId", attempt.getGrantId().toString())).build());
    }

    private AttemptGradingService.CorrectionProjection confirmedProjection(Case entry, Attempt attempt, Target row) {
        verifyBase(attempt, row);
        var projection = grading.projectCorrection(attempt, entry.question(), entry.issued(), entry.rule());
        if (!entry.ruleDigest().equals(projection.ruleDigest()) || projection.score().displayScore().compareTo(row.previewScore()) != 0) {
            throw conflict("CORRECTION_RULE_MISMATCH");
        }
        return projection;
    }

    private String snapshot(Attempt attempt) {
        try {
            return json.writeValueAsString(Map.of("rawScore", attempt.getRawScore(), "displayScore", attempt.getDisplayScore(),
                    "maxScore", attempt.getMaxScore(), "result", attempt.getResult()));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot retain official score", e);
        }
    }

    private List<UUID> affected(Case entry) {
        return db.queryForList("""
                SELECT DISTINCT a.id FROM attempt.attempt a JOIN attempt.attempt_item i ON i.attempt_id = a.id
                WHERE a.state = 'SCORED' AND NOT a.regrading AND i.in_scope
                  AND i.question_id = ? AND i.question_version_no = ? ORDER BY a.id
                """, UUID.class, entry.question(), entry.issued());
    }

    private void recheckReviewer(Case entry) {
        Session reviewer = entry.reviewer();
        if (reviewer == null || entry.maker().equals(principal(reviewer))) {
            throw new ForbiddenException();
        }
        access.requirePermission(reviewer, Permission.GRADING_MANAGE);
    }

    private static Principal principal(Session session) {
        return new Principal(session.realm(), session.principalId());
    }

    private static Set<UUID> ids(List<Target> targets) {
        return targets.stream().map(Target::attemptId).collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    private View view(Case entry) {
        return new View(entry.id(), entry.question(), entry.issued(), entry.rule(), entry.evidence(),
                entry.maker().id(), entry.state().name(), entry.version(), targets(entry.id()));
    }

    private List<Target> targets(UUID id) {
        return db.query("""
                SELECT t.attempt_id, t.base_version, t.before_score, t.preview_score, p.id, p.result_version
                FROM attempt.score_correction_target t LEFT JOIN attempt.score_publication p
                  ON p.correction_id = t.correction_id AND p.attempt_id = t.attempt_id
                WHERE t.correction_id = ? ORDER BY t.attempt_id
                """, (rs, n) -> new Target(rs.getObject(1, UUID.class), rs.getLong(2), rs.getBigDecimal(3),
                rs.getBigDecimal(4), rs.getObject(5, UUID.class), rs.getObject(6, Long.class)), id);
    }

    private Case find(UUID id, boolean lock) {
        return db.query("SELECT * FROM attempt.score_correction WHERE id = ?" + (lock ? " FOR UPDATE" : ""),
                (rs, n) -> readCase(rs), id).stream().findFirst().orElseThrow(() -> new NotFoundException("NOT_FOUND", null));
    }

    private static Case readCase(ResultSet rs) throws SQLException {
        UUID reviewerId = rs.getObject("reviewer_id", UUID.class);
        Session reviewer = reviewerId == null ? null : new Session(
                reviewerId, Realm.valueOf(rs.getString("reviewer_realm")), rs.getString("reviewer_session"));
        return new Case(rs.getObject("id", UUID.class), rs.getObject("question_id", UUID.class),
                rs.getInt("issued_question_version"), rs.getInt("rule_version"), rs.getObject("evidence_id", UUID.class),
                new Principal(Realm.valueOf(rs.getString("maker_realm")), rs.getObject("maker_id", UUID.class)),
                State.valueOf(rs.getString("state")), rs.getLong("version"), rs.getString("rule_digest"), reviewer);
    }

    private Session operator() {
        Session actor = access.currentSession();
        access.requirePermission(actor, Permission.GRADING_MODIFY);
        return actor;
    }

    private Session reviewerOperator() {
        Session actor = access.currentSession();
        access.requirePermission(actor, Permission.GRADING_MANAGE);
        return actor;
    }

    private Attempt locked(UUID attemptId) {
        return attempts.findByIdForUpdate(attemptId).orElseThrow(() -> conflict("CORRECTION_SCOPE_CHANGED"));
    }

    private static void verifyBase(Attempt attempt, Target row) {
        if (attempt.getState() != AttemptState.SCORED || attempt.isRegrading() || attempt.getVersion() != row.baseVersion()
                || attempt.getDisplayScore().compareTo(row.beforeScore()) != 0) throw conflict("CORRECTION_RESULT_CHANGED");
    }

    private static void require(Case entry, long version, State state) {
        if (entry.version() != version || entry.state() != state) throw conflict("CORRECTION_STATE_CHANGED");
    }

    private static ConflictException conflict(String code) {
        return new ConflictException(code);
    }
}
