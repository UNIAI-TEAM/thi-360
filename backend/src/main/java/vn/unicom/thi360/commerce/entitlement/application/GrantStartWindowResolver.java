package vn.unicom.thi360.commerce.entitlement.application;

import java.sql.Array;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.commerce.classassignment.application.AssignmentStartWindowSource;
import vn.unicom.thi360.commerce.classassignment.application.AssignmentStartWindowSource.Window;
import vn.unicom.thi360.commerce.entitlement.extension.OutageWindowHistory;
import vn.unicom.thi360.commerce.spi.GrantSource;

@Component
public class GrantStartWindowResolver {
    public record Candidate(UUID id, GrantSource source, List<String> options, String orderCode,
                            Instant grantedAt, int eligibleAttempts, Window window) {}
    public record Selection(UUID examId, List<Candidate> history) {
        public Candidate first() {
            return history.stream().filter(c -> c.eligibleAttempts() > 0).findFirst().orElse(null);
        }
        public int attemptsLeft() {
            return history.stream().mapToInt(Candidate::eligibleAttempts).sum();
        }
        public List<String> cardOptions() {
            Candidate next = first();
            if (next != null) return next.options();
            return history.reversed().stream().filter(c -> c.source() == GrantSource.PURCHASE)
                    .findFirst().map(Candidate::options).orElse(List.of());
        }
    }

    private final JdbcTemplate jdbc;
    private final AssignmentStartWindowSource assignments;
    private final OutageWindowHistory adjustments;
    private final Clock clock;

    public GrantStartWindowResolver(JdbcTemplate jdbc, AssignmentStartWindowSource assignments, Clock clock,
                                   OutageWindowHistory adjustments) {
        this.jdbc = jdbc;
        this.assignments = assignments;
        this.clock = clock;
        this.adjustments = adjustments;
    }

    public Map<UUID, Selection> selections(UUID owner, Collection<UUID> ids) {
        if (ids.isEmpty()) return Map.of();
        var selections = new HashMap<UUID, Selection>();
        var windows = new HashMap<UUID, Map<UUID, Window>>();
        var assignmentWindows = new HashMap<Assignment, Window>();
        Instant now = clock.instant();
        jdbc.query("""
                SELECT e.id AS entitlement, e.exam_id, e.source_ref, g.id, g.kind, g.option_codes, g.order_code,
                       g.granted_at, g.revoked_at, g.class_assignment_id, original.grant_id AS parent_grant,
                       g.attempts - g.attempts_used - g.attempts_reserved - g.attempts_revoked AS remaining,
                       o.id IS NOT NULL AS valid_order
                FROM commerce.entitlement e
                LEFT JOIN commerce.entitlement_grant g ON g.entitlement_id = e.id
                LEFT JOIN commerce.entitlement_usage original ON original.attempt_id = g.compensation_attempt_id
                   AND original.state IN ('USED', 'RESERVED')
                LEFT JOIN commerce.purchase_order o ON o.id = g.order_id AND o.user_id = e.user_id
                   AND o.state IN ('PAID', 'FULFILLED')
                   AND (EXISTS (SELECT 1 FROM commerce.purchase_order_line l
                                WHERE l.order_id = o.id
                                  AND (g.order_line_id IS NULL OR l.id = g.order_line_id)
                                  AND l.exam_id = e.exam_id)
                        OR EXISTS (SELECT 1 FROM commerce.purchase_order_item i
                                   WHERE i.order_id = o.id
                                     AND (g.order_line_id IS NULL OR i.order_line_id IS NULL OR i.order_line_id = g.order_line_id)
                                     AND i.exam_id = e.exam_id))
                WHERE e.user_id = ? AND e.id = ANY (?)
                ORDER BY e.id, g.seq, g.id
                """, ps -> {
                    ps.setObject(1, owner);
                    ps.setArray(2, ps.getConnection().createArrayOf("uuid", ids.toArray()));
                }, rs -> {
                    UUID entitlement = rs.getObject("entitlement", UUID.class);
                    UUID exam = rs.getObject("exam_id", UUID.class);
                    var selection = selections.computeIfAbsent(entitlement, unused -> new Selection(exam, new ArrayList<>()));
                    UUID id = rs.getObject("id", UUID.class);
                    if (id == null) return;
                    var kind = GrantSource.valueOf(rs.getString("kind"));
                    Map<UUID, Window> sourceWindows = windows.computeIfAbsent(entitlement, unused -> new HashMap<>());
                    Window missing = new Window.Unverified();
                    Window window = rs.getObject("revoked_at") != null ? missing : switch (kind) {
                        case PURCHASE -> rs.getBoolean("valid_order") ? new Window.Unbounded() : missing;
                        case CLASS -> {
                            var key = new Assignment(rs.getObject("class_assignment_id", UUID.class),
                                    rs.getObject("source_ref", UUID.class), exam);
                            var policy = assignmentWindows.computeIfAbsent(key, a -> assignments.resolve(a.id(), a.classId(), a.examId()));
                            yield adjustments.effective(id, policy, now);
                        }
                        case COMPENSATION -> sourceWindows.getOrDefault(rs.getObject("parent_grant", UUID.class), missing);
                    };
                    sourceWindows.put(id, window);
                    Array array = rs.getArray("option_codes");
                    try {
                        selection.history().add(new Candidate(id, kind, optionCodes((String[]) array.getArray()),
                                rs.getString("order_code"), rs.getObject("granted_at", OffsetDateTime.class).toInstant(),
                                window.permits(now) ? rs.getInt("remaining") : 0, window));
                    } finally {
                        array.free();
                    }
                });
        return selections;
    }

    /** Bỏ phần tử null trong option_codes cũ thay vì làm hỏng cả danh sách bài thi. */
    private static List<String> optionCodes(String[] codes) {
        return codes == null ? List.of() : Arrays.stream(codes).filter(Objects::nonNull).toList();
    }

    private record Assignment(UUID id, UUID classId, UUID examId) {}
}
