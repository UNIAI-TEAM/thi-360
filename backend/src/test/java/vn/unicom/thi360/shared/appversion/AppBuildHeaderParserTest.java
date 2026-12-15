package vn.unicom.thi360.shared.appversion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.util.Enumeration;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;

class AppBuildHeaderParserTest {

    @Test
    void parsesValidAndroidAndIosHeadersIncluding64BitBuilds() {
        MockHttpServletRequest androidReq = new MockHttpServletRequest();
        androidReq.addHeader(AppBuildHeaderParser.PLATFORM_HEADER, "ANDROID");
        androidReq.addHeader(AppBuildHeaderParser.BUILD_HEADER, "26121410");
        androidReq.addHeader(AppBuildHeaderParser.VERSION_HEADER, "1.0.2-rc.1+42");
        assertThat(AppBuildHeaderParser.parse(androidReq))
                .isEqualTo(AppBuild.of(AppBuild.Platform.ANDROID, 26121410L));

        MockHttpServletRequest iosReq = new MockHttpServletRequest();
        iosReq.addHeader(AppBuildHeaderParser.PLATFORM_HEADER, " ios ");
        iosReq.addHeader(AppBuildHeaderParser.BUILD_HEADER, String.valueOf(Long.MAX_VALUE));
        iosReq.addHeader(AppBuildHeaderParser.VERSION_HEADER, "1.0.2");
        assertThat(AppBuildHeaderParser.parse(iosReq))
                .isEqualTo(AppBuild.of(AppBuild.Platform.IOS, Long.MAX_VALUE));
    }

