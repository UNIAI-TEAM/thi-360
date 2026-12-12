package vn.unicom.thi360.attempt;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import vn.unicom.thi360.attempt.domain.NavigationMode;
import vn.unicom.thi360.commerce.entitlement.application.EntitlementGrantService;
import vn.unicom.thi360.commerce.entitlement.application.GrantLine;
import vn.unicom.thi360.commerce.entitlement.application.GrantOrderCommand;
import vn.unicom.thi360.commerce.entitlement.application.GrantOrderResult;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;
import vn.unicom.thi360.shared.security.Access;
import vn.unicom.thi360.shared.security.AdminOriginFilter;
import vn.unicom.thi360.shared.security.CurrentUser;
import vn.unicom.thi360.shared.security.CurrentUserAuthenticationToken;
import vn.unicom.thi360.shared.security.PermissionSet;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.shared.security.TestSecurity.SimulatedPrincipal;
import vn.unicom.thi360.shared.storage.ObjectStorage;
import vn.unicom.thi360.shared.testapi.MutableClock;
import vn.unicom.thi360.support.PublishedExamSetSupport;

/** Shared test fixtures for AT-1 Slice 1 and Slice 2 integration tests. */
public final class AttemptTestFixtures {

    public static final Instant DEFAULT_CLOCK_START = Instant.parse("2026-11-20T10:00:00Z");

    private static volatile JdbcTemplate activeJdbc;

    private AttemptTestFixtures() {
    }

    public static void bindJdbc(JdbcTemplate jdbc) {
        if (jdbc != null) {
            activeJdbc = jdbc;
        }
    }

    /** Deterministic {@link MutableClock} starting at {@link #DEFAULT_CLOCK_START}. */
    @TestConfiguration(proxyBeanMethods = false)
    public static class MutableClockConfig {
        @Bean
        @Primary
        public MutableClock mutableClock() {
            return new MutableClock(Clock.fixed(DEFAULT_CLOCK_START, ZoneOffset.UTC));
        }

        @Bean
        public InitializingBean attemptTestFixturesJdbcBinder(JdbcTemplate jdbc) {
            return () -> AttemptTestFixtures.bindJdbc(jdbc);
        }
    }

    public static UUID createStudentAccount(JdbcTemplate jdbc, String label) {
        bindJdbc(jdbc);
        return insertAccount(jdbc, label, "Attempt Student");
    }

    public static UUID createManageAccount(JdbcTemplate jdbc, String label) {
        bindJdbc(jdbc);
        return insertAccount(jdbc, label, "Attempt Manage");
    }

    private static UUID insertAccount(JdbcTemplate jdbc, String label, String fullName) {
        UUID userId = UUID.randomUUID();
        Long seq = jdbc.queryForObject("SELECT nextval('identity.user_code_seq')", Long.class);
        String username = label + "." + userId.toString().substring(0, 8);
        String email = userId + "@attempt-test.local";
        java.sql.Timestamp now = java.sql.Timestamp.from(Instant.now());
        jdbc.update(
                """
                INSERT INTO identity.user_account
                    (id, code, username, username_normalized, full_name, email, email_normalized,
                     source, status, must_change_password, created_at, created_by, updated_at, updated_by, version)
                VALUES (?, ?, ?, ?, ?, ?, ?, 1, 2, false, ?, ?, ?, ?, 0)
                """,
                userId,
                String.format("U%06d", seq),
                username,
                username.toLowerCase(),
                fullName,
                email,
                email.toLowerCase(),
                now,
                userId,
                now,
                userId);
        return userId;
    }

    public static GrantOrderResult.Line grantExam(
            EntitlementGrantService grantService,
            UUID userId,
            UUID examId,
            int attempts,
            List<String> optionCodes,
            int examVersionNo) {
        UUID orderId = UUID.randomUUID();
        String orderCode = "ORD-" + orderId.toString().replace("-", "").substring(0, 12).toUpperCase();
        JdbcTemplate jdbc = activeJdbc;
        if (jdbc == null) {
            throw new IllegalStateException("AttemptTestFixtures.bindJdbc(JdbcTemplate) must be called before grantExam");
        }
        CommerceTestFixtures.insertMinimalStubOrder(jdbc, orderId, userId, examId, orderCode);
        UUID orderLineId = CommerceTestFixtures.lineIdsOf(jdbc, orderId).getFirst();
        GrantLine line = new GrantLine(
                orderLineId,
                examId,
                examVersionNo,
                attempts,
                optionCodes == null ? List.of() : optionCodes,
                Map.of());
        return grantService.grantForOrder(new GrantOrderCommand(orderId, orderCode, userId, List.of(line)))
                .lines()
                .getFirst();
    }

