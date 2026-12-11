package vn.unicom.thi360.ai.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.text.Normalizer;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import vn.unicom.thi360.identity.spi.MaskIdentity;

class IdentityMaskTest {

    private static final MaskIdentity AN =
            new MaskIdentity("Nguyễn Văn An", "an@example.com", "an");

    static Stream<Arguments> maskingCases() {
        return Stream.of(
                Arguments.of(
                        "Full name and email in sentence",
                        AN,
                        "Em là Nguyễn Văn An, liên hệ an@example.com",
                        "Em là [đã ẩn], liên hệ [đã ẩn]"),
                Arguments.of(
                        "Uppercase Vietnamese full name",
                        AN,
                        "NGUYỄN VĂN AN",
                        "[đã ẩn]"),
                Arguments.of(
                        "Whole-word username replaces standalone word but keeps substring inside longer word",
                        AN,
                        "an toàn; an; ban",
                        "[đã ẩn] toàn; [đã ẩn]; ban"),
                Arguments.of(
                        "Email containing username is masked once as a whole string",
                        AN,
                        "an@example.com",
                        "[đã ẩn]"),
                Arguments.of(
                        "Email matches substring even when prefixed without whitespace",
                        AN,
                        "mailto:AN@EXAMPLE.COM!",
                        "mailto:[đã ẩn]!"),
                Arguments.of(
                        "NFD text is normalized to NFC before matching",
                        AN,
                        Normalizer.normalize("Em là Nguyễn Văn An, mail an@example.com", Normalizer.Form.NFD),
                        "Em là [đã ẩn], mail [đã ẩn]"),
                Arguments.of(
                        "NFD identity value matches NFC text",
                        new MaskIdentity(
                                Normalizer.normalize("Nguyễn Văn An", Normalizer.Form.NFD),
                                "an@example.com",
                                "an"),
                        "Tên em là nguyễn văn an.",
                        "Tên em là [đã ẩn]."),
                Arguments.of(
                        "Vietnamese D-stroke and diacritics case folding",
                        new MaskIdentity("Đặng Hữu Đức", "duc@example.com", "đức"),
                        "ĐẶNG HỮU ĐỨC viết bài; Đức trả lời; đừng nhầm với đức1 hay bổđức.",
                        "[đã ẩn] viết bài; [đã ẩn] trả lời; đừng nhầm với đức1 hay bổđức."),
                Arguments.of(
                        "Unicode letter/digit boundary excludes attached digits and accented letters but allows punctuation",
                        AN,
                        "an1 1an ban anh ăn đan (an) \"an\" an_test _an_",
                        "an1 1an ban anh ăn đan ([đã ẩn]) \"[đã ẩn]\" [đã ẩn]_test _[đã ẩn]_"),
                Arguments.of(
                        "Overlapping longer email takes precedence over shorter name/username",
                        new MaskIdentity("Văn An", "an@example.com", "an"),
                        "Văn an@example.com",
                        "Văn [đã ẩn]"),
                Arguments.of(
                        "Longer value replaced once without re-masking replacement text when username appears inside placeholder",
                        new MaskIdentity("Nguyễn Văn Ẩn", "an@example.com", "ẩn"),
                        "Em là Nguyễn Văn Ẩn, ẩn mình trong bài.",
                        "Em là [đã ẩn], [đã ẩn] mình trong bài."),
                Arguments.of(
                        "Existing placeholder in input is not masked inside when username matches inner word",
                        new MaskIdentity("Nguyễn Văn Ẩn", "an@example.com", "ẩn"),
                        "[đã ẩn]; ẩn",
                        "[đã ẩn]; [đã ẩn]"),
                Arguments.of(
                        "Existing NFD placeholder in input is preserved when username matches first inner word",
                        new MaskIdentity("Nguyễn Văn Đã", "da@example.com", "đã"),
                        Normalizer.normalize("[đã ẩn]; đã", Normalizer.Form.NFD),
                        "[đã ẩn]; [đã ẩn]"),
                Arguments.of(
                        "Rejected overlapping prefix does not skip valid whole-word match immediately after",
                        new MaskIdentity("an an", null, null),
                        "ban an an",
                        "ban [đã ẩn]"),
                Arguments.of(
                        "Regex metacharacters in email and username are treated literally",
                        new MaskIdentity("Trần B", "a.b+1@ex(a).com", "user.name+1"),
                        "Liên hệ a.b+1@ex(a).com hoặc user.name+1; không phải axb+1@ex(a).com.",
                        "Liên hệ [đã ẩn] hoặc [đã ẩn]; không phải axb+1@ex(a).com."),
                Arguments.of(
                        "Blank identity fields are ignored",
                        new MaskIdentity("  ", "", null),
                        "Bài làm bình thường.",
                        "Bài làm bình thường."));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("maskingCases")
    void masksIdentityValues(String label, MaskIdentity identity, String input, String expected) {
        assertThat(IdentityMask.mask(input, identity))
                .as("expected \"%s\"", expected)
                .isEqualTo(expected);
    }

    @Test
    void handlesNullAndEmptyInputs() {
        assertThat(IdentityMask.mask(null, AN)).isNull();
        assertThat(IdentityMask.mask("", AN)).isEmpty();
        assertThat(IdentityMask.mask("Nguyễn Văn An", null)).isEqualTo("Nguyễn Văn An");
    }
}
