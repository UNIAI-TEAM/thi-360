package vn.unicom.thi360.attempt.supportref;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Locale;
import org.junit.jupiter.api.Test;

class ExamSupportReferencesTest {

    @Test
    void formatsLabelWithVietnamTimestampByLocaleToDistinguishRepeatedAttempts() {
        Instant first = Instant.parse("2026-12-14T02:15:00Z");
        Instant second = Instant.parse("2026-12-14T08:40:00Z");

        var firstVi = ExamSupportReferences.formatLabel("Đề thi HSA Toán", first, Locale.of("vi"));
        var secondVi = ExamSupportReferences.formatLabel("Đề thi HSA Toán", second, Locale.of("vi"));
        assertThat(firstVi).contains("Đề thi HSA Toán · 14/12/2026 09:15");
        assertThat(secondVi).contains("Đề thi HSA Toán · 14/12/2026 15:40");
        assertThat(firstVi).isNotEqualTo(secondVi);

        var firstEn = ExamSupportReferences.formatLabel("Đề thi HSA Toán", first, Locale.ENGLISH);
        assertThat(firstEn).contains("Đề thi HSA Toán · Dec 14, 2026 09:15");
    }

    @Test
    void handlesMissingTimestampOrBlankExamName() {
        assertThat(ExamSupportReferences.formatLabel("  Đề mẫu  ", null, Locale.of("vi")))
                .contains("Đề mẫu");
        assertThat(ExamSupportReferences.formatLabel("   ", Instant.parse("2026-12-14T02:15:00Z"), Locale.of("vi")))
                .isEmpty();
        assertThat(ExamSupportReferences.formatLabel(null, Instant.parse("2026-12-14T02:15:00Z"), Locale.of("vi")))
                .isEmpty();
    }
}
