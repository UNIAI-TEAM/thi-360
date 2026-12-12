package vn.unicom.thi360.commerce.pricing.cart;

import java.util.Objects;
import java.util.UUID;

public sealed interface VoucherOutcome
        permits VoucherOutcome.None, VoucherOutcome.Applied, VoucherOutcome.NotBetter, VoucherOutcome.MinSubtotal {

    enum Plan {
        K,
        M
    }

    record None() implements VoucherOutcome {
    }

    record Applied(UUID id, String code, long discountVnd, Plan plan) implements VoucherOutcome {

        public Applied {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(code, "code");
            Objects.requireNonNull(plan, "plan");
            if (discountVnd <= 0L) {
                throw new IllegalArgumentException("discountVnd must be > 0");
            }
        }
    }

    record NotBetter() implements VoucherOutcome {
    }

    record MinSubtotal(long shortfallVnd) implements VoucherOutcome {

        public MinSubtotal {
            if (shortfallVnd <= 0L) {
                throw new IllegalArgumentException("shortfallVnd must be > 0");
            }
        }
    }
}
