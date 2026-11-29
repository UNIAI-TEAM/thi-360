package vn.unicom.thi360.shared.metrics;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Soát nhãn của một bản scrape Prometheus (AC-45): không nhãn nào mang UUID, địa chỉ IPv4, giá trị định danh hay
 * chuỗi cấm (ví dụ {@code host:port} của Redis). Trả danh sách vi phạm để test in ra đủ, không dừng ở dòng đầu.
 */
public final class MetricLabelAudit {

    private static final Pattern SAMPLE = Pattern.compile("^([a-zA-Z_:][a-zA-Z0-9_:]*)(\\{(.*)})? (\\S+)$");
    private static final Pattern LABEL = Pattern.compile("([a-zA-Z_][a-zA-Z0-9_]*)=\"((?:[^\"\\\\]|\\\\.)*)\"");
    private static final Pattern UUID_LIKE =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
    private static final Pattern IPV4 = Pattern.compile("\\b(?:\\d{1,3}\\.){3}\\d{1,3}\\b");

    /**
     * Nhãn là định danh bản build của JVM do Micrometer đọc từ {@code java.runtime.version}: một JDK có thể có
     * phiên bản bốn phần (ví dụ {@code 21.0.13.1+2-LTS} của Temurin trên runner CI) trông như IPv4. Chỉ bỏ phép dò
     * IPv4 cho đúng các nhãn này; phép dò UUID, định danh và chuỗi cấm vẫn áp dụng.
     */
    private static final Map<String, Set<String>> IPV4_EXEMPT_LABELS =
            Map.of("jvm_info", Set.of("version", "runtime", "vendor"));

    private MetricLabelAudit() {
    }

    public static List<String> violations(
            String scrape, Collection<String> identifiers, Collection<String> forbiddenSubstrings) {
        List<String> found = new ArrayList<>();
        for (String sample : scrape.lines().filter(l -> !l.startsWith("#") && !l.isBlank()).toList()) {
            Matcher matcher = SAMPLE.matcher(sample);
            if (!matcher.matches()) {
                found.add("unparsable sample: " + sample);
                continue;
            }
            Set<String> ipv4Exempt = IPV4_EXEMPT_LABELS.getOrDefault(matcher.group(1), Set.of());
            Matcher label = LABEL.matcher(matcher.group(3) == null ? "" : matcher.group(3));
            while (label.find()) {
                String key = label.group(1);
                String value = label.group(2);
                if (UUID_LIKE.matcher(value).find()) {
                    found.add("UUID in " + sample);
                }
                if (!ipv4Exempt.contains(key) && IPV4.matcher(value).find()) {
                    found.add("IPv4 in " + sample);
                }
                if (identifiers.contains(value)) {
                    found.add("identifier in " + sample);
                }
                for (String forbidden : forbiddenSubstrings) {
                    if (value.contains(forbidden)) {
                        found.add("'" + forbidden + "' in " + sample);
                    }
                }
            }
        }
        return found;
    }
}
