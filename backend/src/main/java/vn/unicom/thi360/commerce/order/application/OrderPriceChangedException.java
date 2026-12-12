package vn.unicom.thi360.commerce.order.application;

import java.util.Objects;
import vn.unicom.thi360.commerce.pricing.cart.api.CartQuote;

public class OrderPriceChangedException extends RuntimeException {

    private final CartQuote quote;

    public OrderPriceChangedException(CartQuote quote) {
        super("PRICE_CHANGED");
        this.quote = Objects.requireNonNull(quote, "quote must not be null");
    }

    public CartQuote quote() {
        return quote;
    }
}
