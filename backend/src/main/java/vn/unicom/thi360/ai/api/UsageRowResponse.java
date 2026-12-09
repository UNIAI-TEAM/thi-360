package vn.unicom.thi360.ai.api;

import java.math.BigDecimal;
import vn.unicom.thi360.ai.domain.UsageFeature;

public record UsageRowResponse(
        UsageFeature usageFeature,
        String model,
        long calls,
        Long inputTokens,
        Long outputTokens,
        long unknownTokenCalls,
        long audioCalls,
        BigDecimal audioSeconds,
        long audioUnreadableCalls) {
}
