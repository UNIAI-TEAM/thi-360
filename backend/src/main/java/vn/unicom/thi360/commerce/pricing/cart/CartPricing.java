package vn.unicom.thi360.commerce.pricing.cart;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

public record CartPricing(
        List<UnitPrice> units,
        VoucherOutcome voucher,
        long listVnd,
        long promotionVnd,
        long voucherVnd,
        long amountDueVnd,
        Map<UUID, Integer> autoUnitsUsed,
        String fingerprint
) {

    public CartPricing {
        units = units == null ? List.of() : List.copyOf(units);
        Objects.requireNonNull(voucher, "voucher");
        autoUnitsUsed = autoUnitsUsed == null ? Map.of() : Map.copyOf(autoUnitsUsed);
        Objects.requireNonNull(fingerprint, "fingerprint");
    }
}
