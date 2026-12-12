package vn.unicom.thi360.commerce.entitlement.extension;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.commerce.classassignment.application.AssignmentStartWindowSource;
import vn.unicom.thi360.commerce.classassignment.application.AssignmentStartWindowSource.Window;
import vn.unicom.thi360.commerce.entitlement.access.infrastructure.ExamAccessReadRepository;
import vn.unicom.thi360.commerce.entitlement.access.infrastructure.ExamAccessReadRepository.ProductRef;
import vn.unicom.thi360.commerce.spi.PlatformOutageSource;
import vn.unicom.thi360.exam.spi.PublishedExamPort;
import vn.unicom.thi360.support.workflow.spi.OutageEntitlementGrantReader;

@Service
public class OutageEntitlementGrantQuery implements OutageEntitlementGrantReader {

    private static final Logger log = LoggerFactory.getLogger(OutageEntitlementGrantQuery.class);

    private record RawGrant(
            UUID entitlementId,
            UUID examId,
            UUID sourceRef,
            UUID grantId,
            SourceKind kind,
            UUID orderId,
            String orderCode,
            UUID classAssignmentId,
            UUID compensationAttemptId,
            UUID parentGrantId,
            int attemptsTotal,
            int attemptsRemaining,
            Instant grantedAt,
            boolean revoked,
            boolean validOrder) {}

    private record AssignmentKey(UUID assignmentId, UUID classId, UUID examId) {}

    private record ExamSummary(String code, String name) {}

    private final JdbcTemplate db;
    private final AssignmentStartWindowSource policies;
    private final OutageWindowHistory history;
    private final ExamAccessReadRepository examAccessReadRepository;
    private final PublishedExamPort publishedExamPort;
    private final ObjectMapper objectMapper;
    private final Optional<PlatformOutageSource> outages;
    private final Clock clock;

    public OutageEntitlementGrantQuery(
            JdbcTemplate db,
            AssignmentStartWindowSource policies,
            OutageWindowHistory history,
            ExamAccessReadRepository examAccessReadRepository,
            PublishedExamPort publishedExamPort,
            ObjectMapper objectMapper,
            Optional<PlatformOutageSource> outages,
            Clock clock) {
        this.db = db;
        this.policies = policies;
        this.history = history;
        this.examAccessReadRepository = examAccessReadRepository;
        this.publishedExamPort = publishedExamPort;
        this.objectMapper = objectMapper;
        this.outages = outages;
        this.clock = clock;
    }

