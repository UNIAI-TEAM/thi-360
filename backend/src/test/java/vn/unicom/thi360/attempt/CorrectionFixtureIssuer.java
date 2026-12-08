package vn.unicom.thi360.attempt;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.unicom.thi360.identity.application.delegation.OperationsDelegations;
import vn.unicom.thi360.identity.spi.OperationsDelegationReader.Action;
import vn.unicom.thi360.identity.spi.OperationsDelegationReader.Principal;
import vn.unicom.thi360.identity.spi.OperationsDelegationReader.Scope;
import vn.unicom.thi360.shared.api.ForbiddenException;
import vn.unicom.thi360.shared.security.Realm;

/** Imported only into the disposable browser fixture. No request can supply a reviewer, basis or item set. */
@TestComponent
@RestController
class CorrectionFixtureIssuer {
    static final String PATH = "/api/v1/__exam-fixture/issue/";
    record Mandate(UUID reviewer, UUID maker, UUID question, UUID evidence, Map<UUID, Long> targets,
                   UUID delegationId, UUID basis, Instant from, Instant until) {
        Mandate { targets = Map.copyOf(targets); }
    }
    private volatile Mandate mandate;
    private final OperationsDelegations writer;
    private final JdbcTemplate db;

    CorrectionFixtureIssuer(OperationsDelegations writer, JdbcTemplate db) {
        this.writer = writer;
        this.db = db;
    }

    void install(Mandate expected) { mandate = expected; }

    @Transactional
    @PostMapping(PATH + "{caseId}")
    public UUID issue(@PathVariable UUID caseId) {
        Mandate m = mandate;
        if (m == null || !Instant.now().isBefore(m.until())) throw new ForbiddenException();
        var versions = db.queryForList("""
                SELECT version FROM attempt.score_correction WHERE id=? AND state='IN_REVIEW'
                  AND version=1 AND maker_id=? AND maker_realm='APP' AND question_id=? AND evidence_id=?
                  AND issued_question_version=1 AND rule_version=2 FOR UPDATE
                """, Long.class, caseId, m.maker(), m.question(), m.evidence());
        if (versions.size() != 1) throw new ForbiddenException();
        var recorded = db.queryForList("""
                SELECT attempt_id, base_version FROM attempt.score_correction_target
                WHERE correction_id=? FOR SHARE
                """, caseId);
        if (recorded.size() != m.targets().size() || recorded.stream().anyMatch(row ->
                !row.get("base_version").equals(m.targets().get(row.get("attempt_id"))))) throw new ForbiddenException();
        var scope = new Scope(Action.APPROVE_SCORE_CORRECTION, caseId, m.question(), versions.getFirst(),
                m.targets().keySet(), new Principal(Realm.APP, m.maker()));
        // Uses the authenticated caller's live USER.ASSIGN and the allowlist of this realm.
        writer.grant(new OperationsDelegations.Grant(m.delegationId(), new Principal(Realm.APP, m.reviewer()),
                scope, m.from(), m.until(), m.basis()));
        return m.delegationId();
    }
}
