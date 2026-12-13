package vn.unicom.thi360.notification.announcement.application;

import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import vn.unicom.thi360.audit.spi.AuditRecorder;
import vn.unicom.thi360.commerce.spi.ProductAudiencePort;
import vn.unicom.thi360.identity.spi.StudentDirectory;
import vn.unicom.thi360.notification.announcement.api.AnnouncementDetail;
import vn.unicom.thi360.notification.announcement.api.AnnouncementProductView;
import vn.unicom.thi360.notification.announcement.api.AnnouncementRequest;
import vn.unicom.thi360.notification.announcement.api.CancelAnnouncementRequest;
import vn.unicom.thi360.notification.announcement.api.EstimateAudienceRequest;
import vn.unicom.thi360.notification.announcement.api.EstimateAudienceResponse;
import vn.unicom.thi360.notification.announcement.api.StudentOptionView;
import vn.unicom.thi360.notification.announcement.api.UpdateAnnouncementRequest;
import vn.unicom.thi360.notification.announcement.infrastructure.AnnouncementJdbcRepository;
import vn.unicom.thi360.notification.announcement.infrastructure.AnnouncementRepository;
import vn.unicom.thi360.shared.idempotency.IdempotentCommand;
import vn.unicom.thi360.shared.security.CurrentUserProvider;
import vn.unicom.thi360.shared.web.AppMessages;

@Service
public class AnnouncementAdminService {

    public static final String IDEMPOTENCY_OPERATION_CREATE = "announcement.create";
    public static final String ERROR_ALREADY_STARTED = "ANNOUNCEMENT_ALREADY_STARTED";
    public static final String ERROR_STALE = "ANNOUNCEMENT_STALE";

    private final AnnouncementRepository repository;
    private final AnnouncementJdbcRepository jdbcRepository;
    private final AnnouncementQueryService queryService;
    private final AnnouncementValidator validator;
    private final AudienceResolver audienceResolver;
    private final StudentDirectory studentDirectory;
    private final ProductAudiencePort productAudiencePort;
    private final IdempotentCommand idempotentCommand;
    private final CurrentUserProvider currentUserProvider;
    private final AuditRecorder auditRecorder;
    private final AppMessages messages;
    private final Clock clock;

    public AnnouncementAdminService(
            AnnouncementRepository repository,
            AnnouncementJdbcRepository jdbcRepository,
            AnnouncementQueryService queryService,
            AnnouncementValidator validator,
            AudienceResolver audienceResolver,
            StudentDirectory studentDirectory,
            ProductAudiencePort productAudiencePort,
            IdempotentCommand idempotentCommand,
            CurrentUserProvider currentUserProvider,
            AuditRecorder auditRecorder,
            AppMessages messages,
            Clock clock) {
        this.repository = Objects.requireNonNull(repository);
        this.jdbcRepository = Objects.requireNonNull(jdbcRepository);
        this.queryService = Objects.requireNonNull(queryService);
        this.validator = Objects.requireNonNull(validator);
        this.audienceResolver = Objects.requireNonNull(audienceResolver);
        this.studentDirectory = Objects.requireNonNull(studentDirectory);
        this.productAudiencePort = Objects.requireNonNull(productAudiencePort);
        this.idempotentCommand = Objects.requireNonNull(idempotentCommand);
        this.currentUserProvider = Objects.requireNonNull(currentUserProvider);
        this.auditRecorder = Objects.requireNonNull(auditRecorder);
        this.messages = Objects.requireNonNull(messages);
        this.clock = Objects.requireNonNull(clock);
    }

    public record CreateResult(AnnouncementDetail detail, boolean created) {
    }

    public CreateResult create(String idempotencyKey, AnnouncementRequest request) {
        throw new UnsupportedOperationException("Not implemented yet");
    }

    public AnnouncementDetail update(UUID id, UpdateAnnouncementRequest request) {
        throw new UnsupportedOperationException("Not implemented yet");
    }

    public AnnouncementDetail cancel(UUID id, CancelAnnouncementRequest request) {
        throw new UnsupportedOperationException("Not implemented yet");
    }

    public EstimateAudienceResponse estimate(EstimateAudienceRequest request) {
        return new EstimateAudienceResponse(0);
    }

    public List<StudentOptionView> searchStudentOptions(String query, int limit) {
        return List.of();
    }

    public List<AnnouncementProductView> searchProductOptions(String query, int limit) {
        return List.of();
    }
}
