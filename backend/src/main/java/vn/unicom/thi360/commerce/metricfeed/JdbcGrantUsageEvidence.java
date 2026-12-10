package vn.unicom.thi360.commerce.metricfeed;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.commerce.metricfeed.spi.GrantUsageEvidence;

@Repository
class JdbcGrantUsageEvidence implements GrantUsageEvidence {
    private final JdbcClient db;
    private final Clock clock;

    JdbcGrantUsageEvidence(JdbcClient db, Clock clock) {
        this.db = db;
        this.clock = clock;
    }

    @Override
    public Optional<Grant> grant(UUID id) {
        return db.sql("""
                SELECT id, entitlement_id, exam_id, exam_version_no, kind, granted_at, attempts,
                       CASE kind WHEN 'PURCHASE' THEN order_id WHEN 'CLASS' THEN class_assignment_id
                            WHEN 'COMPENSATION' THEN compensation_attempt_id END AS origin_id
                FROM commerce.entitlement_grant WHERE id=:id
                """).param("id", id).query((row, n) -> new Grant(row.getObject("id", UUID.class),
                        row.getObject("entitlement_id", UUID.class), row.getObject("exam_id", UUID.class),
                        row.getInt("exam_version_no"), Origin.valueOf(row.getString("kind")),
                        row.getObject("origin_id", UUID.class), row.getTimestamp("granted_at").toInstant(),
                        row.getInt("attempts"))).optional();
    }

    @Override
    public Optional<Used> usedByAttempt(UUID id) {
        return db.sql("""
                SELECT id, grant_id, attempt_id, updated_at, version FROM commerce.entitlement_usage
                WHERE attempt_id=:id AND state='USED'
                """).param("id", id).query((row, n) -> new Used(row.getObject("id", UUID.class),
                        row.getObject("grant_id", UUID.class), row.getObject("attempt_id", UUID.class),
                        row.getTimestamp("updated_at").toInstant(), row.getLong("version"))).optional();
    }

    private record GrantCounts(long issuedGrants, long purchaseGrants, long classGrants,
                               long compensationGrants, long allowedAttempts) {}

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PeriodSummary summarizePeriod(PeriodFilter filter) {
        Objects.requireNonNull(filter, "filter");
        Instant asOf = clock.instant();
        Timestamp from = Timestamp.from(filter.from());
        Timestamp until = Timestamp.from(filter.until());
        Timestamp cut = Timestamp.from(asOf);

        String grantSql = """
                SELECT COUNT(*) AS issued_grants,
                       COUNT(*) FILTER (WHERE kind = 'PURCHASE') AS purchase_grants,
                       COUNT(*) FILTER (WHERE kind = 'CLASS') AS class_grants,
                       COUNT(*) FILTER (WHERE kind = 'COMPENSATION') AS compensation_grants,
                       COALESCE(SUM(attempts), 0) AS allowed_attempts
                FROM commerce.entitlement_grant
                WHERE granted_at >= :from
                  AND granted_at < :until
                  AND granted_at <= :asOf
                """ + (filter.examId() != null ? " AND exam_id = :examId" : "");
        var grantQuery = db.sql(grantSql)
                .param("from", from)
                .param("until", until)
                .param("asOf", cut);
        if (filter.examId() != null) {
            grantQuery = grantQuery.param("examId", filter.examId());
        }
        GrantCounts counts = grantQuery.query((row, n) -> new GrantCounts(
                row.getLong("issued_grants"),
                row.getLong("purchase_grants"),
                row.getLong("class_grants"),
                row.getLong("compensation_grants"),
                row.getLong("allowed_attempts"))).single();

        String usageSql = """
                SELECT COUNT(*) AS used_attempts
                FROM commerce.entitlement_usage u
                """ + (filter.examId() != null ? "JOIN commerce.entitlement_grant g ON g.id = u.grant_id\n" : "") + """
                WHERE u.state = 'USED'
                  AND u.updated_at >= :from
                  AND u.updated_at < :until
                  AND u.updated_at <= :asOf
                """ + (filter.examId() != null ? "AND g.exam_id = :examId" : "");
        var usageQuery = db.sql(usageSql)
                .param("from", from)
                .param("until", until)
                .param("asOf", cut);
        if (filter.examId() != null) {
            usageQuery = usageQuery.param("examId", filter.examId());
        }
        long usedAttempts = usageQuery.query(Long.class).single();

        return new PeriodSummary(
                counts.issuedGrants(),
                counts.purchaseGrants(),
                counts.classGrants(),
                counts.compensationGrants(),
                counts.allowedAttempts(),
                usedAttempts,
                asOf);
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Set<UUID> usedAttemptIds(Collection<UUID> attemptIds, Instant asOf) {
        Objects.requireNonNull(asOf, "asOf");
        if (attemptIds == null || attemptIds.isEmpty()) {
            return Set.of();
        }
        List<UUID> distinct = attemptIds.stream().filter(Objects::nonNull).distinct().toList();
        if (distinct.isEmpty()) {
            return Set.of();
        }
        Timestamp cut = Timestamp.from(asOf);
        Set<UUID> used = new HashSet<>();
        for (int i = 0; i < distinct.size(); i += 1000) {
            List<UUID> batch = distinct.subList(i, Math.min(i + 1000, distinct.size()));
            used.addAll(db.sql("""
                    SELECT attempt_id
                    FROM commerce.entitlement_usage
                    WHERE state = 'USED'
                      AND updated_at <= :asOf
                      AND attempt_id IN (:ids)
                    """)
                    .param("asOf", cut)
                    .param("ids", batch)
                    .query(UUID.class)
                    .list());
        }
        return Set.copyOf(used);
    }
}
