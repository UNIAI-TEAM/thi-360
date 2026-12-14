package vn.unicom.thi360.notification.announcement.domain;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import vn.unicom.thi360.commerce.spi.SaleProduct;

public sealed interface Audience permits Audience.AllStudents, Audience.Buyers, Audience.Selected {

    record AllStudents() implements Audience {
    }

    record Buyers(SaleProduct.Type productType, UUID productId) implements Audience {
        public Buyers {
            Objects.requireNonNull(productType, "productType must not be null");
            Objects.requireNonNull(productId, "productId must not be null");
        }
    }

    record Selected(List<UUID> userIds) implements Audience {
        public Selected {
            Objects.requireNonNull(userIds, "userIds must not be null");
            userIds = List.copyOf(userIds);
        }
    }
}
