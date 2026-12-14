package vn.unicom.thi360.commerce.spi;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ProductAudiencePort {

    Optional<SaleProduct> findOnSale(SaleProduct.Type type, UUID productId);

    Optional<SaleProduct> findAny(SaleProduct.Type type, UUID productId);

    List<SaleProduct> searchOnSale(String query, int limit);

    List<UUID> buyerIds(SaleProduct.Type type, UUID productId);
}
