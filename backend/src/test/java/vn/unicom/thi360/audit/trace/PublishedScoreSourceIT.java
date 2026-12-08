package vn.unicom.thi360.audit.trace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.attempt.OfficialGradeAt;
import vn.unicom.thi360.attempt.spi.OfficialGradeSource;
import vn.unicom.thi360.attempt.tracefeed.spi.PublishedScoreFeed;
import vn.unicom.thi360.shared.api.ForbiddenException;
import vn.unicom.thi360.shared.security.Access;
import vn.unicom.thi360.shared.security.CurrentUser;
import vn.unicom.thi360.shared.security.CurrentUserAuthenticationToken;
import vn.unicom.thi360.shared.security.PermissionCatalog;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.shared.security.SessionStore;

/** Reader-only fixture for the pinned EXAM schema. Does not exercise or accept the publication command. */
class PublishedScoreSourceIT extends AbstractIntegrationTest {
    @Autowired JdbcClient db;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate tx;
    @Autowired PublishedScoreFeed scores;
    @Autowired OfficialGradeSource source;
    @Autowired SessionStore sessions;
    @Autowired PermissionCatalog permissions;
    final UUID viewer = id(), role = id();
    final String sid = "grade-" + id();

    @BeforeEach
    void bindLiveViewer() {
        String code = "trace-" + viewer;
        var rights = Set.of("AUDIT.VIEW", "ATTEMPT.VIEW", "GRADING.VIEW", "EXAM.VIEW", "QUESTION.VIEW", "CATALOG.VIEW");
        db.sql("""
                INSERT INTO identity.user_account(id,code,username,username_normalized,full_name,source,status)
                VALUES (?,?,?,?,'Grade reader',1,2)
                """).params(viewer, code, code, code).update();
        db.sql("INSERT INTO identity.role(id,code,code_normalized,name,access) VALUES (?,?,?,?,1)")
                .params(role, code, code, code).update();
        db.sql("INSERT INTO identity.user_role(user_id,role_id) VALUES (?,?)").params(viewer, role).update();
        db.sql("""
                INSERT INTO identity.role_permission(role_id,permission_id)
                SELECT :role,id FROM identity.permission WHERE code IN (:rights)
                """).param("role", role).param("rights", rights).update();
        sessions.createSession(sid, viewer, Realm.APP);
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new CurrentUserAuthenticationToken(
                new CurrentUser(viewer, code, Realm.APP, Access.MANAGE, permissions.encodeCodes(rights)), sid));
        SecurityContextHolder.setContext(context);
    }

    @AfterEach
    void releaseViewer() {
        SecurityContextHolder.clearContext();
        sessions.deleteSession(sid);
    }

    @Test
    void onlyCommittedPublicationsConnectExactVersionsOfTheSameAttempt() {
        UUID attempt = id(), other = id(), correction = id(), publication = id(), reviewer = id();
        tx.executeWithoutResult(t -> {
            db.sql("""
                    INSERT INTO attempt.attempt(id,user_id,exam_id,exam_version_no,entitlement_id,grant_id,attempt_no,
                      exam_name,exam_kind_code,scope,timing,navigation_mode,seed,generation_token,state,result_view)
                    VALUES (?,?,?,1,?,?,1,'fixture','HSA','FULL','PER_PART','SEQUENTIAL',1,?,'SCORED','SCORE')
                    """).params(attempt, id(), id(), id(), id(), id()).update();
            db.sql("""
                    INSERT INTO attempt.score_correction(id,question_id,issued_question_version,rule_version,
                      evidence_id,maker_id,maker_realm,created_at) VALUES (?,?,1,2,?,?,'APP',now())
                    """).params(correction, id(), id(), id()).update();
            db.sql("""
                    INSERT INTO attempt.score_correction_target(correction_id,attempt_id,base_version,before_score,preview_score)
                    VALUES (?,?,4,12,14)
                    """).params(correction, attempt).update();
        });
        assertThat(scores.next(attempt, 4)).isEmpty();
        db.sql("""
                UPDATE attempt.score_correction SET state='APPROVED',rule_digest=repeat('0',64),decided_at=now(),
                  reviewer_id=?,reviewer_realm='APP',delegation_id=?,delegation_version=1,reviewer_session='fixture'
                WHERE id=?
                """).params(reviewer, id(), correction).update();
        assertThat(scores.next(attempt, 4)).isEmpty(); // Approval alone is not publication.
        tx.executeWithoutResult(t -> {
            db.sql("""
                    INSERT INTO attempt.score_publication(id,correction_id,attempt_id,base_version,result_version,
                      before_result,after_result,publisher_id,publisher_realm,published_at)
                    VALUES (?,?,?,4,17,'{}','{}',?,'APP','2026-12-01T10:00:00Z')
                    """).params(publication, correction, attempt, reviewer).update();
            assertThat(scores.publication(attempt, publication)).isEmpty();
        });
        var revision = new PublishedScoreFeed.Revision(publication, attempt, 4, 17,
                Instant.parse("2026-12-01T10:00:00Z"));
        assertThat(scores.publication(attempt, publication)).contains(revision);
        assertThat(scores.next(attempt, 4)).contains(revision);
        assertThat(scores.previous(attempt, 17)).contains(revision);
        assertThat(scores.publication(other, publication)).isEmpty();
        assertThat(scores.previous(other, 17)).isEmpty();
        assertThat(scores.next(other, 4)).isEmpty();
        assertThat(scores.previous(attempt, 16)).isEmpty();
    }

    private static UUID id() {
        return UUID.randomUUID();
    }

    @Test
    void officialReadsRespectAttemptCutoffAndIssuedKnowledgeWithoutInventingHistory() {
        UUID attempt = id(), other = id(), first = id(), second = id(), part = id(), question = id(), mapid = id();
        UUID exam = id(), grant = id();
        var cut = Instant.parse("2026-12-01T12:00:00Z");
        var later = cut.plusSeconds(1);
        assertThat(scores.officialAt(attempt, cut)).isEmpty();
        tx.executeWithoutResult(t -> {
            official(attempt, exam, grant, first, null, cut, 1, 7, 0);
            assertThat(scores.officialAt(attempt, cut)).isEmpty();
        });
        official(attempt, exam, grant, second, first, later, 2, 11, 5);
        assertThat(scores.officialAt(attempt, cut.minusSeconds(1))).isEmpty();
        var zero = scores.officialAt(attempt, cut).orElseThrow();
        assertThat(zero.id()).isEqualTo(first);
        assertThat(zero.initialIssuance()).isFalse();
        assertThat(zero.displayed()).isZero();
        var revision = scores.officialAt(attempt, later).orElseThrow();
        assertThat(revision.id()).isEqualTo(second);
        assertThat(revision.previousId()).isEqualTo(first);
        assertThat(scores.officialRevision(attempt, revision.previousId())).contains(zero);
        assertThat(scores.officialRevision(other, revision.id())).isEmpty();

        var ids = java.util.stream.Stream.generate(PublishedScoreSourceIT::id).limit(3)
                .sorted(java.util.Comparator.comparing(UUID::toString)).toList();
        for (int i = 0; i < ids.size(); i++) {
            db.sql("""
                    INSERT INTO attempt.official_grade_item (revision_id,item_id,question_id,question_version_no,
                      part_id,part_code,section_id,block_id,points_max,issued_mapid_ids)
                    VALUES (?,?,?,3,?,'P1','S1','B1',1,CAST(? AS uuid[]))
                    """).params(first, ids.get(i), question, part)
                    .param(5, i == 0 ? null : i == 1 ? "{}" : "{" + mapid + "}", java.sql.Types.VARCHAR).update();
        }
        var page = scores.issuedLeaves(attempt, first, null, 2);
        assertThat(page).extracting(PublishedScoreFeed.IssuedLeaf::itemId).containsExactly(ids.get(0), ids.get(1));
        assertThat(page.getFirst().issuedMapIds()).isEmpty();
        assertThat(page.getLast().issuedMapIds()).contains(java.util.List.of());
        var last = scores.issuedLeaves(attempt, first, page.getLast().itemId(), 2);
        assertThat(last).containsExactly(new PublishedScoreFeed.IssuedLeaf(ids.get(2), question, 3, part,
                java.util.Optional.of(java.util.List.of(mapid))));
        assertThat(scores.issuedLeaves(other, first, null, 2)).isEmpty();
        assertThat(scores.issuedLeaves(attempt, second, null, 2)).isEmpty();
        var sourceZero = OfficialGradeAt.at(jdbc, source, attempt, cut).orElseThrow();
        assertThat(sourceZero.id()).isEqualTo(zero.id());
        assertThat(sourceZero.displayScore()).isEqualByComparingTo(zero.displayed());
        assertThat(sourceZero.items()).extracting(OfficialGradeSource.Item::knowledge).containsExactly(
                new OfficialGradeSource.Knowledge.Unobserved(),
                new OfficialGradeSource.Knowledge.Observed(java.util.List.of()),
                new OfficialGradeSource.Knowledge.Observed(java.util.List.of(mapid)));
        assertThat(OfficialGradeAt.at(jdbc, source, attempt, later).orElseThrow().id()).isEqualTo(revision.id());
        assertThat(source.revision(revision.id()).orElseThrow().previousId()).isEqualTo(zero.id());
        db.sql("""
                DELETE FROM identity.role_permission WHERE role_id=? AND permission_id IN
                  (SELECT id FROM identity.permission WHERE code='QUESTION.VIEW')
                """).param(role).update();
        assertThat(scores.officialAt(attempt, later)).contains(revision);
        assertThatThrownBy(() -> scores.issuedLeaves(attempt, first, null, 2)).isInstanceOf(ForbiddenException.class);
    }

    private void official(UUID attempt, UUID exam, UUID grant, UUID revision, UUID previous, Instant at,
            long ordinal, long version, int score) {
        db.sql("""
                INSERT INTO attempt.official_grade_revision (id,attempt_id,revision_no,previous_id,attempt_version,
                  initial_issuance,source_kind,effective_at,exam_id,exam_version_no,exam_kind_code,scope,grant_id,
                  scoring_method,raw_score,display_score,raw_max,scale_max)
                VALUES (?,?,?,?,?,false,'ESSAY_FINAL',?,?,1,'HSA','FULL',?,'RAW',?,?,20,20)
                """).params(revision, attempt, ordinal, previous, version, java.sql.Timestamp.from(at), exam, grant,
                        score, score).update();
    }
}
