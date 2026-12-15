package vn.unicom.thi360.notification.announcement.dispatch;

import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.shared.ids.Ids;

final class AnnouncementDispatchTestSupport {

    private static final AtomicLong ORDER_CODE_SEQ = new AtomicLong(1);

    private AnnouncementDispatchTestSupport() {}

    static List<UUID> bulkInsertStudents(JdbcTemplate jdbc, int count, String prefix, Instant now) {
        List<UUID> userIds = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            userIds.add(Ids.newId());
        }
        String tag = UUID.randomUUID().toString().replace("-", "").substring(0, 6);
        Timestamp ts = Timestamp.from(now);
        List<Integer> indices = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            indices.add(i);
        }

        jdbc.batchUpdate(
                """
                INSERT INTO identity.user_account (
                    id, code, username, username_normalized, full_name,
                    email, email_normalized, source, status, must_change_password,
                    preferred_locale, created_at, updated_at, version
                ) VALUES (?, ?, ?, ?, ?, ?, ?, 1, 2, false, 'vi', ?, ?, 0)
                """,
                indices,
                1000,
                (ps, idx) -> {
                    UUID uid = userIds.get(idx);
                    String key = tag + String.format("%05d", idx);
                    String uname = prefix + "." + key;
                    String email = uname + "@thi360.test";
                    ps.setObject(1, uid);
                    ps.setString(2, prefix.substring(0, Math.min(2, prefix.length())).toUpperCase() + key.toUpperCase());
                    ps.setString(3, uname);
                    ps.setString(4, uname.toLowerCase());
                    ps.setString(5, "Stu " + key);
                    ps.setString(6, email);
                    ps.setString(7, email.toLowerCase());
                    ps.setTimestamp(8, ts);
                    ps.setTimestamp(9, ts);
                });
        return userIds;
    }

    static void bulkInsertPaidOrders(
            JdbcTemplate jdbc,
            PlatformTransactionManager transactionManager,
            List<UUID> userIds,
            UUID examId,
            Instant now) {
        if (userIds.isEmpty()) {
            return;
        }
        record OrderRow(UUID orderId, UUID lineId, UUID unitId, UUID itemId, UUID userId) {}
        List<OrderRow> rows = new ArrayList<>(userIds.size());
        for (UUID uid : userIds) {
            rows.add(new OrderRow(Ids.newId(), Ids.newId(), Ids.newId(), Ids.newId(), uid));
        }
        Timestamp ts = Timestamp.from(now);

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            jdbc.batchUpdate(
                    """
                    INSERT INTO commerce.purchase_order
                        (id, code, user_id, buyer_username, buyer_full_name,
                         voucher_id, voucher_code, voucher_discount_vnd,
                         discount_applied, amount_due_vnd, payment_method, state,
                         expires_at, paid_at, fulfilled_at, created_at, updated_at, version)
                    VALUES (?, ?, ?, ?, ?, NULL, NULL, 0, 'NONE', 100000, 'VNPAY', 'FULFILLED',
                            NULL, ?, ?, ?, ?, 0)
                    """,
                    rows,
                    500,
                    (ps, r) -> {
                        String suffix = String.format("%06d", ORDER_CODE_SEQ.getAndIncrement())
                                + r.orderId().toString().replace("-", "").substring(24);
                        ps.setObject(1, r.orderId());
                        ps.setString(2, "DH" + suffix);
                        ps.setObject(3, r.userId());
                        ps.setString(4, "u." + suffix);
                        ps.setString(5, "Buyer " + suffix);
                        ps.setTimestamp(6, ts);
                        ps.setTimestamp(7, ts);
                        ps.setTimestamp(8, ts);
                        ps.setTimestamp(9, ts);
                    });

            jdbc.batchUpdate(
                    """
                    INSERT INTO commerce.purchase_order_line
                        (id, order_id, position, product_type, exam_id, exam_version_no,
                         bundle_id, bundle_version_no, product_code, product_name,
                         option_codes, benefits, quantity, attempts_per_unit, created_at)
                    VALUES (?, ?, 1, 'EXAM', ?, 1, NULL, NULL, 'EX-DSP', 'De dispatch',
                            ARRAY[]::text[], '{}'::jsonb, 1, 1, ?)
                    """,
                    rows,
                    500,
                    (ps, r) -> {
                        ps.setObject(1, r.lineId());
                        ps.setObject(2, r.orderId());
                        ps.setObject(3, examId);
                        ps.setTimestamp(4, ts);
                    });

            jdbc.batchUpdate(
                    """
                    INSERT INTO commerce.purchase_order_unit
                        (id, line_id, order_id, ordinal, list_price_vnd, promotion_id,
                         promotion_discount_vnd, voucher_discount_vnd, amount_due_vnd)
                    VALUES (?, ?, ?, 1, 100000, NULL, 0, 0, 100000)
                    """,
                    rows,
                    500,
                    (ps, r) -> {
                        ps.setObject(1, r.unitId());
                        ps.setObject(2, r.lineId());
                        ps.setObject(3, r.orderId());
                    });

            jdbc.batchUpdate(
                    """
                    INSERT INTO commerce.purchase_order_item
                        (id, order_id, order_line_id, exam_id, exam_version_no, exam_code, exam_name,
                         option_codes, attempts_granted, benefits, position)
                    VALUES (?, ?, ?, ?, 1, 'EX-DSP', 'De dispatch', ARRAY[]::text[], 1, '{}'::jsonb, 1)
                    """,
                    rows,
                    500,
                    (ps, r) -> {
                        ps.setObject(1, r.itemId());
                        ps.setObject(2, r.orderId());
                        ps.setObject(3, r.lineId());
                        ps.setObject(4, examId);
                    });
        });
    }

    static UUID insertAnnouncementSql(
            JdbcTemplate jdbc,
            String title,
            String body,
            String linkProductType,
            UUID linkProductId,
            String linkProductCode,
            String linkProductName,
            String audienceType,
            String audienceProductType,
            UUID audienceProductId,
            String timingMode,
            Instant scheduledAt,
            int estimatedCount,
            List<UUID> selectedUserIds) {
        UUID id = UUID.randomUUID();
        Timestamp ts = Timestamp.from(scheduledAt);
        jdbc.update("""
                INSERT INTO notification.announcement (
                    id, title, body,
                    link_product_type, link_product_id, link_product_code, link_product_name,
                    audience_type, audience_product_type, audience_product_id,
                    timing_mode, scheduled_at, status, version, estimated_count,
                    idempotency_key, created_by, created_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'SCHEDULED', 0, ?, ?, ?, ?)
                """,
                id,
                title,
                body,
                linkProductType,
                linkProductId,
                linkProductCode,
                linkProductName,
                audienceType,
                audienceProductType,
                audienceProductId,
                timingMode,
                ts,
                estimatedCount,
                "dsp-" + id,
                UUID.randomUUID(),
                ts);
        if (selectedUserIds != null) {
            for (int i = 0; i < selectedUserIds.size(); i++) {
                jdbc.update("""
                        INSERT INTO notification.announcement_selected_user (announcement_id, user_id, position)
                        VALUES (?, ?, ?)
                        """, id, selectedUserIds.get(i), (short) i);
            }
        }
        return id;
    }

    static void cleanupOrdersAndUsersBulk(
            JdbcTemplate jdbc, PlatformTransactionManager transactionManager, List<UUID> users) {
        if (users == null || users.isEmpty()) {
            return;
        }
        UUID[] arr = users.toArray(UUID[]::new);
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            jdbc.update(con -> {
                PreparedStatement ps = con.prepareStatement("DELETE FROM attempt.student_notification WHERE user_id = ANY(?)");
                ps.setArray(1, con.createArrayOf("uuid", arr));
                return ps;
            });
            jdbc.update(con -> {
                PreparedStatement ps = con.prepareStatement("DELETE FROM notification.push_job WHERE user_id = ANY(?)");
                ps.setArray(1, con.createArrayOf("uuid", arr));
                return ps;
            });
            jdbc.update(con -> {
                PreparedStatement ps = con.prepareStatement("DELETE FROM identity.push_device WHERE user_id = ANY(?)");
                ps.setArray(1, con.createArrayOf("uuid", arr));
                return ps;
            });
            jdbc.update(con -> {
                PreparedStatement ps = con.prepareStatement("""
                        DELETE FROM commerce.purchase_order_item
                        WHERE order_id IN (SELECT id FROM commerce.purchase_order WHERE user_id = ANY(?))
                        """);
                ps.setArray(1, con.createArrayOf("uuid", arr));
                return ps;
            });
            jdbc.update(con -> {
                PreparedStatement ps = con.prepareStatement("""
                        DELETE FROM commerce.purchase_order_unit
                        WHERE order_id IN (SELECT id FROM commerce.purchase_order WHERE user_id = ANY(?))
                        """);
                ps.setArray(1, con.createArrayOf("uuid", arr));
                return ps;
            });
            jdbc.update(con -> {
                PreparedStatement ps = con.prepareStatement("""
                        DELETE FROM commerce.purchase_order_line
                        WHERE order_id IN (SELECT id FROM commerce.purchase_order WHERE user_id = ANY(?))
                        """);
                ps.setArray(1, con.createArrayOf("uuid", arr));
                return ps;
            });
            jdbc.update(con -> {
                PreparedStatement ps = con.prepareStatement("DELETE FROM commerce.purchase_order WHERE user_id = ANY(?)");
                ps.setArray(1, con.createArrayOf("uuid", arr));
                return ps;
            });
            jdbc.update(con -> {
                PreparedStatement ps = con.prepareStatement("DELETE FROM identity.user_role WHERE user_id = ANY(?)");
                ps.setArray(1, con.createArrayOf("uuid", arr));
                return ps;
            });
            jdbc.update(con -> {
                PreparedStatement ps = con.prepareStatement("DELETE FROM identity.user_account WHERE id = ANY(?)");
                ps.setArray(1, con.createArrayOf("uuid", arr));
                return ps;
            });
        });
        users.clear();
    }

    static boolean awaitAnyWaiterBlockedBy(JdbcTemplate jdbc, int holderPid, Duration timeout)
            throws InterruptedException {
        long deadlineNanos = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadlineNanos) {
            Integer blockedCount = jdbc.queryForObject(
                    """
                    SELECT COUNT(*)
                    FROM pg_stat_activity
                    WHERE wait_event_type = 'Lock'
                      AND ? = ANY(pg_blocking_pids(pid))
                    """,
                    Integer.class,
                    holderPid);
            if (blockedCount != null && blockedCount > 0) {
                return true;
            }
            TimeUnit.MILLISECONDS.sleep(20);
        }
        return false;
    }

    static String readStatus(JdbcTemplate jdbc, UUID announcementId) {
        return jdbc.queryForObject(
                "SELECT status FROM notification.announcement WHERE id = ?", String.class, announcementId);
    }

    static int countNotifications(JdbcTemplate jdbc, UUID announcementId) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM attempt.student_notification WHERE announcement_id = ?",
                Integer.class,
                announcementId);
        return count == null ? 0 : count;
    }
}