    public static PublishedExamSetSupport.Built ensureDsBuilt(ApplicationContext context) {
        if (context != null) {
            bindJdbc(context.getBean(JdbcTemplate.class));
        }
        return PublishedExamSetSupport.ensureBuilt(context);
    }

    public static UUID dsExamId(JdbcTemplate jdbc, String examCode) {
        bindJdbc(jdbc);
        return jdbc.queryForObject("SELECT id FROM exam.exam WHERE code = ?", UUID.class, examCode);
    }

    /** Restores {@code exam.exam_version.config.navigationMode} values pinned by {@link #pinExamNavigationMode}. */
    public static final class NavigationModePin implements AutoCloseable {
        private final JdbcTemplate jdbc;
        private List<Map<String, Object>> originals;

        private NavigationModePin(JdbcTemplate jdbc, List<Map<String, Object>> originals) {
            this.jdbc = jdbc;
            this.originals = originals;
        }

        public void restore() {
            if (originals.isEmpty()) {
                return;
            }
            for (Map<String, Object> row : originals) {
                Object mode = row.get("mode");
                if (mode == null) {
                    jdbc.update(
                            "UPDATE exam.exam_version SET config = config - 'navigationMode' WHERE id = ?",
                            row.get("id"));
                } else {
                    jdbc.update(
                            "UPDATE exam.exam_version SET config = jsonb_set(config, '{navigationMode}', to_jsonb(?::text)) "
                                    + "WHERE id = ?",
                            mode,
                            row.get("id"));
                }
            }
            originals = List.of();
        }

        @Override
        public void close() {
            restore();
        }
    }

    /**
     * Temporarily pins {@code exam.exam_version.config.navigationMode} for all versions of {@code examCode}
     * (e.g. to keep sequential-flow tests targeting {@code SEQUENTIAL} after UNI-3246 changed defaults to
     * {@code FREE}). Always close/restore the returned pin so shared DS exams are left untouched.
     */
    public static NavigationModePin pinExamNavigationMode(
            JdbcTemplate jdbc, String examCode, NavigationMode mode) {
        bindJdbc(jdbc);
        List<Map<String, Object>> originals = jdbc.queryForList(
                "SELECT v.id, v.config ->> 'navigationMode' AS mode FROM exam.exam_version v "
                        + "JOIN exam.exam e ON e.id = v.exam_id WHERE e.code = ?",
                examCode);
        for (Map<String, Object> row : originals) {
            jdbc.update(
                    "UPDATE exam.exam_version SET config = jsonb_set(config, '{navigationMode}', to_jsonb(?::text)) "
                            + "WHERE id = ?",
                    mode.name(),
                    row.get("id"));
        }
        return new NavigationModePin(jdbc, originals);
    }

    public static RequestPostProcessor asExamUser(UUID userId, String username) {
        return withPrincipal(userId, username, Access.EXAM, "STUDENT");
    }

    public static RequestPostProcessor asManageUser(UUID userId, String username) {
        return withPrincipal(userId, username, Access.MANAGE, "OPERATIONS");
    }

    private static RequestPostProcessor withPrincipal(
            UUID userId, String username, Access access, String roleCode) {
        CurrentUser currentUser = new CurrentUser(
                userId, username, Realm.APP, access, PermissionSet.empty());
        CurrentUserAuthenticationToken auth = new CurrentUserAuthenticationToken(currentUser, "test-sid");
        RequestPostProcessor authProcessor = authentication(auth);
        SimulatedPrincipal principal = new SimulatedPrincipal(userId, username, roleCode, false, List.of());
        return request -> {
            request.setAttribute(AdminOriginFilter.SIMULATED_PRINCIPAL_ATTR, principal);
            return authProcessor.postProcessRequest(request);
        };
    }

