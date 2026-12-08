package vn.unicom.thi360.audit.trace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.util.UUID;
import java.util.List;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.attempt.tracefeed.IssuedAttemptReader;
import vn.unicom.thi360.commerce.tracefeed.CommittedUsageReader;
import vn.unicom.thi360.commerce.spi.AdminOrderVisibility;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.exam.tracefeed.ConfiguredRuleReader;
import vn.unicom.thi360.exam.tracefeed.spi.ConfiguredRuleFeed;
import vn.unicom.thi360.questionbank.tracefeed.QuestionTagsReader;
import vn.unicom.thi360.questionbank.tracefeed.spi.QuestionTagsFeed;

/** Exercises the released source bindings only; graph wiring and live viewer scope have separate tests. */
@Transactional
class TraceFeedBindingIT extends AbstractIntegrationTest {
    @Autowired JdbcClient db;
    @Autowired ObjectMapper mapper;

    @Test
    void onlyTheCommittedDebitLinksTheIssuedAttemptAndTheVersionsStayDistinct() {
        var access = mock(OperationsAccess.class);
        var grants = new CommittedUsageReader(db, access, mock(AdminOrderVisibility.class));
        var attempts = new IssuedAttemptReader(db, access);
        UUID ent = id(), user = id(), exam = id(), grant = id(), original = id(), attempt = id(), usage = id();
        db.sql("""
                INSERT INTO commerce.entitlement(id,user_id,exam_id,source,attempts_total)
                VALUES (?,?,?,'PURCHASE',1)
                """).params(ent, user, exam).update();
        db.sql("""
                INSERT INTO commerce.entitlement_grant(id,entitlement_id,kind,exam_id,compensation_attempt_id,
                  attempts,result_view,exam_version_no,granted_at,granted_by,reason)
                VALUES (?,?,'COMPENSATION',?,?,1,'FULL',3,now(),'SYSTEM','fixture')
                """).params(grant, ent, exam, original).update();
        db.sql("""
                INSERT INTO commerce.entitlement_usage(id,grant_id,attempt_id,state) VALUES (?,?,?,'RESERVED')
                """).params(usage, grant, attempt).update();
        assertThat(grants.forAttempt(attempt)).isEmpty();
        assertThat(grants.forGrant(grant, null, 10)).isEmpty();
        db.sql("UPDATE commerce.entitlement_usage SET state='USED' WHERE id=?").param(usage).update();
        var debit = new CommittedUsageReader.Usage(usage, grant, attempt);
        assertThat(grants.forAttempt(attempt)).contains(debit);
        assertThat(grants.forGrant(grant, null, 10)).containsExactly(debit);
        assertThat(grants.forGrant(grant, usage, 10)).isEmpty();
        assertThat(grants.purchaseOrder(grant)).isEmpty();
        assertThat(grants.classAssignment(grant)).isEmpty();
        assertThat(grants.compensatedAttempt(grant)).contains(original);
        assertThat(grants.grantedVersion(grant)).contains(new CommittedUsageReader.GrantExam(grant, exam, 3));

        db.sql("""
                INSERT INTO attempt.attempt(id,user_id,exam_id,exam_version_no,entitlement_id,grant_id,attempt_no,
                  exam_name,exam_kind_code,scope,timing,navigation_mode,seed,generation_token,state,result_view)
                VALUES (?,?,?,4,?,?,1,'fixture','HSA','FULL','PER_PART','SEQUENTIAL',1,?,'IN_PROGRESS','FULL')
                """).params(attempt, user, exam, ent, grant, id()).update();
        assertThat(attempts.exam(attempt)).contains(new IssuedAttemptReader.IssuedExam(attempt, grant, exam, 4));
        UUID part = id(), question = id(), item = id();
        db.sql("""
                INSERT INTO attempt.attempt_part(id,attempt_id,part_code,part_name,ord,duration_minutes,
                  question_count_required,max_points,state,seed,choice_deadline_at)
                VALUES (?,?,'P3','fixture',2,60,1,1,'AWAITING_CHOICE',1,now())
                """).params(part, attempt).update();
        assertThat(attempts.items(attempt, part, null, 10)).isEmpty();
        db.sql("UPDATE attempt.attempt_part SET state='OPEN',choice_confirmed_at=now() WHERE id=?").param(part).update();
        db.sql("""
                INSERT INTO attempt.attempt_item(id,attempt_id,part_id,section_id,block_id,ord,question_id,
                  question_version_no,question_type,points_max) VALUES (?,?,?,'s','b',0,?,6,'SINGLE_CHOICE',1)
                """).params(item, attempt, part, question).update();
        assertThat(attempts.items(attempt, part, null, 10))
                .containsExactly(new IssuedAttemptReader.IssuedItem(item, question, 6, "P3", "s", "b", null));
        assertThat(attempts.items(attempt, part, item, 10)).isEmpty();
    }

