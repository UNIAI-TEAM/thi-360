package vn.unicom.thi360.notification.announcement.application;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.commerce.spi.ProductAudiencePort;
import vn.unicom.thi360.commerce.spi.SaleProduct;
import vn.unicom.thi360.identity.spi.StudentDirectory;
import vn.unicom.thi360.identity.spi.StudentOption;
import vn.unicom.thi360.identity.spi.UserDirectory;
import vn.unicom.thi360.notification.announcement.api.AnnouncementDetail;
import vn.unicom.thi360.notification.announcement.api.AnnouncementProductView;
import vn.unicom.thi360.notification.announcement.api.AnnouncementPushStatsView;
import vn.unicom.thi360.notification.announcement.api.AnnouncementSummary;
import vn.unicom.thi360.notification.announcement.api.AnnouncementTimingView;
import vn.unicom.thi360.notification.announcement.api.StudentOptionView;
import vn.unicom.thi360.notification.announcement.domain.Announcement;
import vn.unicom.thi360.notification.announcement.domain.AnnouncementStatus;
import vn.unicom.thi360.notification.announcement.domain.AudienceType;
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
        Page<Announcement> page = status == null
                ? repository.findAll(pageQuery.toPageable())
                : repository.findByStatus(status, pageQuery.toPageable());
        Set<UUID> creatorIds = page.getContent().stream()
                .map(Announcement::getCreatedBy)
                .collect(Collectors.toSet());
        Map<UUID, UserDirectory.UserSummary> creators = userDirectory.findByIds(creatorIds);
        return PageResponse.from(page, announcement -> toSummary(announcement, creators));
    }

    public AnnouncementDetail getDetail(UUID id) {
        Announcement announcement = repository.findById(id)
                .orElseThrow(() -> new NotFoundException("NOT_FOUND"));
        Map<UUID, UserDirectory.UserSummary> creators = userDirectory.findByIds(List.of(announcement.getCreatedBy()));
        String createdByName = resolveCreatorName(announcement.getCreatedBy(), creators);

        AnnouncementProductView link = announcement.getLinkProductId() == null
                ? null
                : new AnnouncementProductView(
                        announcement.getLinkProductType(),
                        announcement.getLinkProductId(),
                        announcement.getLinkProductCode(),
                        announcement.getLinkProductName());

        AnnouncementProductView audienceProduct = null;
        if (announcement.getAudienceType() == AudienceType.BUYERS && announcement.getAudienceProductId() != null) {
            SaleProduct.Type productType = announcement.getAudienceProductType();
            UUID productId = announcement.getAudienceProductId();
            audienceProduct = productAudiencePort.findAny(productType, productId)
                    .map(p -> new AnnouncementProductView(p.type(), p.productId(), p.code(), p.name()))
                    .orElse(new AnnouncementProductView(productType, productId, "", ""));
        }

        List<StudentOptionView> selectedUsers = null;
        if (announcement.getAudienceType() == AudienceType.SELECTED) {
            List<UUID> selectedIds = jdbcRepository.findSelectedUserIds(id);
            Map<UUID, StudentOption> students = studentDirectory.findStudents(selectedIds);
            selectedUsers = selectedIds.stream()
                    .map(uid -> {
                        StudentOption option = students.get(uid);
                        if (option == null) {
                            return new StudentOptionView(uid, "", null);
                        }
                        return new StudentOptionView(option.userId(), option.fullName(), option.email());
                    })
                    .toList();
        }

        AnnouncementJdbcRepository.PushDeliveryStats stats = jdbcRepository.loadPushStats(id);
        boolean isEstimate = announcement.getRecipientCount() == null;
        int recipientCount = isEstimate ? announcement.getEstimatedCount() : announcement.getRecipientCount();

        return new AnnouncementDetail(
                announcement.getId(),
                announcement.getTitle(),
                announcement.getAudienceType(),
                recipientCount,
                isEstimate,
                announcement.getStatus(),
                announcement.getScheduledAt(),
                announcement.getStartedAt(),
                createdByName,
                announcement.getBody(),
                link,
                audienceProduct,
                selectedUsers,
                new AnnouncementTimingView(announcement.getTimingMode(), announcement.getScheduledAt()),
                stats.notificationsCreated(),
                new AnnouncementPushStatsView(
                        stats.accepted(),
                        stats.pending(),
                        stats.failed(),
                        stats.recipientsWithoutDevice()),
                announcement.getVersion());
    }

    private static AnnouncementSummary toSummary(
            Announcement announcement,
            Map<UUID, UserDirectory.UserSummary> creators) {
        boolean isEstimate = announcement.getRecipientCount() == null;
        int recipientCount = isEstimate ? announcement.getEstimatedCount() : announcement.getRecipientCount();
        return new AnnouncementSummary(
                announcement.getId(),
                announcement.getTitle(),
                announcement.getAudienceType(),
                recipientCount,
                isEstimate,
                announcement.getStatus(),
                announcement.getScheduledAt(),
                announcement.getStartedAt(),
                resolveCreatorName(announcement.getCreatedBy(), creators));
    }

    private static String resolveCreatorName(
            UUID creatorId,
            Map<UUID, UserDirectory.UserSummary> creators) {
        UserDirectory.UserSummary summary = creators.get(creatorId);
        return summary == null ? "" : summary.displayName();
    }
}
