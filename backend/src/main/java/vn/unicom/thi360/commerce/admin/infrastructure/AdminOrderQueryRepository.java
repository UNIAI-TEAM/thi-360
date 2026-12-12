package vn.unicom.thi360.commerce.admin.infrastructure;

import java.sql.Array;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.util.StringUtils;
import vn.unicom.thi360.commerce.admin.api.AdminOrderDetailResponse.GrantView;
import vn.unicom.thi360.commerce.admin.api.AdminOrderSummaryItem;
import vn.unicom.thi360.commerce.admin.api.AdminOrderUnitView;
import vn.unicom.thi360.commerce.admin.api.ExamBuyerOrderRef;
import vn.unicom.thi360.commerce.admin.api.OrderAttentionSummary;
import vn.unicom.thi360.commerce.admin.api.OrderReceiptDay;
import vn.unicom.thi360.commerce.admin.domain.AdminPaymentStatus;
import vn.unicom.thi360.commerce.admin.domain.AdminRefundStatus;
import vn.unicom.thi360.commerce.admin.domain.OrderAttentionType;
import vn.unicom.thi360.commerce.admin.domain.OrderStatusDeriver.PaymentSnapshot;
import vn.unicom.thi360.commerce.admin.domain.OrderStatusDeriver.RefundSnapshot;
import vn.unicom.thi360.commerce.order.domain.OrderState;
import vn.unicom.thi360.commerce.order.domain.PaymentMethod;
import vn.unicom.thi360.commerce.order.domain.ProductType;
import vn.unicom.thi360.commerce.payment.domain.LateSuccessReview;
import vn.unicom.thi360.commerce.payment.domain.PaymentState;
import vn.unicom.thi360.commerce.refund.api.LineReturnView;
import vn.unicom.thi360.commerce.refund.domain.RefundState;
import vn.unicom.thi360.shared.api.PageQuery;
import vn.unicom.thi360.shared.api.ReportWindow;

/**
 * Truy vấn đọc chuyên biệt cho màn quản trị đơn hàng, dải "Cần xử lý", chi tiết đơn và người mua (TM 9.1–9.3, BS §14).
 */
@Repository
public class AdminOrderQueryRepository {

    private static final Map<String, String> ORDER_SORT_COLUMNS = Map.of(
            "createdAt", "o.created_at",
            "paidAt", "o.paid_at",
            "fulfilledAt", "o.fulfilled_at",
            "amountDueVnd", "o.amount_due_vnd",
            "code", "o.code",
            "state", "o.state");

    private static final Map<String, String> BUYER_SORT_COLUMNS = Map.of(
            "lastPaidAt", "MAX(o.paid_at)",
            "userId", "o.user_id",
            "purchaseCount", "COUNT(DISTINCT o.id)",
            "username", "(ARRAY_AGG(o.buyer_username ORDER BY o.paid_at DESC NULLS LAST, o.created_at DESC, o.id DESC))[1]");

    private static final String PAYMENT_STATUS_SQL = """
            CASE
                WHEN EXISTS (SELECT 1 FROM commerce.payment ps WHERE ps.order_id = o.id AND ps.state = 'SUCCEEDED')
                    THEN 'SUCCEEDED'
                WHEN EXISTS (SELECT 1 FROM commerce.payment pp WHERE pp.order_id = o.id AND pp.state IN ('CREATED', 'UNKNOWN'))
                    THEN 'PENDING'
                WHEN EXISTS (SELECT 1 FROM commerce.payment pf WHERE pf.order_id = o.id)
                    THEN 'FAILED'
                WHEN o.payment_method = 'FREE'
                    THEN 'FREE'
                ELSE 'PENDING'
            END
            """;

    private static final String REFUND_STATUS_SQL = """
            CASE
                WHEN EXISTS (
                    SELECT 1 FROM commerce.refund ri
                    WHERE ri.order_id = o.id AND ri.state IN ('PROCESSING', 'UNKNOWN')
                ) THEN 'IN_PROGRESS'
                WHEN COALESCE((SELECT SUM(ps.amount_vnd) FROM commerce.payment ps WHERE ps.order_id = o.id AND ps.state = 'SUCCEEDED'), 0) > 0
                     AND COALESCE((SELECT SUM(rs.amount_vnd) FROM commerce.refund rs WHERE rs.order_id = o.id AND rs.state = 'SUCCEEDED'), 0)
                         >= COALESCE((SELECT SUM(ps.amount_vnd) FROM commerce.payment ps WHERE ps.order_id = o.id AND ps.state = 'SUCCEEDED'), 0)
                    THEN 'FULL'
                WHEN COALESCE((SELECT SUM(rs.amount_vnd) FROM commerce.refund rs WHERE rs.order_id = o.id AND rs.state = 'SUCCEEDED'), 0) > 0
                    THEN 'PARTIAL'
                ELSE 'NONE'
            END
            """;

    private static final String ATTN_LATE_SUCCESS_PENDING_SQL =
            "EXISTS (SELECT 1 FROM commerce.payment p WHERE p.order_id = o.id AND p.late_success_review = 'PENDING')";

