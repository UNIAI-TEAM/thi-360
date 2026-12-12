package vn.unicom.thi360.commerce.order.infrastructure;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import vn.unicom.thi360.commerce.order.domain.ProductType;
import vn.unicom.thi360.commerce.storefront.domain.SaleState;
import vn.unicom.thi360.commerce.storefront.infrastructure.StorefrontProductRepository.StoredProduct;

/**
 * Truy vấn và khóa dòng {@code commerce.storefront_product} phục vụ luồng tạo đơn và tiếp tục thanh toán
 * mà không sửa mã nguồn gói {@code commerce.storefront}.
 */
@Repository
public class StorefrontProductLockRepository {

    private static final String BASE_SELECT = """
            SELECT id, exam_id, exam_item_id, code, name, sale_state, version_no,
                   list_price_vnd, attempts_granted, card::text, detail::text,
                   product_type, bundle_id
            FROM commerce.storefront_product
            WHERE code_normalized = ?
            """;

    private static final String BATCH_SELECT = """
            SELECT id, exam_id, exam_item_id, code, code_normalized, name, sale_state, version_no,
                   list_price_vnd, attempts_granted, card::text, detail::text,
                   product_type, bundle_id
            FROM commerce.storefront_product
            WHERE code_normalized = ANY(?)
            """;

    private final JdbcTemplate jdbcTemplate;

    public StorefrontProductLockRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate);
    }

    public void lockUserPendingScope(UUID userId) {
        Objects.requireNonNull(userId, "userId must not be null");
        jdbcTemplate.query(
                "SELECT pg_advisory_xact_lock(hashtext('order.pending'), hashtext(?))",
                rs -> null,
                userId.toString());
    }

    public Optional<StoredProduct> lockByNormalizedCode(String codeNormalized) {
        if (codeNormalized == null || codeNormalized.isBlank()) {
            return Optional.empty();
        }
        List<StoredProduct> rows = jdbcTemplate.query(BASE_SELECT + " FOR UPDATE", this::mapRow, codeNormalized);
        return rows.stream().findFirst();
    }

    public Map<String, StoredProduct> lockByNormalizedCodesInOrder(Collection<String> normalizedCodes) {
        return queryByNormalizedCodes(normalizedCodes, BATCH_SELECT + " ORDER BY id ASC FOR UPDATE");
    }

    public Map<String, StoredProduct> findByNormalizedCodes(Collection<String> normalizedCodes) {
        return queryByNormalizedCodes(normalizedCodes, BATCH_SELECT);
    }

    public Optional<StoredProduct> findByNormalizedCode(String codeNormalized) {
        if (codeNormalized == null || codeNormalized.isBlank()) {
            return Optional.empty();
        }
        List<StoredProduct> rows = jdbcTemplate.query(BASE_SELECT, this::mapRow, codeNormalized);
        return rows.stream().findFirst();
    }

    public List<UUID> findReservedPromotionIdsByOrderId(UUID orderId) {
        if (orderId == null) {
            return List.of();
        }
        return jdbcTemplate.queryForList("""
                SELECT promotion_id FROM commerce.promotion_redemption
                WHERE order_id = ? AND state = 'RESERVED'
                ORDER BY promotion_id ASC
                """, UUID.class, orderId);
    }

    private Map<String, StoredProduct> queryByNormalizedCodes(Collection<String> normalizedCodes, String sql) {
        if (normalizedCodes == null || normalizedCodes.isEmpty()) {
            return Map.of();
        }
        List<String> distinct = normalizedCodes.stream()
                .filter(c -> c != null && !c.isBlank())
                .distinct()
                .toList();
        if (distinct.isEmpty()) {
            return Map.of();
        }
        Map<String, StoredProduct> result = new LinkedHashMap<>(distinct.size());
        jdbcTemplate.query(
                con -> {
                    PreparedStatement ps = con.prepareStatement(sql);
                    ps.setArray(1, con.createArrayOf("text", distinct.toArray(String[]::new)));
                    return ps;
                },
                rs -> {
                    StoredProduct product = mapRow(rs, 0);
                    result.put(rs.getString("code_normalized"), product);
                });
        return result;
    }

    /** Khóa tập khuyến mãi theo thứ tự UUID tăng dần toàn cục (PostgreSQL unsigned 128-bit) để tránh deadlock (plan B2). */
    public List<UUID> lockPromotionsInOrder(Collection<UUID> promotionIds) {
        return List.copyOf(lockPromotionsInOrderWithRevisions(promotionIds).keySet());
    }

    /**
     * Khóa tập khuyến mãi theo thứ tự UUID tăng dần toàn cục (PostgreSQL unsigned 128-bit)
     * và trả về map {@code promotionId -> revision} đã chốt dưới khóa {@code FOR UPDATE}.
     */
    public Map<UUID, Long> lockPromotionsInOrderWithRevisions(Collection<UUID> promotionIds) {
        if (promotionIds == null || promotionIds.isEmpty()) {
            return Map.of();
        }
        List<UUID> distinct = promotionIds.stream()
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (distinct.isEmpty()) {
            return Map.of();
        }
        Map<UUID, Long> locked = new LinkedHashMap<>(distinct.size());
        jdbcTemplate.query(
                con -> {
                    PreparedStatement ps = con.prepareStatement(
                            "SELECT id, revision FROM commerce.promotion WHERE id = ANY(?) ORDER BY id ASC FOR UPDATE");
                    ps.setArray(1, con.createArrayOf("uuid", distinct.toArray(UUID[]::new)));
                    return ps;
                },
                rs -> {
                    locked.put(rs.getObject("id", UUID.class), rs.getLong("revision"));
                });
        return locked;
    }

    private StoredProduct mapRow(ResultSet rs, int rowNum) throws SQLException {
        return new StoredProduct(
                rs.getObject("id", UUID.class),
                rs.getObject("exam_id", UUID.class),
                rs.getObject("exam_item_id", UUID.class),
                rs.getString("code"),
                rs.getString("name"),
                SaleState.valueOf(rs.getString("sale_state")),
                rs.getInt("version_no"),
                rs.getLong("list_price_vnd"),
                rs.getInt("attempts_granted"),
                rs.getString("card"),
                rs.getString("detail"),
                ProductType.valueOf(rs.getString("product_type")),
                rs.getObject("bundle_id", UUID.class));
    }
}