    /** Removes all attempt, entitlement, order, and account rows owned by {@code userId}, children first. */
    public static void cleanupUser(JdbcTemplate jdbc, UUID userId) {
        if (userId == null) {
            return;
        }
        jdbc.update("DELETE FROM attempt.attempt_event WHERE attempt_id IN (SELECT id FROM attempt.attempt WHERE user_id = ?)", userId);
        jdbc.update("DELETE FROM attempt.attempt_item WHERE attempt_id IN (SELECT id FROM attempt.attempt WHERE user_id = ?)", userId);
        jdbc.update("DELETE FROM attempt.attempt_part WHERE attempt_id IN (SELECT id FROM attempt.attempt WHERE user_id = ?)", userId);
        jdbc.update("DELETE FROM attempt.attempt WHERE user_id = ?", userId);
        CommerceTestFixtures.deleteStubOrdersForUser(jdbc, userId);
        jdbc.update("DELETE FROM shared.idempotency_key WHERE scope LIKE ?", userId + ":%");
        jdbc.update("DELETE FROM identity.platform_admin WHERE id = ?", userId);
        jdbc.update("DELETE FROM identity.user_account WHERE id = ?", userId);
    }

    /** Keep the whole question family when immutable history refers to a root or a child. */
    public static void cleanupSyntheticQuestions(JdbcTemplate jdbc, List<UUID> rootQuestionIds) {
        if (rootQuestionIds == null || rootQuestionIds.isEmpty()) {
            return;
        }
        for (UUID rootId : rootQuestionIds) {
            if (rootId == null) {
                continue;
            }
            boolean hasHistory = Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT EXISTS (SELECT 1 FROM questionbank.question_content_revision r
                        JOIN questionbank.question q ON q.id = r.question_id
                        WHERE q.id = ? OR q.parent_id = ?)
                    """, Boolean.class, rootId, rootId));
            if (hasHistory) {
                jdbc.update("""
                        UPDATE questionbank.question SET deleted_at = now()
                        WHERE (id = ? OR parent_id = ?) AND deleted_at IS NULL
                        """, rootId, rootId);
                jdbc.update("""
                        DELETE FROM questionbank.question_source_code_claim WHERE question_id IN
                            (SELECT id FROM questionbank.question WHERE id = ? OR parent_id = ?)
                        """, rootId, rootId);
                continue;
            }
            List<UUID> allIds = jdbc.queryForList(
                    "SELECT id FROM questionbank.question WHERE id = ? OR parent_id = ?",
                    UUID.class,
                    rootId,
                    rootId);
            for (UUID qId : allIds) {
                jdbc.update("DELETE FROM questionbank.question_asset_ref WHERE question_id = ?", qId);
                jdbc.update("DELETE FROM questionbank.question_knowledge WHERE question_id = ?", qId);
                jdbc.update("DELETE FROM questionbank.question_tag WHERE question_id = ?", qId);
                jdbc.update("DELETE FROM questionbank.question_usage_ledger WHERE question_id = ?", qId);
                jdbc.update("DELETE FROM questionbank.question_source_code_claim WHERE question_id = ?", qId);
                jdbc.update("DELETE FROM questionbank.question_version WHERE question_id = ?", qId);
            }
            jdbc.update("DELETE FROM questionbank.question WHERE parent_id = ?", rootId);
            jdbc.update("DELETE FROM questionbank.question WHERE id = ?", rootId);
        }
    }

    public static void cleanupSyntheticAsset(JdbcTemplate jdbc, ObjectStorage storage, UUID assetId) {
        jdbc.queryForList("""
                DELETE FROM questionbank.question_asset a WHERE a.id = ?
                  AND NOT EXISTS (SELECT 1 FROM questionbank.question_asset_ref WHERE asset_id = a.id)
                  AND NOT EXISTS (SELECT 1 FROM questionbank.question_content_revision_asset WHERE asset_id = a.id)
                RETURNING object_key
                """, String.class, assetId).forEach(storage::delete);
    }
}
