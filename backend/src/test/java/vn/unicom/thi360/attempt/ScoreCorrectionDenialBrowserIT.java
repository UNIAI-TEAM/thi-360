package vn.unicom.thi360.attempt;

import static org.assertj.core.api.Assertions.assertThat;
import static vn.unicom.thi360.attempt.ExamBrowserOrigins.origin;

import java.nio.file.Files;
import java.nio.file.Path;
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
class ScoreCorrectionDenialBrowserIT extends ScoreCorrectionFixture {
    private static final String CONTEXT_SECRET = UUID.randomUUID().toString() + UUID.randomUUID();
    @LocalServerPort int port;

    @DynamicPropertySource
    static void privateOrigins(DynamicPropertyRegistry registry) {
        registry.add("thi360.ctx.secret", () -> CONTEXT_SECRET);
        registry.add("thi360.security.admin-origins[0]", () -> origin("ADMIN"));
        registry.add("thi360.security.admin-origins[1]", () -> origin("WEB"));
    }

    @Test
    void previewIsScopedAndDenialLeavesOfficialScoresIntact() throws Exception {
        var maker = actor("GRADING.VIEW", "GRADING.MODIFY");
        var reviewer = actor("GRADING.VIEW", "GRADING.MODIFY");
        var editor = actor("QUESTION.VIEW", "QUESTION.MODIFY");
        UUID question = createQuestion(editor);
        ready(editor, question);
        UUID first = attempt(question, 1), second = attempt(question, 1);
        editQuestion(editor, question, false);
        ready(editor, question);
        UUID excluded = attempt(question, 2);
        var attempts = List.of(first, second, excluded);
        var before = attempts.stream().map(this::score).toList();
        var root = Path.of(System.getenv("EXAM_PRIVATE_STAGE")).toRealPath();
        var box = Files.createTempDirectory(root.resolve("backend/target"), "correction-denied-");
        var command = new ProcessBuilder("node", "e2e/prepare-runner.mjs", "correction-denial")
                .directory(root.toFile()).redirectErrorStream(true).redirectOutput(box.resolve("browser.log").toFile());
        var env = command.environment();
        var allowed = Set.of("PATH", "SYSTEMROOT", "WINDIR", "TEMP", "TMP", "USERPROFILE", "LOCALAPPDATA",
                "APPDATA", "COMSPEC", "PATHEXT", "PLAYWRIGHT_BROWSERS_PATH");
        env.keySet().removeIf(key -> !allowed.contains(key.toUpperCase(Locale.ROOT)));
        env.put("THI360_API_URL", "http://127.0.0.1:" + port);
        env.put("THI360_ADMIN_URL", origin("ADMIN"));
        env.put("THI360_WEB_URL", origin("WEB"));
        env.put("THI360_CTX_SECRET", CONTEXT_SECRET);
        env.put("EXAM_LOGIN_MAKER", maker.name());
        env.put("EXAM_LOGIN_REVIEWER", reviewer.name());
        env.put("EXAM_FIXTURE_PASSWORD", PASSWORD);
        env.put("EXAM_QUESTION", question.toString());
        env.put("EXAM_EVIDENCE", UUID.randomUUID().toString());
        env.put("EXAM_TARGETS", first + "," + second);
        env.put("EXAM_EXCLUDED", excluded.toString());
        env.put("EXAM_BOX", box.toString());
        var child = command.start();
        try {
            assertThat(child.waitFor(5, TimeUnit.MINUTES)).isTrue();
            assertThat(child.exitValue()).as("Browser result: %s", box.getFileName()).isZero();
            UUID id = UUID.fromString(json.readTree(box.resolve("case.json").toFile()).required("id").asText());
            var preview = json.readTree(box.resolve("preview.json").toFile());
            assertThat(preview.required("caseId").asText()).isEqualTo(id.toString());
            assertThat(preview.required("action").asText()).isEqualTo("APPROVE_SCORE_CORRECTION");
            assertThat(preview.at("/reviewer/realm").asText()).isEqualTo("APP");
            assertThat(preview.at("/reviewer/id").asText()).isEqualTo(reviewer.id().toString());
            assertThat(preview.at("/maker/id").asText()).isEqualTo(maker.id().toString());
            assertThat(db.queryForMap("""
                    SELECT state,version,evidence_id,question_id,issued_question_version,rule_version,maker_realm
                    FROM attempt.score_correction WHERE id=? AND maker_id=?
                    """, id, maker.id())).containsEntry("state","IN_REVIEW")
                    .containsEntry("version",preview.required("version").asLong())
                    .containsEntry("evidence_id",UUID.fromString(preview.required("evidenceId").asText()))
                    .containsEntry("question_id",UUID.fromString(preview.required("questionId").asText()))
                    .containsEntry("issued_question_version",preview.required("issuedVersion").asInt())
                    .containsEntry("rule_version",preview.required("ruleVersion").asInt())
                    .containsEntry("maker_realm",preview.at("/maker/realm").asText());
            var recorded = db.queryForList("SELECT attempt_id,base_version FROM attempt.score_correction_target WHERE correction_id=?", id);
            assertThat(recorded).hasSize(2);
            for (var target : preview.required("targets")) {
                assertThat(recorded).contains(Map.of("attempt_id", UUID.fromString(target.required("attemptId").asText()),
                        "base_version", target.required("baseVersion").asLong()));
            }
            assertThat(publications(id)).isZero();
            assertThat(attempts.stream().map(this::score).toList()).isEqualTo(before);
        } finally {
            if (child.isAlive()) {
                child.descendants().forEach(ProcessHandle::destroyForcibly);
                child.destroyForcibly();
            }
        }
    }
}
