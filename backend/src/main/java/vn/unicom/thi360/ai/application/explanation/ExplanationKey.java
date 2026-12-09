package vn.unicom.thi360.ai.application.explanation;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;
import java.util.UUID;
import vn.unicom.thi360.attempt.spi.ExplanationSourcePort.Outcome;

public final class ExplanationKey {

    private ExplanationKey() {}

    public static String resultKey(ExplanationContext context) {
        Objects.requireNonNull(context, "context must not be null");
        return resultKey(
                context.itemId(),
                context.locale(),
                context.outcome(),
                context.canonicalGradingDetailJson(),
                context.canonicalAnswerJson());
    }

    public static String resultKey(
            UUID itemId,
            String locale,
            Outcome outcome,
            String canonicalGradingDetailJson,
            String canonicalAnswerJson) {
        Objects.requireNonNull(itemId, "itemId must not be null");
        String normLocale = ExplanationContext.normalizeLocale(locale);
        String outcomeName = outcome == null ? "" : outcome.name();
        String detail = canonicalGradingDetailJson == null ? "" : canonicalGradingDetailJson;
        String answer = canonicalAnswerJson == null ? "" : canonicalAnswerJson;
        String payload = itemId + "|" + normLocale + "|" + outcomeName + "|" + detail + "|" + answer;
        return sha256Hex(payload);
    }

    public static String fingerprint(ExplanationContext context) {
        Objects.requireNonNull(context, "context must not be null");
        return fingerprint(
                context.outcome(),
                context.canonicalGradingDetailJson(),
                context.canonicalAnswerJson());
    }

    public static String fingerprint(
            Outcome outcome, String canonicalGradingDetailJson, String canonicalAnswerJson) {
        String outcomeName = outcome == null ? "" : outcome.name();
        String detail = canonicalGradingDetailJson == null ? "" : canonicalGradingDetailJson;
        String answer = canonicalAnswerJson == null ? "" : canonicalAnswerJson;
        return sha256Hex(outcomeName + "|" + detail + "|" + answer);
    }

    private static String sha256Hex(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