    private static final String ATTN_PAID_UNFULFILLED_SQL =
            "o.state = 'PAID'";

    private static final String ATTN_UNKNOWN_OVER_24H_SQL =
            "EXISTS (SELECT 1 FROM commerce.payment p WHERE p.order_id = o.id AND p.state = 'UNKNOWN' AND p.created_at < :unknownThreshold24h)";

    private static final String ATTN_DUPLICATE_UNREFUNDED_SQL = """
            EXISTS (
                SELECT 1 FROM commerce.payment p
                WHERE p.order_id = o.id
                  AND p.state = 'SUCCEEDED'
                  AND p.is_duplicate = true
                  AND p.amount_vnd > COALESCE((
                      SELECT SUM(r.amount_vnd) FROM commerce.refund r
                      WHERE r.payment_id = p.id AND r.state = 'SUCCEEDED'
                  ), 0)
            )
            """;

    private static final String ATTN_NEEDS_REVIEW_SQL =
            "o.needs_review = true";

    private static final String ATTN_REFUND_UNKNOWN_SQL =
            "EXISTS (SELECT 1 FROM commerce.refund r WHERE r.order_id = o.id AND r.state = 'UNKNOWN')";

    private final NamedParameterJdbcTemplate jdbc;

    public Map<UUID, String> paymentLookupCodes(UUID orderId) {
        Map<UUID, String> codes = new HashMap<>();
        jdbc.query("""
                SELECT b.payment_id, b.code FROM commerce.payment_lookup_code b
                JOIN commerce.payment p ON p.id = b.payment_id
                WHERE p.order_id = :orderId
                """, Map.of("orderId", orderId), rs -> {
            codes.put(rs.getObject("payment_id", UUID.class), rs.getString("code"));
        });
        return codes;
    }

