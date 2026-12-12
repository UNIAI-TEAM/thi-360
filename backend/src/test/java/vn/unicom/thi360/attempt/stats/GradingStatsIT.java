package vn.unicom.thi360.attempt.stats;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MvcResult;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.attempt.AttemptTestFixtures;
import vn.unicom.thi360.attempt.api.FinalizeEssayRequest;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.ids.Ids;
import vn.unicom.thi360.shared.testapi.MutableClock;

@Import(AttemptTestFixtures.MutableClockConfig.class)
class GradingStatsIT extends AbstractIntegrationTest {

    private static final Instant NOW = Instant.parse("2026-12-12T08:00:00Z");

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private MutableClock mutableClock;

    private final List<UUID> createdAttemptIds = new ArrayList<>();
    private final List<UUID> createdUserIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        mutableClock.setAt(NOW);
    }

    @AfterEach
    void tearDown() {
        mutableClock.setAt(NOW);
        if (!createdAttemptIds.isEmpty()) {
            String attemptIds = uuidArrayLiteral(createdAttemptIds);
            jdbc.update(
                    "DELETE FROM attempt.regrade_case_item WHERE case_id IN "
                            + "(SELECT id FROM attempt.regrade_case WHERE attempt_id = ANY(?::uuid[]))",
                    attemptIds);
            jdbc.update(
                    "DELETE FROM attempt.essay_ai_draft WHERE item_id IN "
                            + "(SELECT id FROM attempt.attempt_item WHERE attempt_id = ANY(?::uuid[]))",
                    attemptIds);
            jdbc.update(
                    "DELETE FROM attempt.essay_assignment WHERE item_id IN "
                            + "(SELECT id FROM attempt.attempt_item WHERE attempt_id = ANY(?::uuid[]))",
                    attemptIds);
            jdbc.update(
                    "DELETE FROM attempt.essay_grade WHERE attempt_item_id IN "
                            + "(SELECT id FROM attempt.attempt_item WHERE attempt_id = ANY(?::uuid[]))",
                    attemptIds);
            jdbc.update("DELETE FROM attempt.regrade_case WHERE attempt_id = ANY(?::uuid[])", attemptIds);
            jdbc.update("DELETE FROM attempt.attempt_event WHERE attempt_id = ANY(?::uuid[])", attemptIds);
            jdbc.update("DELETE FROM attempt.attempt WHERE id = ANY(?::uuid[])", attemptIds);
            createdAttemptIds.clear();
        }
        if (!createdUserIds.isEmpty()) {
            String userIds = uuidArrayLiteral(createdUserIds);
            jdbc.update("DELETE FROM attempt.student_notification WHERE user_id = ANY(?::uuid[])", userIds);
            jdbc.update("DELETE FROM identity.user_account WHERE id = ANY(?::uuid[])", userIds);
            createdUserIds.clear();
        }
    }

    @Test
    void ac1_sampleMetricsAndVietnamTimeWindow() throws Exception {
        UUID studentId = insertUser("st-ac1", "Học viên AC1", "st.ac1@test.local");
        UUID graderId = insertUser("gr-ac1", "Nguyễn Thị Lan", "lan.ac1@test.local");
        UUID examId = Ids.newId();

        Instant f1 = Instant.parse("2026-11-10T03:00:00Z");
        UUID item1 = insertScoredAttemptWithEssayItem(studentId, examId, "BCA", new BigDecimal("7.0000"));
        insertFinalGrade(item1, graderId, new BigDecimal("7.0000"), "FIRST", null,
                f1.minus(Duration.ofHours(1)), f1.plus(Duration.ofHours(24)), f1,
                null, Ids.newId(), new BigDecimal("7.0000"), true, null);

        Instant f2 = Instant.parse("2026-11-15T05:00:00Z");
        UUID item2 = insertScoredAttemptWithEssayItem(studentId, examId, "BCA", new BigDecimal("8.0000"));
        insertFinalGrade(item2, graderId, new BigDecimal("8.0000"), "FIRST", null,
                f2.minus(Duration.ofHours(2)), f2.plus(Duration.ofHours(24)), f2,
                null, Ids.newId(), new BigDecimal("5.0000"), false, null);

        Instant f3 = Instant.parse("2026-11-20T06:00:00Z");
        UUID item3 = insertScoredAttemptWithEssayItem(studentId, examId, "BCA", new BigDecimal("6.5000"));
        insertFinalGrade(item3, graderId, new BigDecimal("6.5000"), "FIRST", null,
                f3.minus(Duration.ofHours(3)), f3, f3,
                null, null, null, null, null);

        Instant f4 = Instant.parse("2026-11-30T16:59:59Z");
        UUID item4 = insertScoredAttemptWithEssayItem(studentId, examId, "BCA", new BigDecimal("9.0000"));
        insertFinalGrade(item4, graderId, new BigDecimal("9.0000"), "FIRST", null,
                f4.minus(Duration.ofHours(10)), f4.minus(Duration.ofMinutes(1)), f4,
                null, null, null, null, null);

        // 2026-11-30T17:00:00Z is 2026-12-01T00:00:00+07:00, so it belongs to December in Vietnam time.
        Instant decMidnightVn = Instant.parse("2026-11-30T17:00:00Z");
        UUID itemDec = insertScoredAttemptWithEssayItem(studentId, examId, "BCA", new BigDecimal("4.0000"));
        insertFinalGrade(itemDec, graderId, new BigDecimal("4.0000"), "FIRST", null,
                decMidnightVn.minus(Duration.ofHours(4)), decMidnightVn.plus(Duration.ofHours(12)), decMidnightVn,
                null, null, null, null, null);

        JsonNode nov = getStats("2026-11-01", "2026-11-30", null, examId, null);

        assertThat(nov.path("finalized").asLong()).isEqualTo(4L);
        assertThat(nov.path("regraded").asLong()).isEqualTo(0L);
        assertThat(nov.path("durationMedianMinutes").asDouble()).isCloseTo(150.0, within(0.01));
        assertThat(nov.path("durationP90Minutes").asDouble()).isCloseTo(474.0, within(0.01));
        assertThat(nov.path("onTimeRate").asDouble()).isCloseTo(0.75, within(0.0001));

        assertThat(nov.path("ai").path("count").asLong()).isEqualTo(2L);
        assertThat(nov.path("ai").path("matchRate").asDouble()).isCloseTo(0.5, within(0.0001));
        assertThat(nov.path("ai").path("meanAbsDiff").decimalValue()).isEqualByComparingTo("1.5");

        assertThat(nov.path("perGrader")).hasSize(1);
        JsonNode graderNode = nov.path("perGrader").get(0);
        assertThat(graderNode.path("fullName").asText()).isEqualTo("Nguyễn Thị Lan");
        assertThat(graderNode.path("email").asText()).isEqualTo("lan.ac1@test.local");
        assertThat(graderNode.has("graderId")).isFalse();
        assertThat(graderNode.has("userId")).isFalse();
        assertThat(graderNode.path("finalized").asLong()).isEqualTo(4L);
        assertThat(graderNode.path("durationMedianMinutes").asDouble()).isCloseTo(150.0, within(0.01));
        assertThat(graderNode.path("lateCount").asLong()).isEqualTo(1L);
        assertThat(graderNode.path("activeCount").asLong()).isEqualTo(0L);

        JsonNode dec = getStats("2026-12-01", "2026-12-31", null, examId, null);
        assertThat(dec.path("finalized").asLong()).isEqualTo(1L);
        assertThat(dec.path("durationMedianMinutes").asDouble()).isCloseTo(240.0, within(0.01));
    }

    @Test
    void monthStability() throws Exception {
        UUID studentId = insertUser("st-ac2", "Học viên AC2", "st.ac2@test.local");
        UUID graderA = insertUser("gr-ac2-a", "Giám khảo A", "a.ac2@test.local");
        UUID graderB = insertUser("gr-ac2-b", "Giám khảo B", "b.ac2@test.local");
        UUID examId = Ids.newId();

        UUID attemptId = insertAttempt(studentId, examId, "VSAT", "SCORED");
        UUID partId = insertPart(attemptId);
        UUID itemId = insertEssayItem(attemptId, partId, "CORRECT", new BigDecimal("8.0000"));

        Instant novSlaStart = Instant.parse("2026-11-10T01:00:00Z");
        Instant novDueAt = Instant.parse("2026-11-13T01:00:00Z");
        Instant novFinalizedAt = Instant.parse("2026-11-10T04:00:00Z");

        UUID draft1 = Ids.newId();
        UUID draft2 = Ids.newId();
        UUID draft3 = Ids.newId();
        UUID novFinalId = Ids.newId();
        UUID decFinalId = Ids.newId();

        Instant appealSubmitted = Instant.parse("2026-12-02T02:00:00Z");
        Instant appealDecided = Instant.parse("2026-12-03T02:00:00Z");
        Instant appealDueAt = Instant.parse("2026-12-06T02:00:00Z");
        Instant appealResolved = Instant.parse("2026-12-04T02:00:00Z");
        UUID appealCaseId = insertRegradeCase(
                attemptId, "APPEAL", "RESOLVED", studentId, graderB, graderB, appealSubmitted, appealDecided, appealResolved);

        // Insert grades in single deferred transaction so superseded_by & previous_final_id FKs resolve cleanly
        insertGradeChainInTx(() -> {
            insertDraftGrade(draft1, itemId, graderA, novSlaStart.plus(Duration.ofMinutes(10)),
                    novSlaStart.plus(Duration.ofMinutes(20)), draft2);
            insertDraftGrade(draft2, itemId, graderB, novSlaStart.plus(Duration.ofMinutes(60)),
                    novSlaStart.plus(Duration.ofMinutes(70)), draft3);
            insertDraftGrade(draft3, itemId, graderA, novSlaStart.plus(Duration.ofMinutes(120)),
                    novSlaStart.plus(Duration.ofMinutes(130)), novFinalId);
            insertFinalGradeWithId(novFinalId, itemId, graderA, new BigDecimal("6.0000"), "FIRST", null,
                    novSlaStart, novDueAt, novFinalizedAt, null, null, null, null, decFinalId);
            insertFinalGradeWithId(decFinalId, itemId, graderB, new BigDecimal("8.0000"), "APPEAL", appealCaseId,
                    appealDecided, appealDueAt, appealResolved, novFinalId, null, null, null, null);
        });

        insertRegradeCaseItem(appealCaseId, itemId, novFinalId, decFinalId);
        // Move assignment due_at earlier than novFinalizedAt to prove stats read immutable essay_grade.due_at.
        insertAssignment(itemId, graderB, "APPEAL", appealCaseId, appealDecided,
                novFinalizedAt.minus(Duration.ofHours(2)));

        JsonNode nov = getStats("2026-11-01", "2026-11-30", null, examId, null);
        assertThat(nov.path("finalized").asLong()).isEqualTo(1L);
        assertThat(nov.path("regraded").asLong()).isEqualTo(0L);
        assertThat(nov.path("durationMedianMinutes").asDouble()).isCloseTo(180.0, within(0.01));
        assertThat(nov.path("onTimeRate").asDouble()).isCloseTo(1.0, within(0.0001));
        assertThat(nov.path("perGrader")).hasSize(1);
        assertThat(nov.path("perGrader").get(0).path("fullName").asText()).isEqualTo("Giám khảo A");
        assertThat(nov.path("perGrader").get(0).path("finalized").asLong()).isEqualTo(1L);
        assertThat(nov.path("perGrader").get(0).path("lateCount").asLong()).isEqualTo(0L);
        assertThat(nov.path("appeals").path("submitted").asLong()).isEqualTo(0L);

        JsonNode dec = getStats("2026-12-01", "2026-12-31", null, examId, null);
        assertThat(dec.path("finalized").asLong()).isEqualTo(0L);
        assertThat(dec.path("regraded").asLong()).isEqualTo(1L);
        assertThat(dec.path("onTimeRate").asDouble()).isCloseTo(1.0, within(0.0001));
        assertThat(dec.path("appeals").path("submitted").asLong()).isEqualTo(1L);
        assertThat(dec.path("appeals").path("approved").asLong()).isEqualTo(1L);
        assertThat(dec.path("appeals").path("rejected").asLong()).isEqualTo(0L);
        assertThat(dec.path("appeals").path("changed").asLong()).isEqualTo(1L);
        assertThat(dec.path("appeals").path("increased").asLong()).isEqualTo(1L);
        assertThat(dec.path("appeals").path("decreased").asLong()).isEqualTo(0L);
    }

    @Test
    void filters() throws Exception {
        UUID studentId = insertUser("st-ac3", "Học viên AC3", "st.ac3@test.local");
        UUID graderA = insertUser("gr-ac3-a", "Trần Minh A", "a.ac3@test.local");
        UUID graderB = insertUser("gr-ac3-b", "Lê Quốc B", "b.ac3@test.local");
        UUID examBca = Ids.newId();
        UUID examVsat = Ids.newId();

        Instant nov15 = Instant.parse("2026-11-15T05:00:00Z");

        UUID itemA1 = insertScoredAttemptWithEssayItem(studentId, examBca, "BCA", new BigDecimal("7.0000"));
        insertFinalGrade(itemA1, graderA, new BigDecimal("7.0000"), "FIRST", null,
                nov15.minus(Duration.ofHours(1)), nov15.plus(Duration.ofHours(5)), nov15,
                null, null, null, null, null);

        UUID itemA2 = insertScoredAttemptWithEssayItem(studentId, examBca, "BCA", new BigDecimal("5.0000"));
        insertFinalGrade(itemA2, graderA, new BigDecimal("5.0000"), "FIRST", null,
                nov15.minus(Duration.ofHours(3)), nov15.minus(Duration.ofMinutes(10)), nov15,
                null, null, null, null, null);

        UUID itemB1 = insertScoredAttemptWithEssayItem(studentId, examBca, "BCA", new BigDecimal("8.0000"));
        insertFinalGrade(itemB1, graderB, new BigDecimal("8.0000"), "FIRST", null,
                nov15.minus(Duration.ofHours(2)), nov15.plus(Duration.ofHours(5)), nov15,
                null, null, null, null, null);

        UUID vsatAttempt = insertAttempt(studentId, examVsat, "VSAT", "SCORED");
        UUID vsatPart = insertPart(vsatAttempt);
        UUID vsatItem = insertEssayItem(vsatAttempt, vsatPart, "CORRECT", new BigDecimal("9.0000"));
        UUID staffCaseId = insertRegradeCase(
                vsatAttempt, "STAFF", "RESOLVED", graderB, graderA, graderA,
                nov15.minus(Duration.ofHours(6)), nov15.minus(Duration.ofHours(5)), nov15);
        insertFinalGrade(vsatItem, graderA, new BigDecimal("9.0000"), "STAFF_REGRADE", staffCaseId,
                nov15.minus(Duration.ofHours(5)), nov15.plus(Duration.ofHours(10)), nov15,
                null, null, null, null, null);

        UUID bkA1 = insertPendingAttemptWithEssayItem(studentId, examBca, "BCA");
        insertAssignment(bkA1, graderA, "FIRST", null, NOW.minus(Duration.ofHours(4)), NOW.plus(Duration.ofHours(4)));

        UUID bkA2 = insertPendingAttemptWithEssayItem(studentId, examBca, "BCA");
        insertAssignment(bkA2, graderA, "FIRST", null, NOW.minus(Duration.ofHours(10)), NOW.minus(Duration.ofHours(1)));
        insertDraftGrade(Ids.newId(), bkA2, graderA, NOW.minus(Duration.ofMinutes(50)), NOW.minus(Duration.ofMinutes(40)), null);

        UUID bkA3 = insertPendingAttemptWithEssayItem(studentId, examBca, "BCA");
        insertAssignment(bkA3, graderA, "FIRST", null, NOW.minus(Duration.ofHours(2)), NOW.plus(Duration.ofHours(8)));
        insertDraftGrade(Ids.newId(), bkA3, graderA, NOW.minus(Duration.ofMinutes(15)), NOW.minus(Duration.ofMinutes(10)), null);

        UUID bkB1 = insertPendingAttemptWithEssayItem(studentId, examBca, "BCA");
        insertAssignment(bkB1, null, "FIRST", null, NOW.minus(Duration.ofHours(12)), NOW.minus(Duration.ofMinutes(30)));
        insertDraftGrade(Ids.newId(), bkB1, graderB, NOW.minus(Duration.ofMinutes(10)), NOW.minus(Duration.ofMinutes(5)), null);

        UUID bkUnassigned = insertPendingAttemptWithEssayItem(studentId, examBca, "BCA");
        insertAssignment(bkUnassigned, null, "FIRST", null, NOW.minus(Duration.ofHours(12)), NOW.minus(Duration.ofHours(2)));

        UUID appRejAttempt = insertAttempt(studentId, examBca, "BCA", "SCORED");
        insertRegradeCase(appRejAttempt, "APPEAL", "REJECTED", studentId, graderB, null,
                Instant.parse("2026-11-10T02:00:00Z"), Instant.parse("2026-11-12T02:00:00Z"), null);

        UUID appDecAttempt = insertAttempt(studentId, examBca, "BCA", "SCORED");
        UUID appDecPart = insertPart(appDecAttempt);
        UUID appDecItem = insertEssayItem(appDecAttempt, appDecPart, "PARTIAL", new BigDecimal("5.0000"));
        UUID appDecCase = insertRegradeCase(appDecAttempt, "APPEAL", "RESOLVED", studentId, graderB, graderA,
                Instant.parse("2026-11-14T02:00:00Z"), Instant.parse("2026-11-15T02:00:00Z"),
                Instant.parse("2026-11-16T02:00:00Z"));
        UUID baseDecFinal = Ids.newId();
        UUID afterDecFinal = Ids.newId();
        insertGradeChainInTx(() -> {
            insertFinalGradeWithId(baseDecFinal, appDecItem, graderB, new BigDecimal("8.0000"), "FIRST", null,
                    Instant.parse("2026-10-01T01:00:00Z"), Instant.parse("2026-10-04T01:00:00Z"),
                    Instant.parse("2026-10-01T03:00:00Z"), null, null, null, null, afterDecFinal);
            insertFinalGradeWithId(afterDecFinal, appDecItem, graderA, new BigDecimal("5.0000"), "APPEAL", appDecCase,
                    Instant.parse("2026-11-15T02:00:00Z"), Instant.parse("2026-11-18T02:00:00Z"),
                    Instant.parse("2026-11-16T02:00:00Z"), baseDecFinal, null, null, null, null);
        });
        insertRegradeCaseItem(appDecCase, appDecItem, baseDecFinal, afterDecFinal);

        UUID appSameAttempt = insertAttempt(studentId, examBca, "BCA", "SCORED");
        UUID appSamePart = insertPart(appSameAttempt);
        UUID appSameItem = insertEssayItem(appSameAttempt, appSamePart, "PARTIAL", new BigDecimal("6.0000"));
        UUID appSameCase = insertRegradeCase(appSameAttempt, "APPEAL", "RESOLVED", studentId, graderA, graderB,
                Instant.parse("2026-11-18T02:00:00Z"), Instant.parse("2026-11-19T02:00:00Z"),
                Instant.parse("2026-11-20T02:00:00Z"));
        UUID baseSameFinal = Ids.newId();
        UUID afterSameFinal = Ids.newId();
        insertGradeChainInTx(() -> {
            insertFinalGradeWithId(baseSameFinal, appSameItem, graderA, new BigDecimal("6.0000"), "FIRST", null,
                    Instant.parse("2026-10-05T01:00:00Z"), Instant.parse("2026-10-08T01:00:00Z"),
                    Instant.parse("2026-10-05T03:00:00Z"), null, null, null, null, afterSameFinal);
            insertFinalGradeWithId(afterSameFinal, appSameItem, graderB, new BigDecimal("6.0000"), "APPEAL", appSameCase,
                    Instant.parse("2026-11-19T02:00:00Z"), Instant.parse("2026-11-22T02:00:00Z"),
                    Instant.parse("2026-11-20T02:00:00Z"), baseSameFinal, null, null, null, null);
        });
        insertRegradeCaseItem(appSameCase, appSameItem, baseSameFinal, afterSameFinal);

        UUID appOpenAttempt = insertAttempt(studentId, examBca, "BCA", "SCORED");
        insertRegradeCase(appOpenAttempt, "APPEAL", "SUBMITTED", studentId, null, null,
                Instant.parse("2026-11-21T02:00:00Z"), null, null);

        UUID appCrossMonthAttempt = insertAttempt(studentId, examBca, "BCA", "SCORED");
        insertRegradeCase(appCrossMonthAttempt, "APPEAL", "APPROVED", studentId, graderB, graderB,
                Instant.parse("2026-10-30T02:00:00Z"), Instant.parse("2026-11-02T02:00:00Z"), null);

        UUID appOldAttempt = insertAttempt(studentId, examBca, "BCA", "SCORED");
        insertRegradeCase(appOldAttempt, "APPEAL", "REJECTED", studentId, graderB, null,
                Instant.parse("2026-10-05T02:00:00Z"), Instant.parse("2026-10-06T02:00:00Z"), null);

        JsonNode onlyA = getStats("2026-11-01", "2026-11-30", null, examBca, graderA);
        assertThat(onlyA.path("finalized").asLong()).isEqualTo(2L);
        assertThat(onlyA.path("regraded").asLong()).isEqualTo(1L);
        assertThat(onlyA.path("backlog").path("waiting").asLong()).isEqualTo(2L);
        assertThat(onlyA.path("backlog").path("inProgress").asLong()).isEqualTo(1L);
        assertThat(onlyA.path("backlog").path("overdue").asLong()).isEqualTo(1L);
        assertThat(onlyA.path("perGrader")).hasSize(1);
        assertThat(onlyA.path("perGrader").get(0).path("fullName").asText()).isEqualTo("Trần Minh A");
        assertThat(onlyA.path("perGrader").get(0).path("finalized").asLong()).isEqualTo(2L);
        assertThat(onlyA.path("perGrader").get(0).path("lateCount").asLong()).isEqualTo(1L);
        assertThat(onlyA.path("perGrader").get(0).path("activeCount").asLong()).isEqualTo(1L);
        assertThat(onlyA.path("appeals").path("approved").asLong()).isEqualTo(1L);
        assertThat(onlyA.path("appeals").path("changed").asLong()).isEqualTo(1L);
        assertThat(onlyA.path("appeals").path("decreased").asLong()).isEqualTo(1L);
        assertThat(onlyA.path("appeals").path("increased").asLong()).isEqualTo(0L);

        JsonNode emptyWindowA = getStats("2025-01-01", "2025-01-31", null, examBca, graderA);
        assertThat(emptyWindowA.path("finalized").asLong()).isEqualTo(0L);
        assertThat(emptyWindowA.path("regraded").asLong()).isEqualTo(0L);
        assertThat(emptyWindowA.path("durationMedianMinutes").isNull()).isTrue();
        assertThat(emptyWindowA.path("onTimeRate").isNull()).isTrue();
        assertThat(emptyWindowA.path("ai").path("count").asLong()).isEqualTo(0L);
        assertThat(emptyWindowA.path("ai").path("matchRate").isNull()).isTrue();
        assertThat(emptyWindowA.path("ai").path("meanAbsDiff").isNull()).isTrue();
        assertThat(emptyWindowA.path("backlog").path("waiting").asLong()).isEqualTo(2L);
        assertThat(emptyWindowA.path("backlog").path("inProgress").asLong()).isEqualTo(1L);
        assertThat(emptyWindowA.path("backlog").path("overdue").asLong()).isEqualTo(1L);
        assertThat(emptyWindowA.path("perGrader")).hasSize(1);
        assertThat(emptyWindowA.path("perGrader").get(0).path("finalized").asLong()).isEqualTo(0L);
        assertThat(emptyWindowA.path("perGrader").get(0).path("activeCount").asLong()).isEqualTo(1L);

        JsonNode allBca = getStats("2026-11-01", "2026-11-30", "BCA", examBca, null);
        assertThat(allBca.path("finalized").asLong()).isEqualTo(3L);
        assertThat(allBca.path("regraded").asLong()).isEqualTo(2L);
        assertThat(allBca.path("perGrader")).hasSize(2);
        assertThat(allBca.path("perGrader").get(0).path("finalized").asLong()
                        + allBca.path("perGrader").get(1).path("finalized").asLong())
                .isEqualTo(allBca.path("finalized").asLong());
        assertThat(allBca.path("backlog").path("waiting").asLong()).isEqualTo(3L);
        assertThat(allBca.path("backlog").path("inProgress").asLong()).isEqualTo(2L);
        assertThat(allBca.path("backlog").path("overdue").asLong()).isEqualTo(3L);
        assertThat(allBca.path("appeals").path("submitted").asLong()).isEqualTo(4L);
        assertThat(allBca.path("appeals").path("approved").asLong()).isEqualTo(3L);
        assertThat(allBca.path("appeals").path("rejected").asLong()).isEqualTo(1L);
        assertThat(allBca.path("appeals").path("changed").asLong()).isEqualTo(1L);
        assertThat(allBca.path("appeals").path("increased").asLong()).isEqualTo(0L);
        assertThat(allBca.path("appeals").path("decreased").asLong()).isEqualTo(1L);

        JsonNode onlyVsat = getStats("2026-11-01", "2026-11-30", "VSAT", examVsat, null);
        assertThat(onlyVsat.path("finalized").asLong()).isEqualTo(0L);
        assertThat(onlyVsat.path("regraded").asLong()).isEqualTo(1L);
        assertThat(onlyVsat.path("perGrader")).hasSize(1);
        assertThat(onlyVsat.path("perGrader").get(0).path("finalized").asLong()).isEqualTo(0L);
        assertThat(onlyVsat.path("perGrader").get(0).path("durationMedianMinutes").asDouble()).isCloseTo(300.0, within(0.01));
        assertThat(onlyVsat.path("perGrader").get(0).path("lateCount").asLong()).isEqualTo(0L);
        assertThat(onlyVsat.path("backlog").path("waiting").asLong()).isEqualTo(0L);
        assertThat(onlyVsat.path("backlog").path("inProgress").asLong()).isEqualTo(0L);
        assertThat(onlyVsat.path("backlog").path("overdue").asLong()).isEqualTo(0L);
        assertThat(onlyVsat.path("appeals").path("submitted").asLong()).isEqualTo(0L);

        JsonNode emptyExam = getStats("2026-11-01", "2026-11-30", null, Ids.newId(), null);
        assertThat(emptyExam.path("finalized").asLong()).isEqualTo(0L);
        assertThat(emptyExam.path("perGrader")).isEmpty();
        assertThat(emptyExam.path("durationMedianMinutes").isNull()).isTrue();
        assertThat(emptyExam.path("durationP90Minutes").isNull()).isTrue();
        assertThat(emptyExam.path("onTimeRate").isNull()).isTrue();
    }

    @Test
    void forbidden() throws Exception {
        mockMvc.perform(get("/api/v1/admin/grading/stats"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/v1/admin/grading/stats").with(asStudent()))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/v1/admin/grading/stats")
                        .with(asUser(Permissions.GRADING_VIEW, Permissions.GRADING_MODIFY)))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/v1/admin/grading/stats")
                        .with(asUser(Permissions.GRADING_MANAGE)))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/admin/grading/stats").with(asPlatformAdmin()))
                .andExpect(status().isOk());

        MvcResult badDate = mockMvc.perform(get("/api/v1/admin/grading/stats")
                        .param("from", "invalid-date")
                        .with(asUser(Permissions.GRADING_MANAGE)))
                .andExpect(status().isUnprocessableEntity())
                .andReturn();
        JsonNode errorBody = objectMapper.readTree(badDate.getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertThat(errorBody.path("code").asText()).isEqualTo("INVALID_DATE_FILTER");
    }

    @Test
    void finalizedViaRealGradingFlow() throws Exception {
        UUID studentId = insertUser("st-real", "Học viên T7", "st.real@test.local");
        UUID graderId = insertUser("gr-real", "Giám khảo T7", "gr.real@test.local");
        UUID examId = Ids.newId();

        Instant submittedAt = Instant.parse("2026-11-12T02:00:00Z");

        UUID itemOnTime = insertPendingAttemptWithEssayItem(studentId, examId, "BCA", submittedAt);
        upsertAssignment(itemOnTime, graderId, "FIRST", null, submittedAt, submittedAt.plus(Duration.ofHours(24)));
        upsertAiDraftReady(itemOnTime, new BigDecimal("7.0000"), submittedAt.plus(Duration.ofMinutes(5)));

        UUID itemLate = insertPendingAttemptWithEssayItem(studentId, examId, "BCA", submittedAt);
        upsertAssignment(itemLate, graderId, "FIRST", null, submittedAt, submittedAt.plus(Duration.ofHours(2)));
        upsertAiDraftReady(itemLate, new BigDecimal("5.0000"), submittedAt.plus(Duration.ofMinutes(5)));

        mutableClock.setAt(submittedAt.plus(Duration.ofHours(1)));
        claimAndFinalizeViaHttp(graderId, itemOnTime, new BigDecimal("7.00"), "Khớp AI đúng hạn");

        mutableClock.setAt(submittedAt.plus(Duration.ofHours(3)));
        claimAndFinalizeViaHttp(graderId, itemLate, new BigDecimal("8.00"), "Chỉnh điểm trễ hạn");

        mutableClock.setAt(NOW);
        JsonNode stats = getStats("2026-11-01", "2026-11-30", "BCA", examId, null);

        assertThat(stats.path("finalized").asLong()).isEqualTo(2L);
        assertThat(stats.path("regraded").asLong()).isEqualTo(0L);
        assertThat(stats.path("durationMedianMinutes").asDouble()).isCloseTo(120.0, within(0.01));
        assertThat(stats.path("onTimeRate").asDouble()).isCloseTo(0.5, within(0.0001));
        assertThat(stats.path("ai").path("count").asLong()).isEqualTo(2L);
        assertThat(stats.path("ai").path("matchRate").asDouble()).isCloseTo(0.5, within(0.0001));
        assertThat(stats.path("ai").path("meanAbsDiff").decimalValue()).isEqualByComparingTo("1.5");
        assertThat(stats.path("backlog").path("waiting").asLong()).isEqualTo(0L);
        assertThat(stats.path("backlog").path("inProgress").asLong()).isEqualTo(0L);
        assertThat(stats.path("backlog").path("overdue").asLong()).isEqualTo(0L);
        assertThat(stats.path("perGrader")).hasSize(1);
        assertThat(stats.path("perGrader").get(0).path("fullName").asText()).isEqualTo("Giám khảo T7");
        assertThat(stats.path("perGrader").get(0).path("finalized").asLong()).isEqualTo(2L);
        assertThat(stats.path("perGrader").get(0).path("durationMedianMinutes").asDouble())
                .isCloseTo(120.0, within(0.01));
        assertThat(stats.path("perGrader").get(0).path("lateCount").asLong()).isEqualTo(1L);
        assertThat(stats.path("perGrader").get(0).path("activeCount").asLong()).isEqualTo(0L);
    }

    private void claimAndFinalizeViaHttp(UUID graderId, UUID itemId, BigDecimal points, String comment)
            throws Exception {
        var graderAuth = asUser(graderId, "gr-real", Permissions.GRADING_MODIFY);
        mockMvc.perform(post("/api/v1/admin/grading/items/{itemId}/claim", itemId).with(graderAuth))
                .andExpect(status().isOk());
        FinalizeEssayRequest req = new FinalizeEssayRequest(null, null, points, comment);
        mockMvc.perform(post("/api/v1/admin/grading/items/{itemId}/finalize", itemId)
                        .with(graderAuth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isOk());
    }

    private JsonNode getStats(String from, String to, String examKind, UUID examId, UUID graderId) throws Exception {
        var req = get("/api/v1/admin/grading/stats").with(asUser(Permissions.GRADING_MANAGE));
        if (from != null) {
            req.param("from", from);
        }
        if (to != null) {
            req.param("to", to);
        }
        if (examKind != null) {
            req.param("examKind", examKind);
        }
        if (examId != null) {
            req.param("examId", examId.toString());
        }
        if (graderId != null) {
            req.param("graderId", graderId.toString());
        }
        MvcResult res = mockMvc.perform(req).andExpect(status().isOk()).andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString(StandardCharsets.UTF_8));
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
        createdUserIds.add(id);
        return id;
    }

    private UUID insertScoredAttemptWithEssayItem(UUID studentId, UUID examId, String examKind, BigDecimal earned) {
        UUID attemptId = insertAttempt(studentId, examId, examKind, "SCORED");
        UUID partId = insertPart(attemptId);
        return insertEssayItem(attemptId, partId, "PARTIAL", earned);
    }

    private UUID insertPendingAttemptWithEssayItem(UUID studentId, UUID examId, String examKind) {
        return insertPendingAttemptWithEssayItem(studentId, examId, examKind, NOW);
    }

    private UUID insertPendingAttemptWithEssayItem(
            UUID studentId, UUID examId, String examKind, Instant finishedAt) {
        UUID attemptId = insertAttempt(studentId, examId, examKind, "PENDING_REVIEW", finishedAt);
        UUID partId = insertPart(attemptId);
        return insertEssayItem(attemptId, partId, "PENDING_REVIEW", null);
    }

    private UUID insertAttempt(UUID userId, UUID examId, String examKind, String state) {
        return insertAttempt(userId, examId, examKind, state, NOW);
    }

    private UUID insertAttempt(
            UUID userId, UUID examId, String examKind, String state, Instant finishedAt) {
        UUID id = Ids.newId();
        jdbc.update(
                """
                INSERT INTO attempt.attempt
                    (id, user_id, exam_id, exam_version_no, entitlement_id, grant_id,
                     exam_name, exam_kind_code, scope, timing, navigation_mode,
                     seed, generation_token, state, finished_at)
                VALUES (?, ?, ?, 1, ?, ?, 'Bài thi tự luận', ?, 'FULL', 'SHARED', 'FREE',
                        1, ?, ?, ?)
                """,
                id, userId, examId, Ids.newId(), Ids.newId(), examKind, Ids.newId(), state, Timestamp.from(finishedAt));
        createdAttemptIds.add(id);
        return id;
    }

    private UUID insertPart(UUID attemptId) {
        UUID partId = Ids.newId();
        jdbc.update(
                """
                INSERT INTO attempt.attempt_part
                    (id, attempt_id, part_code, part_name, ord, state, seed)
                VALUES (?, ?, 'P1', 'Tự luận', 1, 'CLOSED', 1)
                """,
                partId, attemptId);
        return partId;
    }

    private UUID insertEssayItem(UUID attemptId, UUID partId, String outcome, BigDecimal earnedPoints) {
        UUID itemId = Ids.newId();
        jdbc.update(
                """
                INSERT INTO attempt.attempt_item
                    (id, attempt_id, part_id, section_id, block_id, ord, display_no,
                     question_id, question_version_no, question_type, points_max, in_scope,
                     earned_points, outcome)
                VALUES (?, ?, ?, 'S1', 'B1', 1, 1, ?, 1, 'ESSAY', 10.0000, true, ?, ?)
                """,
                itemId, attemptId, partId, Ids.newId(), earnedPoints, outcome);
        return itemId;
    }

    private void insertAssignment(
            UUID itemId, UUID assigneeId, String round, UUID regradeCaseId, Instant slaStartAt, Instant dueAt) {
        upsertAssignment(itemId, assigneeId, round, regradeCaseId, slaStartAt, dueAt);
    }

    private void upsertAssignment(
            UUID itemId, UUID assigneeId, String round, UUID regradeCaseId, Instant slaStartAt, Instant dueAt) {
        jdbc.update(
                """
                INSERT INTO attempt.essay_assignment
                    (item_id, assignee_id, assigned_by, assigned_at, round, regrade_case_id, sla_start_at, due_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (item_id) DO UPDATE SET
                    assignee_id = EXCLUDED.assignee_id,
                    assigned_by = EXCLUDED.assigned_by,
                    assigned_at = EXCLUDED.assigned_at,
                    round = EXCLUDED.round,
                    regrade_case_id = EXCLUDED.regrade_case_id,
                    sla_start_at = EXCLUDED.sla_start_at,
                    due_at = EXCLUDED.due_at
                """,
                itemId,
                assigneeId,
                assigneeId,
                assigneeId == null ? null : Timestamp.from(slaStartAt),
                round,
                regradeCaseId,
                Timestamp.from(slaStartAt),
                Timestamp.from(dueAt));
    }

    private void upsertAiDraftReady(UUID itemId, BigDecimal points, Instant publishedAt) {
        String draftJson = String.format(
                "{\"criteria\":[],\"points\":%s,\"summary\":\"AI nháp kiểm thử\",\"confidence\":\"HIGH\"}",
                points.toPlainString());
        Timestamp ts = Timestamp.from(publishedAt);
        jdbc.update(
                """
                INSERT INTO attempt.essay_ai_draft
                    (item_id, auto_decision, auto_decided_at, state, result_key, draft, output_id, published_at, updated_at)
                VALUES (?, 'REQUESTED', ?, 'READY', ?, ?::jsonb, ?, ?, ?)
                ON CONFLICT (item_id) DO UPDATE SET
                    state = EXCLUDED.state,
                    result_key = EXCLUDED.result_key,
                    draft = EXCLUDED.draft,
                    output_id = EXCLUDED.output_id,
                    published_at = EXCLUDED.published_at,
                    updated_at = EXCLUDED.updated_at
                """,
                itemId, ts, "rk-" + itemId, draftJson, Ids.newId(), ts, ts);
    }

    private void insertDraftGrade(
            UUID gradeId, UUID itemId, UUID graderId, Instant claimedAt, Instant lastActivityAt, UUID supersededBy) {
        jdbc.update(
                """
                INSERT INTO attempt.essay_grade
                    (id, attempt_item_id, grader_id, state, claimed_at, last_activity_at, superseded_by)
                VALUES (?, ?, ?, 'DRAFT', ?, ?, ?)
                """,
                gradeId, itemId, graderId, Timestamp.from(claimedAt), Timestamp.from(lastActivityAt), supersededBy);
    }

    private UUID insertFinalGrade(
            UUID itemId,
            UUID graderId,
            BigDecimal points,
            String round,
            UUID regradeCaseId,
            Instant slaStartAt,
            Instant dueAt,
            Instant finalizedAt,
            UUID previousFinalId,
            UUID aiOutputId,
            BigDecimal aiPoints,
            Boolean matchesAi,
            UUID supersededBy) {
        UUID id = Ids.newId();
        insertFinalGradeWithId(
                id, itemId, graderId, points, round, regradeCaseId, slaStartAt, dueAt, finalizedAt,
                previousFinalId, aiOutputId, aiPoints, matchesAi, supersededBy);
        return id;
    }

    private void insertFinalGradeWithId(
            UUID gradeId,
            UUID itemId,
            UUID graderId,
            BigDecimal points,
            String round,
            UUID regradeCaseId,
            Instant slaStartAt,
            Instant dueAt,
            Instant finalizedAt,
            UUID previousFinalId,
            UUID aiOutputId,
            BigDecimal aiPoints,
            Boolean matchesAi,
            UUID supersededBy) {
        jdbc.update(
                """
                INSERT INTO attempt.essay_grade
                    (id, attempt_item_id, grader_id, points, state,
                     claimed_at, last_activity_at, finalized_at,
                     round, regrade_case_id, sla_start_at, due_at, previous_final_id,
                     ai_output_id, ai_points, matches_ai, superseded_by)
                VALUES (?, ?, ?, ?, 'FINAL', ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                gradeId,
                itemId,
                graderId,
                points,
                Timestamp.from(slaStartAt),
                Timestamp.from(finalizedAt),
                Timestamp.from(finalizedAt),
                round,
                regradeCaseId,
                Timestamp.from(slaStartAt),
                Timestamp.from(dueAt),
                previousFinalId,
                aiOutputId,
                aiPoints,
                matchesAi,
                supersededBy);
    }

    private UUID insertRegradeCase(
            UUID attemptId,
            String source,
            String state,
            UUID requestedBy,
            UUID decidedBy,
            UUID regraderId,
            Instant submittedAt,
            Instant decidedAt,
            Instant resolvedAt) {
        UUID caseId = Ids.newId();
        jdbc.update(
                """
                INSERT INTO attempt.regrade_case
                    (id, attempt_id, source, state, requested_by, reason,
                     decided_by, self_approved, regrader_id,
                     submitted_at, decided_at, resolved_at)
                VALUES (?, ?, ?, ?, ?, 'Lý do chấm lại kiểm thử thống kê', ?, false, ?, ?, ?, ?)
                """,
                caseId,
                attemptId,
                source,
                state,
                requestedBy,
                decidedBy,
                regraderId,
                Timestamp.from(submittedAt),
                decidedAt == null ? null : Timestamp.from(decidedAt),
                resolvedAt == null ? null : Timestamp.from(resolvedAt));
        return caseId;
    }

    private void insertRegradeCaseItem(UUID caseId, UUID itemId, UUID baseFinalId, UUID newDraftId) {
        jdbc.update(
                """
                INSERT INTO attempt.regrade_case_item (case_id, item_id, base_final_id, new_draft_id)
                VALUES (?, ?, ?, ?)
                """,
                caseId, itemId, baseFinalId, newDraftId);
    }

    private void insertGradeChainInTx(Runnable inserts) {
        var txManager = new org.springframework.jdbc.datasource.DataSourceTransactionManager(jdbc.getDataSource());
        new org.springframework.transaction.support.TransactionTemplate(txManager).executeWithoutResult(status -> {
            jdbc.execute("SET CONSTRAINTS ALL DEFERRED");
            inserts.run();
        });
    }

    private static String uuidArrayLiteral(Collection<UUID> ids) {
        return ids.stream().map(UUID::toString).collect(Collectors.joining(",", "{", "}"));
    }
}
