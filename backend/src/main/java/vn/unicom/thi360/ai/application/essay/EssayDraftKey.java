package vn.unicom.thi360.ai.application.essay;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;
import vn.unicom.thi360.attempt.spi.EssayDraftSource;

public final class EssayDraftKey {

    private EssayDraftKey() {}

    public static String answerDigest(String answerText) {
        return sha256Hex(answerText == null ? "" : answerText);
    }

    public static String resultKey(EssayDraftSource source, int promptVersion, int schemaVersion) {
        Objects.requireNonNull(source, "source must not be null");
        String raw = source.itemId()
                + "|"
                + source.questionVersionNo()
                + "|"
                + answerDigest(source.answerText())
                + "|"
                + promptVersion
                + "|"
                + schemaVersion;
        return sha256Hex(raw);
    }

    private static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
