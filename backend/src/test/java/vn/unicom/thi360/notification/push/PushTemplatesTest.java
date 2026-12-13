package vn.unicom.thi360.notification.push;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.attempt.spi.PushContent;
import vn.unicom.thi360.notification.push.domain.PushTemplates;
import vn.unicom.thi360.notification.push.domain.PushTemplates.RenderedPush;

class PushTemplatesTest {

    @Test
    void rendersAllFourSystemKindsInViAndEnAndDefaultFallback() {
        String examName = "Đề thi đánh giá năng lực 01";

        RenderedPush gradedVi = PushTemplates.render("ESSAY_GRADED", "vi", examName);
        assertThat(gradedVi.kind()).isEqualTo("ESSAY_GRADED");
        assertThat(gradedVi.title()).isEqualTo("Đã có điểm bài tự luận");
        assertThat(gradedVi.body()).isEqualTo(examName);

        RenderedPush gradedEn = PushTemplates.render("ESSAY_GRADED", "en", examName);
        assertThat(gradedEn.title()).isEqualTo("Essay scored");
        assertThat(gradedEn.body()).isEqualTo(examName);

        RenderedPush regradedVi = PushTemplates.render("ESSAY_REGRADED", "vi", examName);
        assertThat(regradedVi.title()).isEqualTo("Điểm bài tự luận đã được cập nhật");
        assertThat(regradedVi.body()).isEqualTo(examName);

        RenderedPush regradedEn = PushTemplates.render("ESSAY_REGRADED", "en-US", examName);
        assertThat(regradedEn.title()).isEqualTo("Essay score updated");
        assertThat(regradedEn.body()).isEqualTo(examName);

        RenderedPush approvedVi = PushTemplates.render("APPEAL_APPROVED", "vi", examName);
        RenderedPush rejectedVi = PushTemplates.render("APPEAL_REJECTED", "vi", examName);
        assertThat(approvedVi.title()).isEqualTo("Phúc khảo đã có kết quả");
        assertThat(rejectedVi.title()).isEqualTo("Phúc khảo đã có kết quả");
        assertThat(approvedVi.body()).isEqualTo(examName);
        assertThat(rejectedVi.body()).isEqualTo(examName);

        RenderedPush approvedEn = PushTemplates.render("APPEAL_APPROVED", "en", examName);
        RenderedPush rejectedEn = PushTemplates.render("APPEAL_REJECTED", "en", examName);
        assertThat(approvedEn.title()).isEqualTo("Appeal result ready");
        assertThat(rejectedEn.title()).isEqualTo("Appeal result ready");
        assertThat(approvedEn.body()).isEqualTo(examName);
        assertThat(rejectedEn.body()).isEqualTo(examName);

        RenderedPush fallbackNull = PushTemplates.render("ESSAY_GRADED", null, examName);
        RenderedPush fallbackUnknown = PushTemplates.render("ESSAY_GRADED", "fr", examName);
        assertThat(fallbackNull.title()).isEqualTo("Đã có điểm bài tự luận");
        assertThat(fallbackUnknown.title()).isEqualTo("Đã có điểm bài tự luận");
    }

    @Test
    void rendersAnnouncementVerbatimRegardlessOfLocale() {
        PushContent.AnnouncementPush ann = new PushContent.AnnouncementPush(
                UUID.randomUUID(), "Lịch thi mới 🎉", "Chi tiết xem tại trang chủ.\nDòng 2.");
        RenderedPush vi = PushTemplates.render(ann, "vi");
        RenderedPush en = PushTemplates.render(ann, "en");

        assertThat(vi.kind()).isEqualTo("ANNOUNCEMENT");
        assertThat(vi.title()).isEqualTo("Lịch thi mới 🎉");
        assertThat(vi.body()).isEqualTo("Chi tiết xem tại trang chủ.\nDòng 2.");
        assertThat(en).isEqualTo(vi);
    }

    @Test
    void rejectsUnknownSystemKind() {
        assertThatThrownBy(() -> PushTemplates.render("UNKNOWN_KIND", "vi", "Đề 1"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
