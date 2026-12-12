package vn.unicom.thi360.commerce.refund.application;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import vn.unicom.thi360.commerce.pricing.Apportion;

public final class UnitRefundAllocator {

    public record Share(UUID unitId, long amountVnd) {
    }

    private UnitRefundAllocator() {
    }

    public static List<Share> allocateReturn(List<UUID> unitIdsDesc, long amountVnd, Map<UUID, Long> balances) {
        Objects.requireNonNull(unitIdsDesc, "unitIdsDesc must not be null");
        Objects.requireNonNull(balances, "balances must not be null");
        if (amountVnd < 0L) {
            throw new IllegalArgumentException("amountVnd must be >= 0");
        }
        long remaining = amountVnd;
        List<Share> shares = new ArrayList<>(unitIdsDesc.size());
        for (UUID unitId : unitIdsDesc) {
            long balance = balances.getOrDefault(unitId, 0L);
            if (balance < 0L) {
                throw new IllegalStateException("Negative balance for unit " + unitId + ": " + balance);
            }
            if (remaining == 0L || balance == 0L) {
                continue;
            }
            long share = Math.min(balance, remaining);
            shares.add(new Share(unitId, share));
            remaining -= share;
        }
        if (remaining > 0L) {
            throw new IllegalStateException("Returned unit balances (" + (amountVnd - remaining)
                    + ") are less than refund amount (" + amountVnd + ")");
        }
        return List.copyOf(shares);
    }

    public static List<Share> allocateAmount(long amountVnd, Map<UUID, Long> orderedBalances) {
        Objects.requireNonNull(orderedBalances, "orderedBalances must not be null");
        if (amountVnd < 0L) {
            throw new IllegalArgumentException("amountVnd must be >= 0");
        }
        if (amountVnd == 0L || orderedBalances.isEmpty()) {
            return List.of();
        }
        int n = orderedBalances.size();
        UUID[] unitIds = new UUID[n];
        long[] weights = new long[n];
        long totalBalance = 0L;
        int idx = 0;
        for (Map.Entry<UUID, Long> entry : orderedBalances.entrySet()) {
            long balance = entry.getValue();
            if (balance < 0L) {
                throw new IllegalStateException("Negative balance for unit " + entry.getKey() + ": " + balance);
            }
            unitIds[idx] = entry.getKey();
            weights[idx] = balance;
            totalBalance += balance;
            idx++;
        }
        if (totalBalance == 0L) {
            return List.of();
        }
        long[] apportioned = Apportion.largestRemainder(amountVnd, weights);
        List<Share> shares = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            if (apportioned[i] > 0L) {
                shares.add(new Share(unitIds[i], apportioned[i]));
            }
        }
        return List.copyOf(shares);
    }
}
