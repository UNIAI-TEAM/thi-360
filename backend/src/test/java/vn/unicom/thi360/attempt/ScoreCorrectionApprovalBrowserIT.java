package vn.unicom.thi360.attempt;

import static org.assertj.core.api.Assertions.assertThat;
import static vn.unicom.thi360.attempt.ExamBrowserOrigins.origin;

import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@EnabledIfEnvironmentVariable(named = "EXAM_PRIVATE_STAGE", matches = ".+")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "server.address=127.0.0.1", "thi360.attempt.score-corrections.enabled=true"
})
class ScoreCorrectionApprovalBrowserIT extends ScoreCorrectionFixture {
    private static final String CONTEXT_SECRET = UUID.randomUUID().toString() + UUID.randomUUID();
    @LocalServerPort int port;

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry r) {
        r.add("thi360.ctx.secret", () -> CONTEXT_SECRET);
        r.add("thi360.security.admin-origins[0]", () -> origin("ADMIN"));
        r.add("thi360.security.admin-origins[1]", () -> origin("WEB"));
    }

    @Test
    void gradingManagerApprovesCommittedPreviewAndPublishesThroughTheUi() throws Exception {
        review(false);
    }

    @Test
    void reviewerRejectsAndTheStaleTabCannotPublish() throws Exception {
        review(true);
    }

    private void review(boolean reject) throws Exception {
        Actor maker = actor("GRADING.VIEW", "GRADING.MODIFY");
        Actor reviewer = actor("GRADING.VIEW", "GRADING.MODIFY", "GRADING.MANAGE");
        Actor learner = actor(), editor = actor("QUESTION.VIEW", "QUESTION.MODIFY");
        var question = createQuestion(editor);
        ready(editor, question);
        UUID a = scoredAttemptOf(question, 1, learner), b = scoredAttemptOf(question, 1, learner);
        editQuestion(editor, question, false); ready(editor, question);
        UUID excluded = scoredAttemptOf(question, 2, learner);
        var targets = Map.of(a, resultVersion(a), b, resultVersion(b));
        long excludedVersion = resultVersion(excluded);
        UUID evidenceId = UUID.randomUUID();
        var root = Path.of(System.getenv("EXAM_PRIVATE_STAGE")).toRealPath();
        var box = Files.createTempDirectory(root.resolve("backend/target"), "correction-approved-");
        var cmd = new ProcessBuilder("node", "e2e/prepare-runner.mjs", "correction-approval").directory(root.toFile())
                .redirectErrorStream(true).redirectOutput(box.resolve("browser.log").toFile());
        var env = cmd.environment();
        var allowed = Set.of("PATH","SYSTEMROOT","WINDIR","TEMP","TMP","USERPROFILE","LOCALAPPDATA","APPDATA",
                "COMSPEC","PATHEXT","PLAYWRIGHT_BROWSERS_PATH");
        env.keySet().removeIf(k -> !allowed.contains(k.toUpperCase(Locale.ROOT)));
        env.put("THI360_CTX_SECRET", CONTEXT_SECRET); env.put("EXAM_BOX", box.toString());
        env.put("EXAM_REVIEW_DECISION", reject ? "reject" : "approve");
        env.put("THI360_API_URL","http://127.0.0.1:" + port);
        env.put("THI360_WEB_URL", origin("WEB")); env.put("THI360_ADMIN_URL", origin("ADMIN"));
        env.put("EXAM_LOGIN_MAKER", maker.name()); env.put("EXAM_LOGIN_REVIEWER", reviewer.name());
        env.put("EXAM_LOGIN_LEARNER", learner.name()); env.put("EXAM_FIXTURE_PASSWORD", PASSWORD);
        Map.of("HANDOFF_DIR",box.toString(),"QUESTION",question.toString(),"EVIDENCE",evidenceId.toString(),
                "ISSUED_VERSION","1","RULE_VERSION","2","ISSUED_ATTEMPT",a.toString(),
                "SECOND_ISSUED_ATTEMPT",b.toString(),"OTHER_VERSION_ATTEMPT",excluded.toString())
                .forEach((k,v) -> env.put("EXAM_CORRECTION_" + k, v));
        var child = cmd.start();
        try {
            assertThat(child.waitFor(5, TimeUnit.MINUTES)).isTrue();
            assertThat(child.exitValue()).as("browser log: %s", box).isZero();
            var seen = json.readTree(box.resolve(reject ? "rejection-observed.json" : "publication-observed.json").toFile());
            UUID caseId = UUID.fromString(seen.required("caseId").asText());
            assertThat(seen.required("reviewerId").asText()).isEqualTo(reviewer.id().toString());
            assertThat(seen.required("excluded").asText()).isEqualTo(excluded.toString());
            assertThat(db.queryForObject("""
                    SELECT count(*) FROM attempt.score_correction c
                    WHERE c.id=? AND c.state=? AND c.version=2 AND c.maker_id=? AND c.reviewer_id=?
                      AND c.reviewer_realm='APP' AND c.decided_at IS NOT NULL AND c.reviewer_session IS NOT NULL
                    """, Integer.class, caseId, reject ? "REJECTED" : "APPROVED", maker.id(), reviewer.id())).isOne();
            if (reject) {
                assertThat(publications(caseId)).isZero();
                for (var item : targets.entrySet()) {
                    assertThat(resultVersion(item.getKey())).isEqualTo(item.getValue());
                    assertThat(score(item.getKey())).isZero();
                }
                assertThat(resultVersion(excluded)).isEqualTo(excludedVersion);
                assertThat(score(excluded)).isZero();
                Files.write(box.resolve("rejection-db.json"), json.writeValueAsBytes(Map.of(
                        "caseId",caseId,"maker",maker.id(),"reviewer",reviewer.id(),
                        "state","REJECTED","caseVersion",2,"publications",0,"unchangedVersions",targets,
                        "excludedVersion",excludedVersion,"excluded",excluded)));
                if (System.getenv("EXAM_CALL_ID") != null)
                    System.out.println("EXAM rejection verified " + UUID.fromString(System.getenv("EXAM_CALL_ID")));
                return;
            }
            var observedIds = new HashSet<UUID>();
            for (JsonNode row : seen.required("publications")) {
                UUID attemptId = UUID.fromString(row.required("attemptId").asText());
                assertThat(observedIds.add(attemptId)).isTrue();
                assertThat(db.queryForObject("""
                        SELECT count(*) FROM attempt.score_publication WHERE correction_id=? AND id=? AND attempt_id=?
                          AND result_version=? AND publisher_id=? AND publisher_realm='APP'
                        """, Integer.class, caseId, UUID.fromString(row.required("publicationId").asText()),
                        attemptId,row.required("resultVersion").asLong(),reviewer.id())).isOne();
                assertThat(score(attemptId)).isEqualByComparingTo("1");
            }
            assertThat(observedIds).isEqualTo(targets.keySet());
            assertThat(publications(caseId)).isEqualTo(2);
            assertThat(db.queryForList("""
                    SELECT r.attempt_id FROM attempt.official_grade_revision r
                    JOIN attempt.score_publication p ON p.id=r.correction_publication_id
                    WHERE p.correction_id=? AND p.attempt_id=r.attempt_id
                    """, UUID.class, caseId)).containsExactlyInAnyOrder(a,b);
            assertThat(score(excluded)).isZero();
            if (System.getenv("EXAM_CALL_ID") != null)
                System.out.println("EXAM correction verified " + UUID.fromString(System.getenv("EXAM_CALL_ID")));
        } finally {
            if (child.isAlive()) {
                child.descendants().forEach(ProcessHandle::destroyForcibly);
                child.destroyForcibly();
            }
        }
    }

    private long resultVersion(UUID id) {
        return db.queryForObject("SELECT version FROM attempt.attempt WHERE id=?", Long.class, id);
    }
}