    @Override
    @Transactional(readOnly = true)
    public Snapshot listForTicket(UUID ownerId, UUID incidentId, String sourceCategory, UUID sourceId) {
        if (ownerId == null) {
            return new Snapshot(List.of(), findAdjustedWindow(incidentId));
        }

        List<RawGrant> rows = db.query("""
                SELECT e.id AS entitlement_id, e.exam_id, e.source_ref,
                       g.id AS grant_id, g.kind, g.order_id, g.order_code,
                       g.class_assignment_id, g.compensation_attempt_id,
                       original.grant_id AS parent_grant_id,
                       g.attempts,
                       g.attempts - g.attempts_used - g.attempts_reserved - g.attempts_revoked AS remaining,
                       g.granted_at,
                       g.revoked_at IS NOT NULL AS revoked,
                       o.id IS NOT NULL AS valid_order
                FROM commerce.entitlement e
                JOIN commerce.entitlement_grant g ON g.entitlement_id = e.id
                LEFT JOIN commerce.entitlement_usage original
                  ON original.attempt_id = g.compensation_attempt_id
                 AND original.state IN ('USED', 'RESERVED')
                LEFT JOIN commerce.purchase_order o
                  ON o.id = g.order_id
                 AND o.user_id = e.user_id
                 AND o.state IN ('PAID', 'FULFILLED')
                 AND (EXISTS (SELECT 1 FROM commerce.purchase_order_line l
                              WHERE l.order_id = o.id
                                AND (g.order_line_id IS NULL OR l.id = g.order_line_id)
                                AND l.exam_id = e.exam_id)
                      OR EXISTS (SELECT 1 FROM commerce.purchase_order_item i
                                 WHERE i.order_id = o.id
                                   AND (g.order_line_id IS NULL OR i.order_line_id IS NULL OR i.order_line_id = g.order_line_id)
                                   AND i.exam_id = e.exam_id))
                WHERE e.user_id = ?
                ORDER BY e.id, g.seq, g.id
                """, (rs, n) -> new RawGrant(
                rs.getObject("entitlement_id", UUID.class),
                rs.getObject("exam_id", UUID.class),
                rs.getObject("source_ref", UUID.class),
                rs.getObject("grant_id", UUID.class),
                SourceKind.valueOf(rs.getString("kind")),
                rs.getObject("order_id", UUID.class),
                nonBlankOrNull(rs.getString("order_code")),
                rs.getObject("class_assignment_id", UUID.class),
                rs.getObject("compensation_attempt_id", UUID.class),
                rs.getObject("parent_grant_id", UUID.class),
                rs.getInt("attempts"),
                Math.max(0, rs.getInt("remaining")),
                rs.getObject("granted_at", OffsetDateTime.class).toInstant(),
                rs.getBoolean("revoked"),
                rs.getBoolean("valid_order")), ownerId);

        Set<UUID> appliedSourceGrants = new HashSet<>();
        IncidentWindow incidentWindow = null;
        if (incidentId != null) {
            var adjustedRows = db.query("""
                    SELECT source_grant_id, lost_at, restored_at
                    FROM commerce.outage_window_adjustment
                    WHERE incident_id = ?
                    """, (rs, n) -> new Object[] {
                    rs.getObject("source_grant_id", UUID.class),
                    rs.getObject("lost_at", OffsetDateTime.class).toInstant(),
                    rs.getObject("restored_at", OffsetDateTime.class).toInstant()
            }, incidentId);
            for (var adj : adjustedRows) {
                appliedSourceGrants.add((UUID) adj[0]);
                if (incidentWindow == null) {
                    incidentWindow = new IncidentWindow((Instant) adj[1], (Instant) adj[2]);
                }
            }
        }

        if (rows.isEmpty()) {
            return new Snapshot(List.of(), incidentWindow);
        }

        Set<UUID> suggestedGrants = resolveSuggestedGrants(rows, sourceCategory, sourceId);
        Map<UUID, ExamSummary> examSummaries = resolveExamSummaries(rows);

        Instant now = clock.instant();
        Map<UUID, Map<UUID, Window>> windowsByEntitlement = new HashMap<>();
        Map<UUID, Map<UUID, UUID>> originByEntitlement = new HashMap<>();
        Map<AssignmentKey, Window> policyCache = new HashMap<>();

        List<GrantOption> options = new ArrayList<>(rows.size());
        for (RawGrant row : rows) {
            Map<UUID, Window> entWindows = windowsByEntitlement.computeIfAbsent(row.entitlementId(), k -> new HashMap<>());
            Map<UUID, UUID> entOrigins = originByEntitlement.computeIfAbsent(row.entitlementId(), k -> new HashMap<>());

            UUID originId = row.kind() == SourceKind.COMPENSATION
                    ? entOrigins.getOrDefault(row.parentGrantId(), row.grantId())
                    : row.grantId();
            entOrigins.put(row.grantId(), originId);

            Window missing = new Window.Unverified();
            Window window = row.revoked() ? missing : switch (row.kind()) {
                case PURCHASE -> row.validOrder() ? new Window.Unbounded() : missing;
                case CLASS -> {
                    var key = new AssignmentKey(row.classAssignmentId(), row.sourceRef(), row.examId());
                    Window policy = policyCache.computeIfAbsent(key,
                            k -> policies.resolve(k.assignmentId(), k.classId(), k.examId()));
                    yield history.effective(row.grantId(), policy, now);
                }
                case COMPENSATION -> entWindows.getOrDefault(row.parentGrantId(), missing);
            };
            entWindows.put(row.grantId(), window);

            if (incidentWindow == null && incidentId != null
                    && window instanceof Window.Until until && until.evidence() != null) {
                var restoration = outages.flatMap(s -> s.find(incidentId, until.evidence().scope())).orElse(null);
                if (restoration != null && restoration.lostAt() != null) {
                    incidentWindow = new IncidentWindow(restoration.lostAt(), restoration.restoredAt());
                }
            }

            DeadlineKind deadlineKind;
            Instant currentDeadline;
            if (window instanceof Window.Until until) {
                deadlineKind = DeadlineKind.LIMITED;
                currentDeadline = until.exclusive();
            } else if (window instanceof Window.Unbounded) {
                deadlineKind = DeadlineKind.UNBOUNDED;
                currentDeadline = null;
            } else {
                deadlineKind = DeadlineKind.UNVERIFIED;
                currentDeadline = null;
            }

            ExamSummary exam = examSummaries.get(row.examId());
            options.add(new GrantOption(
                    row.grantId(),
                    exam == null ? null : exam.code(),
                    exam == null ? null : exam.name(),
                    row.kind(),
                    row.orderCode(),
                    deadlineKind,
                    currentDeadline,
                    row.attemptsTotal(),
                    row.attemptsRemaining(),
                    row.revoked(),
                    suggestedGrants.contains(row.grantId()),
                    appliedSourceGrants.contains(originId),
                    row.grantedAt()));
        }

        options.sort(Comparator
                .comparing(GrantOption::suggested).reversed()
                .thenComparing(GrantOption::revoked)
                .thenComparing((GrantOption o) -> o.deadlineKind() == DeadlineKind.LIMITED, Comparator.reverseOrder())
                .thenComparing(GrantOption::grantedAt, Comparator.reverseOrder())
                .thenComparing(GrantOption::grantId));

        return new Snapshot(List.copyOf(options), incidentWindow);
    }

