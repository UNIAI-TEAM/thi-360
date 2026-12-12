package vn.unicom.thi360.commerce.order.application;

import java.util.Objects;

public class OrderProductUnavailableException extends RuntimeException {

    private final String productCode;

    public OrderProductUnavailableException(String productCode) {
        super("PRODUCT_UNAVAILABLE");
        this.productCode = Objects.requireNonNull(productCode, "productCode must not be null");
    }

    public String productCode() {
        return productCode;
    }
}
