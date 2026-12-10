package vn.unicom.thi360.attempt.analysis.infrastructure;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.sql.Array;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.attempt.analysis.domain.AnswerFact;
import vn.unicom.thi360.attempt.analysis.domain.AttemptFact;
import vn.unicom.thi360.attempt.domain.AttemptState;
import vn.unicom.thi360.attempt.domain.ItemOutcome;
import vn.unicom.thi360.questionbank.spi.QuestionType;
import vn.unicom.thi360.shared.ids.Ids;

@Repository
public class PracticeAnalysisRepository {

    public record KindOptionRow(String examKindCode, Instant latestFinishedAt) {}

    public record PersistedRun(UUID id, Instant computedAt) {}

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    public PracticeAnalysisRepository(JdbcTemplate jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    public List<KindOptionRow> findValidExamKinds(UUID ownerId) {
        return jdbc.query(
                """
                SELECT exam_kind_code, MAX(finished_at) AS latest_finished_at
                FROM attempt.attempt
                WHERE user_id = ?
                  AND state IN ('SCORED', 'PENDING_REVIEW')
                  AND fault_flag IS NULL
                  AND finished_at IS NOT NULL
                GROUP BY exam_kind_code
                ORDER BY MAX(finished_at) DESC, exam_kind_code ASC
                """,
                (rs, rowNum) -> new KindOptionRow(
                        rs.getString("exam_kind_code"),
                        rs.getTimestamp("latest_finished_at").toInstant()),
                ownerId);
    }

    public List<AttemptFact> loadValidAttemptsWithItems(UUID ownerId, String examKindCode) {
        record RawAttempt(
                UUID id,
                UUID examId,
                int examVersionNo,
                String examName,
                String examKindCode,
                String scope,
                UUID subjectItemId,
                UUID grantId,
                AttemptState state,
                boolean regrading,
                Instant finishedAt,
                BigDecimal displayScore,
                BigDecimal maxScore,
                BigDecimal referenceMax,
                String practiceScoring,
                String resultJson) {}

        List<RawAttempt> rawAttempts = jdbc.query(
                """
                SELECT id, exam_id, exam_version_no, exam_name, exam_kind_code, scope,
                       subject_item_id, grant_id, state, regrading, finished_at,
                       display_score, max_score, reference_max, practice_scoring, result::text AS result_json
                FROM attempt.attempt
                WHERE user_id = ?
                  AND exam_kind_code = ?
                  AND state IN ('SCORED', 'PENDING_REVIEW')
                  AND fault_flag IS NULL
                  AND finished_at IS NOT NULL
                ORDER BY finished_at ASC, id ASC
                """,
                (rs, rowNum) -> new RawAttempt(
                        rs.getObject("id", UUID.class),
                        rs.getObject("exam_id", UUID.class),
                        rs.getInt("exam_version_no"),
                        rs.getString("exam_name"),
                        rs.getString("exam_kind_code"),
                        rs.getString("scope"),
                        rs.getObject("subject_item_id", UUID.class),
                        rs.getObject("grant_id", UUID.class),
                        AttemptState.valueOf(rs.getString("state")),
                        rs.getBoolean("regrading"),
                        rs.getTimestamp("finished_at").toInstant(),
                        rs.getBigDecimal("display_score"),
                        rs.getBigDecimal("max_score"),
                        rs.getBigDecimal("reference_max"),
                        rs.getString("practice_scoring"),
                        rs.getString("result_json")),
                ownerId,
                examKindCode);

        if (rawAttempts.isEmpty()) {
            return List.of();
        }

        UUID[] attemptIds = rawAttempts.stream().map(RawAttempt::id).toArray(UUID[]::new);

        record RawItem(
                UUID id,
                UUID attemptId,
                UUID subjectItemId,
                UUID parentItemId,
                UUID questionId,
                int questionVersionNo,
                QuestionType questionType,
                boolean inScope,
                Instant answerReceivedAt,
                ItemOutcome outcome,
                List<UUID> issuedMapidIds) {}

        Map<UUID, List<RawItem>> rawItemsByAttempt = new HashMap<>(rawAttempts.size() * 2);
        Map<UUID, List<UUID>> singleMapidCache = new HashMap<>();
        jdbc.query(
                """
                SELECT id, attempt_id, subject_item_id, parent_item_id, question_id, question_version_no,
                       question_type, in_scope, answer_received_at, outcome, issued_mapid_ids
                FROM attempt.attempt_item
                WHERE attempt_id = ANY(?)
                """,
                ps -> ps.setArray(1, ps.getConnection().createArrayOf("uuid", attemptIds)),
                rs -> {
                    UUID attemptId = rs.getObject("attempt_id", UUID.class);
                    Timestamp receivedTs = rs.getTimestamp("answer_received_at");
                    String outcomeRaw = rs.getString("outcome");
                    Array mapidArray = rs.getArray("issued_mapid_ids");
                    List<UUID> mapids = extractUuidList(mapidArray, singleMapidCache);
                    rawItemsByAttempt
                            .computeIfAbsent(attemptId, ignored -> new ArrayList<>())
                            .add(new RawItem(
                                    rs.getObject("id", UUID.class),
                                    attemptId,
                                    rs.getObject("subject_item_id", UUID.class),
                                    rs.getObject("parent_item_id", UUID.class),
                                    rs.getObject("question_id", UUID.class),
                                    rs.getInt("question_version_no"),
                                    QuestionType.valueOf(rs.getString("question_type")),
                                    rs.getBoolean("in_scope"),
                                    receivedTs != null ? receivedTs.toInstant() : null,
                                    outcomeRaw != null ? ItemOutcome.valueOf(outcomeRaw) : null,
                                    mapids));
                });

        List<AttemptFact> facts = new ArrayList<>(rawAttempts.size());
        for (RawAttempt raw : rawAttempts) {
            List<RawItem> attemptItems = rawItemsByAttempt.getOrDefault(raw.id(), List.of());
            Map<UUID, Boolean> inScopeById = new HashMap<>(attemptItems.size() * 2);
            Set<UUID> parentIdsWithChildren = new HashSet<>();
            for (RawItem item : attemptItems) {
                inScopeById.put(item.id(), item.inScope());
                if (item.parentItemId() != null) {
                    parentIdsWithChildren.add(item.parentItemId());
                }
            }

            Set<UUID> inScopeSubjects = new LinkedHashSet<>();
            if (raw.subjectItemId() != null) {
                inScopeSubjects.add(raw.subjectItemId());
            }
            List<AnswerFact> countableItems = new ArrayList<>(attemptItems.size());
            for (RawItem item : attemptItems) {
                if (!item.inScope()) {
                    continue;
                }
                if (item.parentItemId() != null && Boolean.FALSE.equals(inScopeById.get(item.parentItemId()))) {
                    continue;
                }
                if (item.questionType() == QuestionType.QUESTION_SET || parentIdsWithChildren.contains(item.id())) {
                    continue;
                }
                UUID effectiveSubject = item.subjectItemId() != null ? item.subjectItemId() : raw.subjectItemId();
                if (effectiveSubject != null) {
                    inScopeSubjects.add(effectiveSubject);
                }
                if (item.outcome() == null || item.outcome() == ItemOutcome.PENDING_REVIEW) {
                    continue;
                }
                countableItems.add(new AnswerFact(
                        item.id(),
                        raw.id(),
                        item.questionId(),
                        item.questionVersionNo(),
                        item.questionType(),
                        effectiveSubject,
                        item.outcome(),
                        item.answerReceivedAt(),
                        raw.finishedAt(),
                        item.issuedMapidIds()));
            }

            boolean showScore = raw.state() == AttemptState.SCORED
                    || (raw.state() == AttemptState.PENDING_REVIEW && raw.regrading());
            BigDecimal displayScore = showScore ? raw.displayScore() : null;
            BigDecimal scaleMax = showScore ? resolveScaleMax(raw.resultJson(), raw.practiceScoring(), raw.referenceMax(), raw.maxScore()) : null;

            facts.add(new AttemptFact(
                    raw.id(),
                    raw.examId(),
                    raw.examVersionNo(),
                    raw.examName(),
                    raw.examKindCode(),
                    raw.scope(),
                    raw.subjectItemId(),
                    raw.grantId(),
                    raw.state(),
                    raw.finishedAt(),
                    displayScore,
                    showScore ? raw.maxScore() : null,
                    scaleMax,
                    inScopeSubjects,
                    countableItems));
        }

        return List.copyOf(facts);
    }

    public Optional<PersistedRun> findRun(
            UUID ownerId,
            String examKindCode,
            UUID subjectItemId,
            String rangeCode,
            int ruleVersion,
            String inputDigest) {
        List<PersistedRun> found = jdbc.query(
                """
                SELECT id, computed_at
                FROM attempt.analysis_run
                WHERE owner_id = ?
                  AND exam_kind_code = ?
                  AND subject_item_id IS NOT DISTINCT FROM ?
                  AND range_code = ?
                  AND rule_version = ?
                  AND input_digest = ?
                LIMIT 1
                """,
                (rs, rowNum) -> new PersistedRun(
                        rs.getObject("id", UUID.class),
                        rs.getTimestamp("computed_at").toInstant()),
                ownerId,
                examKindCode,
                subjectItemId,
                rangeCode,
                ruleVersion,
                inputDigest);
        return found.isEmpty() ? Optional.empty() : Optional.of(found.getFirst());
    }

    @Transactional
    public PersistedRun findOrInsertRun(
            UUID ownerId,
            String examKindCode,
            UUID subjectItemId,
            String rangeCode,
            int ruleVersion,
            String inputDigest,
            Map<String, Object> thresholds,
            Object examVersions,
            Object strands,
            Object basisItems,
            Object labels,
            Instant computedAt) {
        Optional<PersistedRun> existing =
                findRun(ownerId, examKindCode, subjectItemId, rangeCode, ruleVersion, inputDigest);
        if (existing.isPresent()) {
            return existing.get();
        }

        UUID newId = Ids.newId();
        int inserted = jdbc.update(
                """
                INSERT INTO attempt.analysis_run (
                    id, owner_id, exam_kind_code, subject_item_id, range_code,
                    rule_version, input_digest, thresholds, exam_versions,
                    strands, basis_items, labels, computed_at
                )
                VALUES (?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?::jsonb, ?::jsonb, ?::jsonb, ?::jsonb, ?)
                ON CONFLICT (owner_id, exam_kind_code, subject_item_id, range_code, rule_version, input_digest)
                DO NOTHING
                """,
                newId,
                ownerId,
                examKindCode,
                subjectItemId,
                rangeCode,
                ruleVersion,
                inputDigest,
                toJson(thresholds),
                toJson(examVersions),
                toJson(strands),
                toJson(basisItems),
                toJson(labels),
                Timestamp.from(computedAt));
        if (inserted == 1) {
            return new PersistedRun(newId, computedAt);
        }
        return findRun(ownerId, examKindCode, subjectItemId, rangeCode, ruleVersion, inputDigest)
                .orElse(new PersistedRun(newId, computedAt));
    }

    private BigDecimal resolveScaleMax(
            String resultJson, String practiceScoring, BigDecimal referenceMax, BigDecimal maxScore) {
        if (resultJson != null && !resultJson.isBlank()) {
            try {
                JsonNode scaleNode = objectMapper.readTree(resultJson).path("scaleMax");
                if (scaleNode.isNumber()) {
                    return scaleNode.decimalValue();
                }
                if (scaleNode.isTextual()) {
                    return new BigDecimal(scaleNode.asText());
                }
            } catch (JsonProcessingException | NumberFormatException ignored) {
                // Fall back to referenceMax / maxScore
            }
        }
        if ("LINEAR".equals(practiceScoring) && referenceMax != null && referenceMax.compareTo(BigDecimal.ZERO) > 0) {
            return referenceMax;
        }
        return maxScore;
    }

    private static List<UUID> extractUuidList(Array sqlArray, Map<UUID, List<UUID>> singleCache) {
        if (sqlArray == null) {
            return List.of();
        }
        try {
            Object raw = sqlArray.getArray();
            if (raw instanceof UUID[] uuids) {
                if (uuids.length == 0) {
                    return List.of();
                }
                if (uuids.length == 1 && uuids[0] != null) {
                    return singleCache.computeIfAbsent(uuids[0], List::of);
                }
                List<UUID> list = new ArrayList<>(uuids.length);
                for (UUID u : uuids) {
                    if (u != null) {
                        list.add(u);
                    }
                }
                return list;
            }
            if (raw instanceof Object[] objs) {
                if (objs.length == 0) {
                    return List.of();
                }
                List<UUID> list = new ArrayList<>(objs.length);
                for (Object o : objs) {
                    if (o instanceof UUID u) {
                        list.add(u);
                    } else if (o != null) {
                        list.add(UUID.fromString(o.toString()));
                    }
                }
                return list;
            }
            return List.of();
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to read issued_mapid_ids array", ex);
        }
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize analysis_run payload", ex);
        }
    }
}
