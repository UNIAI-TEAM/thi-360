package vn.unicom.thi360.notification.announcement.application;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.commerce.spi.ProductAudiencePort;
import vn.unicom.thi360.commerce.spi.SaleProduct;
import vn.unicom.thi360.identity.spi.StudentDirectory;
import vn.unicom.thi360.notification.announcement.api.AnnouncementAudienceRequest;
import vn.unicom.thi360.notification.announcement.api.AnnouncementProductRef;
import vn.unicom.thi360.notification.announcement.api.AnnouncementRequest;
import vn.unicom.thi360.notification.announcement.api.AnnouncementTimingRequest;
import vn.unicom.thi360.notification.announcement.domain.Audience;
import vn.unicom.thi360.notification.announcement.domain.AudienceType;
import vn.unicom.thi360.notification.announcement.domain.Timing;
import vn.unicom.thi360.notification.announcement.domain.TimingMode;
import vn.unicom.thi360.notification.announcement.domain.UnicodeText;
import vn.unicom.thi360.shared.api.FieldError;
import vn.unicom.thi360.shared.api.ValidationException;
import vn.unicom.thi360.shared.web.AppMessages;

@Component
public class AnnouncementValidator {

    public static final int MAX_TITLE_CODE_POINTS = 80;
    public static final int MAX_BODY_CODE_POINTS = 500;
    public static final int MAX_SELECTED_USERS = 200;
    public static final Duration MAX_SCHEDULE_HORIZON = Duration.ofDays(30);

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

    public record CanonicalAnnouncementDigest(
            String title,
            String body,
            CanonicalProductRef link,
            CanonicalAudience audience,
            CanonicalTiming timing
    ) {
    }

    public record CanonicalProductRef(SaleProduct.Type type, UUID productId) {
    }

    public record CanonicalAudience(AudienceType type, CanonicalProductRef product, List<UUID> userIds) {
    }

    public record CanonicalTiming(TimingMode mode, Instant scheduledAt) {
    }

    public CanonicalAnnouncementDigest canonicalizeForDigest(AnnouncementRequest request) {
        if (request == null) {
            return new CanonicalAnnouncementDigest(null, null, null, null, null);
        }
        String title = UnicodeText.trim(request.title());
        String body = UnicodeText.trim(request.body());
        CanonicalProductRef link = toCanonicalProduct(request.link());
        CanonicalAudience audience = toCanonicalAudience(request.audience());
        CanonicalTiming timing = toCanonicalTiming(request.timing());
        return new CanonicalAnnouncementDigest(title, body, link, audience, timing);
    }

    public ValidatedAnnouncement validateForWrite(AnnouncementRequest request, Instant now) {
        List<FieldError> errors = new ArrayList<>();
        if (request == null) {
            errors.add(fieldError("title", "ANNOUNCEMENT_TITLE_REQUIRED", "announcement.title.required"));
            errors.add(fieldError("body", "ANNOUNCEMENT_BODY_REQUIRED", "announcement.body.required"));
            errors.add(fieldError("audience.type", "ANNOUNCEMENT_AUDIENCE_TYPE_REQUIRED", "announcement.audience.typeRequired"));
            errors.add(fieldError("timing.mode", "ANNOUNCEMENT_TIMING_MODE_REQUIRED", "announcement.timing.modeRequired"));
            throw new ValidationException(errors);
        }

        String title = validateText(
                request.title(), "title", MAX_TITLE_CODE_POINTS,
                "ANNOUNCEMENT_TITLE_REQUIRED", "announcement.title.required",
                "ANNOUNCEMENT_TITLE_TOO_LONG", "announcement.title.tooLong",
                errors);
        String body = validateText(
                request.body(), "body", MAX_BODY_CODE_POINTS,
                "ANNOUNCEMENT_BODY_REQUIRED", "announcement.body.required",
                "ANNOUNCEMENT_BODY_TOO_LONG", "announcement.body.tooLong",
                errors);
        SaleProduct link = validateLink(request.link(), errors);
        Audience audience = validateAudience(request.audience(), true, errors);
        Timing timing = validateTiming(request.timing(), now, errors);

        if (!errors.isEmpty()) {
            throw new ValidationException(errors);
        }
        return new ValidatedAnnouncement(title, body, link, audience, timing);
    }

