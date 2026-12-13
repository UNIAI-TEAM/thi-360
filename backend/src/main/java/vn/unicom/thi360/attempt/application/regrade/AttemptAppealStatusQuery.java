package vn.unicom.thi360.attempt.application.regrade;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.attempt.api.AttemptResultResponse.AppealStatusView;
import vn.unicom.thi360.attempt.api.AttemptResultResponse.LastAppealView;
import vn.unicom.thi360.attempt.api.AttemptResultResponse.OpenAppealView;
import vn.unicom.thi360.attempt.api.GradingItemDetailResponse.LastRegradeRequestView;
import vn.unicom.thi360.attempt.api.GradingItemDetailResponse.RegradeStatusView;
import vn.unicom.thi360.attempt.domain.Attempt;
import vn.unicom.thi360.attempt.domain.AttemptItem;
import vn.unicom.thi360.attempt.domain.AttemptState;
import vn.unicom.thi360.attempt.domain.ItemOutcome;
import vn.unicom.thi360.attempt.domain.RegradeCase;
import vn.unicom.thi360.attempt.domain.grading.RegradeSource;
import vn.unicom.thi360.attempt.domain.grading.RegradeState;
import vn.unicom.thi360.attempt.infrastructure.RegradeCaseRepository;
import vn.unicom.thi360.questionbank.spi.QuestionType;

@Service
public class AttemptAppealStatusQuery {

    private final RegradeCaseRepository regradeCaseRepository;
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    public AttemptAppealStatusQuery(
            RegradeCaseRepository regradeCaseRepository,
            NamedParameterJdbcTemplate jdbc,
            ObjectMapper objectMapper) {
        this.regradeCaseRepository = Objects.requireNonNull(regradeCaseRepository);
        this.jdbc = Objects.requireNonNull(jdbc);
        this.objectMapper = Objects.requireNonNull(objectMapper);
    }

    @Transactional(readOnly = true)
    public Instant findFirstOfficialAt(UUID attemptId) {
        List<Instant> rows = jdbc.query(
                """
                SELECT effective_at
                FROM attempt.official_grade_revision
                WHERE attempt_id = :attemptId
                  AND initial_issuance = true
                ORDER BY revision_no ASC
                LIMIT 1
                """,
                new MapSqlParameterSource("attemptId", attemptId),
                (rs, rowNum) -> {
                    Timestamp ts = rs.getTimestamp("effective_at");
                    return ts != null ? ts.toInstant() : null;
                });
        return rows.isEmpty() ? null : rows.getFirst();
    }

    @Transactional(readOnly = true)
    public AppealStatusView forResult(Attempt attempt, List<AttemptItem> items, Instant now) {
        List<RegradeCase> cases = regradeCaseRepository.findByAttemptIdOrderBySubmittedAtAsc(attempt.getId());
        List<RegradeCase> appealCases = cases.stream()
                .filter(c -> c.getSource() == RegradeSource.APPEAL)
                .toList();

        boolean hasFinalizedEssay = items != null && items.stream().anyMatch(i ->
                i.isInScope()
                        && i.getQuestionType() == QuestionType.ESSAY
                        && i.getOutcome() != null
                        && i.getOutcome() != ItemOutcome.BLANK
                        && i.getOutcome() != ItemOutcome.PENDING_REVIEW);

        if (!hasFinalizedEssay && appealCases.isEmpty()) {
            return null;
        }

        Instant firstOfficialAt = findFirstOfficialAt(attempt.getId());
        List<AppealWindow.CaseSnapshot> snapshots = cases.stream()
                .map(AttemptAppealStatusQuery::toSnapshot)
                .toList();
        AppealWindow window = AppealWindow.of(firstOfficialAt, snapshots);

        boolean canSubmit = window.canSubmit(
                now,
                attempt.getState() == AttemptState.SCORED,
                attempt.isRegrading(),
                hasFinalizedEssay);

        OpenAppealView openCase = appealCases.stream()
                .filter(c -> c.getState() == RegradeState.SUBMITTED || c.getState() == RegradeState.APPROVED)
                .findFirst()
                .map(c -> new OpenAppealView(c.getState().name()))
                .orElse(null);

        LastAppealView last = appealCases.stream()
                .filter(c -> c.getState() == RegradeState.REJECTED || c.getState() == RegradeState.RESOLVED)
                .max(Comparator.comparing(AttemptAppealStatusQuery::completedAtOrEpoch)
                        .thenComparing(RegradeCase::getSubmittedAt))
                .map(this::toLastAppealView)
                .orElse(null);

        return new AppealStatusView(canSubmit, window.windowEndsAt(), window.remaining(), openCase, last);
    }