    @Test
    void returnsUnknownWhenPlatformMissingInvalidOrDuplicated() {
        MockHttpServletRequest missing = new MockHttpServletRequest();
        missing.addHeader(AppBuildHeaderParser.BUILD_HEADER, "100");
        missing.addHeader(AppBuildHeaderParser.VERSION_HEADER, "1.0.0");
        assertThat(AppBuildHeaderParser.parse(missing)).isEqualTo(AppBuild.unknown());

        MockHttpServletRequest invalid = new MockHttpServletRequest();
        invalid.addHeader(AppBuildHeaderParser.PLATFORM_HEADER, "WEB");
        invalid.addHeader(AppBuildHeaderParser.BUILD_HEADER, "100");
        invalid.addHeader(AppBuildHeaderParser.VERSION_HEADER, "1.0.0");
        assertThat(AppBuildHeaderParser.parse(invalid)).isEqualTo(AppBuild.unknown());

        MockHttpServletRequest dup = new MockHttpServletRequest();
        dup.addHeader(AppBuildHeaderParser.PLATFORM_HEADER, "ANDROID");
        dup.addHeader(AppBuildHeaderParser.PLATFORM_HEADER, "ANDROID");
        dup.addHeader(AppBuildHeaderParser.BUILD_HEADER, "100");
        dup.addHeader(AppBuildHeaderParser.VERSION_HEADER, "1.0.0");
        assertThat(AppBuildHeaderParser.parse(dup)).isEqualTo(AppBuild.unknown());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "0", "-1", "+10", "0123", "1.5", "abc", "9223372036854775808", "",
            "١٢٣", "12:34", "12🚀", "\u000012", "1\t2"
    })
    void treatsInvalidBuildAsUnknownBuild(String badBuild) {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.addHeader(AppBuildHeaderParser.PLATFORM_HEADER, "ANDROID");
        req.addHeader(AppBuildHeaderParser.BUILD_HEADER, badBuild);
        req.addHeader(AppBuildHeaderParser.VERSION_HEADER, "1.0.2");
        assertThat(AppBuildHeaderParser.parse(req))
                .isEqualTo(new AppBuild(AppBuild.Platform.ANDROID, OptionalLong.empty()));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "", "1.0 2", "1/0/2", "1.0_2", "123456789012345678901234567890123",
            "1.0:2", "1.0🚀", "١.٠.٢", "1.0\u0000", "1.0\n2"
    })
    void treatsInvalidVersionAsUnknownBuild(String badVersion) {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.addHeader(AppBuildHeaderParser.PLATFORM_HEADER, "IOS");
        req.addHeader(AppBuildHeaderParser.BUILD_HEADER, "202612141332");
        req.addHeader(AppBuildHeaderParser.VERSION_HEADER, badVersion);
        assertThat(AppBuildHeaderParser.parse(req))
                .isEqualTo(new AppBuild(AppBuild.Platform.IOS, OptionalLong.empty()));
    }

    @Test
    void treatsDuplicatedBuildOrVersionAsUnknownBuild() {
        MockHttpServletRequest dupBuild = new MockHttpServletRequest();
        dupBuild.addHeader(AppBuildHeaderParser.PLATFORM_HEADER, "ANDROID");
        dupBuild.addHeader(AppBuildHeaderParser.BUILD_HEADER, "10");
        dupBuild.addHeader(AppBuildHeaderParser.BUILD_HEADER, "20");
        dupBuild.addHeader(AppBuildHeaderParser.VERSION_HEADER, "1.0.2");
        assertThat(AppBuildHeaderParser.parse(dupBuild))
                .isEqualTo(AppBuild.unknownBuild(AppBuild.Platform.ANDROID));

        MockHttpServletRequest dupVersion = new MockHttpServletRequest();
        dupVersion.addHeader(AppBuildHeaderParser.PLATFORM_HEADER, "IOS");
        dupVersion.addHeader(AppBuildHeaderParser.BUILD_HEADER, "10");
        dupVersion.addHeader(AppBuildHeaderParser.VERSION_HEADER, "1.0.2");
        dupVersion.addHeader(AppBuildHeaderParser.VERSION_HEADER, "1.0.3");
        assertThat(AppBuildHeaderParser.parse(dupVersion))
                .isEqualTo(AppBuild.unknownBuild(AppBuild.Platform.IOS));
    }

    @Test
    void treatsVeryLongAndUnusualHeadersAsUnknown() {
        MockHttpServletRequest longBuild = new MockHttpServletRequest();
        longBuild.addHeader(AppBuildHeaderParser.PLATFORM_HEADER, "ANDROID");
        longBuild.addHeader(AppBuildHeaderParser.BUILD_HEADER, "1".repeat(4096));
        longBuild.addHeader(AppBuildHeaderParser.VERSION_HEADER, "1.0.2");
        assertThat(AppBuildHeaderParser.parse(longBuild))
                .isEqualTo(AppBuild.unknownBuild(AppBuild.Platform.ANDROID));

        MockHttpServletRequest longVersion = new MockHttpServletRequest();
        longVersion.addHeader(AppBuildHeaderParser.PLATFORM_HEADER, "IOS");
        longVersion.addHeader(AppBuildHeaderParser.BUILD_HEADER, "202612141332");
        longVersion.addHeader(AppBuildHeaderParser.VERSION_HEADER, "a".repeat(4096));
        assertThat(AppBuildHeaderParser.parse(longVersion))
                .isEqualTo(AppBuild.unknownBuild(AppBuild.Platform.IOS));

        MockHttpServletRequest longPlatform = new MockHttpServletRequest();
        longPlatform.addHeader(AppBuildHeaderParser.PLATFORM_HEADER, "A".repeat(4096));
        longPlatform.addHeader(AppBuildHeaderParser.BUILD_HEADER, "100");
        longPlatform.addHeader(AppBuildHeaderParser.VERSION_HEADER, "1.0.2");
        assertThat(AppBuildHeaderParser.parse(longPlatform)).isEqualTo(AppBuild.unknown());

        MockHttpServletRequest emojiPlatform = new MockHttpServletRequest();
        emojiPlatform.addHeader(AppBuildHeaderParser.PLATFORM_HEADER, "ANDROID🚀");
        emojiPlatform.addHeader(AppBuildHeaderParser.BUILD_HEADER, "100");
        emojiPlatform.addHeader(AppBuildHeaderParser.VERSION_HEADER, "1.0.2");
        assertThat(AppBuildHeaderParser.parse(emojiPlatform)).isEqualTo(AppBuild.unknown());

        MockHttpServletRequest colonPlatform = new MockHttpServletRequest();
        colonPlatform.addHeader(AppBuildHeaderParser.PLATFORM_HEADER, "android:123");
        colonPlatform.addHeader(AppBuildHeaderParser.BUILD_HEADER, "100");
        colonPlatform.addHeader(AppBuildHeaderParser.VERSION_HEADER, "1.0.2");
        assertThat(AppBuildHeaderParser.parse(colonPlatform)).isEqualTo(AppBuild.unknown());
    }

    @Test
    void returnsUnknownWhenServletRequestThrowsRuntimeException() {
        MockHttpServletRequest throwingGetHeaders = new MockHttpServletRequest() {
            @Override
            public Enumeration<String> getHeaders(String name) {
                throw new IllegalStateException("simulated getHeaders failure");
            }
        };
        assertThatCode(() -> assertThat(AppBuildHeaderParser.parse(throwingGetHeaders))
                        .isEqualTo(AppBuild.unknown()))
                .as("AppBuildHeaderParser.parse must return unknown when getHeaders throws")
                .doesNotThrowAnyException();

        MockHttpServletRequest throwingNextElement = new MockHttpServletRequest() {
            @Override
            public Enumeration<String> getHeaders(String name) {
                if (AppBuildHeaderParser.BUILD_HEADER.equals(name)) {
                    return new Enumeration<>() {
                        @Override
                        public boolean hasMoreElements() {
                            return true;
                        }

                        @Override
                        public String nextElement() {
                            throw new IllegalStateException("simulated nextElement failure");
                        }
                    };
                }
                return super.getHeaders(name);
            }
        };
        throwingNextElement.addHeader(AppBuildHeaderParser.PLATFORM_HEADER, "ANDROID");
        throwingNextElement.addHeader(AppBuildHeaderParser.VERSION_HEADER, "1.0.2");
        assertThatCode(() -> assertThat(AppBuildHeaderParser.parse(throwingNextElement))
                        .isEqualTo(AppBuild.unknown()))
                .as("AppBuildHeaderParser.parse must return unknown when header enumeration throws")
                .doesNotThrowAnyException();
    }
}
