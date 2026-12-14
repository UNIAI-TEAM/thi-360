package vn.unicom.thi360.attempt.supportref;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.commerce.spi.IssuedAttemptAccess;
import vn.unicom.thi360.shared.web.LocaleConfig;
import vn.unicom.thi360.support.intake.spi.SupportReferenceSource;

@Configuration(proxyBeanMethods = false)
class ExamSupportReferences {
    private static final ZoneId VIETNAM_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter VI_DATE_TIME =
            DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm", LocaleConfig.DEFAULT_LOCALE).withZone(VIETNAM_ZONE);
    private static final DateTimeFormatter EN_DATE_TIME =
            DateTimeFormatter.ofPattern("MMM d, yyyy HH:mm", Locale.ENGLISH).withZone(VIETNAM_ZONE);

    private static final String ATTEMPT = """
            SELECT a.id,a.id,a.grant_id,a.entitlement_id,a.exam_id,a.exam_name,a.started_at FROM attempt.attempt a
            WHERE a.user_id=? AND a.started_at IS NOT NULL
            """;
    private static final String RESULT = """
            SELECT r.id,a.id,a.grant_id,a.entitlement_id,a.exam_id,a.exam_name,COALESCE(a.finished_at,a.started_at) FROM attempt.attempt a
            JOIN attempt.official_grade_revision r ON r.attempt_id=a.id AND r.grant_id=a.grant_id
            WHERE a.user_id=? AND a.started_at IS NOT NULL
            """;

    @Bean SupportReferenceSource examAttemptReferenceSource(JdbcTemplate db, IssuedAttemptAccess access) {
        return new ReferenceSource(SupportReferenceSource.Kind.ATTEMPT, db, access,
                ATTEMPT + "AND a.id=?", ATTEMPT + "ORDER BY a.started_at DESC,a.id");
    }

    @Bean SupportReferenceSource examResultReferenceSource(JdbcTemplate db, IssuedAttemptAccess access) {
        return new ReferenceSource(SupportReferenceSource.Kind.RESULT, db, access,
                RESULT + "AND r.id=?", RESULT + """
                AND NOT EXISTS (SELECT 1 FROM attempt.official_grade_revision later
                    WHERE later.attempt_id=r.attempt_id AND later.revision_no>r.revision_no)
                ORDER BY r.effective_at DESC,r.id
                """);
    }

    static Optional<String> formatLabel(String examName, Instant occurredAt, Locale locale) {
        if (examName == null || examName.isBlank()) {
            return Optional.empty();
        }
        String trimmed = examName.strip();
        if (occurredAt == null) {
            return Optional.of(trimmed);
        }
        DateTimeFormatter fmt = LocaleConfig.ENGLISH_LOCALE.getLanguage().equalsIgnoreCase(locale.getLanguage())
                ? EN_DATE_TIME
                : VI_DATE_TIME;
        return Optional.of(trimmed + " · " + fmt.format(occurredAt));
    }

    private record Reference(
            UUID id, UUID attempt, UUID grant, UUID entitlement, UUID exam, String examName, Instant occurredAt) {}

    private record ReferenceSource(Kind kind, JdbcTemplate db, IssuedAttemptAccess access, String lookup, String suggest)
            implements SupportReferenceSource {

        @Override public boolean visibleTo(UUID owner, UUID id) {
            return !visible(owner, lookup, owner, id).isEmpty();
        }

        @Override public Optional<String> deskKey(UUID owner, UUID id) {
            return authorized(owner, lookup, owner, id).stream().findFirst().map(row -> row.attempt().toString());
        }

        @Override public Optional<String> deskLabel(UUID owner, UUID id) {
            Locale locale = LocaleConfig.currentLocale();
            return authorized(owner, lookup, owner, id).stream()
                    .findFirst()
                    .flatMap(ref -> formatLabel(ref.examName(), ref.occurredAt(), locale));
        }

        @Override public List<UUID> suggestions(UUID owner, int limit) {
            if (limit < 1) return List.of();
            return visible(owner, suggest + " LIMIT 50", owner).stream().limit(limit).toList();
        }

        private List<UUID> visible(UUID owner, String sql, Object... args) {
            return authorized(owner, sql, args).stream().map(Reference::id).toList();
        }

        private List<Reference> authorized(UUID owner, String sql, Object... args) {
            var candidates = db.query(sql, (rs, n) -> {
                Timestamp ts = rs.getTimestamp(7);
                return new Reference(rs.getObject(1, UUID.class),
                        rs.getObject(2, UUID.class), rs.getObject(3, UUID.class), rs.getObject(4, UUID.class),
                        rs.getObject(5, UUID.class), rs.getString(6), ts == null ? null : ts.toInstant());
            }, args);
            var usages = access.visibleUsage(owner, candidates.stream().map(Reference::attempt).toList());
            return candidates.stream().filter(r -> {
                var u = usages.get(r.attempt());
                return u != null && r.grant().equals(u.grant()) && r.exam().equals(u.exam())
                        && r.entitlement().equals(u.entitlement());
            }).toList();
        }
    }
}
