package vn.unicom.thi360.notification.announcement.domain;

import java.util.regex.Pattern;

public final class UnicodeText {

    private static final Pattern EDGE_WHITESPACE =
            Pattern.compile("^[\\p{IsWhite_Space}]+|[\\p{IsWhite_Space}]+$");

    private UnicodeText() {
    }

    public static String trim(String value) {
        if (value == null) {
            return null;
        }
        return EDGE_WHITESPACE.matcher(value).replaceAll("");
    }

    public static int codePointLength(String value) {
        return value == null ? 0 : value.codePointCount(0, value.length());
    }
}
