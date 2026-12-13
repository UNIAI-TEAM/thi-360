package vn.unicom.thi360.commerce.admin.infrastructure;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import vn.unicom.thi360.commerce.spi.ProductAudiencePort;
import vn.unicom.thi360.commerce.spi.SaleProduct;

@Repository
public class ProductAudienceAdapter implements ProductAudiencePort {

    private final NamedParameterJdbcTemplate jdbc;

    public ProductAudienceAdapter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc);
    }

    @Override
    public Optional<SaleProduct> findOnSale(SaleProduct.Type type, UUID productId) {
        return Optional.empty();
    }

    @Override
    public Optional<SaleProduct> findAny(SaleProduct.Type type, UUID productId) {
        return Optional.empty();
    }

    @Override
    public List<SaleProduct> searchOnSale(String query, int limit) {
        return List.of();
    }

    @Override
    public List<UUID> buyerIds(SaleProduct.Type type, UUID productId) {
        return List.of();
    }
}
