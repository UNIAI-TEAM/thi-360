package vn.unicom.thi360.shared.ids;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Objects;
import java.util.function.Predicate;

/**
 * Sinh mã ngắn đọc được dạng {@code <prefix> + yyMMdd + 6 ký tự [A-Z0-9]} (giờ Việt Nam UTC+7),
 * dùng chung cho đơn hàng ({@code DH…}), phiếu hỗ trợ ({@code HT…}) và sự cố ({@code SC…}).
 */
public final class ShortCodeGenerator {

    public static final ZoneId VIETNAM_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter DATE_PREFIX_FMT = DateTimeFormatter.ofPattern("yyMMdd");
    private static final char[] ALPHANUM = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789".toCharArray();
    private static final int SUFFIX_LENGTH = 6;
    private static final int MAX_ATTEMPTS = 20;
    private static final SecureRandom RANDOM = new SecureRandom();

    private ShortCodeGenerator() {}

    public static String generate(String prefix, Clock clock, Predicate<String> exists) {
        Objects.requireNonNull(prefix, "prefix must not be null");
        Objects.requireNonNull(clock, "clock must not be null");
        Objects.requireNonNull(exists, "exists must not be null");
        String datePart = DATE_PREFIX_FMT.format(clock.instant().atZone(VIETNAM_ZONE));
        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            String candidate = prefix + datePart + randomSuffix();
            if (!exists.test(candidate)) {
                return candidate;
            }
        }
        throw new IllegalStateException(
                "Unable to generate unique code with prefix " + prefix + " after " + MAX_ATTEMPTS + " attempts");
    }

    private static String randomSuffix() {
        char[] buf = new char[SUFFIX_LENGTH];
        for (int i = 0; i < SUFFIX_LENGTH; i++) {
            buf[i] = ALPHANUM[RANDOM.nextInt(ALPHANUM.length)];
        }
        return new String(buf);
    }
}