    private IncidentWindow findAdjustedWindow(UUID incidentId) {
        if (incidentId == null) {
            return null;
        }
        return db.query("""
                SELECT lost_at, restored_at
                FROM commerce.outage_window_adjustment
                WHERE incident_id = ?
                LIMIT 1
                """, (rs, n) -> new IncidentWindow(
                rs.getObject("lost_at", OffsetDateTime.class).toInstant(),
                rs.getObject("restored_at", OffsetDateTime.class).toInstant()), incidentId)
                .stream()
                .findFirst()
                .orElse(null);
    }

    private Set<UUID> resolveSuggestedGrants(List<RawGrant> rows, String sourceCategory, UUID sourceId) {
        if (sourceId == null || sourceCategory == null) {
            return Set.of();
        }
        Set<UUID> matched = new HashSet<>();
        if ("ORDER".equals(sourceCategory)) {
            for (RawGrant row : rows) {
                if (sourceId.equals(row.orderId())) {
                    matched.add(row.grantId());
                }
            }
        } else if ("ATTEMPT".equals(sourceCategory) || "RESULT".equals(sourceCategory)) {
            List<UUID> usedGrants = db.queryForList(
                    "SELECT grant_id FROM commerce.entitlement_usage WHERE attempt_id = ?",
                    UUID.class,
                    sourceId);
            matched.addAll(usedGrants);
            for (RawGrant row : rows) {
                if (sourceId.equals(row.compensationAttemptId())) {
                    matched.add(row.grantId());
                }
            }
        }
        return matched;
    }

    private Map<UUID, ExamSummary> resolveExamSummaries(List<RawGrant> rows) {
        Set<UUID> distinctExamIds = new LinkedHashSet<>();
        for (RawGrant row : rows) {
            if (row.examId() != null) {
                distinctExamIds.add(row.examId());
            }
        }
        if (distinctExamIds.isEmpty()) {
            return Map.of();
        }

        Map<UUID, ExamSummary> resolved = new HashMap<>(distinctExamIds.size() * 2);
        List<ProductRef> products = examAccessReadRepository.findProductsByExamIds(distinctExamIds);
        for (ProductRef product : products) {
            if (product.examId() != null && !resolved.containsKey(product.examId())) {
                resolved.put(
                        product.examId(),
                        new ExamSummary(nonBlankOrNull(product.code()), extractCardName(product.card())));
            }
        }

        for (UUID examId : distinctExamIds) {
            ExamSummary existing = resolved.get(examId);
            if (existing != null && existing.code() != null && existing.name() != null) {
                continue;
            }
            publishedExamPort.findServing(examId)
                    .map(PublishedExamPort.ServingExam::version)
                    .ifPresent(version -> resolved.put(
                            examId,
                            new ExamSummary(
                                    existing != null && existing.code() != null
                                            ? existing.code()
                                            : nonBlankOrNull(version.code()),
                                    existing != null && existing.name() != null
                                            ? existing.name()
                                            : nonBlankOrNull(version.name()))));
        }
        return resolved;
    }

    private String extractCardName(String cardJson) {
        if (cardJson == null || cardJson.isBlank()) {
            return null;
        }
        try {
            JsonNode tree = objectMapper.readTree(cardJson);
            JsonNode nameNode = tree.path("name");
            if (nameNode.isTextual()) {
                return nonBlankOrNull(nameNode.asText());
            }
            return null;
        } catch (JsonProcessingException ex) {
            log.debug("Could not extract name from storefront_product.card JSON", ex);
            return null;
        }
    }

    private static String nonBlankOrNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