    public AdminOrderQueryRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc);
    }

    public List<OrderReceiptDay> receipts(ReportWindow window) {
        return jdbc.query("""
                WITH qualified_orders AS (
                    SELECT o.id,
                           to_char(o.paid_at AT TIME ZONE 'Asia/Ho_Chi_Minh', 'YYYY-MM-DD') AS day,
                           o.product_type,
                           COALESCE(o.bundle_id, o.exam_id) AS product_id,
                           o.product_name,
                           o.amount_due_vnd
                    FROM commerce.purchase_order o
                    WHERE o.paid_at >= :start AND o.paid_at < :until AND o.amount_due_vnd > 0
                ),
                line_totals AS (
                    SELECT l.id AS line_id,
                           l.order_id,
                           l.product_type,
                           COALESCE(l.bundle_id, l.exam_id) AS product_id,
                           l.product_name,
                           COALESCE(SUM(u.amount_due_vnd), 0) AS line_amount_vnd
                    FROM commerce.purchase_order_line l
                    JOIN commerce.purchase_order_unit u ON u.line_id = l.id
                    JOIN qualified_orders qo ON qo.id = l.order_id
                    GROUP BY l.id, l.order_id, l.product_type, l.bundle_id, l.exam_id, l.product_name
                ),
                day_totals AS (
                    SELECT day, COUNT(DISTINCT id) AS day_orders
                    FROM qualified_orders
                    GROUP BY day
                )
                SELECT qo.day,
                       COALESCE(lt.product_id, qo.product_id) AS product,
                       MAX(COALESCE(lt.product_name, qo.product_name)) AS name,
                       COALESCE(lt.product_type, qo.product_type) AS product_type,
                       COUNT(DISTINCT qo.id) AS orders,
                       SUM(COALESCE(lt.line_amount_vnd, qo.amount_due_vnd)) AS amount,
                       dt.day_orders
                FROM qualified_orders qo
                LEFT JOIN line_totals lt ON lt.order_id = qo.id
                JOIN day_totals dt ON dt.day = qo.day
                WHERE COALESCE(lt.line_amount_vnd, qo.amount_due_vnd) > 0
                GROUP BY qo.day, product, COALESCE(lt.product_type, qo.product_type), dt.day_orders
                ORDER BY qo.day, product
                """, Map.of("start", Timestamp.from(window.from()), "until", Timestamp.from(window.until())),
                (rs, n) -> new OrderReceiptDay(rs.getString("day"), rs.getObject("product", UUID.class),
                        rs.getString("name"), rs.getString("product_type"), rs.getLong("orders"),
                        rs.getLong("amount"), rs.getLong("day_orders")));
    }

    public Optional<UUID> findOrderIdByCode(String code) {
        List<UUID> ids = jdbc.query(
                "SELECT id FROM commerce.purchase_order WHERE code = :code",
                new MapSqlParameterSource("code", code),
                (rs, rowNum) -> rs.getObject("id", UUID.class));
        return ids.stream().findFirst();
    }

    public OrderAttentionSummary getAttentionSummary(Instant unknownThreshold24h) {
        String sql = """
                WITH attn AS (
                    SELECT p.order_id, 1 AS bucket, p.late_success_at AS since
                    FROM commerce.payment p
                    WHERE p.late_success_review = 'PENDING'
                    UNION ALL
                    SELECT o.id AS order_id, 2 AS bucket, o.paid_at AS since
                    FROM commerce.purchase_order o
                    WHERE o.state = 'PAID'
                    UNION ALL
                    SELECT p.order_id, 3 AS bucket, p.created_at AS since
                    FROM commerce.payment p
                    WHERE p.state = 'UNKNOWN' AND p.created_at < :unknownThreshold24h
                    UNION ALL
                    SELECT p.order_id, 4 AS bucket, p.updated_at AS since
                    FROM commerce.payment p
                    WHERE p.state = 'SUCCEEDED'
                      AND p.is_duplicate = true
                      AND p.amount_vnd > COALESCE((
                          SELECT SUM(r.amount_vnd)
                          FROM commerce.refund r
                          WHERE r.payment_id = p.id AND r.state = 'SUCCEEDED'
                      ), 0)
                    UNION ALL
                    SELECT o.id AS order_id, 5 AS bucket, CAST(NULL AS timestamptz) AS since
                    FROM commerce.purchase_order o
                    WHERE o.needs_review = true
                    UNION ALL
                    SELECT r.order_id, 6 AS bucket, r.requested_at AS since
                    FROM commerce.refund r
                    WHERE r.state = 'UNKNOWN'
                )
                SELECT
                    COUNT(DISTINCT order_id) FILTER (WHERE bucket = 1) AS late_success_pending,
                    COUNT(DISTINCT order_id) FILTER (WHERE bucket = 2) AS paid_unfulfilled,
                    COUNT(DISTINCT order_id) FILTER (WHERE bucket = 3) AS payment_unknown_over_24h,
                    COUNT(DISTINCT order_id) FILTER (WHERE bucket = 4) AS duplicate_unrefunded,
                    COUNT(DISTINCT order_id) FILTER (WHERE bucket = 5) AS needs_review,
                    COUNT(DISTINCT order_id) FILTER (WHERE bucket = 6) AS refund_unknown,
                    COUNT(DISTINCT order_id) AS total_attention_orders,
                    MIN(since) FILTER (WHERE bucket = 1) AS late_since,
                    MIN(since) FILTER (WHERE bucket = 2) AS paid_since,
                    MIN(since) FILTER (WHERE bucket = 3) AS unknown_since,
                    MIN(since) FILTER (WHERE bucket = 4) AS duplicate_since,
                    MIN(since) FILTER (WHERE bucket = 6) AS refund_since
                FROM attn
                """;
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("unknownThreshold24h", Timestamp.from(unknownThreshold24h));
        return jdbc.queryForObject(sql, params, (rs, rowNum) -> new OrderAttentionSummary(
                rs.getLong("late_success_pending"),
                rs.getLong("paid_unfulfilled"),
                rs.getLong("payment_unknown_over_24h"),
                rs.getLong("duplicate_unrefunded"),
                rs.getLong("needs_review"),
                rs.getLong("refund_unknown"),
                rs.getLong("total_attention_orders"),
                new OrderAttentionSummary.OldestWaitingSince(
                        toInstant(rs.getTimestamp("paid_since")), toInstant(rs.getTimestamp("unknown_since")),
                        toInstant(rs.getTimestamp("duplicate_since")), toInstant(rs.getTimestamp("refund_since")),
                        toInstant(rs.getTimestamp("late_since")))));
    }

    public PagedOrderRows findOrders(OrderFilter filter, Instant unknownThreshold24h, PageQuery pageQuery) {
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("unknownThreshold24h", Timestamp.from(unknownThreshold24h));
        String whereClause = buildWhereClause(filter, params);

        Long totalCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM commerce.purchase_order o" + whereClause,
                params,
                Long.class);
        long total = totalCount == null ? 0L : totalCount;
        if (total == 0L) {
            return new PagedOrderRows(List.of(), 0L);
        }

        String orderBy = buildOrderBy(pageQuery.sort());
        params.addValue("limit", pageQuery.size());
        params.addValue("offset", (long) pageQuery.page() * pageQuery.size());

        String sql = """
                SELECT o.id, o.code, o.user_id, o.buyer_username, o.buyer_full_name, o.amount_due_vnd,
                       o.payment_method, o.state, o.needs_review, o.created_at, o.paid_at, o.fulfilled_at
                FROM commerce.purchase_order o%s
                ORDER BY %s
                LIMIT :limit OFFSET :offset
                """.formatted(whereClause, orderBy);

        List<OrderRow> rows = jdbc.query(sql, params, (rs, rowNum) -> new OrderRow(
                rs.getObject("id", UUID.class),
                rs.getString("code"),
                rs.getObject("user_id", UUID.class),
                rs.getString("buyer_username"),
                rs.getString("buyer_full_name"),
                rs.getLong("amount_due_vnd"),
                PaymentMethod.valueOf(rs.getString("payment_method")),
                OrderState.valueOf(rs.getString("state")),
                rs.getBoolean("needs_review"),
                toInstant(rs.getTimestamp("created_at")),
                toInstant(rs.getTimestamp("paid_at")),
                toInstant(rs.getTimestamp("fulfilled_at"))));
        return new PagedOrderRows(rows, total);
    }

    public Map<UUID, OrderLineSummaryRow> findOrderLineSummariesByOrderIds(Collection<UUID> orderIds) {
        if (orderIds == null || orderIds.isEmpty()) {
            return Map.of();
        }
        String sql = """
                WITH line_agg AS (
                    SELECT l.order_id,
                           COUNT(*)::int AS line_count,
                           (ARRAY_AGG(l.product_type ORDER BY l.position ASC))[1] AS first_product_type,
                           (ARRAY_AGG(l.exam_id ORDER BY l.position ASC))[1] AS first_exam_id,
                           (ARRAY_AGG(l.bundle_id ORDER BY l.position ASC))[1] AS first_bundle_id,
                           (ARRAY_AGG(l.product_code ORDER BY l.position ASC))[1] AS first_product_code,
                           (ARRAY_AGG(l.product_name ORDER BY l.position ASC))[1] AS first_product_name
                    FROM commerce.purchase_order_line l
                    WHERE l.order_id IN (:orderIds)
                    GROUP BY l.order_id
                ),
                unit_agg AS (
                    SELECT u.order_id, COALESCE(SUM(u.list_price_vnd), 0) AS total_list_price_vnd
                    FROM commerce.purchase_order_unit u
                    WHERE u.order_id IN (:orderIds)
                    GROUP BY u.order_id
                )
                SELECT la.order_id,
                       la.line_count,
                       la.first_product_type,
                       la.first_exam_id,
                       la.first_bundle_id,
                       la.first_product_code,
                       la.first_product_name,
                       COALESCE(ua.total_list_price_vnd, 0) AS total_list_price_vnd
                FROM line_agg la
                LEFT JOIN unit_agg ua ON ua.order_id = la.order_id
                """;
        Map<UUID, OrderLineSummaryRow> result = new HashMap<>();
        jdbc.query(sql, new MapSqlParameterSource("orderIds", orderIds), rs -> {
            UUID orderId = rs.getObject("order_id", UUID.class);
            result.put(orderId, new OrderLineSummaryRow(
                    rs.getInt("line_count"),
                    ProductType.valueOf(rs.getString("first_product_type")),
                    rs.getObject("first_exam_id", UUID.class),
                    rs.getObject("first_bundle_id", UUID.class),
                    rs.getString("first_product_code"),
                    rs.getString("first_product_name"),
                    rs.getLong("total_list_price_vnd")));
        });
        return result;
    }

    public Map<UUID, List<AdminOrderUnitView>> findUnitDetailsByOrderId(UUID orderId) {
        String sql = """
                WITH unit_alloc AS (
                    SELECT a.unit_id, COALESCE(SUM(a.amount_vnd), 0) AS allocated_vnd
                    FROM commerce.unit_refund_allocation a
                    JOIN commerce.purchase_order_unit pu ON pu.id = a.unit_id
                    WHERE pu.order_id = :orderId
                    GROUP BY a.unit_id
                )
                SELECT u.line_id,
                       u.ordinal,
                       u.list_price_vnd,
                       u.promotion_id,
                       pr.name AS promotion_name,
                       u.promotion_discount_vnd,
                       u.voucher_discount_vnd,
                       u.amount_due_vnd,
                       GREATEST(0, u.amount_due_vnd - COALESCE(ua.allocated_vnd, 0)) AS balance_vnd,
                       olr.state AS return_state
                FROM commerce.purchase_order_unit u
                JOIN commerce.purchase_order_line l ON l.id = u.line_id
                LEFT JOIN commerce.promotion pr ON pr.id = u.promotion_id
                LEFT JOIN unit_alloc ua ON ua.unit_id = u.id
                LEFT JOIN commerce.order_line_return_unit olru
                    ON olru.line_id = u.line_id AND olru.ordinal = u.ordinal AND olru.holds = true
                LEFT JOIN commerce.order_line_return olr ON olr.id = olru.return_id
                WHERE u.order_id = :orderId
                ORDER BY l.position ASC, u.ordinal ASC
                """;
        Map<UUID, List<AdminOrderUnitView>> result = new LinkedHashMap<>();
        jdbc.query(sql, new MapSqlParameterSource("orderId", orderId), rs -> {
            UUID lineId = rs.getObject("line_id", UUID.class);
            String rawReturnState = rs.getString("return_state");
            LineReturnView.State returnState =
                    rawReturnState == null ? null : LineReturnView.State.valueOf(rawReturnState);
            AdminOrderUnitView unit = new AdminOrderUnitView(
                    rs.getInt("ordinal"),
                    rs.getLong("list_price_vnd"),
                    rs.getObject("promotion_id", UUID.class),
                    rs.getString("promotion_name"),
                    rs.getLong("promotion_discount_vnd"),
                    rs.getLong("voucher_discount_vnd"),
                    rs.getLong("amount_due_vnd"),
                    rs.getLong("balance_vnd"),
                    returnState);
            result.computeIfAbsent(lineId, ignored -> new ArrayList<>()).add(unit);
        });
        return result;
    }

    public Map<UUID, List<LineReturnView>> findLineReturnsByOrderId(UUID orderId) {
        String sql = """
                SELECT olr.id,
                       olr.line_id,
                       olr.amount_vnd,
                       olr.state,
                       olr.decision_id,
                       (
                           SELECT r.id
                           FROM commerce.refund r
                           WHERE r.decision_id = olr.decision_id
                           ORDER BY r.requested_at DESC, r.id DESC
                           LIMIT 1
                       ) AS refund_id,
                       olr.created_at,
                       olr.attempts_restored_at,
                       COALESCE(
                           (
                               SELECT ARRAY_AGG(olru.ordinal ORDER BY olru.ordinal ASC)
                               FROM commerce.order_line_return_unit olru
                               WHERE olru.return_id = olr.id
                           ),
                           ARRAY[]::smallint[]
                       ) AS ordinals
                FROM commerce.order_line_return olr
                WHERE olr.order_id = :orderId
                ORDER BY olr.created_at DESC, olr.id DESC
                """;
        Map<UUID, List<LineReturnView>> result = new LinkedHashMap<>();
        jdbc.query(sql, new MapSqlParameterSource("orderId", orderId), rs -> {
            UUID lineId = rs.getObject("line_id", UUID.class);
            LineReturnView view = new LineReturnView(
                    rs.getObject("id", UUID.class),
                    lineId,
                    toIntList(rs.getArray("ordinals")),
                    rs.getLong("amount_vnd"),
                    LineReturnView.State.valueOf(rs.getString("state")),
                    rs.getObject("decision_id", UUID.class),
                    rs.getObject("refund_id", UUID.class),
                    toInstant(rs.getTimestamp("created_at")),
                    toInstant(rs.getTimestamp("attempts_restored_at")));
            result.computeIfAbsent(lineId, ignored -> new ArrayList<>()).add(view);
        });
        return result;
    }

    public List<LineGrantFreeAttempts> findLineGrantFreeAttemptsByOrderId(UUID orderId) {
        String sql = """
                SELECT order_line_id,
                       exam_id,
                       GREATEST(0, attempts - attempts_used - attempts_reserved - attempts_revoked) AS free_attempts
                FROM commerce.entitlement_grant
                WHERE order_id = :orderId
                """;
        return jdbc.query(sql, new MapSqlParameterSource("orderId", orderId), (rs, rowNum) ->
                new LineGrantFreeAttempts(
                        rs.getObject("order_line_id", UUID.class),
                        rs.getObject("exam_id", UUID.class),
                        rs.getInt("free_attempts")));
    }

    public Map<UUID, List<AdminOrderSummaryItem>> findOrderSummaryItemsByOrderIds(Collection<UUID> orderIds) {
        if (orderIds == null || orderIds.isEmpty()) {
            return Map.of();
        }
        String sql = """
                SELECT order_id, exam_id, exam_code, exam_name, position
                FROM commerce.purchase_order_item
                WHERE order_id IN (:orderIds)
                ORDER BY order_id ASC, position ASC, id ASC
                """;
        Map<UUID, List<AdminOrderSummaryItem>> result = new HashMap<>();
        jdbc.query(sql, new MapSqlParameterSource("orderIds", orderIds), rs -> {
            UUID orderId = rs.getObject("order_id", UUID.class);
            AdminOrderSummaryItem item = new AdminOrderSummaryItem(
                    rs.getObject("exam_id", UUID.class),
                    rs.getString("exam_code"),
                    rs.getString("exam_name"),
                    rs.getInt("position"));
            result.computeIfAbsent(orderId, ignored -> new ArrayList<>()).add(item);
        });
        return result;
    }

    public Map<UUID, List<PaymentSnapshot>> findPaymentSnapshotsByOrderIds(Collection<UUID> orderIds) {
        if (orderIds == null || orderIds.isEmpty()) {
            return Map.of();
        }
        String sql = """
                SELECT p.order_id, p.state, p.is_duplicate, p.late_success_review, p.amount_vnd, p.created_at,
                       COALESCE(SUM(r.amount_vnd) FILTER (WHERE r.state = 'SUCCEEDED'), 0) AS succeeded_refunded_vnd
                FROM commerce.payment p
                LEFT JOIN commerce.refund r ON r.payment_id = p.id
                WHERE p.order_id IN (:orderIds)
                GROUP BY p.id, p.order_id, p.state, p.is_duplicate, p.late_success_review, p.amount_vnd, p.created_at
                ORDER BY p.attempt_seq ASC
                """;
        Map<UUID, List<PaymentSnapshot>> result = new HashMap<>();
        jdbc.query(sql, new MapSqlParameterSource("orderIds", orderIds), rs -> {
            UUID orderId = rs.getObject("order_id", UUID.class);
            String rawLateReview = rs.getString("late_success_review");
            LateSuccessReview lateReview = rawLateReview == null ? null : LateSuccessReview.valueOf(rawLateReview);
            PaymentSnapshot snap = new PaymentSnapshot(
                    PaymentState.valueOf(rs.getString("state")),
                    rs.getBoolean("is_duplicate"),
                    lateReview,
                    rs.getLong("amount_vnd"),
                    rs.getLong("succeeded_refunded_vnd"),
                    toInstant(rs.getTimestamp("created_at")));
            result.computeIfAbsent(orderId, ignored -> new ArrayList<>()).add(snap);
        });
        return result;
    }

    public Map<UUID, List<RefundSnapshot>> findRefundSnapshotsByOrderIds(Collection<UUID> orderIds) {
        if (orderIds == null || orderIds.isEmpty()) {
            return Map.of();
        }
        String sql = """
                SELECT r.order_id, r.state, r.amount_vnd
                FROM commerce.refund r
                WHERE r.order_id IN (:orderIds)
                ORDER BY r.requested_at DESC
                """;
        Map<UUID, List<RefundSnapshot>> result = new HashMap<>();
        jdbc.query(sql, new MapSqlParameterSource("orderIds", orderIds), rs -> {
            UUID orderId = rs.getObject("order_id", UUID.class);
            RefundSnapshot snap = new RefundSnapshot(
                    RefundState.valueOf(rs.getString("state")),
                    rs.getLong("amount_vnd"));
            result.computeIfAbsent(orderId, ignored -> new ArrayList<>()).add(snap);
        });
        return result;
    }

    public List<GrantView> findGrantsByOrderId(UUID orderId) {
        String sql = """
                SELECT id, entitlement_id, exam_id, attempts, attempts_used, attempts_reserved, attempts_revoked,
                       (attempts - attempts_used - attempts_reserved - attempts_revoked) AS attempts_left,
                       revoked_at, granted_at, granted_by
                FROM commerce.entitlement_grant
                WHERE order_id = :orderId
                ORDER BY seq ASC, id ASC
                """;
        return jdbc.query(sql, new MapSqlParameterSource("orderId", orderId), (rs, rowNum) -> new GrantView(
                rs.getObject("id", UUID.class),
                rs.getObject("entitlement_id", UUID.class),
                rs.getObject("exam_id", UUID.class),
                rs.getInt("attempts"),
                rs.getInt("attempts_used"),
                rs.getInt("attempts_reserved"),
                rs.getInt("attempts_revoked"),
                rs.getInt("attempts_left"),
                toInstant(rs.getTimestamp("revoked_at")),
                toInstant(rs.getTimestamp("granted_at")),
                rs.getString("granted_by")));
    }

    public PagedBuyerRows findExamBuyers(UUID examId, PageQuery pageQuery) {
        MapSqlParameterSource params = new MapSqlParameterSource("examId", examId);
        Long totalCount = jdbc.queryForObject("""
                SELECT COUNT(DISTINCT o.user_id)
                FROM commerce.purchase_order_item i
                JOIN commerce.purchase_order o ON o.id = i.order_id
                WHERE i.exam_id = :examId AND o.state IN ('PAID', 'FULFILLED')
                """, params, Long.class);
        long total = totalCount == null ? 0L : totalCount;
        if (total == 0L) {
            return new PagedBuyerRows(List.of(), 0L);
        }

        String orderBy = buildBuyerOrderBy(pageQuery.sort());
        params.addValue("limit", pageQuery.size());
        params.addValue("offset", (long) pageQuery.page() * pageQuery.size());

        String sql = """
                SELECT o.user_id,
                       (ARRAY_AGG(o.buyer_username ORDER BY o.paid_at DESC NULLS LAST, o.created_at DESC, o.id DESC))[1] AS username,
                       (ARRAY_AGG(o.buyer_full_name ORDER BY o.paid_at DESC NULLS LAST, o.created_at DESC, o.id DESC))[1] AS full_name,
                       COUNT(DISTINCT o.id)::int AS purchase_count,
                       MAX(o.paid_at) AS last_paid_at
                FROM commerce.purchase_order_item i
                JOIN commerce.purchase_order o ON o.id = i.order_id
                WHERE i.exam_id = :examId AND o.state IN ('PAID', 'FULFILLED')
                GROUP BY o.user_id
                ORDER BY %s
                LIMIT :limit OFFSET :offset
                """.formatted(orderBy);

        List<BuyerSummaryRow> rows = jdbc.query(sql, params, (rs, rowNum) -> new BuyerSummaryRow(
                rs.getObject("user_id", UUID.class),
                rs.getString("username"),
                rs.getString("full_name"),
                rs.getInt("purchase_count"),
                toInstant(rs.getTimestamp("last_paid_at"))));
        return new PagedBuyerRows(rows, total);
    }

    public Map<UUID, List<ExamBuyerOrderRef>> findQualifyingOrdersByExamAndUsers(
            UUID examId, Collection<UUID> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return Map.of();
        }
        String sql = """
                SELECT DISTINCT o.id, o.user_id, o.code, o.state, o.amount_due_vnd, o.paid_at, o.created_at
                FROM commerce.purchase_order o
                JOIN commerce.purchase_order_item i ON i.order_id = o.id
                WHERE i.exam_id = :examId
                  AND o.user_id IN (:userIds)
                  AND o.state IN ('PAID', 'FULFILLED')
                ORDER BY o.paid_at DESC NULLS LAST, o.created_at DESC, o.id DESC
                """;
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("examId", examId)
                .addValue("userIds", userIds);
        Map<UUID, List<ExamBuyerOrderRef>> result = new LinkedHashMap<>();
        jdbc.query(sql, params, rs -> {
            UUID userId = rs.getObject("user_id", UUID.class);
            ExamBuyerOrderRef ref = new ExamBuyerOrderRef(
                    rs.getObject("id", UUID.class),
                    rs.getString("code"),
                    OrderState.valueOf(rs.getString("state")),
                    rs.getLong("amount_due_vnd"),
                    toInstant(rs.getTimestamp("paid_at")),
                    toInstant(rs.getTimestamp("created_at")));
            result.computeIfAbsent(userId, ignored -> new ArrayList<>()).add(ref);
        });
        return result;
    }

    public Map<UUID, BuyerEntitlementCounters> findPurchaseEntitlementsByExamAndUsers(
            UUID examId, Collection<UUID> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return Map.of();
        }
        String sql = """
                SELECT user_id, attempts_total, attempts_used, attempts_reserved, attempts_revoked
                FROM commerce.entitlement
                WHERE exam_id = :examId
                  AND user_id IN (:userIds)
                  AND source = 'PURCHASE'
                  AND source_ref IS NULL
                """;
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("examId", examId)
                .addValue("userIds", userIds);
        Map<UUID, BuyerEntitlementCounters> result = new HashMap<>();
        jdbc.query(sql, params, rs -> {
            UUID userId = rs.getObject("user_id", UUID.class);
            int total = rs.getInt("attempts_total");
            int used = rs.getInt("attempts_used");
            int reserved = rs.getInt("attempts_reserved");
            int revoked = rs.getInt("attempts_revoked");
            int remaining = Math.max(0, total - used - reserved - revoked);
            result.put(userId, new BuyerEntitlementCounters(total, used, reserved, revoked, remaining));
        });
        return result;
    }

    private String buildWhereClause(OrderFilter filter, MapSqlParameterSource params) {
        if (filter == null) {
            return "";
        }
        List<String> predicates = new ArrayList<>();
        if (StringUtils.hasText(filter.q())) {
            String pattern = "%" + escapeLike(filter.q().trim()) + "%";
            predicates.add("""
                    (
                        o.code ILIKE :qPattern ESCAPE '\\'
                        OR o.buyer_username ILIKE :qPattern ESCAPE '\\'
                        OR EXISTS (
                            SELECT 1 FROM commerce.payment pq
                            WHERE pq.order_id = o.id
                              AND (pq.txn_ref ILIKE :qPattern ESCAPE '\\'
                                   OR COALESCE(pq.vnp_transaction_no, '') ILIKE :qPattern ESCAPE '\\')
                        )
                    )
                    """);
            params.addValue("qPattern", pattern);
        }
        if (filter.examId() != null) {
            predicates.add("""
                    EXISTS (
                        SELECT 1 FROM commerce.purchase_order_item poi
                        WHERE poi.order_id = o.id AND poi.exam_id = :examId
                    )
                    """);
            params.addValue("examId", filter.examId());
        }
        String timeColumn = filter.collected() ? "o.paid_at" : "o.created_at";
        if (filter.collected()) {
            predicates.add("o.paid_at IS NOT NULL AND o.amount_due_vnd > 0");
        }
        if (filter.productId() != null) {
            predicates.add("""
                    EXISTS (
                        SELECT 1 FROM commerce.purchase_order_line pol
                        WHERE pol.order_id = o.id
                          AND COALESCE(pol.bundle_id, pol.exam_id) = :productId
                    )
                    """);
            params.addValue("productId", filter.productId());
        }
        if (filter.from() != null) {
            predicates.add(timeColumn + " >= :fromTs");
            params.addValue("fromTs", Timestamp.from(filter.from()));
        }
        if (filter.to() != null) {
            predicates.add(timeColumn + " < :toTs");
            params.addValue("toTs", Timestamp.from(filter.to()));
        }
        if (filter.paymentMethod() != null) {
            predicates.add("o.payment_method = :paymentMethod");
            params.addValue("paymentMethod", filter.paymentMethod().name());
        }
        if (filter.paymentStatus() != null) {
            predicates.add("(" + PAYMENT_STATUS_SQL + ") = :paymentStatus");
            params.addValue("paymentStatus", filter.paymentStatus().name());
        }
        if (filter.refundStatus() != null) {
            predicates.add("(" + REFUND_STATUS_SQL + ") = :refundStatus");
            params.addValue("refundStatus", filter.refundStatus().name());
        }
        if (filter.attention() != null) {
            predicates.add(attentionPredicate(filter.attention()));
        }
        return predicates.isEmpty() ? "" : " WHERE " + String.join(" AND ", predicates);
    }

    private static String attentionPredicate(OrderAttentionType attention) {
        return switch (attention) {
            case LATE_SUCCESS_PENDING -> ATTN_LATE_SUCCESS_PENDING_SQL;
            case PAID_UNFULFILLED -> ATTN_PAID_UNFULFILLED_SQL;
            case PAYMENT_UNKNOWN_OVER_24H -> ATTN_UNKNOWN_OVER_24H_SQL;
            case DUPLICATE_UNREFUNDED -> ATTN_DUPLICATE_UNREFUNDED_SQL;
            case NEEDS_REVIEW -> ATTN_NEEDS_REVIEW_SQL;
            case REFUND_UNKNOWN -> ATTN_REFUND_UNKNOWN_SQL;
        };
    }

    private static String buildOrderBy(Sort sort) {
        if (sort == null || sort.isUnsorted()) {
            return "o.created_at DESC, o.id DESC";
        }
        List<String> clauses = new ArrayList<>();
        for (Sort.Order order : sort) {
            String column = ORDER_SORT_COLUMNS.get(order.getProperty());
            if (column == null) {
                throw new IllegalArgumentException("Unsupported order sort property: " + order.getProperty());
            }
            String nullsClause = ("paidAt".equals(order.getProperty()) || "fulfilledAt".equals(order.getProperty()))
                    ? " NULLS LAST"
                    : "";
            clauses.add(column + (order.isAscending() ? " ASC" : " DESC") + nullsClause);
        }
        clauses.add("o.id DESC");
        return String.join(", ", clauses);
    }

    private static String buildBuyerOrderBy(Sort sort) {
        if (sort == null || sort.isUnsorted()) {
            return "MAX(o.paid_at) DESC NULLS LAST, o.user_id ASC";
        }
        List<String> clauses = new ArrayList<>();
        boolean hasUserId = false;
        for (Sort.Order order : sort) {
            if ("userId".equals(order.getProperty())) {
                hasUserId = true;
            }
            String expr = BUYER_SORT_COLUMNS.get(order.getProperty());
            if (expr == null) {
                throw new IllegalArgumentException("Unsupported buyer sort property: " + order.getProperty());
            }
            String nullsClause = "lastPaidAt".equals(order.getProperty()) ? " NULLS LAST" : "";
            clauses.add(expr + (order.isAscending() ? " ASC" : " DESC") + nullsClause);
        }
        if (!hasUserId) {
            clauses.add("o.user_id ASC");
        }
        return String.join(", ", clauses);
    }

    private static String escapeLike(String raw) {
        return raw.replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
    }

    private static Instant toInstant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }

    private static List<Integer> toIntList(Array sqlArray) throws SQLException {
        if (sqlArray == null) {
            return List.of();
        }
        Object raw = sqlArray.getArray();
        if (!(raw instanceof Object[] items)) {
            return List.of();
        }
        List<Integer> out = new ArrayList<>(items.length);
        for (Object item : items) {
            if (item instanceof Number n) {
                out.add(n.intValue());
            }
        }
        return List.copyOf(out);
    }

    public record OrderFilter(
            String q,
            UUID examId,
            Instant from,
            Instant to,
            AdminPaymentStatus paymentStatus,
            AdminRefundStatus refundStatus,
            PaymentMethod paymentMethod,
            OrderAttentionType attention,
            boolean collected,
            UUID productId
    ) {
    }

    public record OrderRow(
            UUID orderId,
            String code,
            UUID buyerUserId,
            String buyerUsername,
            String buyerFullName,
            long amountDueVnd,
            PaymentMethod paymentMethod,
            OrderState orderState,
            boolean needsReview,
            Instant createdAt,
            Instant paidAt,
            Instant fulfilledAt
    ) {
    }

    public record OrderLineSummaryRow(
            int lineCount,
            ProductType firstProductType,
            UUID firstExamId,
            UUID firstBundleId,
            String firstProductCode,
            String firstProductName,
            long totalListPriceVnd
    ) {
    }

    public record LineGrantFreeAttempts(
            UUID orderLineId,
            UUID examId,
            int freeAttempts
    ) {
    }

    public record PagedOrderRows(List<OrderRow> rows, long totalItems) {
    }

    public record BuyerSummaryRow(
            UUID userId,
            String username,
            String fullName,
            int purchaseCount,
            Instant lastPaidAt
    ) {
    }

    public record PagedBuyerRows(List<BuyerSummaryRow> rows, long totalItems) {
    }

    public record BuyerEntitlementCounters(
            int attemptsTotal,
            int attemptsUsed,
            int attemptsReserved,
            int attemptsRevoked,
            int attemptsRemaining
    ) {
        public static BuyerEntitlementCounters zero() {
            return new BuyerEntitlementCounters(0, 0, 0, 0, 0);
        }
    }
}
