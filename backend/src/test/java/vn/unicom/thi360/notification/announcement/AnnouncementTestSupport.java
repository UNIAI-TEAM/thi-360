package vn.unicom.thi360.notification.announcement;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;
import vn.unicom.thi360.shared.testapi.MutableClock;

public final class AnnouncementTestSupport {

    public static final Instant DEFAULT_NOW = Instant.parse("2026-12-14T08:00:00Z");

    private AnnouncementTestSupport() {
    }

    @TestConfiguration
    public static class MutableClockConfig {

        @Bean
        @Primary
        public MutableClock testMutableClock() {
            MutableClock clock = new MutableClock();
            clock.setAt(DEFAULT_NOW);
            return clock;
        }
    }

    public static UUID insertBundleOnSale(
            JdbcTemplate jdbc,
            UUID examKindItemId,
            String code,
            String name,
            String saleState,
            List<UUID> examIds) {
        UUID bundleId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO commerce.bundle
                    (id, code, code_normalized, name, exam_kind_item_id, status, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, 'PUBLISHED', now(), now())
                """, bundleId, code, code.toLowerCase(), name, examKindItemId);
        for (int i = 0; i < examIds.size(); i++) {
            jdbc.update("""
                    INSERT INTO commerce.bundle_item (id, bundle_id, exam_id, position)
                    VALUES (?, ?, ?, ?)
                    """, UUID.randomUUID(), bundleId, examIds.get(i), i + 1);
        }
        jdbc.update("""
                INSERT INTO commerce.storefront_product
                    (id, exam_id, bundle_id, product_type, code, code_normalized, version_no, sale_state,
                     name, search_text, exam_item_id, kind_code, scope, build_mode, list_price_vnd,
                     attempts_granted, card, detail, projection_hash, published_at, updated_at)
                VALUES (?, NULL, ?, 'BUNDLE', ?, ?, 1, ?, ?, ?, ?, 'HSA', 'BUNDLE', 'STANDARD',
                        200000, 1, '{}'::jsonb, '{}'::jsonb, ?, now(), now())
                """,
                UUID.randomUUID(),
                bundleId,
                code,
                code.toLowerCase(),
                saleState,
                name,
                (name + " " + code).toLowerCase(),
                examKindItemId,
                "hash-" + CommerceTestFixtures.shortToken());
        return bundleId;
    }

    public static void insertLineReturn(
            JdbcTemplate jdbc,
            PlatformTransactionManager txManager,
            UUID orderId,
            UUID lineId,
            String state,
            int... ordinals) {
        UUID returnId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        new TransactionTemplate(txManager).executeWithoutResult(tx -> {
            jdbc.update("""
                    INSERT INTO commerce.order_line_return
                        (id, order_id, line_id, units, amount_vnd, state, reason, created_by, idempotency_key)
                    VALUES (?, ?, ?, ?, 10000, ?, 'Test return', ?, ?)
                    """, returnId, orderId, lineId, ordinals.length, state, actorId, "ret-" + returnId);
            for (int ordinal : ordinals) {
                jdbc.update("""
                        INSERT INTO commerce.order_line_return_unit (return_id, line_id, ordinal)
                        VALUES (?, ?, ?)
                        """, returnId, lineId, ordinal);
            }
        });
    }

    public static void assignManageRole(JdbcTemplate jdbc, UUID userId) {
        UUID roleId = jdbc.queryForObject(
                "SELECT id FROM identity.role WHERE access = 1 AND status = 1 ORDER BY code_normalized LIMIT 1",
                UUID.class);
        jdbc.update("""
                INSERT INTO identity.user_role (user_id, role_id, assigned_at)
                VALUES (?, ?, now())
                ON CONFLICT DO NOTHING
                """, userId, roleId);
    }

    public static UUID insertUser(
            JdbcTemplate jdbc,
            String fullName,
            String email,
            int statusCode,
            boolean deleted) {
        UUID id = UUID.randomUUID();
        Long seq = jdbc.queryForObject("SELECT nextval('identity.user_code_seq')", Long.class);
        String username = "ann." + id.toString().substring(0, 8);
        Timestamp now = Timestamp.from(Instant.now());
        jdbc.update("""
                INSERT INTO identity.user_account
                    (id, code, username, username_normalized, full_name, email, email_normalized,
                     email_verified_at, preferred_locale, source, status, must_change_password,
                     deleted_at, created_at, created_by, updated_at, updated_by, version)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'vi', 1, ?, false, ?, ?, ?, ?, ?, 0)
                """,
                id,
                String.format("U%06d", seq),
                username,
                username.toLowerCase(),
                fullName,
                email,
                email == null ? null : email.toLowerCase(),
                now,
                statusCode,
                deleted ? now : null,
                now,
                id,
                now,
                id);
        return id;
    }

    public static void cleanupAnnouncements(JdbcTemplate jdbc, List<UUID> announcementIds) {
        if (announcementIds == null || announcementIds.isEmpty()) {
            return;
        }
        for (UUID id : new ArrayList<>(announcementIds)) {
            jdbc.update("DELETE FROM notification.push_job WHERE announcement_id = ?", id);
            jdbc.update("DELETE FROM notification.announcement_recipient WHERE announcement_id = ?", id);
            jdbc.update("DELETE FROM notification.announcement_selected_user WHERE announcement_id = ?", id);
            jdbc.update("DELETE FROM notification.announcement WHERE id = ?", id);
        }
    }

    public static void cleanupBundles(JdbcTemplate jdbc, List<UUID> bundleIds) {
        if (bundleIds == null || bundleIds.isEmpty()) {
            return;
        }
        for (UUID bundleId : new ArrayList<>(bundleIds)) {
            jdbc.update("DELETE FROM commerce.storefront_product WHERE bundle_id = ?", bundleId);
            jdbc.update("DELETE FROM commerce.bundle_item WHERE bundle_id = ?", bundleId);
            jdbc.update("DELETE FROM commerce.bundle WHERE id = ?", bundleId);
        }
    }

    public static void cleanupUsers(JdbcTemplate jdbc, List<UUID> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return;
        }
        for (UUID userId : new ArrayList<>(userIds)) {
            jdbc.update("DELETE FROM identity.user_role WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM identity.user_account WHERE id = ?", userId);
        }
    }
}
