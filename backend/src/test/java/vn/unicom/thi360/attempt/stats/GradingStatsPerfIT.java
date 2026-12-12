package vn.unicom.thi360.attempt.stats;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MvcResult;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.attempt.AttemptTestFixtures;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.ids.Ids;
import vn.unicom.thi360.shared.testapi.MutableClock;

@Tag("perf")
@Import(AttemptTestFixtures.MutableClockConfig.class)
class GradingStatsPerfIT extends AbstractIntegrationTest {

    private static final int TOTAL_FINAL_GRADES = 50_000;
    private static final int BACKLOG_ITEMS = 500;
    private static final int GRADER_COUNT = 20;
    private static final int WARMUP_RUNS = 3;
    private static final int MEASURED_RUNS = 20;
    private static final long P95_BUDGET_MS = 2_000L;
    private static final Instant NOW = Instant.parse("2026-12-12T08:00:00Z");

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private MutableClock mutableClock;

    private UUID perfExamId;
    private UUID perfStudentId;
    private final List<UUID> perfGraderIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        mutableClock.setAt(NOW);
        perfExamId = Ids.newId();
        perfStudentId = insertUser("perf-st", "Học viên Perf", "perf.st@test.local");
        for (int i = 0; i < GRADER_COUNT; i++) {
            perfGraderIds.add(insertUser("perf-gr-" + i, "Giám khảo Perf " + i, "perf.gr." + i + "@test.local"));
        }
    }

    @AfterEach
    void tearDown() {
        mutableClock.setAt(NOW);
        jdbc.update(
                "DELETE FROM attempt.regrade_case_item WHERE case_id IN "
                        + "(SELECT id FROM attempt.regrade_case WHERE attempt_id IN "
                        + "(SELECT id FROM attempt.attempt WHERE exam_id = ?))",
                perfExamId);
        jdbc.update(
                "DELETE FROM attempt.essay_assignment WHERE item_id IN "
                        + "(SELECT i.id FROM attempt.attempt_item i JOIN attempt.attempt a ON a.id = i.attempt_id WHERE a.exam_id = ?)",
                perfExamId);
        jdbc.update(
                "DELETE FROM attempt.essay_grade WHERE attempt_item_id IN "
                        + "(SELECT i.id FROM attempt.attempt_item i JOIN attempt.attempt a ON a.id = i.attempt_id WHERE a.exam_id = ?)",
                perfExamId);
        jdbc.update(
                "DELETE FROM attempt.regrade_case WHERE attempt_id IN (SELECT id FROM attempt.attempt WHERE exam_id = ?)",
                perfExamId);
        jdbc.update("DELETE FROM attempt.attempt WHERE exam_id = ?", perfExamId);

        List<UUID> allUsers = new ArrayList<>(perfGraderIds);
        allUsers.add(perfStudentId);
        jdbc.update("DELETE FROM identity.user_account WHERE id = ANY(?::uuid[])", uuidArrayLiteral(allUsers));
        perfGraderIds.clear();
    }

    @Test
    void ac5_fiftyThousandGradesStatsP95UnderTwoSeconds() throws Exception {
        seedFiftyThousandGrades();

        UUID[] graderArray = perfGraderIds.toArray(UUID[]::new);
        String[] urls = {
            "/api/v1/admin/grading/stats?from=2026-10-01&to=2026-12-12",
            "/api/v1/admin/grading/stats?from=2026-11-01&to=2026-11-30&examKind=BCA",
            "/api/v1/admin/grading/stats?from=2026-10-01&to=2026-12-12&examId=" + perfExamId,
            "/api/v1/admin/grading/stats?from=2026-10-01&to=2026-12-12&graderId=" + graderArray[0]
        };

        for (int i = 0; i < WARMUP_RUNS; i++) {
            mockMvc.perform(get(urls[i % urls.length]).with(asUser(Permissions.GRADING_MANAGE)))
                    .andExpect(status().isOk());
        }

        long[] elapsedMs = new long[MEASURED_RUNS];
        JsonNode verifiedFull = null;
        for (int i = 0; i < MEASURED_RUNS; i++) {
            String url = urls[i % urls.length];
            long startNanos = System.nanoTime();
            MvcResult res = mockMvc.perform(get(url).with(asUser(Permissions.GRADING_MANAGE)))
                    .andExpect(status().isOk())
                    .andReturn();
            elapsedMs[i] = (System.nanoTime() - startNanos) / 1_000_000L;
            if (i == 0) {
                verifiedFull = objectMapper.readTree(res.getResponse().getContentAsString(StandardCharsets.UTF_8));
            }
        }

        assertThat(verifiedFull).isNotNull();
        assertThat(verifiedFull.path("finalized").asLong() + verifiedFull.path("regraded").asLong())
                .isEqualTo(TOTAL_FINAL_GRADES);
        assertThat(verifiedFull.path("backlog").path("waiting").asLong()
                        + verifiedFull.path("backlog").path("inProgress").asLong())
                .isEqualTo(BACKLOG_ITEMS);
        assertThat(verifiedFull.path("perGrader")).hasSize(GRADER_COUNT);

        long[] sorted = Arrays.copyOf(elapsedMs, elapsedMs.length);
        Arrays.sort(sorted);
        int p95Idx = (int) Math.ceil(sorted.length * 0.95) - 1;
        long p95Ms = sorted[Math.max(0, Math.min(sorted.length - 1, p95Idx))];
        long maxMs = sorted[sorted.length - 1];
        long medianMs = sorted[sorted.length / 2];

        System.out.printf(
                "PERF GradingStats 50,000 finals + %d backlog: median=%dms, p95=%dms, max=%dms (budget=%dms)%n",
                BACKLOG_ITEMS, medianMs, p95Ms, maxMs, P95_BUDGET_MS);

        assertThat(p95Ms)
                .as("p95 latency ms over %d runs (samples=%s)", MEASURED_RUNS, Arrays.toString(sorted))
                .isLessThan(P95_BUDGET_MS);
    }

    private void seedFiftyThousandGrades() {
        String graderArrayLiteral = uuidArrayLiteral(perfGraderIds);

        jdbc.update(
                """
                WITH gen AS (
                    SELECT g AS n,
                           gen_random_uuid() AS attempt_id,
                           gen_random_uuid() AS part_id,
                           gen_random_uuid() AS item_id,
                           gen_random_uuid() AS grade_id,
                           (?::uuid[])[(g % ?) + 1] AS grader_id,
                           TIMESTAMP WITH TIME ZONE '2026-10-01T00:00:00Z' + ((g % 1700) * INTERVAL '1 hour') AS sla_start_at,
                           ((g % 12) + 1) * INTERVAL '30 minutes' AS grade_duration
                    FROM generate_series(1, ?) AS g
                ),
                ins_attempt AS (
                    INSERT INTO attempt.attempt
                        (id, user_id, exam_id, exam_version_no, entitlement_id, grant_id,
                         exam_name, exam_kind_code, scope, timing, navigation_mode,
                         seed, generation_token, state, finished_at)
                    SELECT attempt_id, ?, ?, 1, gen_random_uuid(), gen_random_uuid(),
                           'Perf Essay Exam', CASE WHEN n % 2 = 0 THEN 'BCA' ELSE 'VSAT' END,
                           'FULL', 'SHARED', 'FREE', n, gen_random_uuid(), 'SCORED', sla_start_at
                    FROM gen
                ),
                ins_part AS (
                    INSERT INTO attempt.attempt_part
                        (id, attempt_id, part_code, part_name, ord, state, seed)
                    SELECT part_id, attempt_id, 'P1', 'Tự luận', 1, 'CLOSED', n
                    FROM gen
                ),
                ins_item AS (
                    INSERT INTO attempt.attempt_item
                        (id, attempt_id, part_id, section_id, block_id, ord, display_no,
                         question_id, question_version_no, question_type, points_max, in_scope,
                         earned_points, outcome)
                    SELECT item_id, attempt_id, part_id, 'S1', 'B1', 1, 1,
                           gen_random_uuid(), 1, 'ESSAY', 10.0000, true,
                           ((n % 10) + 1)::numeric(10,4), 'PARTIAL'
                    FROM gen
                )
                INSERT INTO attempt.essay_grade
                    (id, attempt_item_id, grader_id, points, state,
                     claimed_at, last_activity_at, finalized_at,
                     round, sla_start_at, due_at,
                     ai_output_id, ai_points, matches_ai)
                SELECT grade_id,
                       item_id,
                       grader_id,
                       ((n % 10) + 1)::numeric(10,4),
                       'FINAL',
                       sla_start_at,
                       sla_start_at + grade_duration,
                       sla_start_at + grade_duration,
                       CASE WHEN n % 10 = 0 THEN 'STAFF_REGRADE' ELSE 'FIRST' END,
                       sla_start_at,
                       CASE WHEN n % 5 = 0 THEN sla_start_at + INTERVAL '2 hours' ELSE sla_start_at + INTERVAL '72 hours' END,
                       CASE WHEN n % 2 = 0 THEN gen_random_uuid() ELSE NULL END,
                       CASE WHEN n % 2 = 0 THEN ((n % 10) + (CASE WHEN n % 4 = 0 THEN 1 ELSE 0 END))::numeric(10,4) ELSE NULL END,
                       CASE WHEN n % 2 = 0 THEN (n % 4 = 0) ELSE NULL END
                FROM gen
                """,
                graderArrayLiteral,
                GRADER_COUNT,
                TOTAL_FINAL_GRADES,
                perfStudentId,
                perfExamId);

        jdbc.update(
                """
                WITH gen AS (
                    SELECT g AS n,
                           gen_random_uuid() AS attempt_id,
                           gen_random_uuid() AS part_id,
                           gen_random_uuid() AS item_id,
                           (?::uuid[])[(g % ?) + 1] AS grader_id
                    FROM generate_series(1, ?) AS g
                ),
                ins_attempt AS (
                    INSERT INTO attempt.attempt
                        (id, user_id, exam_id, exam_version_no, entitlement_id, grant_id,
                         exam_name, exam_kind_code, scope, timing, navigation_mode,
                         seed, generation_token, state, finished_at)
                    SELECT attempt_id, ?, ?, 1, gen_random_uuid(), gen_random_uuid(),
                           'Perf Essay Exam', 'BCA', 'FULL', 'SHARED', 'FREE', n, gen_random_uuid(),
                           'PENDING_REVIEW', ?
                    FROM gen
                ),
                ins_part AS (
                    INSERT INTO attempt.attempt_part
                        (id, attempt_id, part_code, part_name, ord, state, seed)
                    SELECT part_id, attempt_id, 'P1', 'Tự luận', 1, 'CLOSED', n
                    FROM gen
                ),
                ins_item AS (
                    INSERT INTO attempt.attempt_item
                        (id, attempt_id, part_id, section_id, block_id, ord, display_no,
                         question_id, question_version_no, question_type, points_max, in_scope, outcome)
                    SELECT item_id, attempt_id, part_id, 'S1', 'B1', 1, 1,
                           gen_random_uuid(), 1, 'ESSAY', 10.0000, true, 'PENDING_REVIEW'
                    FROM gen
                ),
                ins_assign AS (
                    INSERT INTO attempt.essay_assignment
                        (item_id, assignee_id, assigned_by, assigned_at, round, sla_start_at, due_at)
                    SELECT item_id,
                           CASE WHEN n % 3 = 0 THEN NULL ELSE grader_id END,
                           CASE WHEN n % 3 = 0 THEN NULL ELSE grader_id END,
                           CASE WHEN n % 3 = 0 THEN NULL ELSE ?::timestamptz END,
                           'FIRST',
                           ?::timestamptz,
                           CASE WHEN n % 4 = 0 THEN ?::timestamptz - INTERVAL '2 hours' ELSE ?::timestamptz + INTERVAL '24 hours' END
                    FROM gen
                )
                INSERT INTO attempt.essay_grade
                    (id, attempt_item_id, grader_id, state, claimed_at, last_activity_at)
                SELECT gen_random_uuid(), item_id, grader_id, 'DRAFT', ?::timestamptz - INTERVAL '10 minutes', ?::timestamptz - INTERVAL '5 minutes'
                FROM gen
                WHERE n % 5 = 0
                """,
                graderArrayLiteral,
                GRADER_COUNT,
                BACKLOG_ITEMS,
                perfStudentId,
                perfExamId,
                Timestamp.from(NOW),
                Timestamp.from(NOW),
                Timestamp.from(NOW),
                Timestamp.from(NOW),
                Timestamp.from(NOW),
                Timestamp.from(NOW),
                Timestamp.from(NOW));

        jdbc.execute("ANALYZE attempt.attempt, attempt.attempt_item, attempt.essay_grade, attempt.essay_assignment, attempt.regrade_case");
    }

    private static String uuidArrayLiteral(Collection<UUID> ids) {
        return ids.stream().map(UUID::toString).collect(Collectors.joining(",", "{", "}"));
    }

    private UUID insertUser(String prefix, String fullName, String email) {
        UUID id = Ids.newId();
        Long seq = jdbc.queryForObject("SELECT nextval('identity.user_code_seq')", Long.class);
        String code = String.format("U%06d", seq);
        String username = prefix + "-" + id.toString().substring(0, 8);
        Timestamp now = Timestamp.from(NOW);
        jdbc.update(
                """
                INSERT INTO identity.user_account
                    (id, code, username, username_normalized, full_name, email, email_normalized,
                     source, status, must_change_password, created_at, created_by, updated_at, updated_by, version)
                VALUES (?, ?, ?, ?, ?, ?, ?, 1, 2, false, ?, ?, ?, ?, 0)
                """,
                id, code, username, username.toLowerCase(), fullName, email, email.toLowerCase(), now, id, now, id);
        return id;
    }
}