    private static UUID id() {
        return UUID.randomUUID();
    }

    @Test
    void pinnedConfigurationAndQuestionTagsRemainSeparateWhenCurrentVersionsChange() {
        var access = mock(OperationsAccess.class);
        var rules = new ConfiguredRuleReader(db, mapper, access);
        var tags = new QuestionTagsReader(db, mapper, access);
        UUID exam = id(), question = id(), node = id(), tag = id();
        db.sql("INSERT INTO exam.exam(id,code,code_normalized,name,scope,timing) VALUES (?,?,?,'Trace','FULL','SHARED')")
                .params(exam, exam.toString(), exam.toString()).update();
        String parts = """
                {"parts":[{"id":"P3","options":[{"code":"SCI","sections":[{"id":"s","blocks":[{"id":"b","matrix":{}}],
                "mapidRules":[{"id":"all","nodeIds":["%s"]},{"id":"wrong","groupId":"other","nodeIds":["%s"]}]}]}]}]}
                """.formatted(node, id());
        for (int v : List.of(1, 2)) {
            db.sql("""
                    INSERT INTO exam.exam_version(id,exam_id,version_no,config,parts,published_path_ids,serving_path_ids,
                      check_run_id,state,status,published_at,published_by)
                    VALUES (?,?,?,'{}',cast(? as jsonb),'{}','{}',?,?,'PUBLISHED',now(),?)
                    """).params(id(), exam, v, v == 1 ? parts : parts.replace("all", "new"), id(),
                    v == 1 ? "RETIRED" : "SERVING", id()).update();
        }
        db.sql("""
                INSERT INTO questionbank.question(id,code,type,status,current_version_no,working_version_no)
                VALUES (?,?,'SINGLE_CHOICE','READY',2,2)
                """).params(question, "TRACE-" + question).update();
        db.sql("""
                INSERT INTO questionbank.question_version(question_id,version_no,snapshot) VALUES
                  (?,1,cast(? as jsonb)),(?,2,'{"knowledge":[]}'),(?,3,'{}')
                """).params(question, "{\"knowledge\":[{\"itemId\":\"" + tag + "\",\"primary\":true}]}", question, question)
                .update();
        assertThat(rules.configured(exam, 1, "P3", "s", "b", "SCI")).contains(new ConfiguredRuleFeed.Configuration(
                false, true, List.of(new ConfiguredRuleFeed.Rule("all", null, List.of(node)))));
        assertThat(rules.configured(exam, 1, "P3", "s", "b", null)).isEmpty();
        assertThat(rules.configured(exam, 1, "P3", "s", "absent", "SCI")).isEmpty();
        assertThat(tags.tags(question, 1)).contains(List.of(new QuestionTagsFeed.Tag(tag, true)));
        assertThat(tags.tags(question, 2)).contains(List.of());
        assertThat(tags.tags(question, 3)).isEmpty();
    }
}
