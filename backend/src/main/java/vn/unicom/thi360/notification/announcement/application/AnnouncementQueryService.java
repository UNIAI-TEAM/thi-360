package vn.unicom.thi360.notification.announcement.application;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.commerce.spi.ProductAudiencePort;
import vn.unicom.thi360.identity.spi.StudentDirectory;
import vn.unicom.thi360.identity.spi.UserDirectory;
import vn.unicom.thi360.notification.announcement.api.AnnouncementDetail;
import vn.unicom.thi360.notification.announcement.api.AnnouncementSummary;
import vn.unicom.thi360.notification.announcement.domain.AnnouncementStatus;
import vn.unicom.thi360.notification.announcement.infrastructure.AnnouncementJdbcRepository;
import vn.unicom.thi360.notification.announcement.infrastructure.AnnouncementRepository;
import vn.unicom.thi360.shared.api.NotFoundException;
import vn.unicom.thi360.shared.api.PageQuery;
import vn.unicom.thi360.shared.api.PageResponse;

@Service
@Transactional(readOnly = true)
public class AnnouncementQueryService {

    private final AnnouncementRepository repository;
    private final AnnouncementJdbcRepository jdbcRepository;
    private final UserDirectory userDirectory;
    private final StudentDirectory studentDirectory;
    private final ProductAudiencePort productAudiencePort;

    public AnnouncementQueryService(
            AnnouncementRepository repository,
            AnnouncementJdbcRepository jdbcRepository,
            UserDirectory userDirectory,
            StudentDirectory studentDirectory,
            ProductAudiencePort productAudiencePort) {
        this.repository = Objects.requireNonNull(repository);
        this.jdbcRepository = Objects.requireNonNull(jdbcRepository);
        this.userDirectory = Objects.requireNonNull(userDirectory);
        this.studentDirectory = Objects.requireNonNull(studentDirectory);
        this.productAudiencePort = Objects.requireNonNull(productAudiencePort);
    }

    public PageResponse<AnnouncementSummary> list(AnnouncementStatus status, PageQuery pageQuery) {
        return new PageResponse<>(List.of(), pageQuery.page(), pageQuery.size(), 0L, 0);
    }

    public AnnouncementDetail getDetail(UUID id) {
        throw new NotFoundException("NOT_FOUND");
    }
}