    @Transactional(readOnly = true)
    public RegradeStatusView forGradingItemDetail(UUID attemptId, UUID itemId) {
        UUID openCaseId = regradeCaseRepository.findOpenByAttemptId(attemptId)
                .map(RegradeCase::getId)
                .orElse(null);

        List<LastRegradeRequestView> lastRequests = jdbc.query(
                """
                SELECT rc.state, rc.reject_reason
                FROM attempt.regrade_case rc
                JOIN attempt.regrade_case_item rci ON rci.case_id = rc.id
                WHERE rci.item_id = :itemId
                  AND rc.source = 'STAFF'
                ORDER BY rc.submitted_at DESC, rc.id DESC
                LIMIT 1
                """,
                new MapSqlParameterSource("itemId", itemId),
                (rs, rowNum) -> new LastRegradeRequestView(
                        rs.getString("state"),
                        rs.getString("reject_reason")));

        LastRegradeRequestView lastRequest = lastRequests.isEmpty() ? null : lastRequests.getFirst();
        if (openCaseId == null && lastRequest == null) {
            return null;
        }
        return new RegradeStatusView(openCaseId, lastRequest);
    }

    public static AppealWindow.CaseSnapshot toSnapshot(RegradeCase c) {
        return new AppealWindow.CaseSnapshot(
                c.getSource(), c.getState(), c.getSubmittedAt(), c.getDecidedAt(), c.getResolvedAt());
    }

    private static Instant completedAtOrEpoch(RegradeCase c) {
        Instant at = c.getState() == RegradeState.REJECTED ? c.getDecidedAt() : c.getResolvedAt();
        return at != null ? at : Instant.EPOCH;
    }

    private LastAppealView toLastAppealView(RegradeCase c) {
        if (c.getState() == RegradeState.REJECTED) {
            return new LastAppealView(RegradeState.REJECTED.name(), c.getRejectReason(), null, null);
        }
        ScoreChange change = loadResolvedScores(c.getId());
        return new LastAppealView(
                RegradeState.RESOLVED.name(),
                null,
                change != null ? change.before() : null,
                change != null ? change.after() : null);
    }

    private record ScoreChange(BigDecimal before, BigDecimal after) {}

    private ScoreChange loadResolvedScores(UUID caseId) {
        List<String> payloads = jdbc.query(
                """
                SELECT payload::text AS payload
                FROM attempt.student_notification
                WHERE source_key = :sourceKey
                LIMIT 1
                """,
                new MapSqlParameterSource("sourceKey", "ESSAY_REGRADED:" + caseId),
                (rs, rowNum) -> rs.getString("payload"));
        if (payloads.isEmpty() || payloads.getFirst() == null) {
            return null;
        }
        try {
            JsonNode node = objectMapper.readTree(payloads.getFirst());
            BigDecimal before = parseDecimal(node.get("before"));
            BigDecimal after = parseDecimal(node.get("after"));
            return new ScoreChange(before, after);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException(
                    "Invalid ESSAY_REGRADED notification payload for regrade case " + caseId, ex);
        }
    }

    private static BigDecimal parseDecimal(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return null;
        }
        if (node.isNumber()) {
            return node.decimalValue();
        }
        if (node.isTextual() && !node.asText().isBlank()) {
            return new BigDecimal(node.asText().trim());
        }
        return null;
    }
}