    public Audience validateForEstimate(AnnouncementAudienceRequest audienceRequest) {
        List<FieldError> errors = new ArrayList<>();
        Audience audience = validateAudience(audienceRequest, false, errors);
        if (!errors.isEmpty()) {
            throw new ValidationException(errors);
        }
        return audience;
    }

    private String validateText(
            String raw,
            String field,
            int maxCodePoints,
            String requiredCode,
            String requiredKey,
            String tooLongCode,
            String tooLongKey,
            List<FieldError> errors) {
        String trimmed = UnicodeText.trim(raw);
        if (trimmed == null || trimmed.isEmpty()) {
            errors.add(fieldError(field, requiredCode, requiredKey));
            return null;
        }
        if (UnicodeText.codePointLength(trimmed) > maxCodePoints) {
            errors.add(fieldError(field, tooLongCode, tooLongKey));
            return null;
        }
        return trimmed;
    }

    private SaleProduct validateLink(AnnouncementProductRef linkRef, List<FieldError> errors) {
        if (linkRef == null) {
            return null;
        }
        if (linkRef.type() == null) {
            errors.add(fieldError("link.type", "ANNOUNCEMENT_LINK_TYPE_REQUIRED", "announcement.link.typeRequired"));
        }
        if (linkRef.productId() == null) {
            errors.add(fieldError("link.productId", "ANNOUNCEMENT_LINK_PRODUCT_REQUIRED", "announcement.link.productRequired"));
        }
        if (linkRef.type() == null || linkRef.productId() == null) {
            return null;
        }
        Optional<SaleProduct> found = productAudiencePort.findOnSale(linkRef.type(), linkRef.productId());
        if (found.isEmpty()) {
            errors.add(fieldError("link", "ANNOUNCEMENT_LINK_PRODUCT_NOT_ON_SALE", "announcement.link.productNotOnSale"));
            return null;
        }
        return found.get();
    }

    private Audience validateAudience(
            AnnouncementAudienceRequest req,
            boolean enforceActiveWriteRules,
            List<FieldError> errors) {
        if (req == null || req.type() == null) {
            errors.add(fieldError("audience.type", "ANNOUNCEMENT_AUDIENCE_TYPE_REQUIRED", "announcement.audience.typeRequired"));
            return null;
        }
        boolean hasProduct = req.product() != null;
        boolean hasUsers = req.userIds() != null && !req.userIds().isEmpty();

        return switch (req.type()) {
            case ALL_STUDENTS -> {
                if (hasProduct) {
                    errors.add(fieldError("audience.product", "ANNOUNCEMENT_AUDIENCE_CONFLICT", "announcement.audience.conflict"));
                }
                if (hasUsers) {
                    errors.add(fieldError("audience.userIds", "ANNOUNCEMENT_AUDIENCE_CONFLICT", "announcement.audience.conflict"));
                }
                yield hasProduct || hasUsers ? null : new Audience.AllStudents();
            }
            case BUYERS -> {
                if (hasUsers) {
                    errors.add(fieldError("audience.userIds", "ANNOUNCEMENT_AUDIENCE_CONFLICT", "announcement.audience.conflict"));
                }
                AnnouncementProductRef product = req.product();
                if (product == null) {
                    errors.add(fieldError("audience.product", "ANNOUNCEMENT_AUDIENCE_PRODUCT_REQUIRED",
                            "announcement.audience.productRequired"));
                    yield null;
                }
                if (product.type() == null) {
                    errors.add(fieldError("audience.product.type", "ANNOUNCEMENT_AUDIENCE_PRODUCT_TYPE_REQUIRED",
                            "announcement.audience.productTypeRequired"));
                }
                if (product.productId() == null) {
                    errors.add(fieldError("audience.product.productId", "ANNOUNCEMENT_AUDIENCE_PRODUCT_REQUIRED",
                            "announcement.audience.productRequired"));
                }
                if (product.type() == null || product.productId() == null) {
                    yield null;
                }
                Optional<SaleProduct> found = enforceActiveWriteRules
                        ? productAudiencePort.findOnSale(product.type(), product.productId())
                        : productAudiencePort.findAny(product.type(), product.productId());
                if (found.isEmpty()) {
                    errors.add(fieldError("audience.product", "ANNOUNCEMENT_AUDIENCE_PRODUCT_NOT_ON_SALE",
                            "announcement.audience.productNotOnSale"));
                    yield null;
                }
                yield hasUsers ? null : new Audience.Buyers(product.type(), product.productId());
            }
            case SELECTED -> {
                if (hasProduct) {
                    errors.add(fieldError("audience.product", "ANNOUNCEMENT_AUDIENCE_CONFLICT", "announcement.audience.conflict"));
                }
                List<UUID> userIds = req.userIds();
                if (userIds == null || userIds.isEmpty()) {
                    errors.add(fieldError("audience.userIds", "ANNOUNCEMENT_AUDIENCE_USERS_REQUIRED",
                            "announcement.audience.usersRequired"));
                    yield null;
                }
                if (userIds.size() > MAX_SELECTED_USERS) {
                    errors.add(fieldError("audience.userIds", "ANNOUNCEMENT_AUDIENCE_USERS_TOO_MANY",
                            "announcement.audience.usersTooMany"));
                    yield null;
                }
                if (userIds.stream().anyMatch(Objects::isNull)) {
                    errors.add(fieldError("audience.userIds", "ANNOUNCEMENT_AUDIENCE_USERS_INVALID",
                            "announcement.audience.usersInvalid"));
                    yield null;
                }
                Set<UUID> unique = new HashSet<>(userIds);
                if (unique.size() != userIds.size()) {
                    errors.add(fieldError("audience.userIds", "ANNOUNCEMENT_AUDIENCE_USERS_DUPLICATE",
                            "announcement.audience.usersDuplicate"));
                    yield null;
                }
                if (enforceActiveWriteRules) {
                    Set<UUID> active = studentDirectory.retainActiveStudents(unique);
                    if (active.size() != unique.size()) {
                        errors.add(fieldError("audience.userIds", "ANNOUNCEMENT_AUDIENCE_USERS_INVALID",
                                "announcement.audience.usersInvalid"));
                        yield null;
                    }
                }
                yield hasProduct ? null : new Audience.Selected(userIds);
            }
        };
    }

