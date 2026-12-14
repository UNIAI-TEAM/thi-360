package vn.unicom.thi360.commerce.entitlement.access.infrastructure;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import vn.unicom.thi360.commerce.entitlement.access.api.MyExamBundleRef;
import vn.unicom.thi360.commerce.order.domain.ProductType;
import vn.unicom.thi360.commerce.storefront.application.StorefrontProjector;
import vn.unicom.thi360.commerce.storefront.domain.SaleState;
import vn.unicom.thi360.shared.storage.FocusPoint;

/**
 * Plain SQL reads of {@code exam-access} and {@code /me/exams} (TM 10.2, TM 12): the storefront projection (product code,
 * sale state, prebuilt card) and the entitlement tables of CM-4a. Both live in schema {@code commerce}, so one module
 * owns every table read here; nothing is written.
 */
@Repository
public class ExamAccessReadRepository {

    private final JdbcTemplate jdbc;

    public ExamAccessReadRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** The storefront products (both single exams and bundles, TM 10.2 & 16.4) whose normalised code is in the list. */
    public List<ProductRef> findProductsByCodes(Collection<String> normalizedCodes) {
        if (normalizedCodes.isEmpty()) {
            return List.of();
        }
        return jdbc.query(PRODUCT_SELECT + " WHERE code_normalized = ANY (?)",
                ps -> ps.setArray(1, ps.getConnection().createArrayOf("text", normalizedCodes.toArray())),
                (rs, row) -> product(rs));
    }

    /** Purchased bundles containing each exam for {@code userId}, keyed by exam ID (TM 16.4). */
    public Map<UUID, List<MyExamBundleRef>> findPurchasedBundlesByUser(UUID userId) {
        Map<UUID, List<MyExamBundleRef>> result = new HashMap<>();
        jdbc.query("""
                SELECT latest_bundles.exam_id,
                       latest_bundles.bundle_id,
                       latest_bundles.product_code,
                       latest_bundles.product_name,
                       sp.cover_asset_id,
                       sp.cover_focus_x,
                       sp.cover_focus_y
                FROM (
                    SELECT DISTINCT ON (i.exam_id, l.bundle_id)
                           i.exam_id,
                           l.bundle_id,
                           l.product_code,
                           l.product_name
                    FROM commerce.purchase_order o
                    JOIN commerce.purchase_order_line l ON l.order_id = o.id
                    JOIN commerce.purchase_order_item i ON i.order_id = o.id
                         AND (i.order_line_id = l.id OR (i.order_line_id IS NULL AND l.position = 1))
                    WHERE o.user_id = ?
                      AND l.product_type = 'BUNDLE'
                      AND l.bundle_id IS NOT NULL
                      AND o.state IN ('PAID', 'FULFILLED')
                    ORDER BY i.exam_id, l.bundle_id, o.paid_at DESC NULLS LAST, o.created_at DESC, o.id DESC, l.position ASC
                ) latest_bundles
                LEFT JOIN commerce.storefront_product sp ON sp.bundle_id = latest_bundles.bundle_id
                ORDER BY latest_bundles.product_code ASC, latest_bundles.bundle_id ASC
                """,
                rs -> {
                    UUID examId = rs.getObject("exam_id", UUID.class);
                    UUID coverAssetId = rs.getObject("cover_asset_id", UUID.class);
                    String coverUrl = coverAssetId == null
                            ? null
                            : StorefrontProjector.COVER_URL_PREFIX + coverAssetId;
                    FocusPoint coverFocus = FocusPoint.forDisplay(
                            FocusPoint.ofNullable(
                                    rs.getBigDecimal("cover_focus_x"),
                                    rs.getBigDecimal("cover_focus_y")),
                            coverAssetId != null);
                    MyExamBundleRef ref = new MyExamBundleRef(
                            rs.getObject("bundle_id", UUID.class),
                            rs.getString("product_code"),
                            rs.getString("product_name"),
                            coverUrl,
                            coverFocus);
                    result.computeIfAbsent(examId, ignored -> new ArrayList<>()).add(ref);
                },
                userId);
        return result;
    }

    /** The exam products of these exams. */
    public List<ProductRef> findProductsByExamIds(Collection<UUID> examIds) {
        if (examIds.isEmpty()) {
            return List.of();
        }
        return jdbc.query(PRODUCT_SELECT + " WHERE product_type = 'EXAM' AND exam_id = ANY (?)",
                ps -> ps.setArray(1, ps.getConnection().createArrayOf("uuid", examIds.toArray())),
                (rs, row) -> product(rs));
    }

    /** Every purchase or class entitlement of the account (TM 12, UNI-2774), oldest first. */
    public List<EntitlementRow> findEntitlements(UUID userId) {
        return jdbc.query("""
                SELECT id, exam_id, source, source_ref, attempts_total, attempts_used, attempts_reserved, attempts_revoked
                FROM commerce.entitlement
                WHERE user_id = ? AND source IN ('PURCHASE', 'CLASS')
                ORDER BY created_at, id
                """, (rs, row) -> entitlementRow(rs), userId);
    }

    private static EntitlementRow entitlementRow(java.sql.ResultSet rs) throws SQLException {
        return new EntitlementRow(
                rs.getObject("id", UUID.class),
                rs.getObject("exam_id", UUID.class),
                rs.getString("source"),
                rs.getObject("source_ref", UUID.class),
                rs.getInt("attempts_total"),
                rs.getInt("attempts_used"),
                rs.getInt("attempts_reserved"),
                rs.getInt("attempts_revoked"));
    }

    private static final String PRODUCT_SELECT = """
            SELECT product_type, exam_id, bundle_id, code, code_normalized, sale_state, card::text AS card,
                   detail::text AS detail
            FROM commerce.storefront_product""";

    private static ProductRef product(java.sql.ResultSet rs) throws SQLException {
        return new ProductRef(
                ProductType.valueOf(rs.getString("product_type")),
                rs.getObject("exam_id", UUID.class),
                rs.getObject("bundle_id", UUID.class),
                rs.getString("code"),
                rs.getString("code_normalized"),
                SaleState.valueOf(rs.getString("sale_state")),
                rs.getString("card"),
                rs.getString("detail"));
    }

    /** One storefront row: the product code of an exam or bundle, sale state, prebuilt card JSON, and detail JSON. */
    public record ProductRef(
            ProductType productType,
            UUID examId,
            UUID bundleId,
            String code,
            String codeNormalized,
            SaleState saleState,
            String card,
            String detail) {
        public ProductRef(UUID examId, String code, String codeNormalized, SaleState saleState, String card) {
            this(ProductType.EXAM, examId, null, code, codeNormalized, saleState, card, null);
        }
    }

    public record EntitlementRow(
            UUID id,
            UUID examId,
            String source,
            UUID sourceRef,
            int attemptsTotal,
            int attemptsUsed,
            int attemptsReserved,
            int attemptsRevoked) {

        public EntitlementRow(
                UUID id,
                UUID examId,
                int attemptsTotal,
                int attemptsUsed,
                int attemptsReserved,
                int attemptsRevoked) {
            this(id, examId, "PURCHASE", null, attemptsTotal, attemptsUsed, attemptsReserved, attemptsRevoked);
        }

        public int attemptsLeft() {
            return attemptsTotal - attemptsUsed - attemptsReserved - attemptsRevoked;
        }
    }
}
