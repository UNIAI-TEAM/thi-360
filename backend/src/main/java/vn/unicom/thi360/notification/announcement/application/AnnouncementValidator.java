package vn.unicom.thi360.notification.announcement.application;

import java.time.Instant;
import java.util.Objects;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.commerce.spi.ProductAudiencePort;
import vn.unicom.thi360.commerce.spi.SaleProduct;
import vn.unicom.thi360.identity.spi.StudentDirectory;
import vn.unicom.thi360.notification.announcement.api.AnnouncementAudienceRequest;
import vn.unicom.thi360.notification.announcement.api.AnnouncementRequest;
import vn.unicom.thi360.notification.announcement.domain.Audience;
import vn.unicom.thi360.notification.announcement.domain.Timing;
import vn.unicom.thi360.shared.web.AppMessages;

@Component
public class AnnouncementValidator {

    private final StudentDirectory studentDirectory;
    private final ProductAudiencePort productAudiencePort;
    private final AppMessages messages;

    public AnnouncementValidator(
            StudentDirectory studentDirectory,
            ProductAudiencePort productAudiencePort,
            AppMessages messages) {
        this.studentDirectory = Objects.requireNonNull(studentDirectory);
        this.productAudiencePort = Objects.requireNonNull(productAudiencePort);
        this.messages = Objects.requireNonNull(messages);
    }

    public record ValidatedAnnouncement(
            String title,
            String body,
            SaleProduct link,
            Audience audience,
            Timing timing
    ) {
    }

    public ValidatedAnnouncement validateForWrite(AnnouncementRequest request, Instant now) {
        throw new UnsupportedOperationException("Not implemented yet");
    }

    public Audience validateForEstimate(AnnouncementAudienceRequest audienceRequest) {
        throw new UnsupportedOperationException("Not implemented yet");
    }
}