    private Timing validateTiming(AnnouncementTimingRequest req, Instant now, List<FieldError> errors) {
        if (req == null || req.mode() == null) {
            errors.add(fieldError("timing.mode", "ANNOUNCEMENT_TIMING_MODE_REQUIRED", "announcement.timing.modeRequired"));
            return null;
        }
        return switch (req.mode()) {
            case NOW -> new Timing.Now();
            case SCHEDULED -> {
                Instant scheduledAt = req.scheduledAt();
                if (scheduledAt == null) {
                    errors.add(fieldError("timing.scheduledAt", "ANNOUNCEMENT_SCHEDULED_AT_REQUIRED",
                            "announcement.timing.scheduledAtRequired"));
                    yield null;
                }
                if (!scheduledAt.isAfter(now)) {
                    errors.add(fieldError("timing.scheduledAt", "ANNOUNCEMENT_SCHEDULED_AT_PAST",
                            "announcement.timing.scheduledAtPast"));
                    yield null;
                }
                if (scheduledAt.isAfter(now.plus(MAX_SCHEDULE_HORIZON))) {
                    errors.add(fieldError("timing.scheduledAt", "ANNOUNCEMENT_SCHEDULED_AT_TOO_FAR",
                            "announcement.timing.scheduledAtTooFar"));
                    yield null;
                }
                yield new Timing.Scheduled(scheduledAt);
            }
        };
    }

    private static CanonicalProductRef toCanonicalProduct(AnnouncementProductRef ref) {
        return ref == null ? null : new CanonicalProductRef(ref.type(), ref.productId());
    }

    private static CanonicalAudience toCanonicalAudience(AnnouncementAudienceRequest req) {
        if (req == null) {
            return null;
        }
        List<UUID> sortedIds = null;
        if (req.userIds() != null) {
            sortedIds = new ArrayList<>(req.userIds());
            sortedIds.sort(Comparator.nullsFirst(Comparator.naturalOrder()));
        }
        return new CanonicalAudience(req.type(), toCanonicalProduct(req.product()), sortedIds);
    }

    private static CanonicalTiming toCanonicalTiming(AnnouncementTimingRequest req) {
        if (req == null) {
            return null;
        }
        Instant scheduledAt = req.mode() == TimingMode.NOW ? null : req.scheduledAt();
        return new CanonicalTiming(req.mode(), scheduledAt);
    }

    private FieldError fieldError(String field, String code, String messageKey) {
        return new FieldError(field, code, messages.get(messageKey));
    }
}
