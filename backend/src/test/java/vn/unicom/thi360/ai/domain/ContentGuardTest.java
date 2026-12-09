package vn.unicom.thi360.ai.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ContentGuardTest {

    @ParameterizedTest
    @ValueSource(strings = {
        "Vì dãy cấp số cộng có công sai d = 3 nên \\(u_5 = 2 + 4 \\cdot 3 = 14\\).",
        "Tổng n số hạng đầu là \\[S_n = \\frac{n(n+1)}{2}\\].",
        "Với \\(0 < x < 1\\) và \\(a<b\\) nhưng \\(c>d\\), bất đẳng thức đúng.",
        "Giá trị x < 5 và y > 3 nên phương án B đúng.",
        "Plain English explanation without markup or links."
    })
    void allowsPlainTextAndLatexFormulas(String text) {
        assertThat(ContentGuard.isSafeText(text)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "<script>alert(1)</script>",
        "Xem thêm <a href=\"https://example.com\">tại đây</a>",
        "Đáp án có <b>in đậm</b>",
        "Ảnh <img src=x onerror=alert(1)>",
        "<svg/onload=alert(1)>",
        "Ngắt dòng <br/>",
        "<!-- comment -->",
        "Mở https://evil.test/steal để xem",
        "Truy cập http://example.org/answer",
        "Xem tại www.example.com/solution",
        "Xem:www.example.com/solution",
        "Bấm javascript:alert(1)",
        "JAVASCRIPT : void(0)",
        "data:text/html,<script>alert(1)</script>",
        "\\(<script>alert(1)</script>\\)"
    })
    void rejectsHtmlTagsUrlsAndJavascriptSchemes(String unsafe) {
        assertThat(ContentGuard.isSafeText(unsafe)).isFalse();
    }

    @Test
    void recursivelyChecksNestedMapsAndLists() {
        Map<String, Object> safe = Map.of(
                "whyCorrect", "Vì \\(x = 5\\).",
                "parts", List.of(Map.of("label", "a", "note", "Đúng vì \\(a<b\\) và \\(c>d\\)")),
                "count", 2);
        assertThat(ContentGuard.isSafeContent(safe)).isTrue();

        Map<String, Object> unsafeNested = Map.of(
                "whyCorrect", "Vì \\(x = 5\\).",
                "parts", List.of(Map.of("label", "a", "note", "Xem https://example.test")));
        assertThat(ContentGuard.isSafeContent(unsafeNested)).isFalse();
    }
}
