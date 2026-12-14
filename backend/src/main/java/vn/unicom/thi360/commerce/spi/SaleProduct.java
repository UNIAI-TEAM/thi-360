package vn.unicom.thi360.commerce.spi;

import java.util.Objects;
import java.util.UUID;

public record SaleProduct(
        Type type,
        UUID productId,
        String code,
        String name
) {
    public enum Type {
        EXAM,
        BUNDLE
    }

    public SaleProduct {
        Objects.requireNonNull(type, "type must not be null");
        Objects.requireNonNull(productId, "productId must not be null");
        Objects.requireNonNull(code, "code must not be null");
        Objects.requireNonNull(name, "name must not be null");
    }
}
