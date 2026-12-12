package vn.unicom.thi360.commerce.pricing.cart;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

public final class QuoteFingerprint {

    private QuoteFingerprint() {
    }

    public record FingerprintLine(
            int position,
            String productCode,
            int versionNo,
            int quantity,
            List<FingerprintUnit> units
    ) {

        public FingerprintLine {
            Objects.requireNonNull(productCode, "productCode");
            units = units == null ? List.of() : List.copyOf(units);
        }
    }

    public record FingerprintUnit(
            int ordinal,
            long listPriceVnd,
            UUID promotionId,
            long promotionDiscountVnd,
            long voucherDiscountVnd
    ) {
    }

    public static String of(List<FingerprintLine> lines, UUID voucherId, String voucherCode) {
        StringBuilder sb = new StringBuilder(256);
        if (lines != null) {
            List<FingerprintLine> orderedLines = lines.stream()
                    .sorted(Comparator.comparingInt(FingerprintLine::position))
                    .toList();
            for (FingerprintLine line : orderedLines) {
                sb.append("L:")
                        .append(line.position()).append('|')
                        .append(line.productCode().trim().toLowerCase(Locale.ROOT)).append('|')
                        .append(line.versionNo()).append('|')
                        .append(line.quantity()).append('\n');
                List<FingerprintUnit> orderedUnits = line.units().stream()
                        .sorted(Comparator.comparingInt(FingerprintUnit::ordinal))
                        .toList();
                for (FingerprintUnit unit : orderedUnits) {
                    sb.append("U:")
                            .append(unit.ordinal()).append('|')
                            .append(unit.listPriceVnd()).append('|')
                            .append(unit.promotionId() == null ? "" : unit.promotionId()).append('|')
                            .append(unit.promotionDiscountVnd()).append('|')
                            .append(unit.voucherDiscountVnd()).append('\n');
                }
            }
        }
        String normalizedVoucherCode = voucherCode == null ? "" : voucherCode.trim().toLowerCase(Locale.ROOT);
        if (voucherId != null || !normalizedVoucherCode.isEmpty()) {
            sb.append("V:")
                    .append(voucherId == null ? "" : voucherId).append('|')
                    .append(normalizedVoucherCode).append('\n');
        }
        return sha256Hex(sb.toString());
    }

    private static String sha256Hex(String canonical) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }
}
