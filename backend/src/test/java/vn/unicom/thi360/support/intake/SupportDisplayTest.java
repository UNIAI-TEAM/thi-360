package vn.unicom.thi360.support.intake;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class SupportDisplayTest {

    @Test
    void masksEmailsWithoutLeakingLocalPart() {
        assertThat(SupportDisplay.maskEmail(null)).isNull();
        assertThat(SupportDisplay.maskEmail("   ")).isNull();
        assertThat(SupportDisplay.maskEmail("not-an-email")).isNull();
        assertThat(SupportDisplay.maskEmail("a@example.com")).isEqualTo("*@example.com");
        assertThat(SupportDisplay.maskEmail("ab@example.com")).isEqualTo("a*@example.com");
        assertThat(SupportDisplay.maskEmail("abcd@example.com")).isEqualTo("a***@example.com");
        assertThat(SupportDisplay.maskEmail("nguyenvana@gmail.com")).isEqualTo("ng***@gmail.com");
    }

    @Test
    void truncatesAndCollapsesSummaryAtCodePointBoundary() {
        assertThat(SupportDisplay.truncateSummary("  Lỗi   thanh toán\n đơn hàng  ", 140))
                .isEqualTo("Lỗi thanh toán đơn hàng");
        String longText = "a".repeat(150);
        String truncated = SupportDisplay.truncateSummary(longText, 140);
        assertThat(truncated).hasSize(140).endsWith("…");
        assertThat(SupportDisplay.truncateSummary("   ", 140)).isNull();
    }

    @Test
    void masksEmailLikeUsernames() {
        assertThat(SupportDisplay.safeUsername("student01")).isEqualTo("student01");
        assertThat(SupportDisplay.safeUsername("student@example.com")).isEqualTo("st***@example.com");
        assertThat(SupportDisplay.safeUsername("   ")).isNull();
    }
}
