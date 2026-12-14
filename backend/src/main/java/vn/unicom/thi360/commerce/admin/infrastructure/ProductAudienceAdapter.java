package vn.unicom.thi360.commerce.admin.infrastructure;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import vn.unicom.thi360.commerce.spi.ProductAudiencePort;
import vn.unicom.thi360.commerce.spi.SaleProduct;

@Repository
public class ProductAudienceAdapter implements ProductAudiencePort {

    private static final int MAX_SEARCH_LIMIT = 100;

    private static final RowMapper<SaleProduct> PRODUCT_ROW_MAPPER = (rs, rowNum) -> new SaleProduct(
            SaleProduct.Type.valueOf(rs.getString("product_type")),
            rs.getObject("product_id", UUID.class),
            rs.getString("code"),
            rs.getString("name"));

    private final NamedParameterJdbcTemplate jdbc;

    public ProductAudienceAdapter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc);
    }

    @Override
    public Optional<SaleProduct> findOnSale(SaleProduct.Type type, UUID productId) {
        return findProduct(type, productId, true);
    }

    @Override
    public Optional<SaleProduct> findAny(SaleProduct.Type type, UUID productId) {
        return findProduct(type, productId, false);
    }

    @Override
    public List<SaleProduct> searchOnSale(String query, int limit) {
        if (limit <= 0) {
            return List.of();
        }
        int safeLimit = Math.min(limit, MAX_SEARCH_LIMIT);
        MapSqlParameterSource params = new MapSqlParameterSource("limit", safeLimit);
        String filter = "";
        String trimmed = query == null ? "" : query.strip();
        if (!trimmed.isEmpty()) {
            params.addValue("pattern", "%" + escapeLike(trimmed) + "%");
            filter = " AND (name ILIKE :pattern ESCAPE '\\' OR code ILIKE :pattern ESCAPE '\\')";
        }
        String sql = """
                SELECT product_type,
                       CASE WHEN product_type = 'EXAM' THEN exam_id ELSE bundle_id END AS product_id,
                       code,
                       name
                FROM commerce.storefront_product
                WHERE sale_state = 'ON_SALE'%s
                ORDER BY published_at DESC, id ASC
                LIMIT :limit
                """.formatted(filter);
        return jdbc.query(sql, params, PRODUCT_ROW_MAPPER);
    }

    @Override
    public List<UUID> buyerIds(SaleProduct.Type type, UUID productId) {
        if (type == null || productId == null) {
            return List.of();
        }
        MapSqlParameterSource params = new MapSqlParameterSource("productId", productId);
        String sql = switch (type) {
            case EXAM -> """
                    SELECT DISTINCT o.user_id
                    FROM commerce.purchase_order_item i
                    JOIN commerce.purchase_order_line l ON l.id = i.order_line_id
                    JOIN commerce.purchase_order o ON o.id = l.order_id
                    WHERE i.exam_id = :productId
                      AND o.state IN ('PAID', 'FULFILLED')
                      AND COALESCE((
                          SELECT SUM(r.units)
                          FROM commerce.order_line_return r
                          WHERE r.line_id = l.id
                            AND r.state = 'COMPLETED'
                      ), 0) < l.quantity
                    ORDER BY o.user_id ASC
                    """;
            case BUNDLE -> """
                    SELECT DISTINCT o.user_id
                    FROM commerce.purchase_order_line l
                    JOIN commerce.purchase_order o ON o.id = l.order_id
                    WHERE l.product_type = 'BUNDLE'
                      AND l.bundle_id = :productId
                      AND o.state IN ('PAID', 'FULFILLED')
                      AND COALESCE((
                          SELECT SUM(r.units)
                          FROM commerce.order_line_return r
                          WHERE r.line_id = l.id
                            AND r.state = 'COMPLETED'
                      ), 0) < l.quantity
                    ORDER BY o.user_id ASC
                    """;
        };
        return jdbc.query(sql, params, (rs, rowNum) -> rs.getObject("user_id", UUID.class));
    }

    private Optional<SaleProduct> findProduct(SaleProduct.Type type, UUID productId, boolean onlyOnSale) {
        if (type == null || productId == null) {
            return Optional.empty();
        }
        String idColumn = type == SaleProduct.Type.EXAM ? "exam_id" : "bundle_id";
        String saleClause = onlyOnSale ? " AND sale_state = 'ON_SALE'" : "";
        String sql = """
                SELECT product_type,
                       %s AS product_id,
                       code,
                       name
                FROM commerce.storefront_product
                WHERE product_type = :productType
                  AND %s = :productId%s
                LIMIT 1
                """.formatted(idColumn, idColumn, saleClause);
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("productType", type.name())
                .addValue("productId", productId);
        List<SaleProduct> rows = jdbc.query(sql, params, PRODUCT_ROW_MAPPER);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    private static String escapeLike(String value) {
        return value
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
    }
}
