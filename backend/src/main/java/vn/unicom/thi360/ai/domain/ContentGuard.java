package vn.unicom.thi360.ai.domain;

import java.util.Collection;
import java.util.Map;
import java.util.regex.Pattern;

public final class ContentGuard {

    // Matches HTML tags including self-closing and slash-separated attributes while leaving LaTeX inequalities like \(a<b\) and \(c>d\) intact.
    private static final Pattern HTML_TAG = Pattern.compile(
            "<!--|</?[a-zA-Z][a-zA-Z0-9-]*(?:(?:\\s+|/)[a-zA-Z_:][-a-zA-Z0-9_:.]*(?:\\s*=\\s*(?:\"[^\"]*\"|'[^']*'|[^\\s\"'=<>`]+))?)*\\s*/?>");

    private static final Pattern UNCLOSED_DANGEROUS_TAG = Pattern.compile(
            "(?i)</?(?:script|iframe|object|embed|svg|style|form|meta|link)\\b");

    private static final Pattern URL_SCHEME = Pattern.compile("(?i)\\b(?:https?|ftp)://");

    private static final Pattern WWW_URL = Pattern.compile(
            "(?i)(?:^|[\\s(\\[{\"'`])www\\.[a-z0-9-]+(?:\\.[a-z0-9-]+)+");

    private static final Pattern DANGEROUS_URI = Pattern.compile(
            "(?i)(?:javascript|vbscript)\\s*:|data\\s*:\\s*text/html");

    private ContentGuard() {}

    public static boolean isSafeText(String text) {
        if (text == null) {
            return true;
        }
        return !HTML_TAG.matcher(text).find()
                && !UNCLOSED_DANGEROUS_TAG.matcher(text).find()
                && !URL_SCHEME.matcher(text).find()
                && !WWW_URL.matcher(text).find()
                && !DANGEROUS_URI.matcher(text).find();
    }

    public static boolean isSafeContent(Object value) {
        if (value == null) {
            return true;
        }
        if (value instanceof String s) {
            return isSafeText(s);
        }
        if (value instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (entry.getKey() instanceof String key && !isSafeText(key)) {
                    return false;
                }
                if (!isSafeContent(entry.getValue())) {
                    return false;
                }
            }
            return true;
        }
        if (value instanceof Collection<?> collection) {
            for (Object item : collection) {
                if (!isSafeContent(item)) {
                    return false;
                }
            }
            return true;
        }
        return true;
    }
}
